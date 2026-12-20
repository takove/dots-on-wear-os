"""Retry-safe Wear OS requests on top of the authenticated upstream watch API."""

import asyncio
from collections import OrderedDict
import hashlib
import json
from time import monotonic
from uuid import UUID

from aiohttp import web


def install(app, gateway, offer, audio_test):
    attempts = OrderedDict()
    lock = asyncio.Lock()
    last_session = None
    last_sequence = -1
    last_body = last_result = None

    async def readiness(request):
        if gateway.owner is not None:
            decision = {"state": "busy"}
        else:
            decision = offer()
        return web.json_response(
            {**decision, "test": audio_test}, headers={"Cache-Control": "no-store"}
        )

    @web.middleware
    async def reliable(request, handler):
        nonlocal last_session, last_sequence, last_body, last_result
        # The upstream authentication middleware runs first for every route.
        if request.method != "POST":
            return await handler(request)
        attempt = request.headers.get("X-WearDots-Dial")
        if request.path == "/watch/sessions" and attempt is not None:
            try:
                key = UUID(attempt)
            except ValueError:
                raise web.HTTPBadRequest()
            # An idempotency key identifies exactly one serialized intent. A
            # lost 201 may be replayed after Chrome has already changed state.
            intent = (
                tuple(request.headers.getall("X-WearDots-Target", [])),
                hashlib.sha256(await request.read()).digest(),
            )
            async with lock:
                now = monotonic()
                while attempts and next(iter(attempts.values()))[0] < now - 90:
                    attempts.popitem(last=False)
                if key in attempts:
                    _, session, original = attempts[key]
                    if session != getattr(gateway.owner, "id", None):
                        raise web.HTTPGone()
                    if intent != original:
                        raise web.HTTPConflict(text="Different call for this key")
                    return web.json_response({"id": session}, status=201)
                result = await handler(request)
                session = json.loads(result.body)["id"]
                attempts[key] = (now, session, intent)
                if len(attempts) > 128:
                    attempts.popitem(last=False)
                return result

        seq = request.headers.get("X-WearDots-Sequence")
        session = request.match_info.get("id")
        if seq is None or session is None or not request.path.startswith("/watch/sessions/"):
            return await handler(request)
        if not seq.isascii() or not seq.isdecimal() or len(seq) > 12:
            raise web.HTTPBadRequest()
        sequence = int(seq)
        async with lock:
            if session != getattr(gateway.owner, "id", None):
                raise web.HTTPNotFound()
            if session != last_session:
                last_session, last_sequence = session, -1
                last_body = last_result = None
            digest = hashlib.sha256(await request.read()).digest()
            if sequence == last_sequence and digest == last_body and last_result is not None:
                return web.Response(body=last_result, content_type="application/json")
            if sequence != last_sequence + 1:
                raise web.HTTPConflict(text="Invalid audio sequence")
            result = await handler(request)
            last_sequence, last_body, last_result = sequence, digest, result.body
            return result

    app.middlewares.append(reliable)
    app.router.add_get("/watch/readiness", readiness)
