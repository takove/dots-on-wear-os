"""Explicit one-shot portrait transfer. Never query an account or upload a user's file."""

from __future__ import annotations

import hashlib
import json
import os
import re
import secrets
import struct
import sys
import time
from pathlib import Path
from urllib.request import HTTPRedirectHandler, Request, build_opener

from . import pair
from .watch import LOOKS, ROOT, SetupError, run

DOTS = ("felipe", "blossie", "iggy", "todd", "alfred", "jojo")
IMAGE_MAX = 20 * 1024 * 1024
PACK_MAX = 512 * 1024
EXTENSIONS = (".png", ".webp", ".jpg", ".jpeg")


def options(cli):
    source = cli.add_mutually_exclusive_group()
    source.add_argument(
        "--look", choices=LOOKS + DOTS, help="A built-in look or the optional Dots collection"
    )
    source.add_argument(
        "--avatar",
        metavar="FILE",
        help="Local PNG, JPEG, WebP, or exported pet sheet. Use - for binary stdin.",
    )
    source.add_argument(
        "--pet", metavar="ID", help="Local Codex pet folder ID. Run setup.py pets to list IDs."
    )


def requested(args):
    return bool(getattr(args, "avatar", None) or getattr(args, "pet", None) or args.look in DOTS)


def sources():
    # The offline demo, public preview and installer share one allowlist, with no executable imports.
    source = ROOT / "docs/dots.js"
    if not source.is_file():
        raise SetupError("Extract the complete kit to use the Dots collection.")
    raw = source.read_text(encoding="utf-8").split("const dotSources = ", 1)
    try:
        if len(raw) != 2:
            raise ValueError
        manifest = json.loads(raw[1].strip().removesuffix(";"))
        if not isinstance(manifest, dict) or tuple(manifest) != DOTS:
            raise ValueError
        for spec in manifest.values():
            if not isinstance(spec, dict) or set(spec) != {"url", "sha256"}:
                raise ValueError
            if not re.fullmatch(
                r"https://images[.]ctfassets[.]net/8su2tbn87fck/[A-Za-z0-9]+/[0-9a-f]{32}/[a-z0-9-]+[.](?:webp|png)",
                spec["url"],
            ):
                raise ValueError
            if not re.fullmatch(r"[0-9a-f]{64}", spec["sha256"]):
                raise ValueError
    except (ValueError, TypeError):
        raise SetupError("Unexpected Dots catalog. Use the original release files.") from None
    return manifest


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args):
        raise SetupError("Portrait address changed. Use a local picture instead.")


def collection():
    print(
        "Loading six public portraits from OpenAI's image host for this watch. No account or private files are sent."
    )
    catalog = sources()
    opener = build_opener(NoRedirect())
    results = []
    for spec in catalog.values():
        try:
            req = Request(
                spec["url"], headers={"User-Agent": "WearDots/0.3 (public portrait picker)"}
            )
            with opener.open(req, timeout=14) as response:
                data = response.read(PACK_MAX + 1)
                if response.geturl() != spec["url"] or response.status != 200:
                    raise ValueError
        except (OSError, ValueError):
            raise SetupError(
                "The public portraits are unavailable. Use --avatar FILE or a built-in look."
            ) from None
        if len(data) > PACK_MAX or hashlib.sha256(data).hexdigest() != spec["sha256"]:
            raise SetupError(
                "An image has changed. No portraits were sent. Use a local picture instead."
            )
        results.append(data)
    if sum(map(len, results)) > PACK_MAX:
        raise SetupError("Unexpected portrait size.")
    return results


def pets_root():
    return Path(os.environ.get("CODEX_HOME") or Path.home() / ".codex").expanduser() / "pets"


def safe_id(name):
    return (
        isinstance(name, str)
        and bool(re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]{0,99}", name))
        and ".." not in name
    )


def pet_path(identifier):
    if not safe_id(identifier):
        raise SetupError("Use a listed pet ID or pass its sprite sheet with --avatar.")
    folder = pets_root() / identifier
    manifest = folder / "pet.json"
    try:
        if (
            folder.is_symlink()
            or manifest.is_symlink()
            or not manifest.is_file()
            or manifest.stat().st_size > 65536
        ):
            raise ValueError
        info = json.loads(manifest.read_text(encoding="utf-8"))
        if not isinstance(info, dict):
            raise TypeError
        name = info.get("spritesheetPath", "spritesheet.webp")
        if not isinstance(name, str) or not re.fullmatch(
            r"[a-zA-Z0-9][a-zA-Z0-9._ -]{0,127}[.](?:webp|png)", name, re.IGNORECASE
        ):
            raise ValueError
        path = folder / name
        if path.is_symlink() or not path.is_file() or path.resolve().parent != folder.resolve():
            raise ValueError
        return path
    except (OSError, ValueError, TypeError, RuntimeError):
        raise SetupError(
            "Local Codex pet unavailable. Check setup.py pets or use --avatar FILE."
        ) from None


