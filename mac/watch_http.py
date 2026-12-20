"""Authenticated Wear OS call transport with a short disconnect timeout."""

import asyncio
import base64
from collections import deque
import hmac
import secrets
from time import monotonic

from aiohttp import web

from gateway import diagnostic

FRAME = 640
MAX_RECORDING = 750 * FRAME
LEASE_SECONDS = 12


class WatchSession:
    def __init__(self, gateway, mode, factory=None):
        self.id = secrets.token_urlsafe(24)
        self.gateway = gateway
        self.mode = mode
        self.events = []
        self.output = bytearray()
        self.last_seen = monotonic()
        self.failed = False
        self.backend = (factory or gateway.factory)(self.emit, mode)
        self.opening = asyncio.create_task(self.start())
        self.finishing = None

    async def emit(self, event, data=None):
        if event == "audio":
            self.output.extend(data)
            if len(self.output) > MAX_RECORDING:
                del self.output[:-MAX_RECORDING]
        elif len(self.events) < 256:
            if event == "error":
                self.failed = True
            self.events.append(event if data is None else f"{event}:{data}")

    async def start(self):
        try:
            await asyncio.wait_for(self.backend.start(), 38)
        except Exception as exc:
            diagnostic("watch_http_start_failed", reason=type(exc).__name__)
            await self.emit("error", "call_unavailable")

    async def close(self):
        tasks = [task for task in (self.opening, self.finishing) if task]
        for task in tasks:
            task.cancel()
        try:
            await asyncio.gather(*tasks, return_exceptions=True)
            return await self.backend.close()
        finally:
            if self.gateway.owner is self:
                self.gateway.owner = None


def make_app(gateway, token, *, bind_call=None):
    session = None
    # A retry must not turn an unconfirmed close into a reassuring 404. Keep
    # only recent ambiguous identifiers in RAM, including closes by expiry.
    uncertain = deque(maxlen=128)
    authorization = ("Bearer " + token).encode()

    @web.middleware
    async def authenticate(request, handler):
        headers = request.headers.getall("Authorization", [])
        if (
            request.headers.get("Origin")
            or len(headers) != 1
            or not hmac.compare_digest(headers[0].encode(), authorization)
        ):
            raise web.HTTPUnauthorized()
        return await handler(request)

    async def health(request):
        return web.json_response({"connected": True})

    async def start(request):
        nonlocal session
        try:
            mode = (await request.json())["mode"]
        except (ValueError, KeyError, TypeError):
            raise web.HTTPBadRequest()
        if mode != "call":
            raise web.HTTPBadRequest()
        if gateway.owner is not None:
            raise web.HTTPConflict()
        # Admission and reservation run without an await between them. This hook
        # is deliberately below authentication, retry lookup and the busy check.
        factory = bind_call(request) if mode == "call" and bind_call else None
        session = WatchSession(gateway, mode, factory)
        gateway.owner = session
        diagnostic("watch_http_voice_start", mode=mode)
        return web.json_response({"id": session.id}, status=201)

    def active(request):
        if session is None or request.match_info["id"] != session.id:
            raise web.HTTPNotFound()
        return session

    async def exchange(request):
        current = active(request)
        data = await request.read()
        if current is not session:
            raise web.HTTPNotFound()
        if len(data) % FRAME or len(data) > 25 * FRAME or request.query:
            raise web.HTTPBadRequest()
        current.last_seen = monotonic()
        for offset in range(0, len(data), FRAME):
            current.backend.audio(data[offset : offset + FRAME])
        events, current.events = current.events, []
        audio = [base64.b64encode(current.output).decode("ascii")] if current.output else []
        current.output.clear()
        return web.json_response({"events": events, "audio": audio})

    async def close_session():
        nonlocal session
        current, session = session, None
        if current:
            uncertain.append(current.id)
            if await current.close() is not False:
                uncertain.remove(current.id)

    async def stop(request):
        key = request.match_info["id"]
        if key in uncertain:
            return web.Response(status=202)
        active(request)
        await close_session()
        return web.Response(status=202 if key in uncertain else 204)

    async def lifetime(app):
        async def expire():
            while True:
                await asyncio.sleep(1)
                if session and monotonic() - session.last_seen > LEASE_SECONDS:
                    await close_session()

        reaper = asyncio.create_task(expire())
        yield
        reaper.cancel()
        await asyncio.gather(reaper, return_exceptions=True)
        await close_session()

    app = web.Application(middlewares=[authenticate], client_max_size=MAX_RECORDING + 1)
    app.cleanup_ctx.append(lifetime)
    app.router.add_get("/watch/health", health)
    app.router.add_post("/watch/sessions", start)
    app.router.add_post("/watch/sessions/{id}", exchange)
    app.router.add_delete("/watch/sessions/{id}", stop)
    return app
