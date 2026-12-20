import asyncio
from types import SimpleNamespace
import unittest
from unittest.mock import patch, AsyncMock
from aiohttp.test_utils import TestClient, TestServer
from incoming import Changes, Incoming
from capabilities import document_tag
from watch_http import make_app


def rows(*values):
    return [dict(me=v.startswith(">"), text=v.lstrip(">")) for v in values]


class TestChanges(unittest.TestCase):
    def setUp(self):
        self.state = Changes()
        self.base = rows(">start", "before")
        self.state.observe("A", self.base, 0.0)
        self.id = self.state.cursor

    def process(self, r, t=5.0, target="A"):
        self.state.observe(target, r, t)
        self.state.observe(target, r, t + 3.1)
        return self.state.event(self.id, r, t + 3.1)

    def test_initial(self):
        self.assertEqual(self.state.event("", self.base, 0), {"cursor": self.id})
        self.assertIsNone(self.process(self.base))

    def test_only_sent(self):
        self.assertIsNone(self.process(self.base + rows(">sender")))

    def test_new_and_ack(self):
        r = self.base + rows(">one", "Hola")
        result = self.process(r)
        self.assertEqual(result["text"], "Hola")
        self.assertEqual(result, self.state.event(self.id, r, 15))
        self.assertIsNone(self.state.event(result["cursor"], r, 15))

    def test_rolling(self):
        self.assertEqual(self.process(rows("before", "new"))["text"], "new")

    def test_outgoing_added_after(self):
        self.assertEqual(self.process(self.base + rows("answer", ">sent"))["text"], "answer")

    def test_duplicate_text(self):
        self.assertEqual(self.process(self.base + rows("before"))["text"], "before")

    def test_target_changed(self):
        self.assertIsNone(self.process(self.base + rows("not sent"), target="B"))

    def test_reload_trim(self):
        self.assertIsNone(self.process(rows("new history", "old", "before")))

    def test_disjoint(self):
        self.assertIsNone(self.process(rows("previous", "page")))

    def test_burst(self):
        self.assertEqual(self.process(self.base + rows("hello", "world"))["text"], "world")

    def test_streaming(self):
        self.state.observe("A", self.base + rows("p"), 1.0)
        self.state.observe("A", self.base + rows("pa"), 2.0)
        self.assertIsNone(self.state.event(self.id, self.base, 2.0))
        r = self.base + rows("parte")
        self.assertEqual(self.process(r)["text"], "parte")
        self.id = self.state.cursor
        self.assertIsNone(self.process(self.base + rows("parte editada"), 10.0))

    def test_no_repeat_on_short_outage(self):
        self.state.observe("A", [], 15.0)
        self.assertIsNone(self.process(self.base, 21.0))

    def test_age(self):
        self.assertIsNone(self.process(self.base + rows("old"), 3600.0))

    def test_no_gap(self):
        r = self.base + rows("new")
        self.assertEqual(self.process(r)["text"], "new")
        invalid = self.state.event("0" * 32, r, 15)
        self.assertNotIn("text", invalid)

    def test_departure(self):
        r = self.base + rows("new")
        self.process(r)
        self.state.observe("A", self.base, 10.0)
        self.assertNotIn("text", self.state.event(self.id, self.base, 10.0))

    def test_no_replay_returning_to_latest(self):
        self.state.observe("A", rows("past", ">start"), 5.0)
        self.assertIsNone(self.process(self.base, 10.0))

    def test_only_new_since_scroll(self):
        self.state.observe("A", rows(">start"), 5.0)
        self.assertEqual(self.process(self.base + rows("latest"), 10.0)["text"], "latest")

    def test_no_receive_history(self):
        self.state.observe("A", rows("early", "old", ">start"), 5.0)
        self.state.observe("A", rows("ancient", "early"), 8.0)
        self.assertIsNone(self.process(rows("early", "old", ">start"), 10.0))
        self.assertIsNone(self.process(self.base, 15.0))

    def test_drop_candidate_on_change(self):
        self.state.observe("A", self.base + rows("partial"), 5.0)
        self.assertIsNone(self.process(self.base, 6.0))

    def test_no_baseline_on_empty(self):
        c = Changes()
        c.observe("A", [], 0)
        c.observe("A", self.base, 4)
        self.assertIsNone(c.candidate)


