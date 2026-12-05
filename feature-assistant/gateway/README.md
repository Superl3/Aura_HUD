# Personal Realtime relay (development)

This is an independently deployable Python relay, not an Android module.
Python 3.11+; pinned aiohttp in requirements.txt. It binds 127.0.0.1 only.
Run tests first: python -m unittest -v from this directory. The loopback
test uses synthetic credentials and a fake provider; it never calls OpenAI.

Before a real run, the operator must authorize a dedicated API project and
cost limit. Supply OPENAI_API_KEY and AURA_PAIRING_CREDENTIAL (random 32+ chars)
via a secure environment/secret manager, not shell history, command-line flags,
APK, committed env file or logs. Optional AURA_HOURLY_SESSIONS (1..12, default 3)
and AURA_PORT (default 8765). Run python gateway.py behind a trusted HTTPS reverse
proxy forwarding POST /ticket and GET /realtime with WebSocket Upgrade; do not
log Authorization, request/response bodies or WebSocket frames.
TLS and authentication are mandatory on the actual Puck-to-gateway route.

Android first POSTs /ticket with pairing bearer. Relay returns a one-time
30-second ticket and Cache-Control: no-store. Android upgrades /realtime
with the ticket in Authorization header. Relay uses only fixed OpenAI
wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1-mini, standard API key
server-side. No client-selected provider endpoint. One active session and limits
on elapsed time, message bytes, audio, images, responses and estimated usage.
One-use tickets are in memory, so restart invalidates outstanding tickets and
resets hourly limits. Single-worker personal prototype only, not multi-tenant
production. Do not expose publicly without a reviewed auth/quotas design.

GA client_secrets are an official alternative for direct mobile WebRTC.
We selected a server-side WebSocket relay to enforce our own usage limits
and avoid granting the APK a reusable provider credential. Direct token mint
alone does not enforce session-duration or request-budget constraints.
No OpenAI-Beta header; no ChatGPT subscription or app-session credentials.
See ../I-HANDOFF.md for architecture, limitations and S7 checklist.
