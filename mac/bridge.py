"""The paired watch can use chat without access to the audio devices."""

import asyncio
from functools import partial
import os
import struct
import sys
from aiohttp import web


class AudioProbe:
    """Return silence through the real audio path. Retain only frame counts and peak."""

    def __init__(self, emit, mode):
        self.emit = emit
        self.frames = 0
        self.peak = 0
        self.tone = None

    async def start(self):
        await self.emit("fixture")
        await self.emit("connected")

    def audio(self, frame):
        self.frames += 1
        self.peak = max(self.peak, *(abs(s[0]) for s in struct.iter_unpack("<h", frame)))
        if self.frames >= 15 and self.tone is None:
            self.tone = asyncio.create_task(self.play())

    async def play(self):
        await self.emit("speaking")
        for _ in range(20):
            await self.emit("audio", bytes(640))
            await asyncio.sleep(0.02)
        await self.emit("listening")
        print("Audio probe sent 20 silent PCM frames", flush=True)

    async def close(self):
        if self.tone:
            self.tone.cancel()
            await asyncio.gather(self.tone, return_exceptions=True)
        print(f"Audio probe closed: {self.frames} uplink frames, peak {self.peak}", flush=True)


def make_watch_app(token, *, audio_test=False, website=None, calls=True):
    """Compose the actual watch routes without certificates, listeners or a live session."""
    from watch_http import make_app
    from call_control import chrome_control
    from gateway import VoiceGateway
    from reliable_calls import install

    def backend(emit, mode, *, target=None):
        if mode != "call":
            raise web.HTTPBadRequest()
        if audio_test:
            return AudioProbe(emit, mode)
        from native_voice import NativeVoice

        return NativeVoice(emit, mode, sys.executable, chrome_calls=True, chrome_target=target)

    offer = (
        (lambda: {"state": "ready", "target": "test"})
        if audio_test
        else chrome_control().watch_offer
    )

    if not calls:
        offer = lambda: {"state": "chrome", "reason": "audio_off"}
    messages = None

    def bind_call(request):
        if messages and messages.busy():
            raise web.HTTPConflict()
        # Require the exact browser document the watch verified.
        current = offer()
        target = current.get("target")
        expected = request.headers.getall("X-WearDots-Target", [])
        if not calls or not target or expected != [target]:
            raise web.HTTPPreconditionFailed()
        return partial(backend, target=target)

    gateway = VoiceGateway(backend)
    app = make_app(gateway, token, bind_call=bind_call)
    install(app, gateway, offer, audio_test)
    if not audio_test and os.environ.get("WEARDOTS_CONTROL"):
        from messages import Messages

        messages = Messages(chrome_control(), gateway, website=website)
        messages.install(app)
    return app, gateway
