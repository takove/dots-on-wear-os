"""Install the opt-in Mac add-on in a user-owned folder. Never installs system audio drivers."""

import argparse
import fcntl
import ipaddress
import os
import platform
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import venv

SOURCE = Path(__file__).resolve().parent
HOME = Path.home()
DEST = HOME / "Library/Application Support/WearDots"
STATE = HOME / ".weardots"
EXEC = DEST / "env/bin/python"
PORT = 18471


def private_ip(value):
    ip = ipaddress.IPv4Address(value)
    if not any(
        ip in ipaddress.ip_network(c) for c in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")
    ):
        raise ValueError("A private address on the watch network is required")
    return str(ip)


def local_address(override):
    if override:
        value = private_ip(override)
    else:
        route = subprocess.check_output(
            ["/sbin/route", "-n", "get", "default"], text=True, timeout=5
        )
        found = re.search(r"interface:\s+(en\d+)\b", route)
        if not found:
            raise ValueError("Choose a LAN address explicitly")
        value = private_ip(
            subprocess.check_output(
                ["/usr/sbin/ipconfig", "getifaddr", found[1]], text=True, timeout=5
            ).strip()
        )
    with socket.socket() as probe:
        probe.bind((value, 0))
    return value


def calls_supported():
    try:
        major, minor = platform.mac_ver()[0].split(".")[:2]
        return (int(major), int(minor)) >= (14, 2)
    except ValueError:
        return False


def drivers():
    return Path("/Library/Audio/Plug-Ins/HAL/BlackHole2ch.driver").is_dir() and any(
        os.access(file, os.X_OK)
        for file in ("/opt/homebrew/bin/SwitchAudioSource", "/usr/local/bin/SwitchAudioSource")
    )


def copy_sources():
    for file in sorted(SOURCE.rglob("*")):
        if not file.is_file():
            continue
        rel = file.relative_to(SOURCE)
        if file.is_symlink() or any(part.startswith(".") for part in rel.parts):
            continue
        if not (
            (len(rel.parts) == 1 and file.suffix == ".py" and file.name != "install.py")
            or (rel.parts[0] == "coreaudio" and file.suffix == ".py")
            or (
                rel.parts[0] == "chrome-extension"
                and file.suffix in {".js", ".html", ".css", ".json"}
            )
        ):
            continue
        path = DEST / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        if path.is_symlink():
            raise OSError("Unexpected link")
        shutil.copyfile(file, path)
    for notice in (SOURCE.parent / "LICENSE", SOURCE.parent / "licenses/Dot-on-Wrist-MIT.txt"):
        destination = DEST / notice.name
        if notice.is_symlink() or destination.is_symlink():
            raise OSError("Unexpected link")
        shutil.copyfile(notice, destination)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--address", help="Mac private IPv4 on the same LAN as the watch")
    p.add_argument("--port", type=int, default=PORT)
    p.add_argument(
        "--calls",
        action="store_true",
        help="Allow temporary BlackHole input switching during explicit live calls",
    )
    p.add_argument(
        "--reset",
        action="store_true",
        help="Replace the old watch pairing after disconnecting both devices",
    )
    args = p.parse_args()
    if sys.platform != "darwin":
        p.error("Use a Mac for the optional Chrome bridge.")
    if not (3, 12) <= sys.version_info[:2] <= (3, 14):
        p.error("Use Python 3.12, 3.13 or 3.14.")
    if args.calls and not calls_supported():
        p.error("Calls require macOS 14.2 or newer.")
    if args.calls and not drivers():
        p.error("Install BlackHole 2ch and SwitchAudioSource, or omit --calls for chat.")
    os.umask(0o077)
    if not 1024 <= args.port <= 65535:
        p.error("Choose an unprivileged private port.")
    host = local_address(args.address)
    for directory in (DEST, STATE, STATE / "run"):
        directory.mkdir(exist_ok=True, parents=True, mode=0o700)
        if (
            directory.is_symlink()
            or directory.stat().st_uid != os.getuid()
            or directory.stat().st_mode & 0o077
        ):
            p.error("WearDots requires private, owned directories.")
    with (STATE / "run" / "host.lock").open("a") as fd:
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            p.error("Hang up and pause WearDots in Chrome before updating.")
        if (STATE / "run" / "watch-input.restore").exists():
            p.error("Run setup.py recover-mic first.")
        if not EXEC.exists():
            venv.create(DEST / "env", with_pip=True, symlinks=True)
        deps = ["-r", str(SOURCE / "requirements.txt")]
        if args.calls:
            deps += ["-r", str(SOURCE / "calls.txt")]
        subprocess.run(
            [
                str(EXEC),
                "-m",
                "pip",
                "--disable-pip-version-check",
                "install",
                "--only-binary=:all:",
                "--quiet",
                *deps,
            ],
            check=True,
        )
        copy_sources()
    subprocess.run(
        [
            str(EXEC),
            "-B",
            "-s",
            "-E",
            str(DEST / "companion.py"),
            "register",
            host,
            str(args.port),
            "calls" if args.calls else "chat",
            "reset" if args.reset else "keep",
        ],
        check=True,
    )


if __name__ == "__main__":
    try:
        main()
    except (OSError, subprocess.SubprocessError, ValueError):
        sys.exit(
            "Check the Mac address, dependencies, Keychain, and whether Chrome still has an open watch session."
        )
