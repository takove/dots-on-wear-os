"""Only synthetic PCM. The tests never open a physical input or playback device."""

import asyncio
import base64
from pathlib import Path
import queue
import stat
import tempfile
import unittest
import uuid
import time
import json

import numpy as np

from tab_audio import Receiver, Sender, address
from chrome_host import Bridge
from call_control import CallControl


class TabChannel(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.work = tempfile.TemporaryDirectory(dir="/tmp")
        self.addCleanup(self.work.cleanup)
        self.path = Path(self.work.name)
        self.id = str(uuid.uuid4())
        self.route = dict(tabId=30, documentId="doc-a")
        self.lease = dict(self.route, id=self.id)
        self.job = dict(self.route, id=str(uuid.uuid4()), watch=True, tabAudio=True, action="dial")
        self.blob = base64.b64encode(np.linspace(-400, 1200, 512, dtype="<i2").tobytes()).decode()
        self.packet = dict(
            self.route, watchPcm=True, id=self.job["id"], source="rtc", data=self.blob
        )
        self.q = queue.Queue()
        self.tx = Sender(self.path)
        self.addCleanup(self.tx.stop)

    def start(self):
        self.rx = Receiver(self.path, self.id, self.q)
        self.addCleanup(self.rx.close)
        self.tx.start(self.job, self.lease)

    async def test_happy_round_trip_and_teardown(self):
        self.start()
        self.assertEqual(stat.S_IMODE(Path(self.rx.path).stat().st_mode), 0o600)
        self.assertTrue(self.tx.forward(self.packet, self.lease))
        await asyncio.sleep(0.035)
        actual = np.frombuffer(self.q.get_nowait(), dtype="<f4")
        np.testing.assert_equal(actual, np.linspace(-400, 1200, 512, dtype="<i2") / 32768)
        self.assertEqual(self.rx.source, "rtc")
        self.assertEqual(self.rx.packets, 1)
        self.assertEqual(self.rx.voiced, 1)
        self.rx.close()
        self.assertFalse(Path(self.rx.path).exists())
        self.assertFalse(self.tx.forward(self.packet, self.lease))

    async def test_disallow_wrong_routes_formats_and_no_lease(self):
        self.start()
        for patch in [
            dict(watchPcm=1),
            dict(watchPcm=False),
            dict(tabId=31),
            dict(documentId="new"),
            dict(id="old"),
            dict(data="{"),
            dict(data="?" * 1368),
            dict(data="a" * 1368),
            dict(source="mic"),
            dict(source=[]),
            dict(source="browser"),
        ]:
            self.assertFalse(self.tx.forward(self.packet | patch, self.lease), patch.keys())
        for lease in [
            None,
            self.lease | dict(id=str(uuid.uuid4())),
            self.lease | dict(documentId="old"),
        ]:
            self.assertFalse(self.tx.forward(self.packet, lease))
        for patch in [
            dict(watch=False),
            dict(tabAudio=False),
            dict(action="hangup"),
            dict(action="text"),
        ]:
            self.tx.start(self.job | patch, self.lease)
            self.assertFalse(self.tx.forward(self.packet, self.lease))
        self.assertTrue(self.q.empty())

    async def test_only_bound_click_routes_audio_and_hangup_blocks(self):
        host = Bridge(self.path, watch_only=True)
        self.addCleanup(host.audio.stop)
        rx = Receiver(self.path, self.id, self.q)
        self.addCleanup(rx.close)

        def poll(end=False, result=None):
            caps = dict(text=False, hangup=end, dial=not end)
            return host.poll(
                dict(
                    observation=dict(self.route, at=time.time(), v=1, can=caps),
                    available=True,
                    watchInput=True,
                    tabAudio=True,
                    result=result,
                )
            )

        def request(name, unique):
            path = self.path / (unique + ".request")
            path.write_text(
                json.dumps(
                    dict(
                        self.route,
                        action=name,
                        lease=self.id,
                        watch=True,
                        tabAudio=True,
                        expires=time.time() + 7,
                    )
                )
            )
            return path

        poll()
        self.assertTrue(CallControl(self.path).supports_tab_audio())
        start = request("dial", self.job["id"])
        job = poll()
        self.assertTrue(job["tabAudio"])
        self.assertFalse(host.audio.forward(self.packet, host.lease))
        poll(True, dict(self.route, id=job["id"], ok=True, effect="clicked"))
        start.unlink()
        self.assertTrue(host.audio.forward(self.packet, host.lease))
        await asyncio.sleep(0.025)
        self.assertEqual(rx.packets, 1)
        stop = str(uuid.uuid4())
        request("hangup", stop)
        self.assertEqual(poll(True)["action"], "hangup")
        poll(False, dict(self.route, id=stop, ok=True, effect="clicked"))
        self.assertFalse(host.audio.forward(self.packet, self.lease))
        for file in self.path.iterdir():
            if file.is_file():
                self.assertNotIn(self.blob, file.read_text())

    async def test_path_checks_and_bounded_queue(self):
        with self.assertRaises(ValueError):
            address(self.path, "../../x")
        with self.assertRaises(ValueError):
            address("/tmp/" + "x" * 103, self.id)
        self.start()
        self.rx.started = True
        for i in range(36):
            self.tx.forward(dict(self.packet, source="web"), self.lease)
            await asyncio.sleep(0.002)
        self.assertLessEqual(self.q.qsize(), 22)
        self.assertGreater(self.rx.dropped, 0)
        self.assertEqual(self.rx.source, "web")

    async def test_quiet_lead_in_does_not_crowd_out_a_greeting(self):
        self.start()
        quiet = base64.b64encode(bytes(1024)).decode()
        for _ in range(35):
            self.tx.forward(dict(self.packet, data=quiet), self.lease)
            await asyncio.sleep(0.002)
        for _ in range(25):
            self.tx.forward(self.packet, self.lease)
            await asyncio.sleep(0.002)
        self.assertGreater(self.rx.trimmed, 28)
        self.assertEqual(self.rx.dropped, 0)
        self.assertEqual(self.rx.voiced, 25)
        self.assertEqual(self.q.qsize(), 27)

    async def test_isolated_profile_requires_dual_capability(self):
        pulse = dict(
            at=time.time(),
            watchInput=True,
            observation=dict(
                self.route, v=1, at=time.time(), can=dict(dial=True, hangup=False, text=True)
            ),
        )
        ctl = CallControl(self.path)
        (self.path / "isolated-calls").touch()
        for ok in (False, True):
            (self.path / "ready.json").write_text(json.dumps(dict(pulse, tabAudio=ok)))
            self.assertEqual(bool(ctl.watch_offer().get("target")), ok)

    async def test_stop_receiving_before_hangup_wait(self):
        from native_voice import NativeVoice

        self.start()
        voice = NativeVoice(None, "call", None, chrome_calls=True)
        voice.tab_rx = self.rx
        voice.reader = asyncio.create_task(asyncio.sleep(60))
        voice.cancel_dial = True
        voice.active_processes = lambda: []
        sender, packet, lease = self.tx, self.packet, self.lease

        class FakeBrowser:
            async def send(_, action):
                self.assertEqual(action, "hangup")
                self.assertTrue(voice.reader.done())
                self.assertFalse(Path(self.rx.path).exists())
                for _ in range(28):
                    self.assertFalse(sender.forward(packet, lease))

            def sees_control(_, target, action):
                return action == "dial"

        voice.call_control = FakeBrowser()
        self.assertTrue(await voice.close())
        self.assertEqual(self.rx.dropped, 0)
        self.assertEqual(self.rx.packets, 0)
