#!/usr/bin/env python3
"""WearDots setup for one owner and one watch. Run doctor first. No Python packages required."""

import argparse
import getpass
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys

if sys.version_info < (3, 10):
    sys.exit("Use Python 3.10 or newer.")
sys.dont_write_bytecode = True

from tools import pair, portrait
from tools.watch import (
    MINIMUM,
    ROOT,
    VERSION,
    SetupError,
    adb_path,
    devices,
    run,
    select,
    wireless,
)

MAC = Path.home() / "Library/Application Support/WearDots"
RUNTIME = Path.home() / ".weardots/run"
PYTHON = MAC / "env/bin/python"
HOST = MAC / "companion.py"
PROMPT = {
    "en": (
        "Connect WearDots to my watch. Subscribe to wrist.message. For each message, reply in my "
        "language with reply_to_watch using the same request_id. For voice notes, use read_watch_audio "
        "only for that message if available. Ask if the recording is unclear. Confirm with me before "
        "taking any outside action. Check watch_status and tell me when you're connected."
    ),
    "es": (
        "Conecta WearDots a mi reloj y suscríbete a wrist.message. Contesta cada mensaje en mi idioma "
        "con reply_to_watch y el mismo request_id. Para una nota de voz, usa read_watch_audio solo "
        "para ese mensaje si está disponible. Si no se entiende, pregúntame. Pide mi confirmación antes "
        "de hacer algo fuera del chat. Consulta watch_status y avísame cuando estés conectado."
    ),
}


def companion(action):
    if sys.platform != "darwin" or not PYTHON.is_file() or not HOST.is_file():
        raise SetupError("Run setup.py mac on the Mac that owns the selected Chrome tab first.")
    response = run([str(PYTHON), "-s", "-E", "-B", str(HOST), action], timeout=45, check=False)
    if response.returncode:
        raise SetupError(
            "Check Keychain access and choose one open conversation in the WearDots extension."
        )
    value = json.loads(response.stdout)
    if not isinstance(value, dict):
        raise ValueError
    return value


def mac_capabilities():
    if sys.platform != "darwin":
        return {"supported": False}
    if not (ROOT / "mac/install.py").is_file():
        return {"supported": False, "missing_component": True}
    from mac.install import calls_supported, drivers

    mac = {
        "supported": True,
        "python": (3, 12) <= sys.version_info[:2] <= (3, 14),
        "chrome_installed": any(
            (d / "Google Chrome.app").is_dir()
            for d in (Path("/Applications"), Path.home() / "Applications")
        ),
        "calls_supported": calls_supported(),
        "audio_drivers": drivers(),
        "bridge": HOST.is_file() and PYTHON.is_file(),
    }
    if mac["bridge"]:
        try:
            status = companion("status")
            for field in ("chat", "calls", "call_ready", "chrome", "input_recovery"):
                mac[field] = status.get(field) is True
        except (ValueError, SetupError):
            mac["needs_check"] = True
    return mac


def node_ready():
    if not shutil.which("node"):
        return False
    try:
        result = run(["node", "--version"], timeout=4).stdout.decode("ascii").strip()
        return tuple(map(int, result.lstrip("v").split(".", 2)[:2])) >= (24, 12)
    except (SetupError, ValueError):
        return False


