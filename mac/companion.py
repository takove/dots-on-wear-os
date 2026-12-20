"""Chrome native host. A selected tab owns the HTTPS server's lifetime.
Never print credentials or native messages to a terminal or diagnostics.
"""

import asyncio
import base64
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
from urllib.parse import urlsplit

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE / "coreaudio"))
from aiohttp import web
import chrome_host
import identity
from bridge import make_watch_app
from call_control import CallControl

STATE = Path.home() / ".weardots"
RUN = STATE / "run"
HOST = "dev.takove.weardots"
MANIFEST = (
    Path.home()
    / "Library/Application Support/Google/Chrome/NativeMessagingHosts"
    / (HOST + ".json")
)


def directory(path):
    path.mkdir(mode=0o700, parents=True, exist_ok=True)
    if path.is_symlink() or path.stat().st_uid != os.getuid() or path.stat().st_mode & 0o077:
        raise OSError("WearDots needs an owner-only folder")


def write_json(path, data):
    temporary = path.with_suffix(".pending")
    temporary.write_text(json.dumps(data, ensure_ascii=False, indent=2))
    temporary.replace(path)


def extension_id(public_key):
    digest = hashlib.sha256(base64.b64decode(public_key, validate=True)).hexdigest()[:32]
    return "".join(chr(ord("a") + int(x, 16)) for x in digest)


def extension_manifest(path):
    from cryptography.hazmat.primitives.asymmetric import rsa
    from cryptography.hazmat.primitives import serialization

    config = json.loads(path.read_text())
    # Give this unpacked installation a stable ID across upgrades, independent of the file path.
    # No signing key is used by Chrome for a local unpacked extension.
    key_file = STATE / "public-id"
    if not key_file.exists():
        key = rsa.generate_private_key(public_exponent=65537, key_size=2048).public_key()
        der = key.public_bytes(
            serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
        )
        key_file.write_text(base64.b64encode(der).decode("ascii"))
    config["key"] = key_file.read_text()
    write_json(path, config)
    return extension_id(config["key"])


