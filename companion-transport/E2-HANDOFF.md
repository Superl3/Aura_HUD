# E2 — authenticated transport & notification correctness

Base: 59a75ce4bd4925a5bec75332994e78a925be0a3f; PR target integration/m-review-20261205.
M0 handoff: 4a9100a28012919b48fb5d3bf92a41977d2130d0.
Only companion-transport/ and phone-companion/ changed; M reproduction, core-contract,
C2/M1 and all other projects untouched.

## F4: authoritative replacement

Existing local Wi-Fi, DNS-SD, TLS 1.2/1.3, SHA256 pin, 256-bit shared secret,
AH1 code and Android Keystore/AES-GCM storage retained. AUH2 (0x41554832) at the
existing application auth handshake is a version gate for the snapshot extension;
both APKs must be updated together. Legacy AUH1 helpers remain for review/tests.
No legacy notification delta is accepted by the live Puck.

Each authenticated socket owns a fresh mailbox and SnapshotPublisher. Phone queries
current activeNotifications with current access, app allowlist and body policy, takes
up to 24 eligible items (latest first, stable tie break), and sends type 6: int64
positive sender revision, int32 count 0..24, existing bounded notification fields.
Snapshot frame <=256KiB, others <=32KiB; IDs <=128 chars, label 256, title 512, body
2048. Complete frame only is applied; empty is authoritative. Inaccessible listener
means no authorized items. Coalesced snapshot/dashboard slots are independent of
64-entry explicit text queue; late ACK cannot remove a replacement slot.
Phone uses a main-thread source query after auth, on event hints (100ms debounce)
and connected-only 5s reconciliation. No old callback content is reused. Each
permission/listener/allowlist/body/battery/dismiss policy change closes the active
socket and discards pending work, forcing a fresh authorization epoch/snapshot.
Explicit text never retries across a generation; retained editor permits manual resend.
Within a socket, ACK + dedup retained; bounded 1024 text IDs never evicted; next
unique text rejected at limit. No exactly-once persistence claim. Dashboard count
null, C derives from current snapshot; battery opt-in.

## F5: public API for M1/C2

CompanionModule.create(context) -> PuckCompanionTransport implementing M0
AuthenticatedCompanionTransport. Use authenticatedState, not legacy incoming
(intentionally empty). CompanionSnapshotStore owns the atomic state, with null
notifications = unavailable/awaiting sync, empty = authoritative empty. Sender
revision must strictly increase per socket; store revision increases on each
notification/dashboard replacement. Local CompanionGeneration is minted only
after TLS + secret authentication for every new socket. Captured identity is used
for callbacks; end(expected) cannot invalidate a different generation.
Invalidate snapshot/dashboard and previews on observed EOF/error, close, cancel,
forget, peer/authorization replacement; never retag pending data.

Integration sketch (M owns UI/lifecycle, no XR session here):
    val transport = CompanionModule.create(applicationContext)
    // Explicit enable: transport.startPaired()
    // Explicit local pair: transport.beginPairing()
    // Collect transport.pairingOffer (nullable PairingOffer StateFlow)
    // Secure UI: offer.code (AH1 QR payload), expiresAtElapsedRealtimeMillis
    // Observe registeredServiceName, hasPairing, authenticatedState
    // Cancel enrollment: transport.cancelPairing()
    // Stop: transport.disconnect() / close() (keep saved credential)
    // Forget: transport.forgetPhone() (delete credential and identity)
    val observed = transport.authenticatedState.value
    if (transport.authenticatedState.value.accepts(observed)) {
        // publish full snapshot; recheck at actual publication, including revision
    }
    // incomingText: Flow<CompanionDelivery<CompanionText>>; single M collector
    // preview only if transport.acceptsImport(delivery)
    if (transport.approveImport(delivery) &&
        transport.authenticatedState.value.accepts(delivery)) {
        // explicit import; recheck generation at actual commit boundary
    }
    // dismiss preview: transport.discardImport(delivery)

No auto save. 16 bounded queued/pending previews; clear on invalidation, already
dequeued delivery carries original identity, approval single-use. M clears its
own preview and queued HUD render immediately on invalidation even while D owns HUD.
Dismiss requires current Puck snapshot ID, captured phone generation, current
listener/access/filter/dismiss option and postTime. Disconnect never affects local HUD.
Wire pings every 8s; read timeout 25s detects silent partition subject to OS scheduling.
No instant physical disconnect detection or Doze guarantee.

## F9: actual NSD names and pairing

Android official guide https://developer.android.com/develop/connectivity/wifi/use-nsd
explains collision rename; onServiceRegistered returns actual name. Puck publishes
that callback name in registeredServiceName and pairingOffer. Phone discovers the
service type, dedups resolved endpoints, uses requested name only as priority hint,
tries renamed/different-name candidates. TLS pin checks trust manager and peer
certificate before Wire.authenticateClient sends secret. No name-based trust.
Pairing requires explicit Puck action (180s enrollment), private AH1 code and phone
confirmation. Existing code is QR-compatible; added explicit paste button. Native QR
scanner not added; M1 owns secure display/transfer UX. Cancel only pending enrollment.
Forget each endpoint locally; revoke on Puck to invalidate old secret even offline.

## Lifecycle / privacy

User-started connectedDevice FGS retained; no new permission, no reboot/process-death
autostart. StateFlow status with captured generation; connected-only reconciliation
and event-driven listener. Reconnect bounded backoff 1..30s, bounded discovery/candidate
count, TCP/TLS timeouts. Existing pinned coroutines-android dependency used. No logs
of notification body/title, keys, secret or payload. Android callback behavior and
screen OFF delivery remain device gates.

## Regression

Original M source unchanged. Executed Windows classpath equivalent of
tools/review/run-companion-replay-regression.sh with identical pinned compiler/JUnit
jars, files and JUnit runner on exact base: 2 tests/1 failure (removed notification
replayed). After Wire fix: 2 tests/0 failures. Legacy reuse guard discards non-text
pending work when starting another WireSession. This does not alone prove Android
source correctness. Permanent SnapshotRegressionTest exercises production AUH2
WireSession/loopback, SnapshotPublisher and AuthenticatedInbox: incomplete frame
before acceptance/offline removal/empty replacement, delayed revision and ACK,
old generation/callback/queued/dequeued import, dedup, queue bounds and rename hints.
Existing lost ACK after acceptance separately retained. ReconnectSecurityTest uses
production Tls.authenticatePhone, verifying pin mismatch never reaches secret approval.
Actual Android NSD callbacks, Keystore, FGS and two-device TLS NOT_TESTED.

## Changed files and device gates

Production: PuckCompanionTransport.kt, AuthenticatedInbox.kt, Wire.kt,
SnapshotPublisher.kt, AndroidLan.kt, PhoneLink.kt, RelayListener.kt, RelayPolicy.kt,
RelayService.kt, MainActivity.kt, phone build.gradle.kts, localized strings.
Tests: SnapshotRegressionTest.kt and strengthened ReconnectSecurityTest.kt; original
WireTest/FilterTest retained. Exact code SHA, PR, CI IDs and artifacts recorded after CI.
Test exact Puck/phone APKs: offline LAN, actual rename/collision, TLS/Keystore,
pairing cancel/expiry/forget, permission and policy change, Wi-Fi drop/truncated
snapshot, screen OFF/Doze, import approval and stale rendering, no private logs.
No install/device success asserted; BLE out of scope. M1 owns live app and permissions.
