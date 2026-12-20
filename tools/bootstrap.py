"""Optional terminal-only setup. Never use system locations or change PATH."""

import hashlib
from io import BytesIO
import json
import os
from pathlib import Path
import platform
import shutil
import sys
from tempfile import TemporaryDirectory
from urllib.request import urlopen
from zipfile import BadZipFile, ZipFile

from .watch import ROOT, SetupError, adb_path, run


def install_tools(home=Path.home()):
    if adb_path():
        print("ADB is already available. Leave that installation in place.")
        return
    system = {"Darwin": "darwin", "Linux": "linux", "Windows": "win"}.get(platform.system())
    arch = platform.machine().lower()
    if not system or (system != "darwin" and arch not in ("x86_64", "amd64")):
        raise SetupError(
            "Use your OS provider's Android Platform-Tools and make adb available on PATH."
        )
    if not sys.stdin.isatty():
        raise SetupError(
            "Review the Android SDK license in a private terminal before installing tools."
        )
    print("WearDots can download Android SDK Platform-Tools 37.0.3 from Google into ~/.weardots.")
    print("Read Google's Android SDK terms at https://developer.android.com/studio/terms")
    if input("If you accept those terms and want this download, type AGREE ").strip() != "AGREE":
        raise SetupError("Skipped Android tools.")
    meta = json.loads((ROOT / "tools/platform-tools.json").read_text())[system]
    parent = home / ".weardots"
    parent.mkdir(mode=0o700, exist_ok=True)
    if parent.is_symlink() or (
        os.name == "posix"
        and (parent.stat().st_uid != os.getuid() or parent.stat().st_mode & 0o077)
    ):
        raise SetupError("Use a private ~/.weardots directory owned by your account.")
    target = parent / "platform-tools"
    if target.is_symlink() or target.exists():
        raise SetupError("Found an existing tools directory. Nothing was replaced.")
    with urlopen(
        "https://dl.google.com/android/repository/" + meta["name"], timeout=60
    ) as response:
        if not response.geturl().startswith("https://"):
            raise SetupError("An HTTPS connection to Google is required.")
        data = response.read(meta["size"] + 1)
    if len(data) != meta["size"] or hashlib.sha256(data).hexdigest() != meta["sha256"]:
        raise SetupError("Unexpected Platform-Tools checksum. Nothing was installed.")
    exe = "adb.exe" if system == "win" else "adb"
    try:
        with TemporaryDirectory(dir=parent) as temp, ZipFile(BytesIO(data)) as archive:
            stage = Path(temp) / "platform-tools"
            stage.mkdir(mode=0o700)
            for entry in archive.infolist():
                parts = entry.filename.strip("/").split("/")
                if parts[0] != "platform-tools" or any(
                    p in ("", ".", "..") or "\\" in p or ":" in p for p in parts
                ):
                    raise SetupError("Unexpected Platform-Tools layout.")
                if entry.is_dir():
                    continue
                dest = stage.joinpath(*parts[1:])
                dest.parent.mkdir(parents=True, exist_ok=True)
                with archive.open(entry) as source, dest.open("xb") as file:
                    shutil.copyfileobj(source, file)
                if dest.name in (
                    exe,
                    "fastboot",
                    "sqlite3",
                    "mke2fs",
                    "hprof-conv",
                    "make_f2fs",
                    "make_f2fs_casefold",
                ):
                    dest.chmod(0o700)
            check = run([str(stage / exe), "version"], check=False)
            if check.returncode or b"37.0.3" not in check.stdout:
                raise SetupError("The downloaded tools could not start on this computer.")
            stage.rename(target)
    except BadZipFile:
        raise SetupError("Invalid Platform-Tools package.") from None
    print("Android tools ready for WearDots. System PATH is unchanged.")
