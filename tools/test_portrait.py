"""Offline installer checks. Synthetic headers and mocked devices only."""

import hashlib
import json
import os
import re
import struct
import sys
import unittest
from contextlib import redirect_stdout
from io import BytesIO, StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

import setup
from tools import portrait, watch
from tools.watch import SetupError

PNG = b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR" + bytes(32)
WEBP = b"RIFF\0\0\0\0WEBP" + bytes(40)


def args(**overrides):
    return SimpleNamespace(
        **{
            "avatar": None,
            "name": None,
            "pet": None,
            "look": None,
            "language": None,
            "offline": False,
            **overrides,
        }
    )


class PortraitTests(unittest.TestCase):
    def test_catalog_matches_watch_hashes_and_slot_order(self):
        catalog = portrait.sources()
        self.assertEqual(tuple(catalog), portrait.DOTS)
        directory = watch.ROOT / "app/src/main/java/dev/takove/wristdots"
        native = (directory / "Portraits.java").read_text(encoding="utf8")
        self.assertEqual(
            re.findall(r'"([a-f0-9]{64})"', native), [s["sha256"] for s in catalog.values()]
        )
        style = (directory / "DotStyle.java").read_text(encoding="utf8")
        names = re.findall(
            r'"([A-Z][a-z]+)"', style.split("String[] NAME =", 1)[1].split(";", 1)[0]
        )
        self.assertEqual(tuple(s.lower() for s in names), watch.LOOKS + portrait.DOTS)
        self.assertEqual(len({v["url"] for v in catalog.values()}), 6)

    def test_host_changes_refused(self):
        catalog = portrait.sources()
        with TemporaryDirectory() as td, patch.object(portrait, "ROOT", Path(td)):
            path = Path(td) / "docs/dots.js"
            path.parent.mkdir()
            for bad in (
                "file:///image.png",
                "https://example.org/avatar.png",
                catalog["felipe"]["url"] + "?x=1",
            ):
                catalog["felipe"]["url"] = bad
                path.write_text("const dotSources = " + json.dumps(catalog))
                with self.assertRaises(SetupError):
                    portrait.sources()
        with self.assertRaises(SetupError):
            portrait.NoRedirect().redirect_request(None, None, 301, "", {}, "https://example.org/")

    def test_collection_hash_mismatch_aborts_before_watch(self):
        device = MagicMock()
        with patch.object(portrait, "build_opener") as opener, redirect_stdout(StringIO()):
            payload = opener.return_value.open.return_value.__enter__.return_value
            payload.status = 200
            payload.geturl.return_value = portrait.sources()["felipe"]["url"]
            payload.read.return_value = PNG
            with self.assertRaisesRegex(SetupError, "changed"):
                portrait.offer(device, args(look="felipe"), None)
        device.start.assert_not_called()

    def test_six_pictures_are_ordered_and_verified(self):
        catalog = portrait.sources()
        images = [PNG + bytes([i]) for i in range(6)]
        calls = []

        def fetch(req, timeout):
            i = len(calls)
            spec = list(catalog.values())[i]
            self.assertEqual(req.full_url, spec["url"])
            self.assertNotIn("Cookie", req.headers)
            calls.append(req.full_url)
            self.assertGreater(timeout, 0)

            class Picture(BytesIO):
                status = 200

                def geturl(self):
                    return req.full_url

            return Picture(images[i])

        for spec, pic in zip(catalog.values(), images):
            spec["sha256"] = hashlib.sha256(pic).hexdigest()
        with (
            patch.object(portrait, "sources", return_value=catalog),
            patch.object(portrait, "build_opener") as op,
            redirect_stdout(StringIO()),
        ):
            op.return_value.open.side_effect = fetch
            wire = portrait.encode(args(look="alfred"), None, 372)
        self.assertEqual(len(calls), 6)
        length = struct.unpack(">I", wire[4:8])[0]
        header = json.loads(wire[8 : 8 + length])
        self.assertEqual(header, {"ticket": 372, "name": "", "language": "", "index": 4})
        self.assertEqual(
            wire[8 + length :], b"".join(struct.pack(">I", len(p)) + p for p in images)
        )

    def test_unverified_watch_cannot_start_download(self):
        w = MagicMock()
        w.verify.side_effect = SetupError("unverified")
        with patch.object(portrait, "collection") as fetch, self.assertRaises(SetupError):
            portrait.offer(w, args(look="jojo"), None)
        fetch.assert_not_called()

    def test_offline_and_invalid_input_never_download(self):
        with patch.object(portrait, "collection") as fetch:
            for look in portrait.DOTS:
                with self.assertRaises(SetupError):
                    portrait.prepare(args(look=look, offline=True))
                with self.assertRaises(SetupError):
                    portrait.encode(args(look=look, offline=True), None, 51)
            with self.assertRaises(SetupError):
                portrait.encode(args(avatar="test.png"), None, 45)
            with self.assertRaises(SetupError):
                portrait.prepare(args(look="felipe", name="@bad-name"))
            fetch.assert_not_called()

    def test_only_requested_local_file(self):
        with TemporaryDirectory() as td, patch.object(portrait, "collection") as collect:
            path = Path(td) / "private-source.PNG"
            path.write_bytes(PNG)
            opt = args(avatar=str(path), name="Lu\u0301a", language="es", offline=True)
            result = portrait.encode(opt, portrait.prepare(opt), 914)
            self.assertEqual(result[:4], b"WDP3")
            self.assertNotIn(b"private-source", result)
            length = struct.unpack(">I", result[4:8])[0]
            self.assertEqual(
                json.loads(result[8 : 8 + length]),
                {"name": "Lúa", "ticket": 914, "index": -1, "language": "es"},
            )
            self.assertEqual(result[12 + length :], PNG)
            collect.assert_not_called()
            path.write_bytes(b"<svg onload='x'>not an allowed image</svg>")
            with self.assertRaises(SetupError):
                portrait.prepare(opt)
            path.write_bytes(WEBP)
            with patch.object(portrait, "IMAGE_MAX", 32), self.assertRaises(SetupError):
                portrait.prepare(opt)

    def test_crop_filename_search_is_exact(self):
        with TemporaryDirectory() as td, patch.object(Path, "home", return_value=Path(td)):
            downloads = Path(td) / "Downloads"
            downloads.mkdir()
            match = "weardots-0123456abcde.png"
            (downloads / match).write_bytes(PNG)
            (downloads / "weardots-avatar.png").write_bytes(PNG)
            self.assertEqual(portrait.prepare(args(avatar=match)), PNG)
            for filename in ("weardots-avatar.png", "weardots-000000000000.png"):
                with self.assertRaises(SetupError):
                    portrait.prepare(args(avatar=filename))

    def test_pet_manifest_and_traversal(self):
        with TemporaryDirectory() as td, patch.dict(os.environ, {"CODEX_HOME": td}):
            folder = Path(td) / "pets" / "cielo"
            folder.mkdir(parents=True)
            file = folder / "my pet.webp"
            file.write_bytes(WEBP)
            manifest = folder / "pet.json"
            manifest.write_text(
                json.dumps({"spritesheetPath": file.name, "displayName": "private-name"})
            )
            self.assertEqual(portrait.prepare(args(pet="cielo", offline=True)), WEBP)
            with redirect_stdout(StringIO()) as out:
                portrait.list_pets()
            self.assertEqual(out.getvalue().strip(), "cielo")
            for invalid in (".", "..", "../cielo", "..\\cielo", "/tmp", "--bad", "x\ny", "cielo:"):
                with self.assertRaises(SetupError):
                    portrait.pet_path(invalid)
            for value in (str(file), "../my pet.webp", "https://example.org/a.png", [], None):
                manifest.write_text(json.dumps({"spritesheetPath": value}))
                with self.assertRaises(SetupError):
                    portrait.pet_path("cielo")

    @unittest.skipUnless(os.name == "posix", "Needs local symbolic links")
    def test_symlinks_refused(self):
        with TemporaryDirectory() as td, patch.dict(os.environ, {"CODEX_HOME": td}):
            folder = Path(td) / "pets" / "one"
            folder.mkdir(parents=True)
            (folder / "pet.json").write_text("{}")
            f = Path(td) / "outside.webp"
            f.write_bytes(WEBP)
            alias = folder / "spritesheet.webp"
            alias.symlink_to(f)
            for selection in [args(avatar=str(alias)), args(pet="one")]:
                with self.assertRaises(SetupError):
                    portrait.prepare(selection)

    def test_authorized_pipe_no_interactive_read(self):
        with patch.object(sys, "stdin") as stdin:
            stdin.isatty.return_value = True
            with self.assertRaises(SetupError):
                portrait.prepare(args(avatar="-"))
            stdin.buffer.read.assert_not_called()
            stdin.isatty.return_value = False
            stdin.buffer.read.return_value = WEBP
            self.assertEqual(portrait.prepare(args(avatar="-")), WEBP)
            stdin.buffer.read.assert_called_once_with(portrait.IMAGE_MAX + 1)

    def test_pet_status_reports_motion_without_naming_the_source(self):
        device = watch.Watch(("adb", "-s", "emulator"), 33)
        status = "watch=false mac=false waiting=false speech=false hasPortrait=true"
        for suffix, animated in (
            ("", False),
            (" hasMotion=true", True),
            (" hasMotion=false", False),
        ):
            with patch.object(watch.Watch, "shell", return_value=status + suffix + " name=private"):
                result = device.setup_state()
                self.assertTrue(result["hasPortrait"])
                self.assertEqual(result["hasMotion"], animated)
                self.assertNotIn("private", str(result))

    def test_one_shot_binary_handoff(self):
        for code in (2, 3, 4):
            device = MagicMock(adb=("adb", "-s", "watch"), app=watch.PKG)
            device.setup_state.side_effect = [
                {"portraitTicket": 14, "waiting": True},
                {"portraitTicket": 14, "portraitState": code},
            ]
            with (
                patch.object(portrait.secrets, "randbelow", return_value=13),
                patch.object(portrait, "run") as run,
                redirect_stdout(StringIO()) as output,
            ):
                run.return_value = SimpleNamespace(returncode=0, stdout=b"", stderr=b"")

                def send(device=device):
                    portrait.offer(device, args(avatar="sensitive-file.png"), PNG)

                if code == 2:
                    send()
                else:
                    with self.assertRaises(SetupError):
                        send()
                device.start.assert_called_once_with("PortraitActivity", "--ei", "ticket", "14")
                run.assert_called_once()
                cmd, packet = run.call_args.args
                self.assertEqual(
                    cmd[-6:],
                    [
                        "shell",
                        "-T",
                        "content",
                        "write",
                        "--uri",
                        f"content://{watch.PKG}.setup/picture",
                    ],
                )
                self.assertTrue(packet.endswith(PNG))
                self.assertNotIn("sensitive-file", output.getvalue())
                self.assertNotIn("sensitive-file", str(cmd))

    def test_stale_screen_never_receives_bytes(self):
        w = MagicMock()
        w.setup_state.return_value = {"portraitTicket": 999, "waiting": True}
        with (
            patch.object(portrait.secrets, "randbelow", return_value=1),
            patch.object(portrait.time, "monotonic", side_effect=[0, 11]),
            patch.object(portrait, "run") as send,
        ):
            with self.assertRaises(SetupError):
                portrait.offer(w, args(avatar="x.png"), PNG)
            send.assert_not_called()

    def test_repeated_preview_always_opens_new_activity(self):
        w = watch.Watch(("adb", "-s", "watch"), 36)
        with patch.object(watch, "output", return_value="Status: ok") as output:
            for cls in ("ConnectActivity", "PortraitActivity"):
                w.start(cls)
                self.assertIn("--activity-multiple-task", output.call_args.args[0])
            w.start("HomeActivity")
            self.assertNotIn("--activity-multiple-task", output.call_args.args[0])

    def test_mutually_exclusive_choices(self):
        from contextlib import redirect_stderr

        for mix in (["--pet", "one", "--look", "jojo"], ["--avatar", "x.png", "--pet", "two"]):
            with (
                patch.object(sys, "argv", ["setup.py", "start", *mix]),
                redirect_stderr(StringIO()),
                self.assertRaises(SystemExit),
            ):
                setup.main()


if __name__ == "__main__":
    unittest.main()
