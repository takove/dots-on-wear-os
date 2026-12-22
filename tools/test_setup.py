"""Local setup contract. No device, live credentials, microphone or accounts needed."""

import base64
from contextlib import redirect_stdout
import hashlib
from io import StringIO
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import setup
from tools import pair, watch
from tools.site import apply, check_starter


class DeviceTests(unittest.TestCase):
    def devices(self, multiple=False):
        def shell(args):
            cmd = " ".join(args)
            if cmd == "adb devices":
                return "List of devices attached\nPhone device\nWatchA device\nWatchB device\nOther unauthorized"
            if "pm list features" in cmd:
                if "Phone" in cmd or ("WatchB" in cmd and not multiple):
                    return "feature:android.hardware.telephony"
                return "feature:android.hardware.type.watch"
            if "getprop" in cmd:
                return "33"
            raise AssertionError("The discovery step should be read-only")

        return shell

    @patch("tools.watch.adb_path", return_value="adb")
    def test_selects_watch_only(self, _):
        with patch("tools.watch.output", side_effect=self.devices()):
            self.assertEqual(watch.select(None, False).adb, ("adb", "-s", "WatchA"))
            with self.assertRaises(watch.SetupError):
                watch.select("Phone", False)

    @patch("tools.watch.adb_path", return_value="adb")
    def test_ambiguous_never_guessed(self, _):
        with patch("tools.watch.output", side_effect=self.devices(True)):
            with self.assertRaisesRegex(watch.SetupError, "Multiple"):
                watch.select(None, False)
            self.assertEqual(watch.select("WatchB", True).app, watch.PKG + ".dev")

    def test_partial_mac_kit_still_reports_watch_prerequisites(self):
        with (
            TemporaryDirectory() as root,
            patch("setup.ROOT", Path(root)),
            patch("sys.platform", "darwin"),
            patch("setup.adb_path", return_value=None),
            patch("setup.node_ready", return_value=False),
            redirect_stdout(StringIO()) as out,
        ):
            setup.doctor(SimpleNamespace(dev=False, goal="calls", sites="unknown", json=True))
        report = json.loads(out.getvalue())
        self.assertFalse(report["adb"])
        self.assertTrue(report["mac"]["missing_component"])
        self.assertTrue(any("full release kit" in step for step in report["next"]))

    def test_json_does_not_include_id(self):
        with (
            patch("setup.adb_path", return_value="adb"),
            patch(
                "setup.devices",
                return_value=([watch.Watch(("adb", "-s", "private-serial"), 29)], 0),
            ),
            patch("setup.mac_capabilities", return_value={"supported": False}),
            patch("setup.node_ready", return_value=False),
        ):
            stream = StringIO()
            with redirect_stdout(stream):
                setup.doctor(
                    SimpleNamespace(dev=False, json=True, sites="unknown", serial=None, goal="auto")
                )
            self.assertNotIn("private-serial", stream.getvalue())
            data = json.loads(stream.getvalue())
            self.assertFalse(data["watches"][0]["compatible"])
            self.assertIn("Wear OS 3", data["next"][0])

    def test_wireless_endpoints(self):
        self.assertEqual(watch.endpoint("172.16.1.6:34005"), "172.16.1.6:34005")
        for wrong in (
            "watch.local:3333",
            "1.1.1.1:123",
            "localhost",
            "127.0.0.1:5555",
            "192.168.1.3:80000",
            "10.1.2.3:0",
            "10.1.2.3:22 extra",
        ):
            with self.assertRaises(watch.SetupError):
                watch.endpoint(wrong)
        with patch(
            "tools.watch.output",
            return_value="a _adb-tls-connect._tcp. 10.0.1.8:41322\n"
            "b _adb-tls-connect._tcp. 10.0.1.9:30332",
        ):
            self.assertIsNone(watch.discover("adb", "connect"))
            self.assertEqual(watch.discover("adb", "connect", "10.0.1.8"), "10.0.1.8:41322")

    def test_older_watch_skips_face_and_reinstalls_nothing(self):
        w = watch.Watch(("adb", "-s", "test"), 31)
        with (
            patch.object(watch.Watch, "installed", return_value="verified"),
            patch("tools.watch.run") as run,
        ):
            self.assertEqual(w.install(face=True, offline=True), {"app": "already_verified"})
            run.assert_not_called()

    def test_updates_verify_delivery_without_uninstall(self):
        w = watch.Watch(("adb", "-s", "test"), 35)
        result = SimpleNamespace(stdout=b"Success", stderr=b"", returncode=0)
        with (
            patch.object(
                watch.Watch,
                "installed",
                side_effect=["other_version", "absent", "verified", "verified"],
            ),
            patch("tools.watch.verified_apk", return_value=Path("checked.apk")),
            patch("tools.watch.run", return_value=result) as run,
        ):
            self.assertEqual(set(w.install(face=True, offline=False)), {"app", "face"})
            self.assertEqual(len(run.call_args_list), 2)
            for call in run.call_args_list:
                self.assertEqual(
                    call.args[0],
                    ["adb", "-s", "test", "install", "--no-incremental", "-r", "checked.apk"],
                )

    def test_face_targets_match_installed_variant(self):
        res = watch.ROOT / "face/src"
        release = (res / "main/res/raw/watchface.xml").read_text()
        debug = (res / "debug/res/raw/watchface.xml").read_text()
        self.assertEqual(release.count('<Launch target="' + watch.PKG + "/"), 4)
        self.assertEqual(
            release.count(
                'primaryProvider="' + watch.PKG + "/" + watch.PKG + '.PortraitComplication"'
            ),
            1,
        )
        self.assertIn('resource="[COMPLICATION.PHOTO_IMAGE]"', release)
        self.assertEqual(debug, release.replace(watch.PKG + "/", watch.PKG + ".dev/"))

    def test_fresh_subscription_status_only(self):
        w = watch.Watch(("adb", "-s", "demo"), 33)
        old = {"watch": True, "subscription": "ready", "speech": False, "checkedAt": 2}
        waiting = dict(old, checkedAt=3, subscription="unlinked")
        ready = dict(old, checkedAt=4, speech=True)
        with (
            patch.object(watch.Watch, "verify"),
            patch.object(watch.Watch, "start") as launch,
            patch.object(
                watch.Watch, "setup_state", side_effect=[old, old, waiting, waiting, ready]
            ),
            patch("tools.watch.time.sleep"),
        ):
            with self.assertRaisesRegex(watch.SetupError, "prompt"):
                w.check_site()
            out = StringIO()
            with redirect_stdout(out):
                w.check_site()
            self.assertIn("Voice notes available", out.getvalue())
            self.assertEqual(launch.call_count, 2)
            launch.assert_called_with("ConnectActivity", "--es", "route", "check_site")

    def first_run(self):
        return SimpleNamespace(
            serial="test", name="Río", look="tide", language="auto", offline=True, no_face=False
        )

    def test_start_does_not_overwrite_existing_profile_or_pair(self):
        target = watch.Watch(("adb", "-s", "test"), 35)
        st = {"watch": True, "mac": False, "profile": 21}
        with (
            patch("setup.adb_path", return_value="adb"),
            patch("setup.select", return_value=target),
            patch.object(
                watch.Watch, "install", return_value={"app": "already_verified"}
            ) as install,
            patch.object(watch.Watch, "verify"),
            patch.object(watch.Watch, "setup_state", return_value=st),
            patch.object(watch.Watch, "start") as launch,
            patch("setup.pair.offer") as preview,
            redirect_stdout(StringIO()),
        ):
            setup.start(self.first_run())
            install.assert_called_once_with(face=True, offline=True)
            preview.assert_not_called()
            launch.assert_called_once_with("HomeActivity")

    def test_start_only_offers_profile(self):
        target = watch.Watch(("adb", "-s", "test"), 30)
        st = {"watch": False, "mac": False, "profile": 0}
        with (
            patch("setup.adb_path", return_value="adb"),
            patch("setup.select", return_value=target),
            patch.object(watch.Watch, "install", return_value={"app": "installed_and_verified"}),
            patch.object(watch.Watch, "verify"),
            patch.object(watch.Watch, "setup_state", return_value=st),
            patch("setup.pair.offer") as preview,
            redirect_stdout(StringIO()),
        ):
            setup.start(self.first_run())
            preview.assert_called_once_with(
                target, {"kind": "profile", "name": "Río", "look": 2, "language": "auto"}, 90
            )

    def test_start_stops_before_install_on_ambiguity_or_missing_offline_tools(self):
        args = self.first_run()
        args.serial = None
        with (
            patch("setup.adb_path", return_value="adb"),
            patch("setup.devices", return_value=([1, 2], 0)),
            patch("setup.wireless") as wireless,
            patch("setup.select") as select,
        ):
            with self.assertRaisesRegex(watch.SetupError, "Multiple"):
                setup.start(args)
            wireless.assert_not_called()
            select.assert_not_called()
        with (
            patch("setup.adb_path", return_value=None),
            patch("tools.bootstrap.install_tools") as get,
        ):
            with self.assertRaisesRegex(watch.SetupError, "Offline"):
                setup.start(args)
            get.assert_not_called()

    def test_untrusted_app_is_rejected(self):
        w = watch.Watch(("adb", "-s", "test"), 35)
        with (
            patch.object(watch.Watch, "installed", return_value="other_version"),
            patch.object(watch.Watch, "start") as launch,
            patch("tools.pair.run") as write,
        ):
            with self.assertRaises(watch.SetupError):
                pair.offer(w, pair.profile("Milo", "lime", "es"))
            launch.assert_not_called()
            write.assert_not_called()

    def test_wrong_kit_is_rejected_offline(self):
        with (
            TemporaryDirectory() as folder,
            patch("tools.watch.ROOT", Path(folder)),
            patch("tools.watch.expected", return_value="0" * 64),
            patch("tools.watch.urlopen") as network,
        ):
            (Path(folder) / watch.RELEASE["app"]["file"]).write_bytes(b"wrong")
            with self.assertRaisesRegex(watch.SetupError, "Checksum"):
                watch.verified_apk("app", False, Path(folder), True)
            network.assert_not_called()

    def test_data_in_pipe_never_in_args_or_diagnostics(self):
        class Fake:
            app = watch.PKG
            adb = ("adb", "-s", "sample")
            checks = 0

            def verify(self):
                self.checks += 1

            def start(self, *args):
                self.launch = args

            def setup_state(self):
                return {"watch": False, "waiting": True}

        selected = Fake()
        info = offer()
        stream = StringIO()
        with (
            patch(
                "tools.pair.run", return_value=SimpleNamespace(stdout=b"", stderr=b"", returncode=0)
            ) as call,
            patch("tools.pair.time.sleep"),
            redirect_stdout(stream),
        ):
            pair.offer(selected, info, 0)
        argv, data = call.call_args.args
        self.assertEqual(json.loads(data), info)
        self.assertEqual(selected.checks, 2)
        self.assertEqual(selected.launch, ("ConnectActivity", "--es", "route", "watch"))
        for value in [info["device"], info["service"]]:
            self.assertNotIn(value, " ".join(argv) + stream.getvalue())
        self.assertIn("Confirmation pending", stream.getvalue())

    def test_duplicate_link_is_not_replaced(self):
        class Fake:
            def verify(self):
                pass

            def setup_state(self):
                return {"watch": True}

        with self.assertRaisesRegex(watch.SetupError, "Already"):
            pair.offer(Fake(), offer())

    @unittest.skipUnless(os.name == "posix", "Dedicated PTY")
    def test_setup_retry_requires_confirmation_and_same_app(self):
        w = watch.Watch(("adb", "-s", "test"), 35)
        info = offer()
        for choice, paired, tries in [("STOP", False, 1), ("RETRY", True, 1), ("RETRY", False, 2)]:
            out = StringIO()
            with (
                redirect_stdout(out),
                patch("select.select", return_value=([1], [], [])),
                patch("sys.stdin", StringIO(choice + "\n")),
                patch.object(watch.Watch, "verify") as verify,
                patch.object(watch.Watch, "setup_state", return_value={"watch": paired}),
                patch(
                    "tools.pair.offer", side_effect=[watch.SetupError("Screen locked"), None]
                ) as send,
            ):
                if choice == "STOP":
                    with self.assertRaises(watch.SetupError):
                        pair.offer_while_present(w, info, 65)
                else:
                    pair.offer_while_present(w, info, 65)
                    verify.assert_called_once_with()
                self.assertEqual(send.call_count, tries)
                self.assertNotIn(info["service"], out.getvalue())
                self.assertNotIn(info["device"], out.getvalue())

    def test_offers_and_personalization(self):
        good = offer()
        pair.validate(good)
        for bad in [
            dict(good, origin="https://not-chatgpt.site.evil.invalid"),
            dict(good, origin="http://test.chatgpt.site"),
            dict(good, origin="https://test.chatgpt.site/x"),
            dict(good, device="bad"),
            dict(good, service="token\nbreak"),
            dict(good, unexpected="key"),
        ]:
            with self.assertRaises(ValueError):
                pair.validate(bad)
        self.assertEqual(pair.profile("Lu\u0301a", "pip", "es")["name"], "Lúa")
        self.assertEqual(pair.profile("Jade", "pip", "en")["look"], 6)
        for bad in ("", "\n", "@invalid", "<b>", "A" * 19, "x:y"):
            with self.assertRaises(watch.SetupError):
                pair.profile(bad, "lime", "auto")

    @unittest.skipUnless(os.name == "posix", "Requires PTY")
    def test_agent_session_never_echoes_and_round_trips(self):
        import pty, select

        master, slave = pty.openpty()
        info = offer()
        snippet = (
            "from tools.pair import handoff,validate;import hashlib,json;"
            "x=handoff();validate(x);print(hashlib.sha256(json.dumps(x,sort_keys=True).encode()).hexdigest())"
        )
        child = subprocess.Popen(
            [sys.executable, "-B", "-c", snippet],
            stdin=slave,
            stdout=slave,
            stderr=slave,
            cwd=watch.ROOT,
        )
        try:

            def response():
                self.assertTrue(select.select([master], [], [], 5)[0])
                return os.read(master, 65536).decode().strip()

            self.assertEqual(response(), "DEVICE_READY")
            os.write(master, (info["device"] + "\n").encode())
            self.assertEqual(response(), "SITE_READY")
            body = json.dumps({k: info[k] for k in ("origin", "service")})
            os.write(master, (body + "\n").encode())
            expected = hashlib.sha256(json.dumps(info, sort_keys=True).encode()).hexdigest()
            self.assertTrue(response() == expected, "Unexpected or echoed terminal output")
            self.assertEqual(child.wait(timeout=5), 0)
        finally:
            if child.poll() is None:
                child.terminate()
                child.wait(timeout=5)
            os.close(master)
            os.close(slave)


