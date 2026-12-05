# I — Realtime visual & voice intelligence handoff

Base: 4b8019419dc2c947ae84d814ec0f2ed063aea270
Branch: feature/i-realtime-ai
Target: integration/m3-ai-media

## Scope and status

I owns feature-assistant only, including the standalone gateway under it.
Read M2-FINAL, CAMERA_AUDIO_MATRIX, the existing assistant provider/controller,
MicrophoneContract, HardwareContract, ServiceContract, HudOwnership and existing tests.
M2 recorded 16 kHz mono PCM acquisition and Camera2 ID0 320x240 YUV acquisition;
neither proves sustained visual capture, intelligible Korean speech, speaker audibility
or simultaneous capture/playback. No real device or external API was exercised here.

Implementation: RealtimeController (one serialized session actor), RealtimeGa
(GA wire codec), FramePolicy, Pcm24, GatewayConnector (HTTPS ticket + WSS), SharedMediaAdapter
(owned RGBA -> bounded JPEG), gateway.py (authenticated upstream WS relay).
The legacy Gemini BYOK, recognizer, translation and summary providers are unchanged.
The Realtime path is deliberately NOT enabled by the old app composition.
M3/P/E3 must supply real adapters and explicitly enable it after contract integration.
No app, core-contract, hardware, shared manifest, CI or main branch changes by I.

## Official API decision (2026-12-05)

- gpt-realtime-2.1-mini: image input, audio input/output, text, function calling;
  native Realtime GA. Cost-effective initial model; actual Korean/visual quality and
  model availability on the operator's API project remain to be tested.
- gpt-realtime-2.1: same relevant modalities, more expensive; evaluate only after
  approved comparison. GPT-Live-1.1 is full-duplex and supports tools, but direct image
  input is unsupported; it would need delegated visual inference. Do not use a hidden
  ChatGPT session or beta wire protocol.
- Realtime translation endpoint is an alternative for continuous interpretation;
  this branch implements utterance-based ko->en/en->ko Realtime speech translation,
  not simultaneous interpreter streaming. Summary mode collects explicitly consented
  utterances and requests a summary only via requestSummary(). No independent
  transcription service is enabled; the response audio transcript supplies captions.
- WS uses server VAD with create_response=false and interrupt_response=false.
  On committed audio, attach a newly selected image (or an explicit no-fresh-image
  message), then response.create. Process response.output_audio.delta and
  response.output_audio_transcript.delta. On speech_started stop local playback,
  cancel the response and truncate to actual played milliseconds.
- Official ChatGPT mobile "Start with Voice" is a supported app-launch workflow,
  not a camera/PCM/tool API. Android ACTION_ASSIST / assistant role and
  ACTION_VOICE_COMMAND are public handoff candidates for the installed default
  assistant; installed app/role support and Puck XR behavior remain unverified.
  Never invoke an external assistant while holding this mic/playback session.
  No subscription credential/session reuse; ChatGPT billing is separate from API.

References:
- https://developers.openai.com/api/docs/models/gpt-realtime-2.1-mini
- https://developers.openai.com/api/docs/models/gpt-realtime-2.1
- https://developers.openai.com/api/docs/models/gpt-live-1.1
- https://developers.openai.com/api/docs/guides/realtime
- https://developers.openai.com/api/docs/guides/realtime-conversations
- https://developers.openai.com/api/reference/resources/realtime/client-events
- https://developers.openai.com/api/reference/resources/realtime/server-events
- https://developers.openai.com/api/reference/resources/realtime/subresources/client_secrets/methods/create
- https://developers.openai.com/api/docs/pricing
- https://developer.android.com/reference/android/content/Intent
- https://developer.android.com/reference/androidx/core/role/RoleManagerCompat
- https://help.openai.com/en/articles/20001274-chatgpt-voice
- https://help.openai.com/en/articles/9039756-managing-billing-for-chatgpt-and-the-api-platform

## Contract request to M3 and P

The interface types in the I module are adapters/provisional integration boundaries,
not a claim of ownership over M3's shared contract. Remote M3/P contract branches
were not yet available during implementation. M3 should map the authoritative
common contract onto these ports (or coordinate a narrow interface migration).

