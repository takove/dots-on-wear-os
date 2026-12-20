import asyncio
import json
import os
from pathlib import Path
import tempfile
import time
import unittest
import uuid
from unittest.mock import AsyncMock, patch

from aiohttp.test_utils import TestClient, TestServer
from bridge import make_watch_app
from capabilities import document_tag
from window import Window


class Watch(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.d = Path(temp.name)
        env = patch.dict(os.environ, {"WEARDOTS_CONTROL": str(self.d)})
        env.start()
        self.addCleanup(env.stop)
        self.sample = dict(
            v=1,
            tabId=1,
            documentId="a",
            at=time.time(),
            can=dict(dial=True, text=True, hangup=False),
        )
        self.heartbeat()
        self.tag = document_tag(self.sample)
        self.token = uuid.uuid4().hex
        self.headers = {"Authorization": "Bearer " + self.token}
        self.website = "https://chatgpt.com/dots/mock-abc~1"
        app, self.gateway = make_watch_app(self.token, website=self.website)
        self.client = TestClient(TestServer(app))
        await self.client.start_server()
        self.addAsyncCleanup(self.client.close)
        self.payload = {"id": str(uuid.uuid4()), "text": "Hola", "target": self.tag}

    def heartbeat(self):
        (self.d / "ready.json").write_text(
            json.dumps(dict(at=time.time(), observation=self.sample, watchInput=True))
        )

    async def test_wear_uses_no_legacy_message_queue(self):
        from chrome_host import Bridge

        host = Bridge(self.d, watch_only=True)
        host.poll(
            dict(
                available=True,
                observation=self.sample,
                watchInput=True,
                observed={"rows": [["id", False, "solo en memoria"]]},
            )
        )
        self.assertEqual(host.window.read()["rows"][0]["text"], "solo en memoria")
        self.assertFalse((self.d / "watch-inbox.sqlite3").exists())
        self.assertNotIn("solo en memoria", (self.d / "ready.json").read_text())

    async def test_old_extension_can_read_but_cannot_dial_with_the_wrong_microphone(self):
        (self.d / "ready.json").write_text(
            json.dumps(dict(at=time.time(), observation=self.sample))
        )
        status = await (await self.client.get("/watch/readiness", headers=self.headers)).json()
        self.assertEqual(status, dict(state="chrome", reason="input_update", test=False))
        result = await self.client.post(
            "/watch/sessions", headers=self.headers, json={"mode": "call"}
        )
        self.assertEqual(result.status, 412)
        win = Window()
        win.observe(self.sample, {"rows": [["id", False, "respuesta"]]})
        with patch("messages.snapshot", new=AsyncMock(return_value=win.read())):
            chat = await (await self.client.get("/watch/chat", headers=self.headers)).json()
            self.assertTrue(chat["writable"])

    async def test_history(self):
        self.assertEqual((await self.client.get("/watch/chat")).status, 401)
        self.assertEqual((await self.client.post("/watch/chat", json=self.payload)).status, 401)
        win = Window()
        win.observe(
            self.sample, {"rows": [["private-id", True, "hola"], ["id", False, "respuesta"]]}
        )
        self.assertEqual(win.read()["rows"][1], {"me": False, "text": "respuesta"})
        with patch("messages.snapshot", new=AsyncMock(return_value=win.read())):
            response = await self.client.get("/watch/chat", headers=self.headers)
            result = await response.json()
            self.assertTrue(result["writable"])
            self.assertEqual(result["website"], self.website)
            same = await self.client.get(
                "/watch/chat", headers={**self.headers, "X-WearDots-History": result["version"]}
            )
            unchanged = await same.json()
            self.assertNotIn("rows", unchanged)
            self.assertNotIn("website", unchanged)
            self.assertEqual(unchanged["target"], result["target"])
            self.assertTrue(unchanged["writable"])
            self.assertNotIn("private-id", str(result))
            self.assertEqual(response.headers["Cache-Control"], "no-store")
        win.observe({**self.sample, "documentId": "b"}, None)
        self.assertEqual(win.read(), {})

    async def test_invalid_browser_destination_not_exposed(self):
        from messages import Messages
        from call_control import chrome_control
        from types import SimpleNamespace

        win = Window()
        win.observe(self.sample, {"rows": [["id", False, "respuesta"]]})
        with patch("messages.snapshot", new=AsyncMock(return_value=win.read())):
            for url in (
                "https://chatgpt.com.example/dots/demo",
                "https://chatgpt.com/dots/demo?key=value",
                "https://chatgpt.com/dots/demo#extra",
                "https://chatgpt.com/dots/../login",
                "http://chatgpt.com/dots/demo",
                None,
            ):
                result = await Messages(chrome_control(), self.gateway, url).history(
                    SimpleNamespace(headers={})
                )
                self.assertNotIn("website", json.loads(result.body))

    async def post(self, **kw):
        response = await self.client.post(
            "/watch/chat", json={**self.payload, **kw}, headers=self.headers
        )
        if response.status != 200:
            return response.status
        return (await response.json())["state"]

    async def test_single_send(self):
        with (
            patch("messages.snapshot"),
            patch("call_control.CallControl.send", new=AsyncMock()) as send,
        ):
            self.assertEqual(await self.post(), "sending")
            await asyncio.sleep(0)
            self.assertEqual(await self.post(), "sent")
            self.assertEqual(await self.post(text="otro"), "conflict")
            send.assert_awaited_once()
            receipt = await self.client.get(
                "/watch/chat/" + self.payload["id"], headers=self.headers
            )
            self.assertEqual((await receipt.json())["state"], "sent")

    async def test_lost_ack(self):
        with patch(
            "call_control.CallControl.send", new=AsyncMock(side_effect=RuntimeError())
        ) as send:
            self.assertEqual(await self.post(), "sending")
            await asyncio.sleep(0)
            self.assertEqual(await self.post(), "unknown")
            self.assertEqual(send.await_count, 1)

    async def test_blocked(self):
        with patch("call_control.CallControl.send", new=AsyncMock()) as send:
            self.assertEqual(await self.post(target="a" * 64), "changed")
            self.assertEqual(await self.post(text="   "), 400)
            self.assertEqual(await self.post(text="á" * 905), 400)
            self.gateway.owner = object()
            self.assertEqual(await self.post(), "blocked")
            self.gateway.owner = None
            self.sample["can"]["text"] = False
            self.heartbeat()
            self.assertEqual(await self.post(), "blocked")
            send.assert_not_called()

    async def test_call_offer(self):
        resp = await self.client.get("/watch/readiness", headers=self.headers)
        self.assertEqual((await resp.json())["target"], self.tag)
        resp = await self.client.post(
            "/watch/sessions",
            json={"mode": "call"},
            headers={**self.headers, "X-WearDots-Target": "0" * 64},
        )
        self.assertEqual(resp.status, 412)
        self.assertIsNone(self.gateway.owner)