def list_pets():
    found = 0
    base = pets_root()
    if base.is_dir():
        for folder in sorted(base.iterdir()):
            try:
                pet_path(folder.name)
            except SetupError:
                continue
            print(folder.name)
            found += 1
    if not found:
        print("No local Codex pets found. Use --avatar with a picture or exported pet sheet.")


def image_bytes(path):
    try:
        if not path.is_file() or path.suffix.lower() not in EXTENSIONS:
            raise SetupError("Choose a PNG, WebP or JPEG file.")
        if not 20 <= path.stat().st_size <= IMAGE_MAX:
            raise SetupError("Choose a picture up to 20 MiB.")
        with path.open("rb") as stream:
            data = stream.read(IMAGE_MAX + 1)
    except OSError:
        raise SetupError("The selected picture could not be opened.") from None
    return checked(data)


def checked(data):
    if not 20 <= len(data) <= IMAGE_MAX or not (
        (data.startswith(b"\x89PNG\r\n\x1a\n") and data[12:16] == b"IHDR")
        or (data[:4] == b"RIFF" and data[8:12] == b"WEBP")
        or data.startswith(b"\xff\xd8\xff")
    ):
        raise SetupError("This file does not look like a PNG, WebP or JPEG.")
    return data


def prepare(args):
    """Validate local input before pairing. Defer any remote request until a verified watch is ready."""
    pair.profile(args.name if args.name is not None else "Dot", "lime", args.language or "auto")
    if args.look in DOTS:
        if getattr(args, "offline", False):
            raise SetupError(
                "Dots portraits need an explicit online import. For offline setup choose --avatar FILE, --pet ID or a built-in look."
            )
        return None
    if getattr(args, "pet", None):
        return image_bytes(pet_path(args.pet))
    if args.avatar == "-":
        if sys.stdin.isatty():
            raise SetupError("Pipe the selected image into --avatar - or use --avatar FILE.")
        return checked(sys.stdin.buffer.read(IMAGE_MAX + 1))
    path = Path(args.avatar).expanduser()
    # A preview download has a random, non-identifying filename. Never scan unrelated files.
    if re.fullmatch(r"weardots-[a-f0-9]{12}[.]png", args.avatar) and not path.exists():
        path = Path.home() / "Downloads" / args.avatar
    if not path.is_file() or path.is_symlink():
        raise SetupError(
            "Pass the selected picture's actual file path to --avatar. No image was sent."
        )
    return image_bytes(path)


def encode(args, data, ticket):
    selection = DOTS.index(args.look) if args.look in DOTS else -1
    if (selection >= 0) != (data is None):
        raise SetupError("Portrait and source do not match.")
    if selection >= 0 and getattr(args, "offline", False):
        raise SetupError("Offline setup will not contact the image host.")
    images = collection() if selection >= 0 else [checked(data)]
    if len(images) != (len(DOTS) if selection >= 0 else 1):
        raise SetupError("Missing portrait data.")
    header = {
        "ticket": ticket,
        "index": selection,
        "name": pair.profile(args.name, "lime", "auto")["name"] if args.name else "",
        "language": args.language or "",
    }
    meta = json.dumps(header, ensure_ascii=True, separators=(",", ":")).encode("ascii")
    return (
        b"WDP3"
        + struct.pack(">I", len(meta))
        + meta
        + b"".join(struct.pack(">I", len(pic)) + pic for pic in images)
    )


def offer(watch, args, data, wait=90):
    watch.verify()
    ticket = secrets.randbelow(2**30) + 1
    payload = encode(args, data, ticket)
    watch.verify()
    watch.start("PortraitActivity", "--ei", "ticket", str(ticket))
    until = time.monotonic() + 10
    while True:
        status = watch.setup_state()
        if status.get("portraitTicket") == ticket and status.get("waiting"):
            break
        if time.monotonic() >= until:
            raise SetupError(
                "Take the watch off the charger, unlock it and end any active calls. No picture was sent."
            )
        time.sleep(0.25)
    watch.verify()
    result = run(
        [
            *watch.adb,
            "shell",
            "-T",
            "content",
            "write",
            "--uri",
            f"content://{watch.app}.setup/picture",
        ],
        payload,
        timeout=90,
        check=False,
    )
    if result.returncode or result.stdout.strip() or result.stderr.strip():
        raise SetupError("Transfer incomplete. Check the selected watch.")
    print(
        "Review the portrait on the watch. Tap Confirm only if it is the one you want.", flush=True
    )
    if not wait:
        return
    until = time.monotonic() + wait
    while time.monotonic() < until:
        status = watch.setup_state()
        if status.get("portraitTicket") != ticket:
            break
        state = status.get("portraitState")
        if state == 2:
            if data is not None and status.get("hasMotion"):
                print("Animated pet saved. Try a voice note to see it listen.")
            else:
                print("Portrait saved. Hold your character to switch looks.")
            return
        if state == 3:
            raise SetupError("Canceled on the watch. No portrait changed.")
        if state == 4:
            raise SetupError("Watch could not use this image. Choose a smaller, valid picture.")
        time.sleep(0.65)
    raise SetupError("Confirmation not observed. Check the watch before trying again.")
