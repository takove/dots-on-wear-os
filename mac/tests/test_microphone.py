import asyncio
import tempfile
import numpy as np
from pathlib import Path
from unittest import TestCase, IsolatedAsyncioTestCase
from unittest.mock import Mock, patch
from input_guard import LOOP, InputGuard, Lease, RouteError
from native_voice import select_browser, NativeVoice


class ReturnAudio(IsolatedAsyncioTestCase):
    async def test_retry_only_chrome_process_lookup(self):
        voice = NativeVoice(None, "call", None, chrome_calls=True)
        voice.native = Mock()
        voice.call_control = Mock()
        with patch("native_voice.browser_family", side_effect=[RuntimeError(), {77}]) as lookup:
            self.assertEqual(await voice.resolve_browser(), {77})
            self.assertEqual(lookup.call_count, 2)
            voice.call_control.send.assert_not_called()

    def test_render_count_excludes_silence_padding_and_suppressed_frames(self):
        voice = NativeVoice(None, "call", None, chrome_calls=True)
        raw = bytearray(960 * 4)
        voice.allowed = True
        voice.render(raw, 960, None, None)
        self.assertEqual(0, voice.rendered_frames)
        for _ in range(4):
            voice.audio(bytes([1, 2]) * 320)
        voice.render(raw, 960, None, None)
        self.assertEqual(1, voice.rendered_frames)
        self.assertEqual(raw, bytes([1, 2]) * 1920)
        voice.speaking = True
        voice.render(raw, 960, None, None)
        self.assertEqual(1, voice.rendered_frames)
        self.assertFalse(any(raw))

    async def test_diagnostic_returns_only_silence(self):
        from bridge import AudioProbe

        frames = []

        async def emit(kind, data=None):
            if kind == "audio":
                frames.append(data)

        probe = AudioProbe(emit, "call")
        await probe.play()
        self.assertEqual(frames, [bytes(640)] * 20)

    async def test_first_greeting_without_watch_speech(self):
        events = []

        async def receive(event, data=None):
            events.append(event)
            if event == "audio":
                voice.closed = True
                self.assertEqual(len(data), 640)

        voice = NativeVoice(receive, "call", None, chrome_calls=True)
        voice.has_call_control = Mock(return_value=True)
        voice.check_route = Mock()
        voice.downlink.put((0.1 * np.sin(np.arange(2880) * 0.07)).astype("<f4").tobytes())
        self.assertFalse(voice.started)
        await asyncio.wait_for(voice.read_reply(48000), 1)
        self.assertEqual(events[0:2], ["speaking", "audio"])

    async def test_listening_returns_if_chrome_stops_producing_blocks(self):
        events = []
        listening = asyncio.Event()

        async def receive(event, data=None):
            events.append(event)
            if event == "listening":
                listening.set()

        voice = NativeVoice(receive, "call", None, chrome_calls=True)
        voice.has_call_control = Mock(return_value=True)
        voice.check_route = Mock()
        voice.downlink.put((0.04 * np.sin(np.arange(2880) * 0.07)).astype("<f4").tobytes())
        with patch("native_voice.CALL_TAIL_SECONDS", 0.04):
            reader = asyncio.create_task(voice.read_reply(48000))
            try:
                await asyncio.wait_for(listening.wait(), 2)
                self.assertFalse(voice.speaking)
                voice.audio(bytes(640))
                self.assertEqual(voice.uplink.qsize(), 1)
            finally:
                voice.closed = True
                await asyncio.wait_for(reader, 2)
        self.assertEqual(events[0], "speaking")
        self.assertEqual(events[-1], "listening")

    async def test_bounded_soft_syllable_before_speech(self):
        first = []

        async def receive(event, data=None):
            if event == "audio":
                first.append(data)
                if len(first) >= 3:
                    voice.closed = True

        voice = NativeVoice(receive, "call", None, chrome_calls=True)
        voice.has_call_control = Mock(return_value=True)
        voice.check_route = Mock()
        voice.downlink.put(np.full(320 * 5, 0.002, dtype="<f4").tobytes())
        voice.downlink.put(np.full(320, 0.06, dtype="<f4").tobytes())
        await asyncio.wait_for(voice.read_reply(16000), 2)
        self.assertEqual(len(first), 3)
        self.assertEqual(
            [np.max(np.frombuffer(p, "<i2")) > 150 for p in first], [False, False, True]
        )

    async def test_never_play_after_losing_call_control(self):
        events = []

        async def receive(event, data=None):
            events.append(event)

        voice = NativeVoice(receive, "call", None, chrome_calls=True)
        voice.has_call_control = Mock(return_value=False)
        voice.downlink.put(np.ones(2880, dtype="<f4").tobytes())
        await asyncio.wait_for(voice.read_reply(48000), 1)
        self.assertEqual(events, ["error"])


