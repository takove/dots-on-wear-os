"""Translate Chrome native messaging to the gateway's local request protocol."""

import fcntl
import json
import re
import struct
import sys
import time
from capabilities import ACTIONS, TTL, fresh, identity, read_observation, same_document
from window import Window
from tab_audio import Sender

OUTPUT = sys.stdout.buffer if hasattr(sys.stdout, "buffer") else None
FRAME = struct.Struct("=I")
UUID = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
TARGET = re.compile(r"https://chatgpt\.com/dots/[a-zA-Z0-9~-]+")


def receive():
    header = sys.stdin.buffer.read(FRAME.size)
    if not header:
        return None
    (size,) = FRAME.unpack(header)
    if size > 1048576:
        raise ValueError("invalid Chrome message size")
    return json.loads(sys.stdin.buffer.read(size))


def send(message):
    body = json.dumps(message, ensure_ascii=False).encode()
    OUTPUT.write(FRAME.pack(len(body)) + body)
    OUTPUT.flush()


def write(path, message):
    temporary = path.with_suffix(".host-tmp")
    temporary.write_text(json.dumps(message, ensure_ascii=False))
    temporary.replace(path)


class Bridge:
    def __init__(self, directory, *, watch_only=False):
        self.directory = directory
        self.inbox = None  # No transcript database on the Mac.
        self.window = Window()
        self.audio = Sender(directory)
        self.ready = directory / "ready.json"
        self.lease_path = directory / "call.json"
        self.lease = self.load_lease()
        self.job = None
        self.previous_lease = None
        self.refresh_at = 0
        self.published = None
        self.newest = -1

    def load_lease(self):
        try:
            return json.loads(self.lease_path.read_text())
        except (OSError, ValueError):
            return None

    def set_lease(self, value):
        if value is None:
            self.lease_path.unlink(missing_ok=True)
        else:
            write(self.lease_path, value)
        self.lease = value

    def response(self, job, result):
        path = self.directory / (job["id"] + ".request")
        if path.exists():
            write(path.with_suffix(".response"), result)

    def publish(self, message, now):
        """Keep the legacy clock, but never re-date a reading on receipt."""
        if message.get("available") is not True:
            self.ready.unlink(missing_ok=True)
            self.refresh_at, self.published = 0, None
            self.newest = max(self.newest, now)
            return None
        sample = read_observation(message, now)
        if sample and sample["at"] <= self.newest:
            sample = None
        self.newest = sample["at"] if sample else max(self.newest, now)
        # Coalesce only equivalent readings. A changed fact, document or
        # downgrade to the old pulse must invalidate the previous one at once.
        signature = (identity(sample), sample["can"]) if sample else None
        if now >= self.refresh_at or signature != self.published:
            heartbeat = {"at": now}
            if sample:
                heartbeat["observation"] = sample
                if message.get("watchInput") is True:
                    heartbeat["watchInput"] = True
                    if message.get("tabAudio") is True:
                        heartbeat["tabAudio"] = True
            write(self.ready, heartbeat)
            self.refresh_at = min(now + 1, sample["at"] + TTL) if sample else now + 1
            self.published = signature
        return sample

    def poll(self, message):
        now = time.time()
        sample = self.publish(message, now)
        observed = message.get("observed")
        self.window.observe(sample, observed)

        if self.job:
            job = self.job
            result = message.get("result")
            if isinstance(result, dict) and result.get("id") == job["id"]:
                ok = result.get("ok") is True
                if ok and job["action"] != "text":
                    ok = result.get("effect") == "clicked" and same_document(result, job)
                partial = ok and job["action"] == "text" and result.get("partial") is True
                if job["action"] == "dial" and ok:
                    self.audio.start(job, self.lease)
                if job["action"] == "hangup" and ok:
                    self.audio.stop()
                    self.set_lease(None)
                elif job["action"] == "dial" and not ok:
                    self.set_lease(self.previous_lease)
                self.response(
                    job,
                    {
                        "ok": ok,
                        "partial": partial,
                        "submitted": partial and result.get("submitted") is True,
                        "preview": partial and result.get("preview") is True,
                        "reply": str(result.get("reply", ""))[:1800],
                        "message": str(result.get("message", ""))[:200],
                        **({"effect": "clicked"} if ok and job["action"] != "text" else {}),
                    },
                )
                if not partial:
                    self.job = None
            if now >= job["expires"] or not (self.directory / (job["id"] + ".request")).exists():
                self.job = None
        if self.job:
            return self.job
        for path in sorted(self.directory.glob("*.request"), key=lambda entry: entry.name):
            if not UUID.fullmatch(path.stem):
                continue
            response = path.with_suffix(".response")
            try:
                request = json.loads(path.read_text())
                action, lease, expires = request["action"], request["lease"], request["expires"]
                now = time.time()
                if not UUID.fullmatch(lease) or not now < expires <= now + 121:
                    continue
                prior = json.loads(response.read_text()) if response.exists() else None
            except (OSError, ValueError, KeyError, TypeError):
                continue
            job = dict(id=path.stem, action=action, expires=expires)
            if prior:
                if prior.get("partial"):
                    self.response(
                        job, {"ok": False, "message": "Chrome 连接中断，请查看 WearDots 对话"}
                    )
                continue
            if action == "hangup" and (not self.lease or self.lease["id"] != lease):
                self.response(job, {"ok": True})
                continue
            if not isinstance(action, str) or action not in ACTIONS:
                self.response(job, {"ok": False, "message": "未知操作"})
                continue
            # Admission applies only to new jobs. A pending cancellation waits
            # for the owner's end control, even during a UI transition.
            allowed = sample["can"][action] if sample and fresh(sample["at"], now) else None
            if action == "hangup" and allowed is not True:
                continue
            if allowed is not True:
                reason = "Capacidad desconocida" if allowed is None else "Operación bloqueada"
                self.response(job, {"ok": False, "message": reason})
                continue
            route = self.lease if action == "hangup" else request
            bound = action == "hangup" or "tabId" in route or "documentId" in route
            if bound and not same_document(route, sample):
                self.response(job, {"ok": False, "message": "Cambió el documento"})
                continue
            job.update(identity(sample))
            if action == "text":
                text = request.get("text")
                if not isinstance(text, str) or not text.strip() or len(text.encode()) > 1800:
                    self.response(job, {"ok": False, "message": "消息为空或过长"})
                    continue
                job["text"] = text
                if request.get("watch") is True:
                    job["watch"] = True
            elif action == "dial":
                if bound and request.get("watch") is True:
                    job["watch"] = True
                    if request.get("tabAudio") is True:
                        if message.get("tabAudio") is not True:
                            self.response(
                                job, {"ok": False, "message": "Revisa el audio de la pestaña"}
                            )
                            continue
                        job["tabAudio"] = True
                # Persist ownership before dispatch so a cancelled dial can still be ended.
                self.previous_lease = self.lease
                self.set_lease({"id": lease, "at": now, **identity(sample)})
            elif action == "hangup":
                job["dialedAt"] = self.lease["at"]
            self.response(job, {"ok": True, "partial": True})
            self.job = job
            return job
        return None


def run(directory):
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    with (directory / "host.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        bridge = Bridge(directory, watch_only=True)
        bridge.ready.unlink(missing_ok=True)
        local = bridge.window.serve(directory)
        try:
            send({"online": True})
            while (message := receive()) is not None:
                if message.get("watchPcm") is True:
                    bridge.audio.forward(message, bridge.lease)
                    continue
                send({"job": bridge.poll(message)})
        finally:
            bridge.audio.stop()
            bridge.ready.unlink(missing_ok=True)
            local.server_close()
            (directory / "weardots.sock").unlink(missing_ok=True)
