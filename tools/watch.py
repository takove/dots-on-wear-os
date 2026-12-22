"""Find one Wear OS device, check its capabilities and verify each package before use."""

from dataclasses import dataclass
import getpass
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
from urllib.request import urlopen
import warnings

ROOT = Path(__file__).resolve().parents[1]
RELEASE = json.loads((ROOT / "tools/release.json").read_text(encoding="utf-8"))
PKG = RELEASE["application"]
VERSION = RELEASE["version"]
URL = f"https://github.com/takove/dots-on-wear-os/releases/download/v{VERSION}/"
LOOKS = ("lime", "pearl", "tide", "bloom", "ember", "nova", "pip")
MINIMUM = {"app": 30, "face": 33}


class SetupError(Exception):
    """Only messages safe for display go here."""


def adb_path():
    exe = "adb.exe" if os.name == "nt" else "adb"
    found = shutil.which(exe)
    if found:
        return found
    home = Path.home()
    sdk = [Path(os.environ[k]) for k in ("ANDROID_HOME", "ANDROID_SDK_ROOT") if os.environ.get(k)]
    sdk += [
        home / "Library/Android/sdk",
        home / "Android/Sdk",
        Path(os.environ.get("LOCALAPPDATA") or home / "AppData/Local") / "Android/Sdk",
    ]
    options = [root / "platform-tools" / exe for root in sdk]
    options += [
        home / ".weardots/platform-tools" / exe,
        Path("/opt/homebrew/bin") / exe,
        Path("/usr/local/bin") / exe,
    ]
    return next((str(p) for p in options if p.is_file() and os.access(p, os.X_OK)), None)


def run(args, payload=b"", timeout=12, *, check=True):
    # ADB and native-host diagnostics may contain local device details. Do not relay them.
    try:
        child = subprocess.run(args, input=payload, capture_output=True, timeout=timeout)
    except (OSError, subprocess.SubprocessError):
        raise SetupError(
            "Command timed out or could not run. Check the connection and run doctor."
        ) from None
    if check and child.returncode:
        raise SetupError("Check that the watch is awake and ADB is authorized. Then run doctor.")
    return child


def output(cmd):
    return run(cmd).stdout.decode("utf-8", errors="replace").strip()


def package(kind, dev):
    return PKG + (".face" if kind == "face" else "") + (".dev" if dev else "")


def debug_apk(kind):
    apk = ROOT / kind / "build/outputs/apk/debug" / (kind + "-debug.apk")
    if not apk.is_file():
        raise SetupError(f"Build :{kind}:assembleDebug in this checkout first.")
    return apk


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def expected(kind, dev):
    return digest(debug_apk(kind)) if dev else RELEASE[kind]["sha256"]


def verified_apk(kind, dev, folder, offline):
    if dev:
        return debug_apk(kind)
    name = RELEASE[kind]["file"]
    reference = expected(kind, False)
    if not re.fullmatch("[a-f0-9]{64}", reference):
        raise SetupError("This source revision has no signed APK manifest yet.")
    src = ROOT / name
    if not src.is_file():
        if offline:
            raise SetupError(f"Extract the complete kit. Missing {name}.")
        src = folder / name
        try:
            with urlopen(URL + name, timeout=65) as stream:
                if not stream.geturl().startswith("https://"):
                    raise SetupError("The APK download requires HTTPS.")
                data = stream.read(32 * 1024 * 1024 + 1)
            src.write_bytes(data)
        except OSError:
            raise SetupError(
                f"Could not download {name}. Use the full release kit for offline setup."
            ) from None
    if digest(src) != reference:
        raise SetupError(f"Checksum mismatch for {name}. Get a fresh release from GitHub.")
    return src