- RealtimeMedia.epoch: generation from the actual P-owned capture session.
  Audio and visual events MUST carry the generation at production time; do not
  relabel old callbacks on consumption. RealtimeAudioSample(epoch, AudioFrame)
  and SharedVisualFrame(epoch, VisualSource, CameraFrame) carry the provenance.
  Use SystemClock.elapsedRealtimeNanos() everywhere, including source timestamps.
  Owned PCM16LE mono 16/24 kHz, 20–100 ms blocks; the I resampler produces 24 kHz.
  Reject unsupported formats; no duplicate AudioRecord, Camera2 or mic lease.
  Supply shared camera/approved screen flows, not the old independent cold camera
  source. P must orient RGBA correctly; SharedMediaAdapter downsamples and encodes
  JPEG <=768 px long edge, <=192 KiB, with an 8x8 luma signature.
  A future P JPEG adapter can provide VisualSample directly with verified dimensions.
- RealtimePlayback.offer(itemId, pcm24Mono) is a nonblocking bounded queue.
  Return false on pressure/focus loss; controller stops instead of silently losing
  output. hasPending(itemId) means queued OR audible samples.
  stopAndPlayedMs(itemId) atomically flushes and returns actually presented duration,
  NOT bytes enqueued or written. finish() clears/releases the AI output lease.
  Must be safe if called even without an acquired lease. P owns focus, route,
  echo control and playback implementation; no AudioTrack opened by I.
  Full duplex is a device gate: if echo suppression is not effective, fail closed
  or expose an explicitly selected half-duplex mode in a follow-up contract.
- RealtimeController(scope, connector, media, playback, tools, consentNow, nowNanos,
  limits) is main/serialized-scope confined. start requires explicit consent; call
  stop on AI exit, permission loss, disconnect or lifecycle policy; it invalidates
  generation and refuses restart until cleanup completes. Tick rechecks consent and
  P epoch; no auto-reconnect, no old audio/frame replay. Restart explicitly with new
  ticket and fresh consent. No interaction with local recording stop/start except
  the independently approved M-owned tool dispatcher.
- RealtimeConsent requires distinct session, mic upload, real camera upload and
  approved screen upload flags. Recording permission is not AI upload permission.
  Translation and summary use VisualSource.NONE. M must obtain real permission,
  Android screen capture approval, policy/FGS lifecycle; do not infer from bools.
- StateFlow<RealtimeStatus> exposes phase, generation, selected source, response
  caption, bytes/images and estimated cost. M publishes through existing
  HudFeatureOwnership with a current assistant lease, never another HUD owner.
  Display remote captions via HudContent.Assistant(AssistantResponse(text,
  REMOTE_SERVICE)). Use P's actual recording/mic/camera status for indicators,
  not the selected source or session phase. Keep local utilities usable.
- HudToolDispatcher.dispatch(request) receives only known structured tools. Use
  request.isCurrent() ON THE SAME SERIALIZED MAIN SCOPE immediately before any
  side effect and again before external return. Cancellation invalidates its
  guard on interruption/stop/error; guard is not user consent. Deduplicate by
  generation/callId. Never defer actions after dispatch returns. Use real
  Utility/HUD state owner; no shell commands, arbitrary intents, hidden permissions
  or direct data access. UI must separately approve mutation/recording and private
  output; return ToolOutcome(text, permittedForExternalReturn=false) for denial
  or unapproved results. Keep outputs short and sanitized.
  TIME/BATTERY -> local current dashboard sources.
  MEMO_READ/NOTIFICATIONS -> local existing snapshot, external result approval.
  MEMO_WRITE -> user-approved Utility memo write; TELEPROMPTER -> explicit approved
  next/previous/show/hide; RECORD_START/STOP -> M/P explicit recording approval
  independent of AI session. Deny if actual owner or authorization is unavailable.
  Any interrupted action may already have committed: never auto-retry.
- E3/M3 supplies authenticated HTTPS gateway origin and in-memory pairing
  credential. GatewayConnector never receives an OpenAI API key. Do not
  disable TLS validation or use cleartext; if Puck cannot reach gateway,
  E3 should supply an authenticated relay implementing RealtimeConnector with
  bounded ordered events. No fallback to unauthorized network paths.
