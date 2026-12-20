#!/usr/bin/env python3
"""Offer private Site access to an unlocked watch. No secrets in command lines or files."""
import argparse
import base64
import getpass
import json
import hashlib
from pathlib import Path
import re
import subprocess
import sys
import warnings


# Public digest of the signed v0.1.0 test build. A debug build must match
# the APK in the caller's own local checkout.
APK_SHA256 = "469a9a1e4564ebea90e6ae14ea45ee1d8fd22dcffbf612ce267b56b12303dab7"


def verify_app(adb, package, dev):
    def shell(*args):
        return subprocess.check_output(
            adb + ["shell", *args], stdin=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=12
        ).decode("ascii").strip()

    if "feature:android.hardware.type.watch" not in shell("pm", "list", "features").splitlines():
        sys.exit("This device did not identify itself as a watch.")
    base = shell("pm", "path", package)
    if not re.fullmatch(r"package:/data/app/[a-zA-Z0-9~_=./+-]+/base[.]apk", base):
        sys.exit("Install the single WearDots APK on the selected watch first.")
    current = shell("sha256sum", base[8:]).split()
    reference = APK_SHA256
    if dev:
        local = Path(__file__).resolve().parents[1] / "app/build/outputs/apk/debug/app-debug.apk"
        if not local.is_file():
            sys.exit("Build and install your local debug APK before using --dev.")
        reference = hashlib.sha256(local.read_bytes()).hexdigest()
    if not current or current[0] != reference:
        sys.exit("The installed APK does not match this release. No setup data was sent.")


def validate(info):
    if not isinstance(info, dict) or set(info) != {"origin", "device", "service"}:
        raise ValueError()
    if not all(isinstance(v, str) for v in info.values()):
        raise ValueError()
    hostname = r"[a-z0-9][a-z0-9-]{0,62}"
    if not re.fullmatch("https://" + hostname + "(?:[.]" + hostname + ")*[.]chatgpt[.]site", info["origin"]):
        raise ValueError()
    if len(info["origin"]) > 93 or not re.fullmatch("[!-~]{22,8192}", info["service"]):
        raise ValueError()
    raw = base64.b64decode(info["device"], validate=True)
    if len(raw) != 32 or base64.b64encode(raw).decode("ascii") != info["device"]:
        raise ValueError()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--serial", required=True, help="A Wear OS transport from adb devices")
    p.add_argument("--dev", action="store_true", help="Target a locally built debug app")
    p.add_argument("--stdin", action="store_true", help="Read exactly one JSON object via a private pipe")
    p.add_argument("--verify-only", action="store_true", help="Check the installed APK and exit without reading credentials")
    args = p.parse_args()
    adb = ["adb", "-s", args.serial]
    package = "dev.takove.wristdots" + (".dev" if args.dev else "")
    verify_app(adb, package, args.dev)
    if args.verify_only:
        print("WearDots matches this build.")
        return
    if args.stdin:
        if sys.stdin.isatty():
            sys.exit("Use a pipe with --stdin. Interactive mode hides secret input.")
        info = json.loads(sys.stdin.read(12289))
    else:
        if not sys.stdin.isatty():
            sys.exit("Run interactively or use --stdin with a private pipe.")
        warnings.simplefilter("error", getpass.GetPassWarning)
        info = {
            "origin": input("Your private Site origin, including https:// ").strip().rstrip("/"),
            "device": getpass.getpass("Watch credential (hidden) ").strip(),
            "service": getpass.getpass("Private Site service token (hidden) ").strip(),
        }
    validate(info)
    payload = json.dumps(info, separators=(",", ":")).encode("ascii")
    if len(payload) > 12288:
        sys.exit("Setup data is too large.")
    verify_app(adb, package, args.dev)
    cmd = adb + ["shell", "-T", "content", "write", "--uri", f"content://{package}.setup/pair"]
    result = subprocess.run(cmd, input=payload, capture_output=True, timeout=10)
    if result.returncode or result.stderr.strip() or result.stdout.strip():
        sys.exit("Open Settings → Connect my dot on this watch, then try again.")
    print("Check the exact Site address on your watch. Confirm only if it is yours.")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, EOFError, OSError, subprocess.SubprocessError, getpass.GetPassWarning):
        sys.exit("Could not offer the connection. Check ADB, the Site origin and both credentials.")