class Web(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.sample = dict(tabId=4, documentId="doc")
        self.control = SimpleNamespace(observation=lambda: self.sample, directory=None)
        self.server = Incoming(self.control)
        self.app = make_app(SimpleNamespace(), "test-never-valid-in-production")
        self.headers = {"Authorization": "Bearer test-never-valid-in-production"}
        self.server.install(self.app)
        self.client = TestClient(TestServer(self.app))
        await self.client.start_server()
        self.addAsyncCleanup(self.client.close)

    async def test_auth(self):
        self.assertEqual((await self.client.get("/watch/incoming")).status, 401)
        self.assertEqual(
            (
                await self.client.get(
                    "/watch/incoming", headers={**self.headers, "X-WearDots-Cursor": "bad"}
                )
            ).status,
            400,
        )

    async def test_initial_bare(self):
        with patch(
            "incoming.snapshot",
            new=AsyncMock(
                return_value={
                    "target": document_tag(self.sample),
                    "rows": rows(">question", "private"),
                }
            ),
        ):
            response = await self.client.get("/watch/incoming", headers=self.headers)
            self.assertEqual(response.headers["Cache-Control"], "no-store")
            data = await response.json()
            self.assertEqual(data["state"], "ok")
            self.assertEqual(len(data["cursor"]), 32)
            self.assertNotIn("private", str(data))

    async def test_mismatch(self):
        with patch(
            "incoming.snapshot",
            new=AsyncMock(return_value={"target": "foreign", "rows": rows(">question", "private")}),
        ):
            response = await self.client.get("/watch/incoming", headers=self.headers)
            self.assertEqual(await response.json(), {"state": "offline"})

    async def test_wait(self):
        data = {"target": document_tag(self.sample), "rows": rows("existing")}
        with patch("incoming.snapshot", new=AsyncMock(return_value=data)):
            cursor = (
                await (await self.client.get("/watch/incoming", headers=self.headers)).json()
            )["cursor"]
            data["rows"].append(rows("nuevo")[0])
            async with asyncio.timeout(9):
                r = await self.client.get(
                    "/watch/incoming", headers={**self.headers, "X-WearDots-Cursor": cursor}
                )
                result = await r.json()
            self.assertEqual(set(result), {"cursor", "text", "state"})
            self.assertEqual(result["text"], "nuevo")
            self.assertNotEqual(result["cursor"], cursor)

    async def test_opt_in_window(self):
        data = {"target": document_tag(self.sample), "rows": rows("older", ">the question")}
        cache = {**self.headers, "X-WearDots-Cache": "recent-v1"}
        with patch("incoming.snapshot", new=AsyncMock(return_value=data)):
            baseline = await (await self.client.get("/watch/incoming", headers=cache)).json()
            self.assertEqual(set(baseline), {"state", "cursor"})
            data["rows"] += rows("Sí, tomorrow. 🌕")
            async with asyncio.timeout(9):
                r = await self.client.get(
                    "/watch/incoming", headers={**cache, "X-WearDots-Cursor": baseline["cursor"]}
                )
                result = await r.json()
            self.assertEqual(set(result), {"cursor", "text", "state", "rows"})
            self.assertEqual(r.headers["Cache-Control"], "no-store")
            self.assertEqual(result["text"], "Sí, tomorrow. 🌕")
            self.assertEqual(result["rows"], data["rows"])
            stale = await (
                await self.client.get(
                    "/watch/incoming", headers={**cache, "X-WearDots-Cursor": "0" * 32}
                )
            ).json()
            self.assertEqual(set(stale), {"state", "cursor"})
            denied = await self.client.get(
                "/watch/incoming", headers={"X-WearDots-Cache": "recent-v1"}
            )
            self.assertEqual(denied.status, 401)