@dataclass(frozen=True)
class Watch:
    adb: tuple
    api: int
    dev: bool = False

    @property
    def app(self):
        return package("app", self.dev)

    def shell(self, *args):
        return output([*self.adb, "shell", *args])

    def installed(self, kind):
        target = package(kind, self.dev)
        result = run([*self.adb, "shell", "pm", "path", target], check=False)
        name = result.stdout.decode("ascii", errors="replace").strip()
        if not name:
            return "absent"
        if (
            not re.fullmatch(r"package:/data/app/[a-zA-Z0-9~_=./+-]+/base[.]apk", name)
            or ".." in name
        ):
            raise SetupError("Unexpected installation layout. No setup data was sent.")
        current = self.shell("sha256sum", name[8:]).split()
        if not current or not re.fullmatch(r"[0-9a-f]{64}", current[0]):
            raise SetupError("Could not verify the installed APK.")
        return "verified" if current[0] == expected(kind, self.dev) else "other_version"

    def verify(self):
        if self.installed("app") != "verified":
            raise SetupError(
                "Install this version with setup.py install first. No setup data was sent."
            )

    def setup_state(self):
        raw = self.shell(
            "content", "call", "--uri", f"content://{self.app}.setup", "--method", "status"
        )
        state = dict(
            re.findall(
                r"\b(watch|mac|waiting|speech|profile|checkedAt|subscription|portraitTicket|portraitState|hasPortrait|hasMotion|hasDots)=(true|false|ready|unlinked|error|unknown|\d+)\b",
                raw,
            )
        )
        if not all(
            state.get(k) in {"true", "false"} for k in ("watch", "mac", "waiting", "speech")
        ):
            raise SetupError("Could not read pairing status. Update WearDots and unlock the watch.")
        return {
            **{k: state[k] == "true" for k in ("watch", "mac", "waiting", "speech")},
            "profile": int(state.get("profile", "0")),
            "portraitTicket": int(state.get("portraitTicket", "0")),
            "portraitState": int(state.get("portraitState", "0")),
            "hasPortrait": state.get("hasPortrait") == "true",
            "hasMotion": state.get("hasMotion") == "true",
            "hasDots": state.get("hasDots") == "true",
            "checkedAt": int(state.get("checkedAt", "0")),
            "subscription": state.get("subscription", "unknown"),
        }

    def check_site(self):
        self.verify()
        before = self.setup_state()
        if not before["watch"]:
            raise SetupError("Pair the private Site first with setup.py link.")
        self.start("ConnectActivity", "--es", "route", "check_site")
        until = time.monotonic() + 18
        while time.monotonic() < until:
            state = self.setup_state()
            if not state["watch"]:
                raise SetupError("The Site was disconnected.")
            if state["checkedAt"] > before["checkedAt"]:
                if state["subscription"] == "ready":
                    print(
                        "Your dot is subscribed. Voice notes "
                        + ("available." if state["speech"] else "not installed.")
                    )
                    return
                if state["subscription"] == "unlinked":
                    raise SetupError(
                        "Your private Site is connected. Run setup.py prompt and send that text to your own dot once."
                    )
                raise SetupError(
                    "Site access was refused. Check the connection on the watch before changing credentials."
                )
            time.sleep(0.6)
        raise SetupError(
            "No fresh Site status. Check the watch's internet connection, clock and Connections screen."
        )

    def start(self, cls, *args):
        activity = self.app + "/" + PKG + "." + cls
        # Shell activities may be task roots. Reusing that task can silently show Home
        # instead of a fresh, single-use confirmation on the second import.
        flags = (
            ("--activity-multiple-task",) if cls in ("ConnectActivity", "PortraitActivity") else ()
        )
        result = self.shell("am", "start", "-W", *flags, "-n", activity, *args)
        if "Error:" in result or "Exception" in result or "Status: ok" not in result:
            raise SetupError("Open WearDots on the unlocked watch and retry.")

    def install(self, *, face, offline):
        work = ["app"]
        if face and self.api >= MINIMUM["face"]:
            work.append("face")
        actions = {}
        with tempfile.TemporaryDirectory(prefix="weardots-apk-") as tmp:
            for kind in work:
                if self.installed(kind) == "verified":
                    actions[kind] = "already_verified"
                else:
                    actions[kind] = verified_apk(kind, self.dev, Path(tmp), offline)
            for kind, action in actions.items():
                if not isinstance(action, Path):
                    continue
                command = [*self.adb, "install", "--no-incremental", "-r"]
                if self.dev:
                    command.append("-t")
                result = run([*command, str(action)], timeout=150, check=False)
                if result.returncode or b"Success" not in result.stdout:
                    error = re.search(rb"\bINSTALL_[A-Z_]{3,72}\b", result.stdout + result.stderr)
                    reason = error[0].decode() if error else "installation refused"
                    raise SetupError(
                        f"{kind} could not install ({reason}). Check storage and approval. Keep existing data."
                    )
                if self.installed(kind) != "verified":
                    raise SetupError(f"Delivery of {kind} could not be verified. Run doctor.")
                actions[kind] = "installed_and_verified"
        return actions


