"""An authenticated watch may wait for one new, settled incoming bubble.

The browser host already owns the visible conversation. Nothing here writes chat
text to disk or talks to a sender. Only short-lived fingerprints survive a poll.
"""

import asyncio
import json
import hashlib
import re
import secrets
import time
from collections import deque
from aiohttp import web
from capabilities import document_tag
from window import snapshot


def key(row):
    return hashlib.sha256((("1" if row["me"] else "0") + row["text"]).encode("utf-8")).digest()


def boundary(old, new):
    """Find the last known tail in the visible window. Never guess across a gap."""
    if old == new:
        return len(new)
    if not old:
        return 0
    # Prefer a true append even for two identical consecutive messages.
    if len(new) > len(old) and new[: len(old)] == old:
        return len(old)
    for size in range(min(len(old), len(new)), 0, -1):
        for stop in range(len(new), size - 1, -1):
            if new[stop - size : stop] == old[-size:]:
                if size == 1 and len(old) > 1 and stop > 1 and stop != len(new):
                    continue
                return stop
    return None


class Changes:
    def __init__(self):
        self.target = None
        self.rows = ()
        self.last = 0.0
        self.recent = deque(maxlen=32)
        self.cursor = secrets.token_hex(16)
        self.recent.append(self.cursor)
        self.incoming = None
        self.when = 0.0
        self.candidate = None
        self.updated = 0.0
        self.anchor = ()

    def reset(self, target, rows, now):
        self.target, self.rows, self.last = target, rows, now
        self.candidate, self.incoming = None, None
        self.anchor = rows

    def observe(self, target, rows, now):
        if not rows:
            # An empty DOM is also observed when navigation starts.
            self.candidate = None
            return
        keys = tuple(key(r) for r in rows)
        if target != self.target or now - self.last > 1800 or not self.rows:
            self.reset(target, keys, now)
            return
        self.last = now
        if keys != self.rows:
            end = boundary(self.rows, keys)
            # Returning to the bottom after scrolling must not replay existing
            # messages. Retain the last known newest edge while reading history.
            newer = boundary(self.anchor, keys)
            older = boundary(keys, self.anchor)
            if newer is not None:
                end = newer
                self.anchor = keys
            elif older is not None:
                end = None
            elif self.rows == self.anchor:
                # A disjoint window, including a reload, is a quiet baseline.
                self.anchor = keys
            elif end is not None:
                # No overlap with the latest known edge. Never alert on history.
                end = None
            if self.candidate and self.candidate not in keys:
                if (
                    self.rows[-1] == self.candidate
                    and self.rows[:-1] == keys[:-1]
                    and not rows[-1]["me"]
                ):
                    self.candidate, self.updated = keys[-1], now
                    self.anchor = keys
                else:
                    self.candidate = None
            if end is not None and end < len(keys):
                for i in range(end, len(rows)):
                    if not rows[i]["me"]:
                        self.candidate, self.updated = keys[i], now
            self.rows = keys
        if self.candidate and self.candidate in keys and now - self.updated >= 3.0:
            self.incoming, self.when = self.candidate, now
            self.candidate = None
            self.cursor = secrets.token_hex(16)
            self.recent.append(self.cursor)
        if self.incoming not in keys:
            self.incoming = None

    def event(self, cursor, rows, now):
        if not cursor or cursor not in self.recent:
            return {"cursor": self.cursor}  # initial subscription, or gateway restarted
        if cursor == self.cursor:
            return None
        out = {"cursor": self.cursor}
        if self.incoming is not None and 0 <= now - self.when < 3600:
            for row in reversed(rows):
                if not row["me"] and key(row) == self.incoming:
                    out["text"] = row["text"]
                    break
        return out


class Incoming:
    """One watch, one authenticated long poll, no open TCP listening port on the watch."""

    def __init__(self, control):
        self.control = control
        self.changes = Changes()
        self.lock = asyncio.Lock()
        self.clients = 0
        self.stopped = asyncio.Event()

    async def current(self):
        sample = self.control.observation()
        if not sample:
            return None
        try:
            data = await snapshot(self.control.directory)
        except (ValueError, OSError, TimeoutError):
            return None
        if not data or data.get("target") != document_tag(sample):
            return None
        return data

    async def wait(self, request):
        cursor = request.headers.get("X-WearDots-Cursor", "")
        if cursor and not re.fullmatch("[0-9a-f]{32}", cursor):
            raise web.HTTPBadRequest()
        if self.clients >= 3:
            raise web.HTTPTooManyRequests()
        self.clients += 1
        try:
            deadline = time.monotonic() + 85
            while not self.stopped.is_set():
                if request.transport is None or request.transport.is_closing():
                    break
                async with self.lock:
                    data = await self.current()
                    now = time.monotonic()
                    if data and data.get("rows"):
                        rows = data["rows"]
                        self.changes.observe(data["target"], rows, now)
                        result = self.changes.event(cursor, rows, now)
                        if result is not None or now >= deadline:
                            payload = dict(state="ok", **(result or {"cursor": cursor}))
                            # A paired reader can cache the exact visible window that
                            # produced this reply. No history on heartbeats, on initial
                            # connect, after a reset, or for a client that didn't ask.
                            if (
                                payload.get("text")
                                and request.headers.get("X-WearDots-Cache") == "recent-v1"
                            ):
                                payload["rows"] = rows[-20:]
                            return web.json_response(
                                payload,
                                headers={"Cache-Control": "no-store"},
                                dumps=lambda value: json.dumps(
                                    value, ensure_ascii=False, separators=(",", ":")
                                ),
                            )
                    elif now >= deadline or not cursor:
                        return web.json_response(
                            {"state": "offline"}, headers={"Cache-Control": "no-store"}
                        )
                try:
                    await asyncio.wait_for(self.stopped.wait(), timeout=1.65)
                except TimeoutError:
                    pass
            return web.Response(status=204)
        finally:
            self.clients -= 1

    async def stop(self, app):
        self.stopped.set()

    def install(self, app):
        app.router.add_get("/watch/incoming", self.wait)
        app.on_shutdown.append(self.stop)
