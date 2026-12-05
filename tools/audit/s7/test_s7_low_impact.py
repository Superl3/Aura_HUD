"""S7 isolated protocol acceptance: synthetic media, loopback only."""
import asyncio
import base64
import unittest
from pathlib import Path
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from gateway import Budget, Rejected, MAX_IMAGES, make_app
from test_gateway import configure

CREDENTIAL = "s" * 32
HEADERS = {"Authorization": "Bearer " + CREDENTIAL}
PCM = bytes(960)
JPEG = (Path(__file__).resolve().with_name("synthetic.jpg")).read_bytes()

def audio(raw=PCM):
    return {"type": "input_audio_buffer.append", "audio": base64.b64encode(raw).decode()}

def visual(url=None):
    return {"type": "conversation.item.create", "item": {"type": "message", "role": "user",
        "content": [{"type": "input_text", "text": "Synthetic blue tile"},
        {"type": "input_image", "image_url": url or "data:image/jpeg;base64," + base64.b64encode(JPEG).decode()}]}}

class MediaGateTest(unittest.TestCase):
    def test_valid_jpeg_quota_and_untrusted_url(self):
        budget = Budget()
        budget.client(configure())
        for _ in range(MAX_IMAGES):
            budget.client(visual())
        self.assertEqual(budget.images, MAX_IMAGES)
        with self.assertRaises(Rejected):
            budget.client(visual())
        budget = Budget()
        budget.client(configure())
        for url in ("https://example.invalid/private.jpg", "data:image/jpeg;base64,AAAA",
                    "data:image/jpeg;base64,@@"):
            with self.assertRaises(Rejected):
                budget.client(visual(url))
        self.assertEqual(budget.images, 0)

    def test_pcm_boundary_and_invalid_encoding(self):
        budget = Budget()
        budget.client(configure())
        budget.client(audio(bytes(4800)))
        self.assertEqual(budget.audio, 4800)
        for event in (audio(b"\x00"), audio(bytes(4802)),
                      {"type": "input_audio_buffer.append", "audio": "@@"}):
            with self.assertRaises(Rejected):
                budget.client(event)
        self.assertEqual(budget.audio, 4800)

