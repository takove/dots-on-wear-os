"""Read-only, in-memory view of the exact tab observed by the native host."""

import asyncio
import json
import socketserver
import threading
import time
from pathlib import Path

from capabilities import document_tag, fresh


class Window:
    def __init__(self):
        self.current = None

    def observe(self, sample, observed):
        if not sample:
            self.current = None
            return
        tag = document_tag(sample)
        if self.current and self.current[0] != tag:
            self.current = None
        if not isinstance(observed, dict):
            return
        rows = observed.get("rows")
        if not isinstance(rows, list) or len(rows) > 20:
            self.current = None
            return
        safe = []
        for row in rows:
            if (
                not isinstance(row, list)
                or len(row) != 3
                or type(row[1]) is not bool
                or not isinstance(row[2], str)
            ):
                self.current = None
                return
            if row[2].strip():
                safe.append({"me": row[1], "text": row[2][:6000]})
        route = observed.get("audioRoute")
        if route not in (
            "missing",
            "present",
            "loopback",
            "unknown",
            "hidden",
            "unavailable",
            "unlabeled",
        ):
            route = "unknown"
        self.current = (tag, sample["at"], safe, route)

    def read(self):
        item = self.current
        if not item or not fresh(item[1], time.time()):
            return {}
        return {"target": item[0], "rows": item[2], "audioRoute": item[3]}

    def serve(self, directory):
        # The native host holds host.lock. No other host owns this socket.
        path = Path(directory) / "weardots.sock"
        path.unlink(missing_ok=True)
        window = self

        class Read(socketserver.BaseRequestHandler):
            def handle(self):
                self.request.settimeout(0.6)
                try:
                    self.request.sendall(json.dumps(window.read(), ensure_ascii=False).encode())
                except OSError:
                    pass

        server = socketserver.UnixStreamServer(str(path), Read)
        path.chmod(0o600)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        return server


async def snapshot(directory):
    async with asyncio.timeout(1):
        reader, writer = await asyncio.open_unix_connection(str(Path(directory) / "weardots.sock"))
        try:
            return json.loads(await reader.read())
        finally:
            writer.close()
            await writer.wait_closed()