def devices(serial=None, dev=False):
    executable = adb_path()
    if not executable:
        raise SetupError(
            "Install Android SDK Platform-Tools from developer.android.com/tools/releases/platform-tools."
        )
    lines = output([executable, "devices"]).splitlines()
    found = []
    unavailable = 0
    for line in lines:
        fields = line.split()
        if len(fields) < 2 or fields[0] in ("List", "*"):
            continue
        if serial and fields[0] != serial:
            continue
        if fields[1] != "device":
            unavailable += 1
            continue
        adb = (executable, "-s", fields[0])
        try:
            features = output([*adb, "shell", "pm", "list", "features"]).splitlines()
            if "feature:android.hardware.type.watch" not in features:
                continue
            api = int(output([*adb, "shell", "getprop", "ro.build.version.sdk"]))
        except (ValueError, SetupError):
            unavailable += 1
            continue
        found.append(Watch(adb, api, dev))
    return found, unavailable


def select(serial, dev):
    watches, unavailable = devices(serial, dev)
    if not watches:
        extra = " Check the debugging prompt on the watch." if unavailable else ""
        raise SetupError("No connected Wear OS watch. Try setup.py wireless." + extra)
    if len(watches) > 1:
        raise SetupError("Multiple watches. Check adb devices and select one with --serial.")
    if watches[0].api < MINIMUM["app"]:
        raise SetupError("WearDots needs Wear OS 3 (API 30) or newer.")
    return watches[0]


def endpoint(value):
    try:
        address, port = value.rsplit(":", 1)
        ip = ipaddress.IPv4Address(address)
        if not any(
            ip in ipaddress.ip_network(net)
            for net in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")
        ):
            raise ValueError
        if not re.fullmatch(r"[1-9]\d{0,4}", port) or int(port) > 65535:
            raise ValueError
        return str(ip) + ":" + port
    except (ValueError, AttributeError):
        raise SetupError(
            "Enter the watch's private IPv4 address and port, like 192.168.1.8:37421."
        ) from None


def discover(executable, kind, address=None):
    rows = output([executable, "mdns", "services"]).splitlines()
    options = set()
    for row in rows:
        fields = row.split()
        if len(fields) < 3 or fields[1].rstrip(".") != f"_adb-tls-{kind}._tcp":
            continue
        try:
            value = endpoint(fields[2])
        except SetupError:
            continue
        if not address or value.split(":")[0] == address:
            options.add(value)
    return next(iter(options)) if len(options) == 1 else None


def hidden(label):
    if not sys.stdin.isatty():
        raise SetupError("Use a private terminal for hidden input.")
    with warnings.catch_warnings():
        warnings.simplefilter("error", getpass.GetPassWarning)
        try:
            return getpass.getpass(label).strip()
        except getpass.GetPassWarning:
            raise SetupError("No hidden terminal available.") from None


def wireless(pairing, connect):
    exe = adb_path()
    if not exe:
        raise SetupError("Install Android SDK Platform-Tools first.")
    if not pairing and not connect:
        if not sys.stdin.isatty():
            raise SetupError(
                "Run wireless in a private terminal or use --connect IP:PORT on an already paired watch."
            )
        pairing = discover(exe, "pairing")
        if pairing and input(f"Does the watch show {pairing}? [y/N] ").strip().lower() not in (
            "y",
            "yes",
            "s",
            "sí",
        ):
            pairing = None
        if not pairing:
            pairing = input("Pair new device → IP:port (blank if already paired) ").strip()
    if pairing:
        pairing = endpoint(pairing)
        code = hidden("Six-digit code shown on the watch (hidden) ")
        if not re.fullmatch(r"[0-9]{6}", code):
            raise SetupError("Expected six digits. Reopen Pair new device on the watch.")
        out = run([exe, "pair", pairing], (code + "\n").encode("ascii"), timeout=30, check=False)
        if out.returncode or b"successfully paired" not in out.stdout.lower():
            raise SetupError("Pairing failed. Use the temporary pairing port and a fresh code.")
        if not connect:
            for _ in range(5):
                connect = discover(exe, "connect", pairing.split(":")[0])
                if connect:
                    break
                time.sleep(0.6)
    if not connect:
        connect = input("Wireless debugging → IP:port (main screen) ").strip()
    connect = endpoint(connect)
    if pairing and connect.split(":")[0] != pairing.split(":")[0]:
        raise SetupError("The pairing and connection addresses differ. Verify the watch.")
    result = run([exe, "connect", connect], timeout=25, check=False)
    if result.returncode or not re.search(
        rb"(?m)^(?:already )?connected to ", result.stdout.lower()
    ):
        raise SetupError("Reopen Wireless debugging and check the main connection port.")
    print("Connected. Run doctor to confirm this is the intended Wear OS watch.")
    return connect