class MediaRelayTest(unittest.IsolatedAsyncioTestCase):
    async def issue(self, client):
        async with client.post("/ticket", headers=HEADERS, json={}) as r:
            self.assertEqual(r.status, 200)
            self.assertEqual(r.headers.get("Cache-Control"), "no-store")
            return {"Authorization": "Bearer " + (await r.json())["ticket"]}

    async def test_media_roundtrip_interrupt_tool_output_and_reopen(self):
        seen = []
        upstream_auth = []
        async def upstream(request):
            upstream_auth.append(request.headers.get("Authorization"))
            ws = web.WebSocketResponse()
            await ws.prepare(request)
            await ws.send_json({"type": "session.created"})
            async for msg in ws:
                e = msg.json()
                seen.append(e)
                kind = e["type"]
                if kind == "session.update":
                    await ws.send_json({"type": "session.updated"})
                elif kind == "response.create":
                    await ws.send_json({"type": "response.created", "response": {"id": "synthetic-r1"}})
                    await ws.send_json({"type": "response.output_audio.delta", "item_id": "synthetic-a1",
                        "delta": base64.b64encode(PCM).decode()})
                elif kind == "response.cancel":
                    await ws.send_json({"type": "response.done", "response": {"id": "synthetic-r1",
                        "status": "cancelled", "usage": {"input_tokens": 20, "output_tokens": 10}}})
                elif kind == "conversation.item.truncate":
                    await ws.send_json({"type": "conversation.item.truncated", "item_id": "synthetic-a1"})
            return ws
        fake = web.Application()
        fake.router.add_get("/realtime", upstream)
        async with TestServer(fake) as provider:
            url = provider.make_url("/realtime")
            self.assertIn(url.host, ("127.0.0.1", "::1", "localhost"))
            app = make_app("SYNTHETIC_ONLY", CREDENTIAL, upstream=str(url))
            async with TestClient(TestServer(app)) as client:
                ticket = await self.issue(client)
                async with client.ws_connect("/realtime", headers=ticket) as ws:
                    self.assertEqual((await ws.receive_json(timeout=2))["type"], "session.created")
                    async with client.post("/ticket", headers=HEADERS, json={}) as r:
                        self.assertEqual(r.status, 429)
                    await ws.send_json(configure())
                    self.assertEqual((await ws.receive_json(timeout=2))["type"], "session.updated")
                    await ws.send_json(visual())
                    await ws.send_json(audio())
                    # Transport roundtrip only: the tool result is synthetic, not a HUD invocation.
                    await ws.send_json({"type": "conversation.item.create", "item": {
                        "type": "function_call_output", "call_id": "synthetic-call",
                        "output": "Synthetic tool result"}})
                    await ws.send_json({"type": "response.create"})
                    self.assertEqual((await ws.receive_json(timeout=2))["type"], "response.created")
                    delta = await ws.receive_json(timeout=2)
                    self.assertEqual(delta["type"], "response.output_audio.delta")
                    self.assertEqual(base64.b64decode(delta["delta"]), PCM)
                    await ws.send_json({"type": "response.cancel"})
                    self.assertEqual((await ws.receive_json(timeout=2))["response"]["status"], "cancelled")
                    await ws.send_json({"type": "conversation.item.truncate", "item_id": "synthetic-a1",
                        "content_index": 0, "audio_end_ms": 20})
                    self.assertEqual((await ws.receive_json(timeout=2))["type"], "conversation.item.truncated")
                    await ws.send_json(visual("https://example.invalid/blocked.jpg"))
                    err = await ws.receive_json(timeout=2)
                    self.assertEqual(err, {"type": "error", "error": {"code": "limit"}})
                self.assertEqual([e["type"] for e in seen], [
                    "session.update", "conversation.item.create", "input_audio_buffer.append",
                    "conversation.item.create", "response.create", "response.cancel",
                    "conversation.item.truncate"])
                self.assertEqual(seen[1], visual())
                self.assertEqual(seen[2], audio())
                self.assertEqual(upstream_auth, ["Bearer SYNTHETIC_ONLY"])
                # Error path releases the session; new ticket may not replay the old one.
                new_ticket = None
                for _ in range(50):
                    async with client.post("/ticket", headers=HEADERS, json={}) as r:
                        if r.status == 200:
                            new_ticket = {"Authorization": "Bearer " + (await r.json())["ticket"]}
                            break
                        self.assertEqual(r.status, 429)
                    await asyncio.sleep(.02)
                self.assertIsNotNone(new_ticket)
                self.assertNotEqual(ticket, new_ticket)
                async with client.get("/realtime", headers=ticket) as r:
                    self.assertEqual(r.status, 401)
                async with client.ws_connect("/realtime", headers=new_ticket) as ws:
                    self.assertEqual((await ws.receive_json(timeout=2))["type"], "session.created")
                self.assertEqual(upstream_auth, ["Bearer SYNTHETIC_ONLY"] * 2)

    async def test_provider_rate_limit_is_sanitized(self):
        async def limited(request):
            return web.Response(status=429, text="SYNTHETIC_PROVIDER_PRIVATE_DETAIL")
        fake = web.Application()
        fake.router.add_get("/realtime", limited)
        async with TestServer(fake) as provider:
            app = make_app("SYNTHETIC_ONLY", CREDENTIAL, upstream=str(provider.make_url("/realtime")))
            async with TestClient(TestServer(app)) as client:
                ticket = await self.issue(client)
                async with client.ws_connect("/realtime", headers=ticket) as ws:
                    event = await ws.receive_json(timeout=2)
                    self.assertEqual(event, {"type": "error", "error": {"code": "rate_limit"}})

if __name__ == "__main__":
    unittest.main()
