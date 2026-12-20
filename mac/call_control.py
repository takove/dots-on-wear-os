"""Local request channel to WearDots's browser or native controller."""

import asyncio
import json
import os
import time
import uuid
from pathlib import Path
from capabilities import (
    dial_offer,
    dial_target,
    document_tag,
    fresh,
    identity,
    read_observation,
    same_document,
)


def chrome_control():
    directory = os.environ.get("WEARDOTS_CONTROL")
    return CallControl(
        directory or Path.home() / "Library/Application Support/WearDots Chrome Call Helper"
    )


def chrome_unavailable():
    if os.environ.get("WEARDOTS_CONTROL"):
        return "请打开 Chrome，并保留一个 WearDots 对话标签页"
    return "请打开 Mac 上的 WearDots 通话助手"


def validation_needed(directory, snapshot):
    # This installation has already moved to isolated tab audio. Do not
    # quietly return to sharing all Chrome sound if the extension regresses.
    return snapshot.get("watchInput") is not True or (
        snapshot.get("tabAudio") is not True and (directory / "isolated-calls").exists()
    )


class CallControl:
    per_tab = False

    def __init__(self, directory=None):
        self.directory = (
            Path(directory)
            if directory is not None
            else Path.home() / "Library/Application Support/WearDots Call Helper"
        )
        self.lease = str(uuid.uuid4())

    def _heartbeat(self):
        try:
            data = json.loads((self.directory / "ready.json").read_text())
            if isinstance(data, dict) and fresh(data.get("at"), time.time()):
                return data
        except (OSError, ValueError):
            pass
        return {}

    def ready(self):
        """Compatibility heartbeat. Does not authorize any operation."""
        return bool(self._heartbeat())

    def observation(self):
        return read_observation(self._heartbeat(), time.time())

    def capability(self, action):
        sample = self.observation()
        return sample["can"].get(action) if sample else None

    def dial_offer(self):
        return dial_offer(self._heartbeat(), time.time())

    def watch_offer(self):
        snapshot = self._heartbeat()
        offer = dial_offer(snapshot, time.time())
        if offer.get("target") and validation_needed(self.directory, snapshot):
            return {"state": "chrome", "reason": "input_update"}
        return offer

    def supports_tab_audio(self):
        pulse = self._heartbeat()
        return pulse.get("tabAudio") is True and pulse.get("watchInput") is True

    def sees_control(self, target, action):
        sample = self.observation()
        if not sample or document_tag(sample) != target or sample["can"].get(action) is not True:
            return False
        if action != "hangup":
            return True
        # A control in the right document may already belong to another caller.
        try:
            owner = json.loads((self.directory / "call.json").read_text())
        except (OSError, ValueError):
            return False
        return (
            isinstance(owner, dict)
            and owner.get("id") == self.lease
            and same_document(owner, sample)
        )

    async def send(
        self,
        action,
        timeout=8,
        *,
        text=None,
        on_update=None,
        on_preview=None,
        on_submitted=None,
        target=None,
    ):
        key = str(uuid.uuid4())
        draft = self.directory / (key + ".tmp")
        request = draft.with_suffix(".request")
        response = draft.with_suffix(".response")
        deadline = time.time() + timeout
        previous = None
        try:
            fd = os.open(draft, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
            with os.fdopen(fd, "w") as output:
                payload = {"action": action, "lease": self.lease, "expires": deadline}
                # Bind a new intent to the document seen by this client. Native
                # controllers and legacy heartbeats have no such observation.
                sample = self.observation() if action in ("text", "dial") else None
                if action == "text" and target is not None:
                    if (
                        not sample
                        or sample["can"]["text"] is not True
                        or document_tag(sample) != target
                    ):
                        raise RuntimeError("Cambió el destino del mensaje")
                    payload["watch"] = True
                elif target is not None and (action != "dial" or dial_target(sample) != target):
                    raise RuntimeError("Cambió el control de llamada")
                elif action == "dial" and target is not None:
                    payload["watch"] = True
                    if self.per_tab:
                        if not self.supports_tab_audio():
                            raise RuntimeError("Cambió el enlace de audio")
                        payload["tabAudio"] = True
                if sample:
                    payload.update(identity(sample))
                if text is not None:
                    payload["text"] = text
                json.dump(payload, output, ensure_ascii=False)
            draft.replace(request)
            while time.time() < deadline:
                try:
                    result = json.loads(response.read_text())
                except FileNotFoundError:
                    await asyncio.sleep(0.1)
                    continue
                if not result.get("ok"):
                    raise RuntimeError(result.get("message") or "WearDots 通话助手无法操作")
                if on_submitted and (result.get("submitted") is True or result.get("reply")):
                    await on_submitted()
                    on_submitted = None
                if result.get("partial"):
                    update = result.get("reply")
                    preview = result.get("preview") is True
                    callback = on_preview if preview else on_update
                    if callback and isinstance(update, str) and (update, preview) != previous:
                        previous = (update, preview)
                        await callback(update)
                    await asyncio.sleep(0.1)
                    continue
                if action == "dial" and target is not None and result.get("effect") != "clicked":
                    raise RuntimeError("Falta el recibo de la solicitud")
                return result.get("reply")
            raise RuntimeError("WearDots 通话助手未及时响应")
        finally:
            for path in (draft, request, response):
                path.unlink(missing_ok=True)