def doctor(args):
    data = {
        "schema": 1,
        "version": VERSION,
        "os": platform.system(),
        "debug_build": args.dev,
        "adb": bool(adb_path()),
        "watches": [],
        "mac": mac_capabilities(),
        "site": {
            "node_ready": node_ready(),
            "account_access": args.sites,
            "zig_found": bool(shutil.which(os.environ.get("ZIG") or "zig")),
        },
        "next": [],
    }
    steps = data["next"]
    if not data["adb"]:
        steps.append(
            "Run setup.py start in your own terminal to review Android tools and connect your watch."
        )
    else:
        try:
            found, unavailable = devices(args.serial, args.dev)
            data["unavailable_transports"] = unavailable
            for watch in found:
                item = {
                    "api": watch.api,
                    "compatible": watch.api >= MINIMUM["app"],
                    "face_compatible": watch.api >= MINIMUM["face"],
                }
                data["watches"].append(item)
                if item["compatible"] and len(found) == 1:
                    item["app"] = watch.installed("app")
                    if item["face_compatible"]:
                        item["face"] = watch.installed("face")
                    if item["app"] == "verified":
                        status = watch.setup_state()
                        item["linked"] = {k: status[k] for k in ("watch", "mac", "speech")}
                        item["customized"] = bool(status["profile"])
                        item["custom_picture"] = status.get("hasPortrait", False)
                        item["animated_pet"] = status.get("hasMotion", False)
                        item["dots_collection"] = status.get("hasDots", False)
                        if status["watch"]:
                            item["last_subscription"] = status["subscription"]
            if not found:
                steps.append("Use setup.py start in your own terminal to pair and install.")
            elif len(found) > 1:
                steps.append("Choose one watch using --serial. Check adb devices locally.")
            elif not item["compatible"]:
                steps.append("This device needs Wear OS 3 or newer.")
            elif item.get("app") != "verified":
                steps.append(
                    "Run setup.py start to install or update the signed app and compatible face."
                )
            elif not item.get("customized"):
                steps.append(
                    "Optional · setup.py personalize --name Dot --look lime --language auto"
                )
        except SetupError as err:
            steps.append(str(err))
    active = data["watches"][0].get("linked", {}) if len(data["watches"]) == 1 else {}
    if args.goal in ("auto", "watch") and active.get("watch"):
        status = data["watches"][0].get("last_subscription")
        if status == "unlinked":
            steps.append(
                "Your Site is paired. Use setup.py prompt to activate the private plugin in your dot, then setup.py check."
            )
        elif status != "ready":
            steps.append(
                "Run setup.py check for a fresh subscription status. No message will be sent."
            )
    if args.goal in ("auto", "watch") and not active.get("watch"):
        if args.sites == "unknown":
            steps.append("Check owner-private Sites, MCP events and your Dot. See SETUP.md.")
        elif args.sites == "available":
            if not data["site"]["node_ready"]:
                steps.append("Use Node.js 24.12+ for the private Site build.")
            steps.append("Prepare a new private Site using setup.py site. See relay/README.md.")
        else:
            steps.append("Local notes are available without Sites.")
    if args.goal in ("mac", "calls") or (
        args.goal == "auto"
        and args.sites == "unavailable"
        and data["mac"]["supported"]
        and not active.get("watch")
    ):
        m = data["mac"]
        if m.get("missing_component"):
            steps.append("Extract the full release kit to include the optional Mac bridge.")
        elif not m["supported"]:
            steps.append("The optional Chrome chat and live calls need a Mac.")
        else:
            calls = args.goal == "calls"
            if not m["python"]:
                steps.append("Run Mac setup with Python 3.12–3.14.")
            if not m["chrome_installed"]:
                steps.append("Verify Google Chrome is installed and has access to your dot.")
            if calls and not m["calls_supported"]:
                steps.append("Live calls need macOS 14.2 or newer. Chat works separately.")
                calls = False
            if calls and not m["audio_drivers"]:
                steps.append(
                    "Calls need BlackHole 2ch and SwitchAudioSource. Ask before installing audio tools."
                )
            if not m["bridge"] or (calls and not m.get("calls")):
                steps.append(
                    "Optional · setup.py mac" + (" --calls" if calls else "") + " after approval."
                )
            elif not m.get("chrome"):
                steps.append("Open one Dot in Chrome. Choose WearDots → Use this dot.")
            elif not active.get("mac"):
                steps.append("Run setup.py pair-mac.")
            elif calls and not m.get("call_ready"):
                steps.append("The selected conversation has no confirmed Call button.")
    if active:
        steps.append("Turn off wireless debugging after setup. Test only with your own dot.")
    if args.json:
        print(json.dumps(data, ensure_ascii=True, sort_keys=True))
        return
    print("WearDots", VERSION, "·", data["os"], "·", "ADB found" if data["adb"] else "ADB missing")
    for i, device in enumerate(data["watches"], 1):
        print(
            f"Watch {i} · API {device['api']} · app {device.get('app', 'unchecked')} · face "
            f"{device.get('face', 'unchecked' if device['face_compatible'] else 'unsupported')}"
        )
        if device.get("last_subscription"):
            print("Last subscription check · " + device["last_subscription"])
        if device.get("linked"):
            print(
                " · ".join(
                    f"{key} {'yes' if linked else 'no'}" for key, linked in device["linked"].items()
                )
            )
    if data["mac"].get("bridge"):
        print(
            "Mac · "
            + " · ".join(
                f"{key} {'yes' if data['mac'].get(key) else 'no'}"
                for key in ("chrome", "chat", "calls", "call_ready", "input_recovery")
            )
        )
    for step in steps:
        print("  •", step)


