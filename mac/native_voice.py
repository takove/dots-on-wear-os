"""Bridge a ChatGPT Dot call over scoped Core Audio devices."""

import asyncio
from collections import deque
import queue
import socket
import subprocess
import time

import av
import numpy as np

FRAME, RATE = 640, 16000
from call_control import CallControl, chrome_control, chrome_unavailable

APP_BUNDLES = {"com.openai.codex", "com.openai.codex.helper"}
CHROME_BUNDLES = {"com.google.Chrome", "com.google.Chrome.helper"}
BLACKHOLE = "BlackHole2ch_UID"
HARDWARE_RATE = 48000
PACKET_SECONDS = FRAME / (RATE * 2)
MIN_SINGLE_PACKETS = 16
FIRST_REPLY_TIMEOUT = 23
MAX_SINGLE_REPLY_BYTES = RATE * 2 * 60
PLAYBACK_PREFILL_PACKETS = 25
CALL_TAIL_SECONDS = 0.52


def browser_family(directory, processes):
    """Identify the Chrome that spawned the paired native host, not every Chrome on this Mac."""
    with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as channel:
        channel.settimeout(0.6)
        channel.connect(str(directory / "weardots.sock"))
        # Darwin <sys/un.h> SOL_LOCAL, LOCAL_PEERPID. No page data is read.
        host = channel.getsockopt(0, 2)
    ids = [host] + [p["pid"] for p in processes if p.get("bundle_id") in CHROME_BUNDLES]
    output = subprocess.run(
        ["/bin/ps", "-o", "pid=,ppid=", "-p", ",".join(map(str, ids))],
        check=True,
        capture_output=True,
        text=True,
        timeout=2,
    ).stdout
    return select_browser(
        host, processes, dict(tuple(map(int, row.split())) for row in output.splitlines())
    )


def select_browser(host, processes, parents):
    browser = parents.get(host)
    if not browser or browser <= 1:
        raise RuntimeError("Chrome host unavailable")
    related = {
        p["pid"]
        for p in processes
        if p.get("bundle_id") in CHROME_BUNDLES
        and (p["pid"] == browser or parents.get(p["pid"]) == browser)
    }
    if not related:
        raise RuntimeError("Chrome audio service unavailable")
    return related