class Devices:
    def __init__(self):
        self.uid, self.busy, self.changes = "meeting", set(), []

    def current(self):
        return self.uid

    def inputs(self):
        return {"meeting": 1, LOOP: 2, "headphones": 3}

    def occupied(self, allowed):
        return bool(self.busy - allowed)

    def change(self, old, new):
        if old != self.uid:
            raise RouteError("input_changed")
        self.changes.append(new)
        self.uid = new


class Microphone(TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.hw = Devices()
        self.route = Lease(self.hw, self.folder)

    def test_busy_before_call(self):
        self.hw.busy.add(18)
        with self.assertRaisesRegex(RouteError, "input_busy"):
            self.route.acquire()
        self.assertEqual(self.hw.changes, [])

    def test_ordinary_end_and_repeated_teardown(self):
        self.route.acquire()
        self.route.recover()
        self.route.recover()
        self.assertEqual(self.hw.changes, [LOOP, "meeting"])

    def test_new_process_recovers(self):
        self.route.acquire()
        self.assertNotIn("meeting", self.route.journal.read_text())
        Lease(self.hw, self.folder).recover()
        self.assertEqual(self.hw.uid, "meeting")

    def test_abrupt_guard_exit_invokes_locked_recovery(self):
        self.route.acquire()
        guard = InputGuard(self.folder)
        with patch(
            "input_guard.subprocess.run", side_effect=lambda *args, **kw: self.route.recover()
        ) as run:
            self.assertTrue(guard.recover_child())
            self.assertEqual(self.hw.uid, "meeting")
            self.assertIn("--recover", run.call_args.args[0])
            self.assertTrue(guard.recover_child())
            self.assertEqual(run.call_count, 1)

    def test_recovery_never_claims_success_if_the_journal_remains(self):
        self.route.acquire()
        with patch("input_guard.subprocess.run"):
            self.assertFalse(InputGuard(self.folder).recover_child())

    def test_new_call_in_other_app(self):
        self.route.acquire()
        self.hw.busy.add(9)
        self.route.check({9})
        self.hw.busy.add(18)
        with self.assertRaisesRegex(RouteError, "input_busy"):
            self.route.check({9})
        self.route.recover()
        self.assertEqual(self.hw.uid, "meeting")

    def test_user_selects_new_input(self):
        self.route.acquire()
        self.hw.uid = "headphones"
        with self.assertRaisesRegex(RouteError, "input_changed"):
            self.route.check(set())
        self.route.recover()
        self.assertEqual(self.hw.uid, "headphones")

    def test_already_blackhole(self):
        self.hw.uid = LOOP
        self.route.acquire()
        self.route.recover()
        self.assertFalse(self.hw.changes)

    def test_browser_ancestry(self):
        rows = [
            dict(pid=301, bundle_id="com.google.Chrome.helper"),
            dict(pid=302, bundle_id="com.google.Chrome.helper"),
            dict(pid=303, bundle_id="com.example.other"),
        ]
        self.assertEqual(select_browser(5, rows, {5: 20, 301: 20, 302: 21, 303: 20}), {301})
        with self.assertRaises(RuntimeError):
            select_browser(5, rows, {5: 1, 301: 20})
