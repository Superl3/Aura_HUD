import base64
import unittest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from gateway import Budget, Tickets, Rejected, MAX_AUDIO, MAX_RESPONSES, make_app

def configure():
    fmt = {"type":"audio/pcm","rate":24000}
    return {"type":"session.update","session":{"type":"realtime",
        "max_output_tokens":512,"output_modalities":["audio"],"tools":[],"tool_choice":"none","audio":{
        "input":{"format":fmt,"turn_detection":{"type":"server_vad","threshold":0.5,
        "prefix_padding_ms":300,"silence_duration_ms":500,"create_response":False,"interrupt_response":False}},
        "output":{"format":fmt,"voice":"marin"}}}}

class GatewayTest(unittest.TestCase):
    def test_ticket_auth_expiry_and_replay(self):
        clock = [0]
        tickets = Tickets("x"*32, 2, lambda: clock[0])
        with self.assertRaises(web.HTTPUnauthorized):
            tickets.issue("Bearer wrong")
        token = tickets.issue("Bearer " + "x"*32)
        with self.assertRaises(web.HTTPTooManyRequests):
            tickets.issue("Bearer " + "x"*32)
        tickets.consume("Bearer " + token)
        tickets.active = False
        with self.assertRaises(web.HTTPUnauthorized):
            tickets.consume("Bearer " + token)
        token = tickets.issue("Bearer " + "x"*32)
        clock[0] += 31
        with self.assertRaises(web.HTTPUnauthorized):
            tickets.consume("Bearer " + token)
        with self.assertRaises(web.HTTPTooManyRequests):
            tickets.issue("Bearer " + "x"*32)

    def test_budget_no_override_or_unbounded_audio(self):
        budget = Budget()
        with self.assertRaises(Rejected):
            budget.client({"type":"response.create"})
        budget.client(configure())
        with self.assertRaises(Rejected):
            budget.client({"type":"response.create","response":{"max_output_tokens":10000}})
        with self.assertRaises(Rejected):
            budget.client({"type":"conversation.item.create","item":{"type":"message","role":"user",
                "content":[{"type":"input_image","image_url":"https://example.test/secret"}]}})
        budget.audio = MAX_AUDIO
        with self.assertRaises(Rejected):
            budget.client({"type":"input_audio_buffer.append","audio":base64.b64encode(b"00").decode()})
        budget.responses = MAX_RESPONSES
        with self.assertRaises(Rejected):
            budget.client({"type":"response.create"})

    def test_gateway_rejects_auto_response_or_transcription(self):
        for extra in ({"create_response":True}, {"interrupt_response":True}):
            config = configure()
            config["session"]["audio"]["input"]["turn_detection"].update(extra)
            with self.assertRaises(Rejected):
                Budget().client(config)
        config = configure()
        config["session"]["audio"]["input"]["transcription"] = {"model":"gpt-transcribe"}
        with self.assertRaises(Rejected):
            Budget().client(config)


class RelayTest(unittest.IsolatedAsyncioTestCase):
    async def test_actual_loopback_websocket_auth_and_no_replay(self):
        received = []
        async def upstream(request):
            self.assertEqual(request.headers["Authorization"], "Bearer SYNTHETIC_ONLY")
            ws = web.WebSocketResponse()
            await ws.prepare(request)
            await ws.send_json({"type":"session.created"})
            async for msg in ws:
                event = msg.json()
                received.append(event)
                if event["type"] == "session.update":
                    await ws.send_json({"type":"session.updated"})
                elif event["type"] == "response.create":
                    await ws.send_json({"type":"response.created","response":{"id":"mock"}})
            return ws

        fake = web.Application()
        fake.router.add_get("/realtime", upstream)
        async with TestServer(fake) as provider:
            app = make_app("SYNTHETIC_ONLY","x"*32,upstream=str(provider.make_url("/realtime")))
            async with TestClient(TestServer(app)) as client:
                async with client.post("/ticket",headers={"Authorization":"Bearer wrong"},json={}) as r:
                    self.assertEqual(r.status,401)
                async with client.post("/ticket",headers={"Authorization":"Bearer "+"x"*32},json={}) as r:
                    self.assertEqual(r.status,200)
                    token=(await r.json())["ticket"]
                headers={"Authorization":"Bearer "+token}
                async with client.ws_connect("/realtime",headers=headers) as ws:
                    self.assertEqual((await ws.receive_json(timeout=2))["type"],"session.created")
                    await ws.send_json(configure())
                    self.assertEqual((await ws.receive_json(timeout=2))["type"],"session.updated")
                    await ws.send_json({"type":"response.create"})
                    self.assertEqual((await ws.receive_json(timeout=2))["response"]["id"],"mock")
                    await ws.send_json({"type":"response.create","response":{"max_output_tokens":10000}})
                    self.assertEqual((await ws.receive_json(timeout=2))["error"]["code"],"limit")
                self.assertEqual([e["type"] for e in received],["session.update","response.create"])
                async with client.get("/realtime",headers=headers) as r:
                    self.assertIn(r.status,(401,429))


if __name__ == "__main__":
    unittest.main()
