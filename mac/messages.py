"""Explicit watch drafts. Never resend an unconfirmed submission."""

import asyncio
import hashlib
import json
import re
import sqlite3
import time
from contextlib import closing

from aiohttp import web
from capabilities import document_tag
from window import snapshot


def reply(**fields):
    return web.json_response(fields, headers={"Cache-Control": "no-store"})


class Messages:
    def __init__(self, control, gateway, website=None):
        self.control = control
        self.gateway = gateway
        self.website = website
        self.db = control.directory / "watch-receipts.db"
        self.pending = None
        with closing(sqlite3.connect(self.db)) as db, db:
            db.execute(
                "CREATE TABLE IF NOT EXISTS receipts(id TEXT PRIMARY KEY, hash TEXT, state TEXT, at INTEGER)"
            )
            db.execute("UPDATE receipts SET state='unknown' WHERE state='sending'")

    def busy(self):
        return self.pending is not None or self.gateway.owner is not None

    async def history(self, request):
        sample = self.control.observation()
        if not sample:
            return reply(state="offline")
        try:
            data = await snapshot(self.control.directory)
        except (ValueError, OSError):
            return reply(state="offline")
        if data.get("target") != document_tag(sample):
            return reply(state="refresh")
        digest = hashlib.sha256(
            json.dumps(
                [data["target"], data["rows"]], ensure_ascii=False, separators=(",", ":")
            ).encode()
        ).hexdigest()
        fields = dict(
            state="ok",
            target=data["target"],
            version=digest,
            writable=not self.busy() and sample["can"]["text"] is True,
        )
        if request.headers.get("X-WearDots-History") != digest:
            fields["rows"] = data["rows"]
            # Only a paired watch viewing this Dot gets its browser shortcut. The
            # link contains no session, redirect, fragment, query or account token.
            if self.website and re.fullmatch(
                r"https://chatgpt[.]com/dots/[a-zA-Z0-9~-]{1,160}", self.website
            ):
                fields["website"] = self.website
        return reply(**fields)

    def receipt(self, key):
        with closing(sqlite3.connect(self.db)) as db:
            return db.execute("SELECT hash, state FROM receipts WHERE id=?", (key,)).fetchone()

    async def status(self, request):
        row = self.receipt(request.match_info["key"])
        return reply(state=row[1] if row else "unknown")

    async def submit(self, request):
        if request.content_type != "application/json":
            raise web.HTTPBadRequest()
        try:
            data = await request.json()
            key, text, target = data["id"], data["text"], data["target"]
            if (
                not isinstance(text, str)
                or not text.strip()
                or text != text.strip()
                or len(text.encode()) > 1800
                or not re.fullmatch("[0-9a-f-]{36}", key)
                or not re.fullmatch("[a-f0-9]{64}", target)
            ):
                raise ValueError()
        except (ValueError, KeyError, TypeError):
            raise web.HTTPBadRequest()
        digest = hashlib.sha256((target + key + text).encode()).hexdigest()
        prior = self.receipt(key)
        if prior:
            return reply(state=prior[1] if prior[0] == digest else "conflict")
        sample = self.control.observation()
        if not sample or document_tag(sample) != target:
            return reply(state="changed")
        if self.busy() or sample["can"]["text"] is not True:
            return reply(state="blocked")
        # Commit before reaching Chrome, including across a gateway restart.
        now = int(time.time())
        with closing(sqlite3.connect(self.db)) as db, db:
            db.execute("DELETE FROM receipts WHERE at < ?", (now - 7 * 86400,))
            db.execute("INSERT INTO receipts VALUES(?,?,'sending',?)", (key, digest, now))
        self.pending = asyncio.create_task(self.deliver(key, text, target))
        return reply(state="sending")

    async def deliver(self, key, text, target):
        state = "unknown"
        try:
            await self.control.send("text", timeout=12, text=text, target=target)
            state = "sent"
        except (RuntimeError, ValueError, OSError):
            pass
        finally:
            self.pending = None
            with closing(sqlite3.connect(self.db)) as db, db:
                db.execute("UPDATE receipts SET state=? WHERE id=?", (state, key))

    async def stop(self, app):
        if self.pending:
            self.pending.cancel()
            await asyncio.gather(self.pending, return_exceptions=True)

    def install(self, app):
        from incoming import Incoming

        Incoming(self.control).install(app)
        app.router.add_get("/watch/chat", self.history)
        app.router.add_post("/watch/chat", self.submit)
        app.router.add_get("/watch/chat/{key}", self.status)
        app.on_cleanup.append(self.stop)