- M3 should move the pinned OkHttp dependency to the version catalog as part of
  integration if desired; I leaves shared Gradle unchanged. Existing app Manifest
  must provide Internet/network/permission declarations and M controls prompts.

## Limits and security

Default per-session caps: 120 s, 8 JPEGs, 12 responses, 5,760,000 bytes input
PCM24, 2,880,000 bytes output PCM24, 512 max output tokens per response.
Only current frame (<=1 s old) for a question; minimum 750 ms after scene
change, 2 s for similar scene. One-slot visual mailbox; audio/control queue is
bounded. Delete the temporary visual item from conversation once its turn ends.
This limits context reuse, not provider retention. The model can remember its own
prior textual answers; no claim that image deletion removes all semantic memory.
A 100,000 microdollar ($0.10) estimated-token stop threshold is not a hard billing cap:
usage arrives after responses and pricing/cache/missing usage/other charges can differ.
Use an isolated API project, explicit operator-approved budget, rate limits and
monitoring. No external tests until the operator approves credentials AND costs.

Gateway: single-user prototype; one active session, one 30 s single-use ticket,
default 3 ticket issues/hour, maximum 120 s per relay connection, authenticated
pairing bearer from environment, standard OpenAI API key server-side only.
Gateway budget rejects unknown event types, model overrides, automatic VAD
responses, extra transcription, oversized audio/images and excessive response count.
It does not guarantee a provider invoice ceiling, enterprise auth or persisted
quotas across restarts. Keep gateway behind TLS reverse proxy with restricted
access, no Authorization/payload logging, no redirects or public unauthenticated
exposure. See gateway/README.md. Do not launch it with a real key in CI.

## S7 gate — exact integrated APK required

Use integrated M3/P/E3 build SHA and matching CI APK/checksum. Gateway test
environment must use explicit operator approval before any real OpenAI requests.
Start with synthetic, non-personal content; no raw frames, PCM, transcript, API
keys, pairing tickets, personal notifications or tool data in logs/evidence.

1. Start Realtime with all upload permissions off -> no connection/capture. Approve
   mic only -> Korean voice Q/A with no image; verify captions, physical speaker,
   actual mic/audio-focus status. Revoke mic while speaking -> stop promptly.
2. Approve real-camera upload separately -> ask about a printed synthetic Korean
   label held in view. Swap labels and ask again; check fresh capture timestamps,
   full physical view vs HUD content, no old frame; verify "no fresh image" path.
3. Deny screen approval -> no screen frames; explicitly authorize selected screen,
   ask about synthetic text. No camera substitution or implicit device-wide capture.
4. Korean-English / English-Korean translation: verify utterance-based translated
   speech and caption; no tools or image upload. Summary: two synthetic utterances,
   no automatic responses until explicit summary action; verify short output.
5. Time/battery -> compare local values. Memo read/write, teleprompter page,
   notification snapshot and recording -> deny then approve each policy boundary.
   No stale or unauthorized action, no private result upload without approval.
6. While speaking, interrupt with a new question. Verify audible stop latency,
   queue flush, truncation based on actual played duration, no old response replay,
   new response/caption; test echo/feedback and long utterances.
7. Test capture/recognizer/AI mic mutual exclusion; concurrent local recording only
   through P shared owner and approved policy. AI exit/HUD hide must not accidentally
   stop unrelated recording; lifecycle and FGS permission revocation obey M.
8. Exercise invalid auth, expired/reused ticket, disconnect mid-speech/answer,
   rate limit, quota limit, stale epoch and explicit restart; no automatic
   retransmission of old audio/images or model actions.
9. Record sanitized counts, state transitions, time-to-first-caption/audio,
   barge-in delay and physical audibility/accuracy as DEVICE_VERIFIED/FAIL/BLOCKED.
   Actual model quality and Puck/E3 transport remain NOT_TESTED by I.

## Build and test notes

Local Windows JDK17/Gradle9.6.0/SDK36; default APKs only. Existing Windows
PATH contained space-bearing native paths that caused JVM worker startup to fail.
Re-ran with process-local minimal PATH; no project or system PATH changes.
Python gateway tests use a local venv, synthetic credentials and loopback fake
upstream. No deployment, API requests, device install or main merge.
