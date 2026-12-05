import asyncio
import base64
import unittest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from gateway import Budget, Tickets, Rejected, ProtocolRejected, MAX_AUDIO, MAX_RESPONSES, make_app, configured_model, DEFAULT_MODEL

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
        tickets.connected()
        tickets.active = False
        with self.assertRaises(web.HTTPUnauthorized):
            tickets.consume("Bearer " + token)
        token = tickets.issue("Bearer " + "x"*32)
        clock[0] += 31
        with self.assertRaises(web.HTTPUnauthorized):
            tickets.consume("Bearer " + token)
        # Expired/unconsumed ticket did not burn the second session.
        token=tickets.issue("Bearer " + "x"*32)
        tickets.consume("Bearer " + token)
        tickets.connected()
        tickets.active=False
        with self.assertRaises(web.HTTPTooManyRequests):
            tickets.issue("Bearer " + "x"*32)

    def test_failed_attempts_bounded_separately(self):
        clock=[0]
        tickets=Tickets("x"*32,2,lambda:clock[0])
        for _ in range(12):
            token=tickets.issue("Bearer "+"x"*32)
            tickets.consume("Bearer "+token)
            tickets.active=False # upstream auth/handshake failed
            clock[0]+=1
        self.assertEqual(len(tickets.consumed),0)
        self.assertEqual(len(tickets.attempts),12)
        with self.assertRaises(web.HTTPTooManyRequests):
            tickets.issue("Bearer "+"x"*32)
        clock[0]+=3600
        token=tickets.issue("Bearer "+"x"*32)
        tickets.consume("Bearer "+token)
        tickets.connected()
        self.assertEqual(len(tickets.consumed),1)

    def test_nullable_usage_explicit_and_model_config_validated(self):
        self.assertEqual(configured_model(DEFAULT_MODEL),DEFAULT_MODEL)
        with self.assertRaises(ValueError):
            configured_model("unknown-model")
        budget=Budget()
        budget.server({"type":"response.done","response":{"status":"cancelled","usage":None}})
        budget.server({"type":"response.done","response":{"status":"failed","usage":{"input_tokens":5,"output_tokens":None}}})
        self.assertEqual(budget.unknown_usage,2)
        self.assertEqual(budget.cost,2*512*20+50)
        with self.assertRaises(ProtocolRejected):
            budget.server({"type":"response.done","response":{"usage":{"input_tokens":"invalid"}}})
        with self.assertRaises(ProtocolRejected):
            budget.server({"type":"response.output_audio.delta","delta":base64.b64encode(b"x").decode()})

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


CREDENTIAL="s"*32
HEADERS={"Authorization":"Bearer "+CREDENTIAL}

class RelayTest(unittest.IsolatedAsyncioTestCase):
    async def issue(self,client):
        async with client.post("/ticket",headers=HEADERS,json={}) as r:
            self.assertEqual(r.status,200)
            return {"Authorization":"Bearer "+(await r.json())["ticket"]}

    async def test_twenty_second_burst_control_and_function_call_roundtrip(self):
        # Real aiohttp WebSocket relay on loopback; only the upstream is synthetic.
        raw=bytes((i%251 for i in range(3200)))
        calls=[]
        async def upstream(request):
            ws=web.WebSocketResponse()
            await ws.prepare(request)
            await ws.send_json({"type":"session.created"})
            async for msg in ws:
                event=msg.json()
                calls.append(event)
                if event["type"]=="session.update":
                    await ws.send_json({"type":"session.updated"})
                elif event["type"]=="response.create":
                    await ws.send_json({"type":"response.created","response":{"id":"r"}})
                    for i in range(300):
                        await ws.send_json({"type":"response.output_audio.delta","response_id":"r",
                            "item_id":"a","content_index":0,"delta":base64.b64encode(raw).decode(),
                            "event_id":"d"+str(i)})
                    await ws.send_json({"type":"response.done","response":{"id":"r","status":"completed",
                        "usage":{"input_tokens":1,"output_tokens":2},"output":[
                        {"type":"function_call","status":"completed","call_id":"c1","name":"get_time","arguments":"{}"},
                        {"type":"function_call","status":"completed","call_id":"c2","name":"get_battery","arguments":"{}"}]}})
                elif event["type"]=="conversation.item.truncate":
                    await ws.send_json({"type":"conversation.item.truncated","item_id":"a"})
            return ws
        fake=web.Application()
        fake.router.add_get("/realtime",upstream)
        async with TestServer(fake) as provider:
            app=make_app("SYNTHETIC_ONLY",CREDENTIAL,upstream=str(provider.make_url("/realtime")))
            async with TestClient(TestServer(app)) as client:
                async with client.ws_connect("/realtime",headers=await self.issue(client)) as ws:
                    self.assertEqual((await ws.receive_json(timeout=2))["type"],"session.created")
                    await ws.send_json(configure())
                    self.assertEqual((await ws.receive_json(timeout=2))["type"],"session.updated")
                    await ws.send_json({"type":"response.create"})
                    self.assertEqual((await ws.receive_json(timeout=2))["type"],"response.created")
                    await asyncio.sleep(.05)
                    result=bytearray()
                    # Send cancellation while the burst is still queued for this reader.
                    await ws.send_json({"type":"response.cancel","event_id":"cancel_1","response_id":"r"})
                    for i in range(300):
                        e=await ws.receive_json(timeout=5)
                        self.assertEqual(e["event_id"],"d"+str(i))
                        result.extend(base64.b64decode(e["delta"]))
                    self.assertEqual(result,raw*300)
                    done=await ws.receive_json(timeout=2)
                    self.assertEqual(done["type"],"response.done")
                    self.assertEqual(len(done["response"]["output"]),2)
                    for call in done["response"]["output"]:
                        await ws.send_json({"type":"conversation.item.create","item":{
                            "type":"function_call_output","call_id":call["call_id"],"output":"Not executed"}})
                    await ws.send_json({"type":"conversation.item.truncate","item_id":"a",
                        "content_index":0,"audio_end_ms":5,"event_id":"truncate_1"})
                    self.assertEqual((await ws.receive_json(timeout=2))["type"],"conversation.item.truncated")
                self.assertEqual([e["type"] for e in calls],["session.update","response.create","response.cancel",
                    "conversation.item.create","conversation.item.create","conversation.item.truncate"])

    async def test_provider_handshake_error_classification_and_reconnect(self):
        statuses=iter([401,404,429,400,200])
        async def upstream(request):
            status=next(statuses)
            if status!=200:
                return web.Response(status=status,text="PRIVATE_SYNTHETIC_BODY")
            ws=web.WebSocketResponse()
            await ws.prepare(request)
            await ws.send_json({"type":"session.created"})
            async for _ in ws:
                pass
            return ws
        fake=web.Application()
        fake.router.add_get("/realtime",upstream)
        async with TestServer(fake) as provider:
            app=make_app("SYNTHETIC_ONLY",CREDENTIAL,hourly_limit=1,
                upstream=str(provider.make_url("/realtime")))
            async with TestClient(TestServer(app)) as client:
                for code in ("auth","model","rate_limit","configuration"):
                    async with client.ws_connect("/realtime",headers=await self.issue(client)) as ws:
                        self.assertEqual(await ws.receive_json(timeout=2),{"type":"error","error":{"code":code}})
                        await ws.receive(timeout=2)
                async with client.ws_connect("/realtime",headers=await self.issue(client)) as ws:
                    self.assertEqual((await ws.receive_json(timeout=2))["type"],"session.created")
                async with client.post("/ticket",headers=HEADERS,json={}) as r:
                    self.assertEqual(r.status,429)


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
