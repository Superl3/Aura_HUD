"""Single-user, authenticated, bounded Realtime GA relay. Never logs payloads/keys.
Bind localhost behind an operator-configured HTTPS/WSS reverse proxy.
Not an OpenAI billing hard cap; use a dedicated restricted project/key.
"""
import asyncio
import base64
import hashlib
import hmac
import json
import os
import secrets
import time
from collections import deque
from aiohttp import ClientSession, ClientTimeout, WSMsgType, web

DEFAULT_MODEL = "gpt-realtime-2.1-mini"
# Only models with reviewed GA capabilities and the existing price bounds.
APPROVED_MODELS = frozenset({DEFAULT_MODEL})

def configured_model(model):
    if model not in APPROVED_MODELS:
        raise ValueError("unsupported Realtime model; review modalities and budget first")
    return model

def upstream_url(model):
    return "wss://api.openai.com/v1/realtime?model=" + configured_model(model)
MAX_MESSAGE = 512_000
MAX_SESSION_SECONDS = 120
MAX_AUDIO = 5_760_000
MAX_OUTPUT = 2_880_000
MAX_IMAGES = 8
MAX_RESPONSES = 12
MAX_ESTIMATED_MICRODOLLARS = 100_000


class Rejected(Exception):
    pass


class Tickets:
    """One-use tickets, at most one outstanding and one active session."""
    def __init__(self, credential, hourly_limit=3, clock=time.monotonic):
        if len(credential) < 32 or len(credential) > 256 or not credential.isascii():
            raise ValueError("configure a random pairing credential")
        if not 1 <= hourly_limit <= 12:
            raise ValueError("invalid hourly limit")
        self.credential = credential
        self.hourly_limit = hourly_limit
        self.clock = clock
        self.pending = None
        self.attempts = deque()
        self.consumed = deque()
        self.attempt_limit = max(12, hourly_limit * 4)
        self.active = False
        self.counted = False

    def issue(self, authorization):
        if not hmac.compare_digest(authorization.encode(), ("Bearer " + self.credential).encode()):
            raise web.HTTPUnauthorized()
        now = self.clock()
        for history in (self.attempts, self.consumed):
            while history and now - history[0] >= 3600:
                history.popleft()
        if self.active or len(self.consumed) >= self.hourly_limit or len(self.attempts) >= self.attempt_limit or (
            self.pending is not None and now < self.pending[1]
        ):
            raise web.HTTPTooManyRequests()
        token = secrets.token_urlsafe(32)
        self.pending = (hashlib.sha256(token.encode()).digest(), now + 30)
        self.attempts.append(now)
        return token

    def consume(self, authorization):
        if not authorization.startswith("Bearer ") or len(authorization) > 160:
            raise web.HTTPUnauthorized()
        if self.active:
            raise web.HTTPTooManyRequests()
        if self.pending is None or self.clock() >= self.pending[1]:
            self.pending = None
            raise web.HTTPUnauthorized()
        if not hmac.compare_digest(hashlib.sha256(authorization[7:].encode()).digest(), self.pending[0]):
            raise web.HTTPUnauthorized()
        self.pending = None
        self.active = True
        self.counted = False

    def connected(self):
        """Charge a session only after the upstream accepted the connection.
        Issued/failed connections still consume the bounded attempt allowance."""
        if not self.active or self.counted:
            raise RuntimeError("invalid ticket lifecycle")
        self.consumed.append(self.clock())
        self.counted = True


class ProtocolRejected(Rejected):
    pass


