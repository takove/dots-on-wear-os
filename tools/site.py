"""Build a tested relay overlay and fit it to an untouched private Sites starter."""

import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory

from .watch import ROOT, SetupError, digest

# Only these three files in the current starter are replaced. Never infer an empty project
# from its name or write into an existing database or an unrelated Worker.
PRISTINE = {
    "worker/index.ts": "a0a10229cdda6f5fdb32234e3539007412233bb4938a671866c9295a44a3bdb6",
    "db/schema.ts": "13ddacbf0be50e054d450a6c642b7fdc1aa943fd6b99084711e07e58b600390d",
    "drizzle/meta/_journal.json": "90cb374e093894d0efce6f1830d873a42aadd8ba49d2f024495e5cb2e1c8c303",
}
MANIFEST = ".openai/hosting.json"


def safe(base, rel):
    dst = base
    for part in Path(rel).parts:
        if part in ("..", "/"):
            raise SetupError("Invalid starter path.")
        dst = dst / part
        if dst.is_symlink():
            raise SetupError("Refusing to modify a linked file or directory.")
    return dst


def content(overlay):
    for folder in ("db", "worker", "drizzle", "public"):
        for path in sorted((overlay / folder).rglob("*")):
            if path.is_file():
                yield path.relative_to(overlay).as_posix(), path


def check_starter(root, overlay):
    manifest = safe(root, MANIFEST)
    if not (manifest.is_file() and (root / "vite.config.ts").is_file()):
        raise SetupError("Use the Sites plugin's new Vinext starter first.")
    raw = json.loads(manifest.read_text(encoding="utf-8"))
    if (
        not isinstance(raw, dict)
        or raw.get("r2")
        or raw.get("static")
        or raw.get("d1") not in (None, "DB")
        or raw.get("capabilities") not in (None, [], ["mcp"])
    ):
        raise SetupError("Use a fresh, empty Site with no other capabilities.")
    pending = []
    for rel, src in content(overlay):
        dest = safe(root, rel)
        if dest.exists():
            if not dest.is_file():
                raise SetupError("Unexpected directory in the starter.")
            if digest(dest) == digest(src):
                continue
            if PRISTINE.get(rel) != digest(dest):
                raise SetupError(f"Existing or unfamiliar {rel}. Use a fresh supported starter.")
        pending.append((src, dest))
    for folder in ("db", "worker", "drizzle", "public/oido"):
        for path in safe(root, folder).rglob("*"):
            if (
                path == root / "db/index.ts"
                and not path.is_symlink()
                and digest(path)
                == "dc7610b00b918e0ffff1360a63626f16655ced3064b2eaf96095a4101fb14bcd"
            ):
                continue
            if path.is_symlink() or (
                path.is_file() and not (overlay / path.relative_to(root)).is_file()
            ):
                raise SetupError(f"Existing content in {folder}. Use a new Site.")
    if pending and raw.get("d1"):
        raise SetupError("An existing database is configured. Start with an empty Site.")
    return manifest, raw, pending


def apply(root, overlay):
    manifest, data, pending = check_starter(root, overlay)
    for src, dest in pending:
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, dest)
    if data.get("d1") != "DB" or data.get("capabilities") != ["mcp"]:
        data.update(d1="DB", capabilities=["mcp"])
        manifest.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    confirm, saved, left = check_starter(root, overlay)
    if confirm != manifest or saved != data or left:
        raise SetupError("The Site files changed during setup. Check the starter.")
    print(
        "Private relay prepared · Worker, DB migration, MCP and "
        + ("bilingual voice notes." if (root / "worker/voice.wasm").is_file() else "text.")
    )
    print("The project identity is unchanged. Finish owner-only publication in Sites.")


def compiler(tmp, allow_download):
    zig = shutil.which(os.environ.get("ZIG") or "zig")
    if zig and subprocess.check_output([zig, "version"], text=True).strip() == "0.15.2":
        return zig
    if not allow_download:
        raise SetupError(
            "Speech needs Zig 0.15.2. Set ZIG, or add --get-zig to use a checked temporary compiler."
        )
    subprocess.run(
        [
            sys.executable,
            "-m",
            "pip",
            "--isolated",
            "install",
            "--quiet",
            "--no-deps",
            "--disable-pip-version-check",
            "--only-binary=:all:",
            "--require-hashes",
            "--target",
            str(tmp / "compiler"),
            "-r",
            str(ROOT / "tools/zig.txt"),
        ],
        check=True,
    )
    return str(tmp / "compiler/ziglang" / ("zig.exe" if os.name == "nt" else "zig"))


def prepare(args):
    target = args.directory.expanduser()
    if target.is_symlink() or ROOT in target.resolve().parents or target.resolve() == ROOT:
        raise SetupError("Choose a new private directory outside the source tree.")
    target = target.resolve()
    if not args.starter and target.exists():
        raise SetupError("Choose a new directory, or use --starter with an untouched Vinext Site.")
    if args.starter and not safe(target, MANIFEST).is_file():
        raise SetupError("Start with a fresh Vinext Site project.")
    if not args.speech and (args.oido_repo or args.get_zig):
        raise SetupError("--get-zig and --oido-repo require --speech.")
    with TemporaryDirectory(prefix="weardots-relay-") as scratch:
        temp = Path(scratch)
        overlay = temp / "out"
        cmd = [sys.executable, "-B", str(ROOT / "relay/prepare.py"), str(overlay)]
        env = os.environ.copy()
        if args.speech:
            env["ZIG"] = compiler(temp, args.get_zig)
            cmd.append("--speech")
        if args.oido_repo:
            cmd.extend(["--oido-repo", str(args.oido_repo.resolve())])
        subprocess.run(cmd, env=env, check=True, stdout=subprocess.DEVNULL)
        tests = [str(t) for t in sorted((overlay / "tests").glob("*.test.mjs"))]
        if len(tests) != 1 + int(args.speech):
            raise SetupError("Missing relay checks.")
        subprocess.run(
            ["node", "--test", *tests], cwd=overlay, check=True, stdin=subprocess.DEVNULL
        )
        if args.starter:
            apply(target, overlay)
        else:
            shutil.copytree(overlay, target)
            print(f"Verified local overlay in {target}. Nothing has been published.")