def start(args):
    """One local run, with the owner present for any license, PIN and preview."""
    # Validate choices before touching any device or installing any tools.
    preview = None
    importing = portrait.requested(args)
    if importing:
        picture = portrait.prepare(args)
    elif args.name or args.look or args.language:
        preview = pair.profile(args.name or "Dot", args.look or "lime", args.language or "auto")
    if not adb_path():
        if args.offline:
            raise SetupError("Offline setup needs Android SDK Platform-Tools already installed.")
        from tools.bootstrap import install_tools

        install_tools()
    serial = args.serial
    if not serial:
        found, _ = devices(None, False)
        if not found:
            if not sys.stdin.isatty():
                raise SetupError(
                    "Run setup.py start in your own terminal to enter the temporary pairing code."
                )
            print("On the watch, open Developer options → Wireless debugging → Pair new device.")
            print(
                "On a shared computer, verify the watch address yourself. Keep the temporary code private."
            )
            serial = wireless(None, None)
        elif len(found) > 1:
            raise SetupError("Multiple watches. Choose the intended watch with --serial.")
    watch = select(serial, False)
    if watch.adb[-1].startswith("emulator-") and not args.serial:
        raise SetupError("An emulator is connected. Use --serial to select a specific watch.")
    if sys.stdin.isatty() and not args.serial:
        print("Selected Wear OS device", watch.adb[-1], "· Android API", watch.api)
        if input("Install or update WearDots on this watch? [y/N] ").strip().lower() not in (
            "y",
            "yes",
            "s",
            "sí",
        ):
            raise SetupError("Skipped installation.")
    report = watch.install(face=not args.no_face, offline=args.offline)
    print(json.dumps(report, sort_keys=True))
    watch.verify()
    before = watch.setup_state()
    if importing and not before["profile"]:
        portrait.offer(watch, args, picture)
    elif preview and not before["profile"]:
        pair.offer(watch, preview, 90)
    else:
        if preview or importing:
            print("Keeping your existing profile. Use setup.py personalize to change it.")
        watch.start("HomeActivity")
    if report.get("face") == "installed_and_verified":
        print("Optional face ready. Long-press the current face and choose WearDots to use it.")
    if not before["watch"] and not before["mac"]:
        print(
            "Local notes are ready. For your own dot, continue with SETUP.md. No account connected."
        )
    else:
        print("Kept the existing connection. Check Connections on the watch.")
    print("Turn off wireless debugging when you finish setup.")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--version", action="version", version=VERSION)
    subs = cli.add_subparsers(dest="command")

    def command(name, help_text, *, watch=False, offer=False):
        p = subs.add_parser(name, help=help_text, description=help_text)
        if watch or offer:
            p.add_argument("--serial", help="ADB transport, required only for multiple watches")
            p.add_argument("--dev", action="store_true", help="Use this checkout's debug build")
        if offer:
            p.add_argument(
                "--wait",
                type=int,
                default=75,
                metavar="SECONDS",
                help="Wait up to 120 seconds for confirmation. 0 only sends the offer.",
            )
        return p

    p = command("doctor", "Report local prerequisites and next steps", watch=True)
    p.add_argument(
        "--json", action="store_true", help="Machine-readable, no messages, names or device IDs"
    )
    p.add_argument("--goal", choices=("auto", "local", "watch", "mac", "calls"), default="auto")
    p.add_argument(
        "--sites",
        choices=("unknown", "available", "unavailable"),
        default="unknown",
        help="Owner or agent's account capability check, never inferred from local files",
    )
    command(
        "platform-tools",
        "Get verified Android tools in your home directory after reviewing the license",
    )
    p = command(
        "wireless", "Pair and connect wireless debugging using the watch's private IPv4 address"
    )
    p.add_argument(
        "--pair", metavar="IP:PORT", help="Temporary pairing address. Enter the code privately."
    )
    p.add_argument("--connect", metavar="IP:PORT", help="Main wireless debugging address")
    p = command("start", "Guide me through pairing, installing and setting up the watch")
    p.add_argument("--serial", help="Choose an already connected watch")
    p.add_argument("--no-face", action="store_true", help="Skip the optional Wear OS 4+ face")
    p.add_argument(
        "--offline", action="store_true", help="Require installed Android tools and local APKs"
    )
    p.add_argument("--name", help="Initial display name (defaults to Dot)")
    portrait.options(p)
    p.add_argument("--language", choices=("auto", "en", "es"), help="Initial dictation preference")
    p = command(
        "install",
        "Install verified packages without clearing notes or selecting a face",
        watch=True,
    )
    p.add_argument("--no-face", action="store_true", help="Skip the optional Wear OS 4+ face")
    p.add_argument("--offline", action="store_true", help="Require local APKs from the kit")
    p = command("personalize", "Send an on-watch appearance and dictation preview", offer=True)
    p.add_argument("--name", help="Display name, up to 18 characters")
    portrait.options(p)
    p.add_argument("--offline", action="store_true", help="Never download a portrait")
    p.add_argument("--language", choices=("auto", "en", "es"), help="Dictation language")
    command("pets", "List compatible local Codex pet IDs without contacting ChatGPT")
    command(
        "check",
        "Check your private Site and dot subscription from the watch without sending a message",
        watch=True,
    )
    p = command("link", "Connect the verified watch to one owner-private Site", offer=True)
    group = p.add_mutually_exclusive_group()
    group.add_argument("--stdin", action="store_true", help="One object via private pipe")
    group.add_argument(
        "--handoff", action="store_true", help="Two hidden messages from a trusted local PTY driver"
    )
    group.add_argument(
        "--verify-only", action="store_true", help="Check the installed app and stop"
    )
    p = command("site", "Build and check your private messaging relay locally")
    p.add_argument("directory", type=Path, help="Fresh Sites starter or a new local output folder")
    p.add_argument(
        "--speech", action="store_true", help="Include the English and Spanish voice-note engine"
    )
    p.add_argument("--oido-repo", type=Path, help="Use a pinned local checkout for speech inputs")
    p.add_argument(
        "--get-zig", action="store_true", help="Fetch a checked, temporary Zig compiler if needed"
    )
    p.add_argument("--starter", action="store_true", help="Apply to a fresh Vinext Sites starter")
    p = command("prompt", "Print the one-time message for your own dot")
    p.add_argument("--lang", choices=("en", "es"), default="en")
    p = command("mac", "Install or update the optional Chrome bridge on this Mac")
    p.add_argument("--address", help="Local private IPv4 address if auto-detection fails")
    p.add_argument("--port", type=int, default=18471)
    p.add_argument(
        "--calls", action="store_true", help="Enable live calls and temporary Mac input switching"
    )
    p.add_argument(
        "--reset", action="store_true", help="Replace pairing after disconnecting the old watch"
    )
    command("pair-mac", "Send the local Mac certificate to the watch for confirmation", offer=True)
    command("recover-mic", "Recover a pending WearDots input change after an interrupted call")
    args = cli.parse_args(sys.argv[1:] or ["doctor"])
    name = args.command
    if name == "pets":
        portrait.list_pets()
    elif name == "doctor":
        doctor(args)
    elif name == "start":
        start(args)
    elif name == "platform-tools":
        from tools.bootstrap import install_tools

        install_tools()
    elif name == "wireless":
        wireless(args.pair, args.connect)
    elif name == "site":
        from tools.site import prepare

        if not node_ready():
            raise SetupError("Use Node.js 24.12+ for the relay checks.")
        prepare(args)
    elif name == "prompt":
        print(PROMPT[args.lang])
    elif name == "mac":
        if sys.platform != "darwin":
            raise SetupError("Use a Mac for the optional Chrome bridge.")
        if not (ROOT / "mac/install.py").is_file():
            raise SetupError("Extract the full release kit to include the Mac bridge.")
        subprocess.run(
            [sys.executable, "-B", str(ROOT / "mac/install.py"), *sys.argv[2:]], check=True
        )
    elif name == "recover-mic":
        if (
            sys.platform != "darwin"
            or not PYTHON.is_file()
            or not (RUNTIME / "watch-input.restore").exists()
        ):
            print("No pending Mac microphone change.")
            return
        result = run(
            [
                str(PYTHON),
                "-s",
                "-E",
                "-B",
                str(MAC / "coreaudio/input_guard.py"),
                str(RUNTIME),
                "--recover",
            ],
            timeout=15,
            check=False,
        )
        if result.returncode or (RUNTIME / "watch-input.restore").exists():
            raise SetupError(
                "Check the active recording or call before attempting microphone recovery."
            )
        print("Recovery check complete. Confirm the selected input in Sound settings.")
    else:
        if hasattr(args, "wait") and not 0 <= args.wait <= 120:
            cli.error("Choose a wait between 0 and 120 seconds.")
        watch = select(args.serial, args.dev)
        if name == "check":
            watch.check_site()
        elif name == "install":
            report = watch.install(face=not args.no_face, offline=args.offline)
            print(json.dumps(report, sort_keys=True))
            if watch.api < MINIMUM["face"] and not args.no_face:
                print("The optional face requires Wear OS 4. The app works independently.")
        else:
            watch.verify()
            if name == "personalize":
                if portrait.requested(args):
                    portrait.offer(watch, args, portrait.prepare(args), args.wait)
                    return
                if not args.name:
                    raise SetupError(
                        "Specify --name when applying a built-in profile or use --avatar, --pet or a Dots look."
                    )
                info = pair.profile(args.name, args.look or "lime", args.language or "auto")
            else:
                which = "watch" if name == "link" else "mac"
                if name == "link" and args.verify_only:
                    print("WearDots matches this build.")
                    return
                if watch.setup_state()[which]:
                    print("Already paired. Check Connections on the watch. No changes made.")
                    return
                info = pair.credentials(args) if name == "link" else companion("offer")
            if name == "link" and args.handoff and args.wait:
                pair.offer_while_present(watch, info, args.wait)
            else:
                pair.offer(watch, info, args.wait)


if __name__ == "__main__":
    try:
        main()
    except SetupError as err:
        sys.exit(str(err))
    except (
        OSError,
        EOFError,
        ValueError,
        KeyError,
        TypeError,
        subprocess.SubprocessError,
        getpass.GetPassWarning,
    ):
        sys.exit("Setup did not complete. Check the inputs and run setup.py doctor.")
    except KeyboardInterrupt:
        sys.exit("Setup stopped. Check the watch before retrying.")