class Budget:
    def __init__(self, model=DEFAULT_MODEL):
        self.model = configured_model(model)
        self.unknown_usage = 0
        self.server_events = 0
        self.audio = self.output = self.images = self.responses = self.cost = 0
        self.configured = False
        self.events = 0

    @staticmethod
    def decode(value, max_bytes):
        if not isinstance(value, str) or len(value) > ((max_bytes + 2) // 3) * 4:
            raise Rejected()
        try:
            result = base64.b64decode(value, validate=True)
        except (ValueError, TypeError):
            raise Rejected() from None
        if not result or len(result) > max_bytes:
            raise Rejected()
        return result

    def client(self, msg):
        # Optional event_id is allowed only on cancel/truncate for correlation.
        if isinstance(msg, dict) and "event_id" in msg:
            event_id = msg["event_id"]
            if (msg.get("type") not in ("response.cancel", "conversation.item.truncate")
                    or not isinstance(event_id, str) or not 1 <= len(event_id) <= 128
                    or not event_id.isascii() or not all(c.isalnum() or c in "_-" for c in event_id)):
                raise ProtocolRejected()
            msg = {k: v for k, v in msg.items() if k != "event_id"}
        self.events += 1
        if self.events > 7500 or not isinstance(msg, dict):
            raise Rejected()
        kind = msg.get("type")
        if kind == "session.update":
            if self.configured or set(msg) - {"type", "session"}:
                raise Rejected()
            s = msg.get("session")
            if not isinstance(s, dict) or s.get("type") != "realtime" or s.get("model", self.model) != self.model:
                raise Rejected()
            if (s.get("max_output_tokens") != 512 or s.get("output_modalities") != ["audio"]
                or set(s) - {"type","model","output_modalities","instructions","tools","tool_choice","max_output_tokens","audio"}):
                raise Rejected()
            if len(json.dumps(s)) > 16384:
                raise Rejected()
            audio = s.get("audio", {})
            fmt = {"type":"audio/pcm","rate":24000}
            vad = {"type":"server_vad","threshold":0.5,"prefix_padding_ms":300,
                   "silence_duration_ms":500,"create_response":False,"interrupt_response":False}
            if audio != {"input":{"format":fmt,"turn_detection":vad},
                         "output":{"format":fmt,"voice":"marin"}}:
                raise Rejected()
            tools = s.get("tools", [])
            allowed_tools = {"get_time","get_battery","get_memos","write_memo","teleprompter",
                             "get_notifications","start_recording","stop_recording"}
            if not isinstance(tools, list) or len(tools) > 8 or s.get("tool_choice") not in ("auto","none"):
                raise Rejected()
            names = set()
            for tool in tools:
                if (set(tool) != {"type","name","description","parameters"} or tool.get("type") != "function"
                    or tool.get("name") not in allowed_tools or tool.get("name") in names):
                    raise Rejected()
                names.add(tool["name"])
            if tools and s["tool_choice"] != "auto":
                raise Rejected()
            self.configured = True
        elif not self.configured:
            raise Rejected()
        elif kind == "input_audio_buffer.append":
            if set(msg) != {"type","audio"}:
                raise Rejected()
            raw = self.decode(msg.get("audio"), 4800)
            if len(raw) % 2:
                raise Rejected()
            self.audio += len(raw)
            if self.audio > MAX_AUDIO:
                raise Rejected()
        elif kind == "conversation.item.create":
            if set(msg) != {"type","item"}:
                raise Rejected()
            item = msg.get("item", {})
            if item.get("type") == "function_call_output":
                if set(item) != {"type","call_id","output"} or not isinstance(item.get("output"), str) or len(item["output"]) > 2048:
                    raise Rejected()
            elif item.get("type") == "message" and item.get("role") == "user":
                if set(item) - {"type","role","id","content"}:
                    raise Rejected()
                content = item.get("content")
                if not isinstance(content, list) or not 1 <= len(content) <= 2:
                    raise Rejected()
                for part in content:
                    if part.get("type") == "input_text":
                        if set(part) != {"type","text"} or not isinstance(part.get("text"), str) or len(part["text"]) > 512:
                            raise Rejected()
                    elif part.get("type") == "input_image":
                        prefix = "data:image/jpeg;base64,"
                        url = part.get("image_url")
                        if set(part) != {"type","image_url"} or not isinstance(url, str) or not url.startswith(prefix):
                            raise Rejected()
                        raw = self.decode(url[len(prefix):], 196608)
                        if not raw.startswith(b"\xff\xd8") or not raw.endswith(b"\xff\xd9"):
                            raise Rejected()
                        self.images += 1
                        if self.images > MAX_IMAGES:
                            raise Rejected()
                    else:
                        raise Rejected()
            else:
                raise Rejected()
        elif kind == "response.create":
            if set(msg) != {"type"}:
                raise Rejected()
            self.responses += 1
            if self.responses > MAX_RESPONSES or self.cost + 512 * 20 > MAX_ESTIMATED_MICRODOLLARS:
                raise Rejected()
        elif kind == "response.cancel":
            if set(msg) != {"type"} and set(msg) != {"type", "response_id"}:
                raise Rejected()
            if "response_id" in msg and (not isinstance(msg["response_id"], str) or not 1 <= len(msg["response_id"]) <= 128):
                raise ProtocolRejected()
        elif kind == "conversation.item.truncate":
            if set(msg) != {"type","item_id","content_index","audio_end_ms"}:
                raise Rejected()
        elif kind == "conversation.item.delete":
            if set(msg) != {"type","item_id"}:
                raise Rejected()
        else:
            raise Rejected()

    def server(self, msg):
        self.server_events += 1
        if self.server_events > 24000 or not isinstance(msg, dict):
            raise ProtocolRejected()
        if msg.get("type") == "response.output_audio.delta":
            raw=self.decode(msg.get("delta"),96000)
            if len(raw)%2:
                raise ProtocolRejected()
            self.output += len(raw)
            if self.output > MAX_OUTPUT:
                raise Rejected()
        elif msg.get("type") == "response.done":
            response = msg.get("response")
            if not isinstance(response, dict):
                raise ProtocolRejected()
            usage = response.get("usage")
            if usage is not None and not isinstance(usage, dict):
                raise ProtocolRejected()
            values = [None if usage is None else usage.get(k) for k in ("input_tokens", "output_tokens")]
            if any(v is None for v in values):
                # Missing usage is not zero cost. A cancelled/failed turn can
                # legitimately omit it. Count separately and reserve one turn's
                # maximum output; no extra automatic requests are made.
                self.unknown_usage += 1
                self.cost += 512 * 20
            for value, ceiling, rate in zip(values, (128000, 32000), (10, 20)):
                if value is None:
                    continue
                if type(value) is not int or not 0 <= value <= ceiling:
                    raise ProtocolRejected()
                self.cost += value * rate
            if self.cost >= MAX_ESTIMATED_MICRODOLLARS:
                raise Rejected()


def make_app(api_key, credential, hourly_limit=3, upstream=None, model=DEFAULT_MODEL):
    model = configured_model(model)
    upstream = upstream if upstream is not None else upstream_url(model)
    if not api_key or not api_key.isascii():
        raise ValueError("OPENAI_API_KEY required")
    tickets = Tickets(credential, hourly_limit)
    app = web.Application(client_max_size=1024)

    async def ticket(request):
        token = tickets.issue(request.headers.get("Authorization", ""))
        return web.json_response({"ticket": token}, headers={"Cache-Control":"no-store"})

    async def realtime(request):
        tickets.consume(request.headers.get("Authorization", ""))
        local = web.WebSocketResponse(max_msg_size=MAX_MESSAGE, heartbeat=15)
        budget = Budget(model)
        try:
            await local.prepare(request)
            async with asyncio.timeout(MAX_SESSION_SECONDS):
                async with ClientSession(timeout=ClientTimeout(total=None, connect=8, sock_connect=8)) as client:
                    async with client.ws_connect(upstream, headers={"Authorization":"Bearer " + api_key},
                        max_msg_size=MAX_MESSAGE, heartbeat=15) as remote:
                        tickets.connected()
                        async def pipe(src, dst, validate):
                            async for frame in src:
                                if frame.type != WSMsgType.TEXT:
                                    raise Rejected()
                                validate(json.loads(frame.data))
                                await asyncio.wait_for(dst.send_str(frame.data), timeout=2)
                        tasks = [asyncio.create_task(pipe(local, remote, budget.client)),
                                 asyncio.create_task(pipe(remote, local, budget.server))]
                        try:
                            done, _ = await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
                            for task in done:
                                task.result()
                        finally:
                            for task in tasks:
                                task.cancel()
                            await asyncio.gather(*tasks, return_exceptions=True)
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            # Do not reflect provider bodies, headers, exceptions or user payloads.
            status = getattr(exc, "status", None)
            code = ("rate_limit" if status == 429 else "auth" if status in (401,403)
                    else "model" if status == 404 else "configuration" if status == 400
                    else "protocol" if isinstance(exc, (ProtocolRejected, ValueError, TypeError, KeyError, AttributeError))
                    else "limit" if isinstance(exc, (Rejected, TimeoutError)) else "network")
            if not local.closed:
                try:
                    await local.send_json({"type":"error","error":{"code":code}})
                except Exception:
                    pass
        finally:
            tickets.active = False
            if not local.closed:
                await local.close()
        return local

    app.router.add_post("/ticket", ticket)
    app.router.add_get("/realtime", realtime)
    return app


if __name__ == "__main__":
    web.run_app(make_app(os.environ["OPENAI_API_KEY"], os.environ["AURA_PAIRING_CREDENTIAL"],
                         int(os.environ.get("AURA_HOURLY_SESSIONS", "3")),
                         model=os.environ.get("AURA_REALTIME_MODEL", DEFAULT_MODEL)),
                host="127.0.0.1", port=int(os.environ.get("AURA_PORT","8765")),
                access_log=None, print=None)
