"""Bound, memory-only audio from a single Chrome call over a short local socket."""

import asyncio
import base64
import os
from pathlib import Path
import queue
import re
import socket
import time

from capabilities import same_document

_ID = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
_TAG = {"rtc": b"R", "web": b"W"}
_SAMPLES = 512


def address(directory, lease):
    if not isinstance(lease, str) or not _ID.fullmatch(lease):
        raise ValueError("Invalid call")
    result = os.fspath(Path(directory) / ("rx-" + lease.replace("-", "")[:20]))
    if len(os.fsencode(result)) > 102:
        raise ValueError("Local path too long")
    return result


class Sender:
    """Only the native host owns this half. No call, no destination."""

    def __init__(self, directory):
        self.directory = directory
        self.route = None
        self.frames = None

    def stop(self):
        self.route = None
        if self.frames:
            self.frames.close()
            self.frames = None

    def start(self, job, lease):
        self.stop()
        if (
            job.get("action") != "dial"
            or job.get("watch") is not True
            or job.get("tabAudio") is not True
            or not lease
            or not same_document(job, lease)
        ):
            return
        try:
            self.route = (job.copy(), lease["id"], address(self.directory, lease["id"]))
            self.frames = socket.socket(socket.AF_UNIX, socket.SOCK_DGRAM)
            self.frames.setblocking(False)
        except (KeyError, ValueError, OSError):
            self.stop()

    def forward(self, item, lease):
        if not self.route or not lease or item.get("watchPcm") is not True:
            return False
        job, key, path = self.route
        blob = item.get("data")
        source = item.get("source")
        if (
            item.get("id") != job["id"]
            or not same_document(item, job)
            or lease.get("id") != key
            or not same_document(lease, job)
            or not isinstance(source, str)
            or source not in _TAG
            or not isinstance(blob, str)
            or len(blob) != 1368
        ):
            return False
        try:
            payload = base64.b64decode(blob, validate=True)
            if len(payload) != 2 * _SAMPLES:
                return False
            return self.frames.sendto(_TAG[source] + payload, path) == 1 + len(payload)
        except (ValueError, OSError):
            return False


class Receiver:
    """Use the gateway event loop. Never block the browser or queue old speech."""

    def __init__(self, directory, lease, destination):
        self.path = address(directory, lease)
        self.loop = asyncio.get_running_loop()
        self.packets = 0
        self.recent = None
        self.first = None
        self.voiced = 0
        self.dropped = 0
        self.started = False
        self.signal = False
        self.trimmed = 0
        self.source = "none"
        self.destination = destination
        self.channel = socket.socket(socket.AF_UNIX, socket.SOCK_DGRAM)
        self.channel.setblocking(False)
        try:
            self.channel.bind(self.path)
        except BaseException:
            self.channel.close()
            raise
        try:
            os.chmod(self.path, 0o600)
            self.loop.add_reader(self.channel.fileno(), self.receive)
        except BaseException:
            self.close()
            raise

    def receive(self):
        import numpy as np

        try:
            for _ in range(12):
                raw = self.channel.recv(2048)
                if len(raw) != 1025 or raw[:1] not in (b"R", b"W"):
                    continue
                now = time.monotonic()
                if not self.first:
                    self.first = now
                self.recent = now
                self.packets += 1
                self.source = "rtc" if raw[:1] == b"R" else "web"
                values = np.frombuffer(raw, dtype="<i2", offset=1).astype("<f4")
                peak = float(np.max(np.abs(values)))
                if peak > 450:
                    self.voiced += 1
                # Before the watch opens, trim the silent lead-in, keeping 64 ms
                # of context. A greeting gets its own bounded startup allowance.
                if not self.started and not self.signal:
                    while self.destination.qsize() > 2:
                        try:
                            self.destination.get_nowait()
                            self.trimmed += 1
                        except queue.Empty:
                            break
                if peak > 100:
                    self.signal = True
                limit = 22 if self.started else 38
                while self.destination.qsize() >= limit:
                    try:
                        self.destination.get_nowait()
                        self.dropped += 1
                    except queue.Empty:
                        break
                try:
                    self.destination.put_nowait((values / 32768.0).tobytes())
                except queue.Full:
                    self.dropped += 1
        except (BlockingIOError, InterruptedError):
            pass

    def close(self):
        if self.channel.fileno() < 0:
            return
        try:
            self.loop.remove_reader(self.channel.fileno())
        finally:
            self.channel.close()
            Path(self.path).unlink(missing_ok=True)
