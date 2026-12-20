#!/usr/bin/env python3
"""Pair one verified WearDots install. Setup data travels through pipes or hidden prompts."""

import base64
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import sys
import time
import unicodedata

if __name__ == "__main__":
    # Keep the original command working for people upgrading from 0.1.
    import subprocess

    sys.exit(
        subprocess.call(
            [
                sys.executable,
                "-B",
                str(Path(__file__).resolve().parents[1] / "setup.py"),
                "link",
                *sys.argv[1:],
            ]
        )
    )

from .watch import LOOKS, SetupError, hidden, run

MAX = 12288


def validate_device(key):
    if not isinstance(key, str) or not re.fullmatch("[a-zA-Z0-9+/]{43}=", key):
        raise ValueError
    raw = base64.b64decode(key, validate=True)
    if len(raw) != 32 or base64.b64encode(raw).decode("ascii") != key:
        raise ValueError


def validate(info):
    if not isinstance(info, dict) or set(info) != {"origin", "device", "service"}:
        raise ValueError
    if not all(isinstance(v, str) for v in info.values()):
        raise ValueError
    hostname = r"[a-z0-9][a-z0-9-]{0,62}"
    if not re.fullmatch(
        "https://" + hostname + "(?:[.]" + hostname + ")*[.]chatgpt[.]site", info["origin"]
    ):
        raise ValueError
    if len(info["origin"]) > 93 or not re.fullmatch("[!-~]{22,8192}", info["service"]):
        raise ValueError
    validate_device(info["device"])


def profile(name, look, language):
    name = unicodedata.normalize("NFC", name.strip())

    def kind(c):
        return unicodedata.category(c)[0]

    if not (
        1 <= len(name) <= 18
        and kind(name[0]) in ("L", "N")
        and all(kind(c) in ("L", "N", "M") or c in " ._-'" for c in name)
    ):
        raise SetupError(
            "Use 1–18 letters, numbers, spaces or . _ - ' starting with a letter or number."
        )
    if look not in LOOKS or language not in ("auto", "en", "es"):
        raise SetupError("Unknown look or dictation language.")
    return {"kind": "profile", "name": name, "look": LOOKS.index(look), "language": language}


def handoff():
    """Two messages, no local credential cache. A trusted terminal driver owns this PTY."""
    if os.name != "posix" or not sys.stdin.isatty():
        raise SetupError(
            "Use a dedicated local POSIX PTY for --handoff, or a private pipe with --stdin."
        )
    import select
    import termios

    fd = sys.stdin.fileno()
    before = termios.tcgetattr(fd)
    mode = termios.tcgetattr(fd)
    mode[3] &= ~(termios.ECHO | termios.ECHONL | termios.ICANON)
    mode[6][termios.VMIN], mode[6][termios.VTIME] = 1, 0

    def read(label, seconds):
        print(label, flush=True)
        until = time.monotonic() + seconds
        data = bytearray()
        while len(data) < MAX:
            remaining = until - time.monotonic()
            if remaining <= 0 or not select.select([fd], [], [], remaining)[0]:
                raise SetupError(
                    "The private setup session expired. No credentials were saved by the helper."
                )
            chunk = os.read(fd, 1024)
            if not chunk:
                raise ValueError
            data.extend(chunk)
            if data.endswith(b"\n"):
                return data.decode("ascii").strip()
        raise ValueError

    try:
        termios.tcsetattr(fd, termios.TCSAFLUSH, mode)
        if termios.tcgetattr(fd)[3] & (termios.ECHO | termios.ECHONL):
            raise ValueError
        key = read("DEVICE_READY", 120)
        validate_device(key)
        cfg = json.loads(read("SITE_READY", 1800))
        if not isinstance(cfg, dict) or set(cfg) != {"origin", "service"}:
            raise ValueError
        return {**cfg, "device": key}
    finally:
        termios.tcsetattr(fd, termios.TCSAFLUSH, before)


