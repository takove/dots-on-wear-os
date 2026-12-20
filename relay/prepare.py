#!/usr/bin/env python3
"""Build a fresh, local overlay for a private ChatGPT Site. Never deploys or handles secrets."""

import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parent
REV = "2feb71518aaca214abd85a7cab12b50a9b1b47cf"
UPSTREAM = f"https://raw.githubusercontent.com/lokutor-ai/oido/{REV}/"
ASSETS = {
    "models/nemo8.tnm": "en.bin",
    "models/nemo_lm.tlm": "en-words.bin",
    "models/oido_es.tnm": "es.bin",
    "models/oido_es.tlm": "es-words.bin",
    "NOTICE": "NOTICE.txt",
    "LICENSE": "LICENSE.txt",
}


def source(name, expected, local):
    if local:
        payload = subprocess.check_output(["git", "-C", str(local), "show", f"{REV}:{name}"])
    else:
        with urlopen(UPSTREAM + name, timeout=60) as response:
            if not response.geturl().startswith("https://"):
                raise SystemExit("Insecure asset location")
            payload = response.read(15_000_001)
    if hashlib.sha256(payload).hexdigest() != expected:
        raise SystemExit(f"Unexpected upstream checksum for {name}")
    return payload


def speech(out, local):
    zig = os.environ.get("ZIG", "zig")
    if subprocess.check_output([zig, "version"], text=True).strip() != "0.15.2":
        raise SystemExit("Use Zig 0.15.2 for this build")
    assets = out / "public/oido"
    assets.mkdir(parents=True)
    with tempfile.TemporaryDirectory(prefix="weardots-") as temp:
        engine = Path(temp) / "esp32/components/tinyasr"
        for row in (ROOT / "speech/SHA256SUMS").read_text().splitlines():
            checksum, name = row.split()
            if name.startswith("/") or ".." in Path(name).parts:
                raise SystemExit("Bad source path")
            content = source(name, checksum, local)
            path = assets / ASSETS[name] if name in ASSETS else Path(temp) / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)
        subprocess.run(
            [
                zig,
                "cc",
                "-s",
                "-O3",
                "-std=c11",
                "-D_DEFAULT_SOURCE",
                "-ffp-contract=off",
                "-msimd128",
                "-target",
                "wasm32-wasi",
                "-mexec-model=reactor",
                f"-I{engine}/include",
                f"-I{engine}",
                str(ROOT / "speech/adapter.c"),
                str(engine / "tinyasr.c"),
                str(engine / "kernels.c"),
                str(engine / "tinyasr_lm.c"),
                "-o",
                str(out / "worker/voice.wasm"),
            ],
            check=True,
        )
    for path in (
        "worker/bilingual.mjs",
        "worker/alignment.mjs",
        "worker/hearing.ts",
        "worker/modules.d.ts",
        "tests/speech.test.mjs",
    ):
        shutil.copyfile(ROOT / path, out / path)
    entry = (ROOT / "speech/voice-entry.ts").read_text()
    (out / "worker/index.ts").write_text(entry.replace("../worker/", "./"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New folder outside this repository")
    parser.add_argument(
        "--speech", action="store_true", help="Opt in to pinned third-party Oído code and models"
    )
    parser.add_argument(
        "--oido-repo", type=Path, help="Use an existing Oído Git checkout instead of downloads"
    )
    args = parser.parse_args()
    out = args.output.resolve()
    if out == ROOT.parent or ROOT.parent in out.parents or out.exists():
        parser.error("Choose a new folder outside the source tree. Nothing will be overwritten.")
    if args.oido_repo and not args.speech:
        parser.error("--oido-repo needs --speech")
    out.mkdir(mode=0o700)
    for path in (
        "worker/channel.ts",
        "worker/welcome.mjs",
        "db/schema.ts",
        "drizzle/0000_wrist.sql",
        "drizzle/meta/0000_snapshot.json",
        "drizzle/meta/_journal.json",
        "tests/channel.test.mjs",
        "package.json",
    ):
        (out / path).parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / path, out / path)
    if args.speech:
        speech(out, args.oido_repo)
    else:
        shutil.copyfile(ROOT / "worker/index.ts", out / "worker/index.ts")
    print(f"Prepared {out}. Run node --test tests/*.test.mjs in that folder before installing.")


if __name__ == "__main__":
    main()