class NativeVoice:
    def __init__(self, emit, mode, transcriber, *, chrome_calls=False, chrome_target=None):
        self.emit, self.mode, self.transcriber = emit, mode, transcriber
        self.tap = self.output = self.reader = None
        self.dial_tap = None
        self.tab_rx = None
        self.dial_rate = None
        self.checking_output = self.output_audible = False
        self.checked_samples = 0
        self.uplink = queue.Queue(maxsize=750 if mode == "single" else 50)
        self.downlink = queue.Queue(maxsize=128)
        self.allowed = self.released = self.started = self.speaking = self.closed = False
        self.release_error = ""
        self.reply_deadline = None
        self.output_buffer = b""
        self.rendered_frames = 0
        self.transcript = bytearray()
        self.pids = []
        self.family = set()
        self.guard = None
        self.native = None
        self.chrome = chrome_calls and mode == "call"
        self.chrome_target = chrome_target
        self.call_control = None
        if mode == "call":
            self.call_control = chrome_control() if self.chrome else CallControl()
        # A request can be cancelled before its click receipt arrives.
        self.cancel_dial = False

    def audio(self, frame):
        if self.speaking or self.released or self.closed:
            return
        try:
            self.uplink.put_nowait(frame)
        except queue.Full:
            if self.mode == "call":
                try:
                    self.uplink.get_nowait()
                    self.uplink.put_nowait(frame)
                except (queue.Empty, queue.Full):
                    pass

    def render(self, data, frames, _time, _status):
        data[:] = bytes(len(data))
        if not self.allowed or self.speaking or (self.mode == "single" and not self.released):
            self.output_buffer = b""
            return
        if not self.started and self.mode == "call" and self.uplink.qsize() < 4:
            return
        while len(self.output_buffer) < len(data):
            try:
                packet = self.uplink.get_nowait()
            except queue.Empty:
                break
            samples = np.frombuffer(packet, dtype="<i2")
            self.rendered_frames += 1
            if not self.started and np.max(np.abs(samples.astype(np.int32)), initial=0) > 200:
                self.started = True
            self.output_buffer += np.repeat(samples, 6).tobytes()  # 3x rate and stereo
        n = min(len(data), len(self.output_buffer))
        data[:n] = self.output_buffer[:n]
        self.output_buffer = self.output_buffer[n:]

    def check_route(self):
        from process_input_check import check_process_inputs

        if not check_process_inputs(self.native, BLACKHOLE, self.pids)["ok"]:
            raise RuntimeError("ChatGPT call is not listening on BlackHole 2ch")
        device = self.native.uint(1, "dOut")
        if self.native.string(device, "uid ") == BLACKHOLE:
            raise RuntimeError("BlackHole 2ch cannot be the default output")

    def active_processes(self):
        bundles = CHROME_BUNDLES if self.chrome else APP_BUNDLES
        return [
            p
            for p in self.native.list_processes()
            if p.get("bundle_id") in bundles
            and p.get("input_running")
            and (not self.chrome or p["pid"] in self.family)
        ]

    async def resolve_browser(self):
        # The HAL occasionally returns an incomplete process list while Chrome
        # initializes. Only retry the read, before any device change or click.
        for attempt in range(3):
            try:
                return await asyncio.to_thread(
                    browser_family, self.call_control.directory, self.native.list_processes()
                )
            except (OSError, RuntimeError, ValueError, subprocess.SubprocessError) as exc:
                if attempt == 2:
                    print(f"Chrome audio process lookup failed: {type(exc).__name__}", flush=True)
                    return set()
                await asyncio.sleep(0.15)

    async def start(self):
        import sounddevice as sd
        from coreaudio_tap import Native
        from hal_output import output_index, verify_hal

        if not self.chrome or self.chrome_target is None:
            raise RuntimeError("Calls require the selected Chrome document")
        bound_request = True
        if self.chrome:
            evidence = (
                self.call_control.watch_offer() if bound_request else self.call_control.dial_offer()
            )
            if evidence.get("reason") == "input_update":
                await self.emit("error", "input_update")
                return
            offered = evidence.get("target")
            if not offered or (self.chrome_target is not None and offered != self.chrome_target):
                print("Chrome dial offer changed before setup", flush=True)
                await self.emit(
                    "error", "target_changed" if bound_request else chrome_unavailable()
                )
                return
            self.chrome_target = offered
        self.native = Native()
        if self.chrome:
            self.family = await self.resolve_browser()
            if not self.family:
                await self.emit("error", "target_changed")
                return
        processes = self.active_processes()
        if self.chrome:
            audio_processes = self.native.list_processes()
            if processes or any(
                p.get("bundle_id") in APP_BUNDLES and p.get("input_running")
                for p in audio_processes
            ):
                await self.emit("error", "请先结束 Mac 上已接通的通话")
                return
            if not self.call_control.supports_tab_audio():
                await self.emit("error", "input_update")
                return
            if bound_request:
                from tab_audio import Receiver

                try:
                    self.tab_rx = Receiver(
                        self.call_control.directory, self.call_control.lease, self.downlink
                    )
                except (ValueError, OSError):
                    await self.emit("error", "output_unavailable")
                    return
                self.call_control.per_tab = True
                print("Chrome isolated tab receiver ready", flush=True)
                from input_guard import InputGuard, RouteError

                if self.call_control.watch_offer().get("target") != self.chrome_target:
                    await self.emit("error", "target_changed")
                    return
                verify_hal(self.native, BLACKHOLE)
                self.guard = InputGuard(self.call_control.directory)
                try:
                    await self.guard.acquire(self.family, self.call_control.lease)
                except RouteError as exc:
                    await self.emit("error", str(exc))
                    return
                # The tab receives CoreAudio's change after macOS reports success.
                from window import snapshot

                deadline = time.monotonic() + 5.0
                while time.monotonic() < deadline:
                    if not self.guard.valid():
                        await self.emit("error", self.guard.failure or "input_changed")
                        return
                    seen = await snapshot(self.call_control.directory)
                    route = seen.get("audioRoute")
                    if seen.get("target") == self.chrome_target and route == "loopback":
                        print("Chrome saw temporary input", flush=True)
                        break
                    if route in ("unknown", "hidden", "unavailable", "unlabeled"):
                        # Device enumeration can be suspended for a background tab.
                        # Still require its actual process to use only the loopback.
                        await asyncio.sleep(0.9)
                        break
                    await asyncio.sleep(0.15)
                else:
                    await self.emit("error", "input_switch_failed")
                    return
                if (
                    not self.guard.valid()
                    or self.call_control.watch_offer().get("target") != self.chrome_target
                ):
                    await self.emit("error", "input_changed")
                    return
            dial = True
        else:
            # The native app has a distinct controller and no browser document.
            dial = not processes and self.call_control and self.call_control.ready()
        if dial:
            if (
                not self.chrome
                and self.native.string(self.native.uint(1, "dIn "), "uid ") != BLACKHOLE
            ):
                await self.emit("error", "请将 Mac 声音输入切到 BlackHole 2ch")
                return
            self.cancel_dial = True
            try:
                if self.chrome:
                    await self.call_control.send("dial", target=self.chrome_target)
                    if bound_request:
                        await self.emit("requested")
                else:
                    await self.call_control.send("dial")
            except (RuntimeError, OSError) as exc:
                await self.emit("error", "request_unconfirmed" if bound_request else str(exc))
                return
            deadline = time.monotonic() + 16
            mismatches = 0
            while time.monotonic() < deadline:
                if self.guard and not self.guard.valid():
                    await self.emit("error", self.guard.failure or "input_changed")
                    return
                processes = self.active_processes()
                if len(processes) == 1:
                    self.pids = [processes[0]["pid"]]
                    try:
                        self.check_route()
                    except RuntimeError:
                        if self.chrome:
                            mismatches += 1
                            if mismatches < 3:
                                await asyncio.sleep(0.15)
                                continue
                            await self.emit("error", "Select BlackHole 2ch in Chrome")
                            return
                    if (
                        self.tab_rx or processes[0].get("output_running")
                    ) and self.has_call_control():
                        break
                await asyncio.sleep(0.25)
        if (
            len(processes) != 1
            or (not self.tab_rx and not processes[0].get("output_running"))
            or not self.has_call_control()
        ):
            await self.emit(
                "error",
                "Chrome 未接通 WearDots" if self.chrome else "请先在 Mac 的 ChatGPT 接通 WearDots",
            )
            return
        self.pids = [processes[0]["pid"]]
        try:
            self.check_route()
        except RuntimeError:
            message = (
                "请将 Chrome 麦克风选为 BlackHole 2ch"
                if self.chrome
                else "请将 Mac 声音输入切到 BlackHole 2ch"
            )
            await self.emit("error", message)
            return
        verify_hal(self.native, BLACKHOLE)
        index = output_index(sd.query_devices(), sd.query_hostapis())
        sample_rate = 16000
        self.output = sd.RawOutputStream(
            device=index,
            channels=2,
            samplerate=HARDWARE_RATE,
            dtype="int16",
            blocksize=960,
            callback=self.render,
        )
        self.output.start()
        if not self.has_call_control():
            await self.emit("error", "target_changed")
            return
        self.allowed = True
        if self.tab_rx:
            self.tab_rx.started = True
        self.reader = asyncio.create_task(self.read_reply(sample_rate))
        await self.emit("connected")
        route = "Chrome" if self.chrome else "native"
        print(f"{route} Dot transport ready; mode={self.mode}", flush=True)

    def has_call_control(self):
        # A Chrome process alone cannot identify the document that was clicked.
        return not self.chrome or self.call_control.sees_control(self.chrome_target, "hangup")

    async def read_reply(self, sample_rate):
        resampler = av.AudioResampler(format="s16", layout="mono", rate=RATE)
        pending = bytearray()
        onset = deque(maxlen=2)  # 40 ms before the first loud frame, only on a verified call.
        last_voice = next_check = 0.0
        loop = asyncio.get_running_loop()
        receiver_since = loop.time()
        try:
            while not self.closed:
                now = loop.time()
                if now >= next_check:
                    # Fail closed on a broken tab stream. Never fall through to
                    # a different tab or the Mac's default system output.
                    if self.tab_rx and (
                        (not self.tab_rx.packets and now - receiver_since > 14)
                        or (self.tab_rx.recent and time.monotonic() - self.tab_rx.recent > 5)
                    ):
                        self.allowed = False
                        print("Chrome isolated stream unavailable", flush=True)
                        await self.emit("error", "output_unavailable")
                        return
                    if self.guard and not self.guard.valid():
                        self.allowed = False
                        await self.emit("error", self.guard.failure or "input_changed")
                        return
                    if not self.has_call_control():
                        self.allowed = False
                        await self.emit("error", "target_changed")
                        return
                    self.check_route()
                    next_check = now + 0.5
                try:
                    block = self.downlink.get_nowait()
                except queue.Empty:
                    # Some audio drivers stop sending blocks instead of delivering
                    # silence. The watch still waits for its playback head to drain.
                    if (
                        self.mode == "call"
                        and self.speaking
                        and now - last_voice >= CALL_TAIL_SECONDS
                    ):
                        await self.emit("listening")
                        self.started = self.speaking = False
                        pending.clear()
                        onset.clear()
                    await asyncio.sleep(0.008)
                    continue
                samples = np.frombuffer(block, dtype="<f4")
                if self.mode == "call":
                    # Soften peaks without amplifying the incoming voice.
                    magnitude = np.abs(samples)
                    softened = 0.72 + 0.18 * np.tanh((magnitude - 0.72) / 0.18)
                    samples = np.copysign(np.where(magnitude > 0.72, softened, magnitude), samples)
                frame = av.AudioFrame.from_ndarray(samples[None, :], format="flt", layout="mono")
                frame.sample_rate = sample_rate
                for out in resampler.resample(frame):
                    pending.extend(out.to_ndarray().astype("<i2", copy=False).tobytes())
                while len(pending) >= FRAME:
                    pcm = bytes(pending[:FRAME])
                    del pending[:FRAME]
                    samples = np.frombuffer(pcm, dtype="<i2").astype(np.float32)
                    if np.sqrt(np.mean(samples * samples)) > (150 if self.mode == "call" else 125):
                        last_voice = now
                        if not self.speaking:
                            self.speaking = True
                            while not self.uplink.empty():
                                try:
                                    self.uplink.get_nowait()
                                except queue.Empty:
                                    break
                            await self.emit("preparing" if self.mode == "single" else "speaking")
                            while onset:
                                await self.emit("audio", onset.popleft())
                    if self.speaking:
                        await self.emit("audio", pcm)
                    else:
                        onset.append(pcm)
                if self.speaking and now - last_voice > CALL_TAIL_SECONDS:
                    await self.emit("listening")
                    self.started = self.speaking = False
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            self.allowed = False
            print(f"Call audio stopped: {type(exc).__name__}", flush=True)
            await self.emit("error", "Mac 上的 WearDots 通话音频已中断")

    def _close_tab_receiver(self):
        if self.tab_rx:
            entry = self.tab_rx
            try:
                entry.close()
                print(
                    f"Chrome tab-only audio: source={entry.source} packets={entry.packets} voiced={entry.voiced} dropped={entry.dropped} trimmed={entry.trimmed}",
                    flush=True,
                )
            except OSError:
                print("Chrome tab receiver closed with an error", flush=True)
            self.tab_rx = None

    async def close(self):
        restored = True
        try:
            closed = await self._disconnect()
        finally:
            self._close_tab_receiver()
            if self.guard:
                restored = await self.guard.release()
                if not restored:
                    print("WearDots microphone recovery needs attention", flush=True)
        return closed if restored else False

    async def _disconnect(self):
        self.closed = True
        self.allowed = False
        if self.reader:
            self.reader.cancel()
            await asyncio.gather(self.reader, return_exceptions=True)
        # Stop ingress as soon as playback stops. During the browser's
        # hangup handshake there is no consumer left for trailing silence.
        self._close_tab_receiver()
        if self.output:
            self.output.abort()
            self.output.close()
            if self.chrome:
                print(f"Chrome watch uplink frames rendered: {self.rendered_frames}", flush=True)
        confirmed = True
        try:
            if self.cancel_dial:
                await self.call_control.send("hangup")
                deadline = time.monotonic() + 3
                while time.monotonic() < deadline:
                    confirmed = not self.active_processes() and (
                        not self.chrome
                        or self.call_control.sees_control(self.chrome_target, "dial")
                    )
                    if confirmed:
                        break
                    await asyncio.sleep(0.25)
                if not confirmed:
                    print("native Dot hangup not confirmed", flush=True)
                elif self.chrome:
                    # Chrome can play the hangup tone after releasing its microphone.
                    await asyncio.sleep(0.65)
                    print(f"Chrome Dot hangup confirmed; mode={self.mode}", flush=True)
        except (RuntimeError, OSError):
            confirmed = False
            print("Hangup unconfirmed", flush=True)
        return confirmed if self.chrome else None
