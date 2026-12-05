# E3 — Companion and AI connectivity handoff

Base: 4b8019419dc2c947ae84d814ec0f2ed063aea270
Branch: feature/e3-ai-companion
PR target: integration/m3-ai-media
Owned changes: companion-transport/, phone-companion/ only.

## Integration contract for M3 / I / P

Read M0-HANDOFF, M2-FINAL, E2-HANDOFF, the historical M replay reproduction
and production AUH2 implementation. I's published d8dd77962327dbb8771cec57552cf5bbd930bfc0
(PR #16) uses GatewayConnector (OkHttp 4.12.0, HTTPS /ticket then WSS /realtime).
E3 therefore relays the approved gateway, not the OpenAI endpoint. The gateway
continues to own the OpenAI key, ticket, model, budget and event policy. Never
reuse the LAN pairing credential as the gateway bearer.

Public PuckCompanionTransport API in package io.github.superl3.aurahud.transport:

- authenticatedState remains the authoritative CompanionGeneration/revision/snapshot.
- registeredEndpoint: StateFlow<String?>, ephemeral private IPv4:port for explicit
  manual pairing/reconnect if NSD fails. Display only in local secure controls;
  never treat endpoint/name as identity. Existing pairingOffer / registeredServiceName
  remain; both devices need the same E3 wire version.
- hasValidatedInternet(): Boolean checks Android's active default network
  INTERNET + VALIDATED. Advisory only; does not prove gateway reachability.
- prepareApprovedGatewayProxy(expected: CompanionGeneration, gatewayOrigin: String):
  ApprovedGatewayProxy. Reserve AFTER fresh external-AI approval, before launching
  asynchronous work. No network until start() and an authenticated CONNECT.
  start(): java.net.Proxy binds only loopback. proxyAuthorization is one random
  Basic credential for this handle; never display/log/persist it.
  close() cancels only this exact operation, including pending socket opens.
  Puck disconnect/re-pair/policy invalidation closes it automatically.
- prepareApprovedRecording(expected: CompanionGeneration, source: File):
  ApprovedRecordingTransfer. Capture approved finalized immutable local MP4 file
  from P (not a live writer), call send() on IO, close this exact object on cancel.
  No source deletion or auto retry. Max 2 GiB, one recording at a time; file
  must remain immutable. SHA-256 checks the actual transferred bytes.
- auxiliaryKind(): AuxKind? reports reserved/opening/active operation kind,
  NOT actual camera/mic/AI streaming. P/I remain the real status owners.

M3 owns composition and UI, P owns finalized recording and shared media. Do not
enable relay without separate explicit user consent on Puck and phone.
Phone operator enters the SAME HTTPS gateway origin and arms one session;
unused arm expires after 60 seconds (elapsed realtime); after first offer, two
ordered lane indices (ticket + WSS) within 150 seconds, no new destination,
no automatic reconnect. Phone control connection remains independently alive.
AI and file transfer are mutually exclusive; local recording itself is independent.

I/M3 adapter: create a fresh dedicated OkHttpClient for each approved relay
handle, inject it into the existing GatewayConnector(origin, credential, client).
Example builder (in M3-owned composition, not a feature dependency):

    val handle = companion.prepareApprovedGatewayProxy(generation, approvedOrigin)
    val client = OkHttpClient.Builder()
        .proxy(handle.start())
        .proxyAuthenticator { _, response ->
            if (response.request.header("Proxy-Authorization") != null) null
            else response.request.newBuilder()
                .header("Proxy-Authorization", handle.proxyAuthorization).build()
        }
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .retryOnConnectionFailure(false)
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

Use normal platform trust and hostname verification; NO permissive TLS verifier,
no key on Android and no logging interceptor. Wrap I's RealtimeTransport so
close/failed connect/cancellation/consent revoke also close the exact handle
and evict its dedicated pool. Capture generation at approval, not at dequeue.
Check current generation/consent before each send; on disconnect terminate
I session, never retag/replay frames. Direct path uses a separately approved
no-proxy client with the same gateway/credential and no silent fallback.
If gateway is not public HTTPS on 443, relay refuses; LAN-only gateway requires
a separately reviewed transport/authorization policy. No actual deployment here.

## Wire and resource isolation

AH1 pairing format, Keystore AES-GCM and TLS pin + 256-bit phone secret unchanged.
Live protocol AUH3 is an explicit compatibility gate; AUH1/AUH2 remain for old
tests. Update Puck and phone APKs together; older peer is rejected, not silently
downgraded. E2 authoritative filtered snapshots, revision and current generation
validation remain intact. Fresh mailbox each authenticated socket; one-shot
auxiliary offers and end events are not replayed, bounded dedup history.
Phone does not trust NSD or manually entered IP/port. Prefer current-process
last authenticated endpoint as a hint; verify pin on every reconnect. If NSD
registration fails, keep the Puck TLS listener reachable via manual endpoint.
Choose a unique on-link IPv4 route, using Android Network-bound socket when
available; otherwise try explicit source binding on an on-link interface
candidate (e.g. local P2P/SoftAP owner). No process-wide bind, no public LAN
endpoint, no claim that OEM exposes a usable P2P route.

Auxiliary offers have random operation/group and lane nonce, fresh ephemeral
TLS listener bound to the control socket's local address. Phone checks independent
approval and exact host, verifies Puck pin, uses nonce on the auxiliary lane,
and binds the same local source as the authenticated control socket. Only then
may it resolve/connect to gateway via a validated Network. Reject private,
loopback, multicast and non-global destination addresses; connect the checked
numeric address on 443. Local Puck HTTP CONNECT proxy is loopback-only,
random-authenticated, fixed authority, 8 KiB header bound, at most two lanes.
Inner HTTPS/WSS TLS is end-to-end to the gateway; phone does not see tickets,
bearer, media, tool payloads or response. No generic forwarding or VPN.
Both bridges use fixed 16 KiB buffers and blocking TCP backpressure, TCP_NODELAY;
no transport media mailbox or automatic retransmission. Control/notification
traffic has its own socket. Encrypted WSS messages cannot be reprioritized by
E3; I owns bounded audio/control queues, latest-image slot, cancellation and
event priority before serialization. Further latency/priority testing with
actual I/P media is an integration gate. Independent recording never uses
network as its success criterion.

Recording: separate explicit phone arm, private app temp file, bounded 64 KiB
copy, exact length + SHA-256, fsync then rename to single app-private recording.
Ack only after commit; no remote path/filename, overwrite or automatic gallery
write. Phone UI explicit export through document picker, delete and cancel.
Cancel closes sockets and deletes incomplete temp files. A race after commit
or lost ACK can leave a valid received copy; sender failure/timeout is UNKNOWN
outcome, never auto-retry. Source immutability and exact selection are P/M3
requirements; metadata checks are not a cryptographic pre-approval fingerprint.
No separate write-progress watchdog beyond socket cancellation/peer read
timeout/control disconnect; measure sustained large transfers on device.

Phone UI: existing user-started connectedDevice FGS, notification permission
and listener allowlist preserved; no new VPN, broad permissions, wake lock,
battery exemption or boot auto-start. Arm/cancel/receive/export UI and advisory
validated-network state. Auxiliary failure does not shut down control.
Screen-off/Doze, NSD callbacks, Keystore, local routing and physical latency
require real device tests.

## Prior connectivity project

Reviewed Superl3/S3XRealOneProTool PR #8, 8cdebbc99113dc43f3199e1ee8098db03b9a8453:
puck-wireless-bridge/README.md, TEST_MATRIX.md and SocksRelay.java.
0.5 uses Wi-Fi Direct + secure profile, network-bound authenticated SOCKS5 +
HEV VPN; Bluetooth PAN is a system fallback. Real A01-A16 results NOT_RUN.
Reuse the separately user-established local Wi-Fi/direct Internet path when
available; do not copy the generic VPN, SOCKS or BLE provisioning into E3.
Prefer direct verified default-network gateway connection when it actually
works; use E3's narrower authorized phone relay if necessary. No carrier
policy bypass or automatic network configuration.

Read-only Puck diagnostic during E3: Android default network had WIFI,
INTERNET and VALIDATED; not an actual gateway test. ADB exposed only Puck
(two transport entries), not Galaxy. No install, permission change, pairing
reset, device reconfiguration, external API call, model charge or main merge.

## Required device acceptance after M3 integration

1. Exact paired AUH3 Puck/phone APKs and hashes, existing credential upgrade,
   NSD rename/failure and manual endpoint, same LAN / permitted hotspot /
   existing bridge, wrong pin/secret, reconnect; synthetic notifications only.
2. Add/modify/remove, offline removal, permission revoke, empty snapshot,
   delayed generation/revision/render and imports, cancel pairing/forget.
3. Compare direct vs phone relay on same approved gateway: DNS/HTTPS ticket/WSS,
   fresh session only, no provider data when phone/Puck consent absent,
   correct host, cancellation, disconnection mid-audio/image and screen-off.
   No secrets, raw media, private text or full addresses in evidence.
4. File receipt with known synthetic SHA-256, cancel before/after commit,
   low disk, corruption/truncation, lost ACK, export; local recording keeps
   running on network loss and is never auto-uploaded.
5. Measure actual first audio/caption latency, control p95 under AI/recording,
   reconnect duration and 30-minute battery/thermal behavior; no measured
   throughput/battery claim until two-device evidence. Use fresh consent for
   external gateway/API charges and only synthetic material.
6. M3 must integrate app controls and I/P ownership; this PR does not independently
   activate AI or recording on the base Puck app.

Local Windows Gradle 9.6.0, JDK17, SDK36, no SDK/version changes. Initial Gradle
worker failed on space-bearing PATH; process-local PATH workaround only.
Historical standalone replay regression compiled unchanged against production
Wire.kt; final exact revision results recorded in PR. Test-only OkHttp 4.12.0
matches I, not a new runtime dependency.