def register(host, port, calls, reset=False):
    import shlex

    if (RUN / "watch-input.restore").exists():
        raise ValueError("Resolve microphone recovery first")
    with (RUN / "host.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        launcher = HERE / "host.command"
        if MANIFEST.exists() and json.loads(MANIFEST.read_text()).get("path") != str(launcher):
            raise ValueError("Native messaging host name is in use")
        profile = identity.configure(host, port, reset)
        if reset:
            (STATE / "binding").unlink(missing_ok=True)
        eid = extension_manifest(HERE / "chrome-extension/manifest.json")
        launch = ["exec", sys.executable, "-s", "-E", "-B", str(Path(__file__).resolve()), "host"]
        launcher.write_text("#!/bin/sh\numask 077\n" + shlex.join(launch) + ' "$@"\n')
        launcher.chmod(0o700)
        MANIFEST.parent.mkdir(parents=True, exist_ok=True)
        write_json(
            MANIFEST,
            {
                "name": HOST,
                "description": "WearDots local watch bridge",
                "type": "stdio",
                "path": str(launcher),
                "allowed_origins": [f"chrome-extension://{eid}/"],
            },
        )
        write_json(
            STATE / "config.json",
            {
                "extension": eid,
                "calls": bool(calls),
                "origin": profile["origin"],
                "fingerprint": identity.fingerprint(profile),
            },
        )
        print("Mac registered. Calls " + ("enabled." if calls else "off."))
        print("In chrome://extensions, use Load unpacked (or Reload) for:")
        print(HERE / "chrome-extension")
        print("Open your dot in one tab. Click WearDots → Use this dot.")


def match_target(value):
    if not isinstance(value, str) or not re.fullmatch(
        r"https://chatgpt[.]com/dots/[A-Za-z0-9~-]{1,160}", value
    ):
        raise ValueError("Invalid conversation")
    # Store only the digest. A different dot requires a new watch pairing.
    tag = hashlib.sha256(value.encode("ascii")).hexdigest()
    path = STATE / "binding"
    try:
        with path.open("x") as stream:
            stream.write(tag)
    except FileExistsError:
        if not secrets.compare_digest(tag, path.read_text().strip()):
            raise ValueError("Different conversation")


def settings():
    return json.loads((STATE / "config.json").read_text())


def active_identity(config):
    profile = identity.read()
    if (
        not profile
        or profile.get("origin") != config["origin"]
        or identity.fingerprint(profile) != config["fingerprint"]
    ):
        raise ValueError("Check pairing")
    return profile


async def listen(config, profile):
    uri = urlsplit(profile["origin"])
    host = str(identity.address(uri.hostname))
    os.environ["WEARDOTS_CONTROL"] = str(RUN)
    (RUN / "isolated-calls").touch(mode=0o600)
    if (RUN / "watch-input.restore").exists():
        subprocess.run(
            [sys.executable, "-B", str(HERE / "coreaudio/input_guard.py"), str(RUN), "--recover"],
            check=True,
            timeout=8,
            capture_output=True,
        )
    app, _ = make_watch_app(profile["token"], calls=config.get("calls") is True)
    runner = web.AppRunner(app, access_log=None, shutdown_timeout=3.0)
    await runner.setup()
    try:
        # A single private interface and the exact certificate confirmed on the watch.
        await web.TCPSite(runner, host, uri.port, ssl_context=identity.tls(profile)).start()
        await asyncio.to_thread(chrome_host.run, RUN)
    finally:
        await runner.cleanup()


def summary():
    result = {"bridge": False, "chat": False, "calls": False, "input_recovery": False}
    if not (STATE / "config.json").is_file():
        return result
    config = settings()
    control = CallControl(RUN)
    sample = control.observation()
    result.update(
        bridge=True,
        chrome=sample is not None,
        chat=bool(sample and sample["can"]["text"]),
        calls=config["calls"],
        call_ready=bool(config["calls"] and control.watch_offer().get("target")),
        input_recovery=(RUN / "watch-input.restore").exists(),
        fingerprint=config["fingerprint"],
    )
    return result


def offer():
    # The setup process consumes this single JSON object directly over an anonymous pipe.
    import stat

    if not stat.S_ISFIFO(os.fstat(sys.stdout.fileno()).st_mode):
        raise ValueError("Setup requires a private pipe")
    if not summary().get("chrome"):
        raise ValueError("Open the selected conversation in Chrome")
    state = active_identity(settings())
    sys.stdout.write(json.dumps(identity.public_offer(state), separators=(",", ":")))


def main():
    os.umask(0o077)
    action = sys.argv[1]
    directory(STATE)
    directory(RUN)
    if action == "status":
        print(json.dumps(summary(), sort_keys=True))
    elif action == "register":
        register(sys.argv[2], int(sys.argv[3]), sys.argv[4] == "calls", sys.argv[5] == "reset")
    elif action == "offer":
        offer()
    elif action == "host":
        # Chrome passes the invoking origin as the first host argument. Reserve stdout for frames.
        sys.stdout = sys.stderr
        config = settings()
        if sys.argv[2] != f"chrome-extension://{config['extension']}/":
            raise ValueError("Unexpected extension")
        message = chrome_host.receive()
        if not isinstance(message, dict) or set(message) != {"bind"}:
            raise ValueError("Bad request")
        match_target(message["bind"])
        asyncio.run(listen(config, active_identity(config)))
    else:
        raise ValueError("Unknown mode")


if __name__ == "__main__":
    try:
        main()
    except (Exception, KeyboardInterrupt) as exc:
        if sys.argv[1:2] == ["host"]:
            try:
                chrome_host.send({"error": "setup"})
            except OSError:
                pass
        print(
            "WearDots could not start (" + type(exc).__name__ + "). Run setup.py doctor. "
            "Check Keychain access, the selected dot and the Mac LAN address.",
            file=sys.stderr,
        )
        sys.exit(1)