def offer():
    return {
        "origin": "https://sample.chatgpt.site",
        "device": base64.b64encode(secrets.token_bytes(32)).decode(),
        "service": secrets.token_urlsafe(48),
    }


class StarterTests(unittest.TestCase):
    def setUp(self):
        self.temp = TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.target = Path(self.temp.name) / "starter"
        self.src = Path(self.temp.name) / "overlay"
        self.manifest = self.target / ".openai/hosting.json"
        self.manifest.parent.mkdir(parents=True)
        self.manifest.write_text(json.dumps({"project_id": "unit-test", "d1": None, "r2": None}))
        (self.target / "vite.config.ts").write_text("// test")
        (self.src / "worker").mkdir(parents=True)
        (self.src / "worker/index.ts").write_text("// synthetic")

    def test_repeatable_and_preserves_project_id(self):
        with redirect_stdout(StringIO()):
            apply(self.target, self.src)
            apply(self.target, self.src)
        self.assertEqual(
            json.loads(self.manifest.read_text()),
            {"project_id": "unit-test", "capabilities": ["mcp"], "d1": "DB", "r2": None},
        )

    def test_nonempty_refused_before_writing(self):
        (self.target / "worker").mkdir()
        custom = self.target / "worker/index.ts"
        custom.write_text("// existing project")
        before = self.manifest.read_bytes()
        with self.assertRaises(watch.SetupError):
            apply(self.target, self.src)
        self.assertEqual(custom.read_text(), "// existing project")
        self.assertEqual(before, self.manifest.read_bytes())

    @unittest.skipIf(os.name == "nt", "Creating links may require extra privileges")
    def test_symlink_refused(self):
        (self.target / "worker").symlink_to(self.src / "worker", target_is_directory=True)
        with self.assertRaises(watch.SetupError):
            check_starter(self.target, self.src)


if __name__ == "__main__":
    unittest.main()