def credentials(args):
    if args.stdin:
        if sys.stdin.isatty() or not stat.S_ISFIFO(os.fstat(sys.stdin.fileno()).st_mode):
            raise SetupError("Use an anonymous pipe with --stdin. Files and terminals are refused.")
        info = json.loads(sys.stdin.buffer.read(MAX + 1))
    elif args.handoff:
        info = handoff()
    else:
        if not sys.stdin.isatty():
            raise SetupError(
                "Run interactively for hidden input, or use a private pipe with --stdin."
            )
        info = {
            "origin": input("Private Site origin, including https:// ").strip().rstrip("/"),
            "device": hidden("Watch credential (hidden) "),
            "service": hidden("Site service token (hidden) "),
        }
    validate(info)
    return info


def describe(info):
    kind = info.get("kind", "watch")
    if kind == "mac":
        if set(info) != {"kind", "origin", "certificate", "token"}:
            raise ValueError
        fingerprint = (
            hashlib.sha256(base64.b64decode(info["certificate"], validate=True))
            .hexdigest()[:12]
            .upper()
        )
        return f"Mac fingerprint {fingerprint}. Compare all 12 characters on the watch."
    if kind == "profile":
        return "Check the name, appearance and dictation language on your watch."
    validate(info)
    return f"Check the full Site address on the watch against {info['origin']}."


def offer_while_present(watch, info, wait):
    # Hold only for an explicit retry on the same ADB transport, never in a file.
    # This is for the dedicated POSIX terminal after the two hidden messages.
    import select

    for turn in range(3):
        try:
            return offer(watch, info, wait)
        except SetupError as error:
            if turn == 2:
                raise
            print(str(error), flush=True)
            print(
                "RETRY_READY · Type RETRY within 120 seconds only after checking the same watch, or STOP.",
                flush=True,
            )
            if (
                not select.select([sys.stdin], [], [], 120)[0]
                or sys.stdin.readline().strip() != "RETRY"
            ):
                raise SetupError(
                    "Pairing stopped. Run doctor before attempting a new link."
                ) from None
            watch.verify()
            if watch.setup_state()["watch"]:
                print("Already linked. Run setup.py check to verify the subscription.")
                return


def offer(watch, info, wait=75):
    summary = describe(info)
    payload = json.dumps(info, separators=(",", ":")).encode("ascii")
    if len(payload) > MAX:
        raise SetupError("Setup data is too large.")
    route = info.get("kind", "watch")
    if route not in ("watch", "mac", "profile"):
        raise SetupError("Unsupported setup type.")
    watch.verify()
    before = watch.setup_state()
    if route != "profile" and before[route]:
        raise SetupError(
            "Already linked. Use Connections on your watch to review or disconnect first."
        )
    watch.start("ConnectActivity", "--es", "route", route)
    until = time.monotonic() + 8
    while not watch.setup_state()["waiting"]:
        if time.monotonic() > until:
            raise SetupError("Unlock the watch and end active calls before pairing.")
        time.sleep(0.35)
    # Let the activity acquire focus even when Android reports launch before the first frame.
    time.sleep(0.4)
    watch.verify()
    result = run(
        [
            *watch.adb,
            "shell",
            "-T",
            "content",
            "write",
            "--uri",
            f"content://{watch.app}.setup/pair",
        ],
        payload,
        check=False,
    )
    if result.returncode or result.stdout.strip() or result.stderr.strip():
        raise SetupError("Offer refused. Keep the selected watch unlocked and retry.")
    print(summary + " Tap Confirm only if it matches.", flush=True)
    if not wait:
        print("Offer sent. Confirmation pending. Run doctor to check the result.")
        return
    until = time.monotonic() + min(wait, 120)
    while time.monotonic() < until:
        time.sleep(0.8)
        state = watch.setup_state()
        if state["profile"] != before["profile"] if route == "profile" else state[route]:
            if route == "watch" and state.get("subscription") == "unlinked":
                print(
                    "Private Site linked. Use setup.py prompt, send that text to your own dot, then run setup.py check."
                )
                return
            print(
                {
                    "watch": "Private Site verified. The subscription is active.",
                    "mac": "Mac linked. Check the selected conversation before sending or calling.",
                    "profile": "Personalization saved on your watch.",
                }[route]
            )
            return
    raise SetupError("Confirmation not observed. Check the watch and run doctor before retrying.")
