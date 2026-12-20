"""An empty temporary home, synthetic identities and in-memory Chrome frames only."""

import contextlib
import io
import json
import os
from pathlib import Path
import re
import ssl
import stat
import subprocess
import tempfile
import time
import unittest
from unittest.mock import patch

from aiohttp.test_utils import TestClient, TestServer

import companion
import identity
import install
from bridge import make_watch_app
from chrome_host import Bridge


class Provision(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(dir="/tmp")
        self.addCleanup(folder.cleanup)
        self.b = Path(folder.name)
        self.state = self.b / ".weardots"
        self.run = self.state / "run"
        self.run.mkdir(mode=0o700, parents=True)
        self.here = self.b / "Support folder" / "WearDots"
        self.manifest = self.b / "Chrome" / "test.json"
        self.profile = identity.issue("10.0.2.2", 18471)
        for change in (
            patch.multiple(
                companion, STATE=self.state, RUN=self.run, HERE=self.here, MANIFEST=self.manifest
            ),
            patch.object(install, "DEST", self.here),
            patch.object(identity, "configure", return_value=self.profile),
        ):
            change.start()
            self.addCleanup(change.stop)
        install.copy_sources()

    def register(self, calls=False, reset=False):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            companion.register("10.0.2.2", 18471, calls, reset)
        self.assertNotIn(self.profile["token"], out.getvalue())
        self.assertNotIn("PRIVATE KEY", out.getvalue())

    def test_private_install_and_scoped_extension(self):
        self.register()
        self.assertIn("takove", (self.here / "LICENSE").read_text())
        self.assertIn("niwachipi", (self.here / "Dot-on-Wrist-MIT.txt").read_text())
        manifest = json.loads(self.manifest.read_text())
        app = json.loads((self.here / "chrome-extension/manifest.json").read_text())
        key = companion.extension_id(app["key"])
        self.assertRegex(key, "^[a-p]{32}$")
        self.assertEqual(manifest["allowed_origins"], ["chrome-extension://" + key + "/"])
        self.assertEqual(app["host_permissions"], ["https://chatgpt.com/dots/*"])
        self.assertNotIn("cookies", app["permissions"])
        self.assertFalse(companion.settings()["calls"])
        self.assertEqual(stat.S_IMODE(Path(manifest["path"]).stat().st_mode), 0o700)
        self.assertTrue((self.here / "coreaudio/input_guard.py").is_file())
        self.assertTrue((self.here / "chrome-extension/_locales/es/messages.json").is_file())
        self.assertFalse((self.here / "tests").exists())
        self.assertNotIn(self.profile["token"], (self.state / "config.json").read_text())
        self.assertNotIn("PRIVATE KEY", (self.state / "config.json").read_text())
        # Chrome must invoke the registered host. An unexpected origin fails before Keychain access.
        child = subprocess.run(
            [manifest["path"], "chrome-extension://invalid/"],
            input=b"",
            capture_output=True,
            env={**os.environ, "HOME": str(self.b)},
            timeout=10,
        )
        self.assertNotEqual(child.returncode, 0)
        self.assertNotIn(b"Traceback", child.stderr)
        self.assertIn(b"ValueError", child.stderr)
        self.assertIn(b'"error": "setup"', child.stdout)
        install.copy_sources()
        self.register(calls=True)
        self.assertEqual(companion.settings()["extension"], key)
        self.assertTrue(companion.settings()["calls"])

    def test_target_is_sticky_until_reset(self):
        first = "https://chatgpt.com/dots/lab-1"
        companion.match_target(first)
        companion.match_target(first)
        self.assertNotIn(first, (self.state / "binding").read_text())
        for other in (
            first + "?extra",
            first + "/new",
            first + "-2",
            first.replace(".com/", ".com.invalid/"),
        ):
            with self.assertRaises(ValueError):
                companion.match_target(other)
        self.register(reset=True)
        self.assertFalse((self.state / "binding").exists())

    def test_registration_protects_other_hosts_and_pending_recovery(self):
        self.manifest.parent.mkdir()
        self.manifest.write_text('{"path":"other"}')
        with self.assertRaises(ValueError):
            self.register()
        self.assertEqual(json.loads(self.manifest.read_text()), {"path": "other"})
        (self.run / "watch-input.restore").touch()
        with self.assertRaisesRegex(ValueError, "recovery"):
            self.register()

    def test_token_never_contains_private_key(self):
        item = identity.public_offer(self.profile)
        self.assertEqual(set(item), set(("origin", "kind", "certificate", "token")))
        self.assertEqual(len(item["token"]), 43)
        self.assertTrue(re.fullmatch("[0-9A-F]{12}", identity.fingerprint(item)))
        self.assertIsInstance(identity.tls(self.profile), ssl.SSLContext)
        for bad in ("127.0.0.1", "100.64.1.10", "203.0.113.2", "::1", "example.invalid"):
            with self.assertRaises(ValueError):
                identity.address(bad)
            with self.assertRaises(ValueError):
                install.private_ip(bad)

    def test_chrome_selected_without_credentials_or_messages_in_diagnostics(self):
        self.register()
        self.assertFalse(companion.summary()["chrome"])
        host = Bridge(self.run)
        sample = {
            "available": True,
            "watchInput": True,
            "tabAudio": True,
            "observation": {
                "v": 1,
                "at": time.time() - 0.02,
                "tabId": 123,
                "documentId": "session",
                "can": {"dial": True, "text": True, "hangup": False},
            },
            "observed": {"rows": [["id", False, "Private sample text"]]},
        }
        host.poll(sample)
        summary = companion.summary()
        self.assertTrue(summary["chat"])
        self.assertFalse(summary["call_ready"])
        self.assertNotIn("Private sample text", (self.run / "ready.json").read_text())
        self.assertNotIn("Private sample text", json.dumps(summary))
        self.assertNotIn(self.profile["token"], json.dumps(summary))


class ChatOnly(unittest.IsolatedAsyncioTestCase):
    async def test_no_dial_when_disabled(self):
        with (
            tempfile.TemporaryDirectory() as folder,
            patch.dict(os.environ, {"WEARDOTS_CONTROL": folder}),
        ):
            profile = identity.issue("10.0.2.2", 18471)
            app, _ = make_watch_app(profile["token"], calls=False)
            async with TestClient(TestServer(app)) as client:
                headers = {"Authorization": "Bearer " + profile["token"]}
                self.assertEqual((await client.get("/watch/readiness")).status, 401)
                response = await client.get("/watch/readiness", headers=headers)
                self.assertEqual(
                    await response.json(), {"state": "chrome", "test": False, "reason": "audio_off"}
                )
                bad = await client.post(
                    "/watch/sessions",
                    headers={**headers, "X-WearDots-Target": "test"},
                    json={"mode": "call"},
                )
                self.assertNotIn(bad.status, (200, 201, 202))


if __name__ == "__main__":
    unittest.main()
