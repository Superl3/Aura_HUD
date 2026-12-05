# N — Unified Connectivity & Companion UX

Date: 2026-12-05 KST
Branch: feature/n-unified-connectivity
Stacked PR target: feature/m3-contracts (M3 PR #22). Retarget to
integration/m3-ai-media after M3 accepted; do not merge M3 or main here.
M3 parent: 583ea5e71083e3068ed7a7daea88a2a9a99e661a.
Prior bridge: 8cdebbc99113dc43f3199e1ee8098db03b9a8453.
Status: N source candidate / physical acceptance pending. See PR checks and
exact build evidence; no release or device success inferred.

## Implemented
- Shared wireless-bridge module, role-specific manifest/services/secure screens.
- Local group creation independent of cellular/Internet relay; bounded group
  creation, query, uplink validation, startup and recovery states.
- Bidirectional secure Bluetooth exchange PB3 and AH1 (or saved marker).
- Stored profile via Keystore AES-GCM; no cleartext profile logs, no secret
  Intent or UDP discovery. Existing AUH3 pin+generation remain authoritative.
- Exact provisioned SSID, DHCP/current route and source-bound discovery hints;
  NSD and same-LAN fallback. No system proxy config.
- Companion status and cards; E3 notification, memo/script, AI, transfer
  controls retained. Internet sharing separate. No automatic file upload or
  model requests. No new remote-control commands in N; existing commands only.
- Optional public-destination, cellular-bound TCP/UDP SOCKS + isolated VPN,
  separate explicit approvals; current authenticated peer must match current
  private host before VPN start. Closing relay revokes pending connects.
  DNS request already dispatched may complete after revoke; no new sockets.
- Wi-Fi settings fallback and secure credentials dialog, no silent permission
  grants. Android 9 phone remains same-LAN only; compile/target SDK36 unchanged.
- Existing native OpenXR lifecycle/ownership, media/AI gates unchanged.

## Test / artifact provenance
Local Windows JDK17 / Gradle9.6.0 / SDK36 / NDK27 OpenXR; generated HEV from
prior exact verified successful CI run 47299160757, artifact 15822897519.
Source APK SHA256 2f8325ae16fbae53e2c4d4884b719125172b65e6d6a47fee969e37435cf418fc.
arm64 HEV 428f8fce87caf7bcbcbd926aa3d93f047942f9d7af92f41bef269cae7c233d42.
armeabi-v7a 3c6947ae8b6f846a4292c650117912a92264fcead8888cc56cf4c0fe5035cf6b.
x86_64 423c76c2c8454ed6bd46965d2bd709eb334891b7b89b7514c2aedcaa5086b206.
Pinned HEV commit file and unchanged JNI adapter checked.
This is reused native binary provenance, not a claim of local HEV rebuild.
Remote Linux CI independently builds the pinned HEV source.

Local intermediate build 3: 262 tests passed, both APKs and manifest gate PASS.
After route/egress hardening: both APKs compiled; 17 bridge tests include 4 new
route/egress tests. Windows loopback SOCKS tests intermittently reset/timeout
across test cases (including with -Djava.net.preferIPv4Stack=true).
No failures removed or ignored; final CI and exact test outcomes must be read.

## Device acceptance matrix (not run unless evidence recorded)
D01 exact signed paired APKs, package/version/hash and backup/rollback.
D02 private group without cellular, actual group/IP, no unexpected hotspot.
D03 paired Bluetooth both directions, wrong bond, timeout, cancel, saved mismatch.
D04 Android save/join, exact SSID, permissions denied, reboot reconnect.
D05 AUH3 pinned TLS and UDP hint on real P2P; wrong pin/secret, same-LAN fallback.
D06 synthetic notification/add/change/delete, memo, recording transfer hash,
    E3 approved AI relay (no provider charge without separate approval).
D07 separately approved mobile relay and VPN; real DNS/HTTPS from another
    Puck app, UDP/QUIC, IPv6, alternate VPN/revoke, and no accidental bypass
    claims. VPN interface/health probe is not Internet proof.
D08 loss/reconnect cellular and Wi-Fi, changed GO address, group stop while
    VPN/AI off/on, stale generation, no unintended uplink or silent consent.
D09 5/30 min screen-off, throughput, battery and thermal vs hotspot.
D10 exact UX on Puck optical view, notification and real state, Korean labels.

Observed read-only in N: Puck and Galaxy ADB attached, both report
android.hardware.wifi.direct and android.hardware.bluetooth. Old 0.5 bridge
installed on both. Puck had live M3 ControlsActivity; phone actively used.
Both ADB paths wireless. No device install/permission changes/network switch
or new physical pairing attempt in N so far. Old 0.5 failure not reproduced;
do not claim D01-D10 or Internet success. S7 still owns existing device trial.
Reserve both devices and obtain independent ADB/recovery before D02/D04.

## N2 / physical Wi-Fi recovery candidate

Read-only device continuation (2026-12-05): USB Puck transport restored. Both
installed N0 APK SHA256 matched 557e400 candidate; Puck secure N screen showed
saved profile present, exact private Wi-Fi not joined, AUH3 DISCONNECTED.
Puck WifiConfigManager had old bridge and new PB3 (8-hex SSID suffix) saved
network entries. Both reported hasEverConnected=true and
NETWORK_SELECTION_DISABLED_NO_INTERNET_PERMANENT, one no-Internet report each.
This directly identifies a saved-network selection blocker, not proof of
every earlier association or TLS failure. Phone locked and group/relay off.

Add explicit Android WifiNetworkSpecifier local-only request for AuraHUD,
owner/generation-scoped to existing PuckCompanionTransport. No global routing,
saved-network toggles, credentials in logs, or permission bypass. A pending
request never uses unrelated LAN; callback-selected network needs Wi-Fi
identity, IPv4 and on-link host. Release on explicit action, profile change,
forget or transport owner close. Existing saved system Wi-Fi remains separate.
System-wide VPN is deliberately not enabled on this experimental app-scoped
route; test device-specific ownership and routing before expanding it.
Android reference:
https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap
Physical validation pending. This is a source candidate, not a measured fix.

N0 physical continuation: phone group created with Internet relay disabled;
selected-bond RFCOMM completed on both screens, Puck saved profile and system
Wi-Fi. Manually selected exact PB3 in Android settings. Puck reported exact
Wi-Fi joined and both devices had same-subnet IPv4; bidirectional ICMP and
shell source-bound TCP connect to the live registered AuraHUD port succeeded.
AUH3 remained CONNECTING on both, including a renewed offer while already
joined. No app TCP session established in observations. Shell TCP is not
app-UID reachability or TLS proof. Do not infer the precise discovery failure
without runtime phase evidence. Add sanitized discovery RX/accepted and TX
counts, host/route failure codes, and phone TCP/TLS/AUH3 stage to N2 UI.
No user messages, credentials, API request, or external upload.

## N3 / TLS signing compatibility

On N2 (7751cd9), both installed candidate hashes matched. Phone group and
Puck system Wi-Fi rejoined. Bluetooth exchange completed. Puck discovery
sent=13 and phone rx=14/accepted=14; phone advanced to TLS_OR_SESSION_FAILED
after TCP_CONNECT. Actual Puck CryptoUpcalls log showed repeated
InvalidKeyException / AndroidKeyStore Incompatible digest (-13) during TLS.
Both device clocks agreed. This is a TLS private-key signing blocker, not
loss of UDP or TCP reachability.

Android KeyGenParameterSpec.Builder.setDigests documents DIGEST_NONE for
TLS stacks which precompute digests. Fresh enrollment creates a separate v2
RSA signing key with NONE and SHA-256/384/512 and PKCS1/PSS signing paddings.
Saved pin chooses only its exact existing certificate, no silent rotation or
trust bypass. Single server key manager selects that alias; static RSA key
exchange disabled (no decryption purpose added). Explicit forget clears both.
See https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder#setDigests(java.lang.String...).
N2 PR CI initially failed resolving Maven Central okhttp due HTTP 429, not
a Kotlin compiler failure; local exact build 268 tests passed.

## N5-N8 / physical networking and remaining acceptance

N5 adds explicit VPN STOP: release TUN/callbacks before stopSelf; isolated
native process exits even if Android retains the bound service. Independent
probe APK in tools/n-network-probe is not a production module. N6 preserves
pinned AUH3 identity on saved reconnect: exact private UDP source can use
an on-link socket when OEM Network socket creation raises SocketException.
N6 source 9671f90: 270/270 local tests and push/PR CI PASS. Real saved
reconnect passed without Bluetooth repetition, credential or endpoint entry.

N7 26d21638a6794dc3e5fc90d4edabbc9fea093b9e: 273/273 local tests and
both installed APK hashes matched. Synthetic ordinary app UID initially
failed DNS and IP HTTPS in cellular-only mode; HEV SOCKS diagnostics proved
auth=22, reqTCP=2, reqUDP=19, health=1, handshakeErr=0, egressErr=21
(last UDP_EGRESS/SocketException). Phone had an unrelated active VPN.
Do not conclude this proves the underlying cause of every egress failure.
Cellular-only mode now refuses to bypass an active phone VPN; separate
explicit current-phone Internet mode may use its existing VPN or Wi-Fi.
A selected network must pass actual TCP socket creation, UDP bind and
small HTTPS 204 preflight, not framework VALIDATED alone.

N7 physical CURRENT mode succeeded with the phone's existing VPN unchanged:
probe default_is_vpn=true; UDP_DNS=true; SYSTEM_DNS count=2;
HTTPS_DNS status=204; HTTPS_IP status=301; END same_vpn=true.
Phone relay: TCP=7 UDP=25 bytes=414282 reject=0 error=12;
auth=45 reqTCP=19 reqUDP=25 health=1 handshakeErr=0 egressErr=12.
Individual destination failures still possible; no universal Internet,
QUIC or sustained throughput claim. No manual proxy configuration.
Phone sharing-only stopped and AUH3 CONNECTED/AUTHENTICATED remained.
Puck app STOP in earlier N6 trial left agent and process absent; later
probe navigation hit XR visibility barrier, so explicit AuraHUD-only
Android VPN Settings disconnect was used and agent/process absent verified.
Unrelated phone VPN untouched. No paid provider call or personal payload
sent by the synthetic probe.

N8 retains last uplink result even after periodic group status refresh and
pins CURRENT to the exact network selected at approval. A changed or lost
default network stops the relay; explicit renewed approval is needed.
CELLULAR stays separate and may not silently fall back to Wi-Fi/VPN.
Physical cellular-only with no phone VPN, app-only Wi-Fi request,
long-duration/QUIC and E3 real payload acceptance remain open.

## N9 / owner-scoped local Wi-Fi recovery
N8 follow-up physical tests: both CELLULAR (phone VPN absent) and CURRENT
modes passed ordinary app UID UDP DNS, Android resolver, HTTPS 204 and
IP HTTPS 301. Cellular repeated three times, then trial VPN/relay/probe
removed and the user's AdGuard VPN restored. N8 app-only exact Wi-Fi
request READY with AUH3 authenticated (system Wi-Fi also joined). On phone
group stop/restart, app-only state LOST and no unattended reconnect by
34.8 s; explicit saved-profile request restored AUH3 without enrollment.
N9 preserves explicit app-only intent across loss and terminal request
failure. A previously READY platform request earns one replacement after
3 s; old callbacks are invalidated, exact saved profile unchanged. Denial,
timeout, identity mismatch or loss before READY needs explicit retry.
Disconnect/forget/close cancel pending recovery. Never silently choose an
unrelated network while app-only intent is active. Android may still require
approval. Phone disconnect diagnostic resets to IDLE. Added three lease
regressions. Device recovery confirmation pending.

## N10 / bounded exact-AP return gate
N9 exact app-only Wi-Fi READY and both AUH3 authenticated on the physical devices. Phone local group stopped via UI; Puck automatic replacement REQUESTING and AUH3 CONNECTING; phone DISCONNECTED / IDLE. Phone group recreated and address ready; Puck replacement ended UNAVAILABLE_OR_DENIED. This reproduces the unattended recovery gap, not a successful N9 fix. Exact framework failure reason not captured; timing of AP return is a candidate cause, not proven.
N10 does not spend a replacement before fresh exact SSID scan evidence after loss. Foreground-only wait bounded to 90 s, three scan attempts at most and 30 s spacing, no location/settings changes, no retained scan list. Scan result is availability evidence only; Android approval and AUH3 certificate/secret validation unchanged. Failure or denial remains terminal until explicit retry. Existing lease generation prevents stale callback revival; explicit release cancels wait. Three pure regressions for stale/unrelated observations, bounded scanning and delayed return. Physical N10 verification remains required.
All physical actions after shared-device instruction use individually queued Shubi ADB shell calls; no hidden Python ADB scripts. No other app/VPN changes.

## N11 / platform fallback and serialized phone group shutdown
N10 failure reproduced. Read-only physical investigation: phone group
formed, GO frequency 5745 MHz; Puck cached scans lacked the project AP but
included other APs at 5745 MHz. Channel 149 unsupported is not established.
A single explicit retry of the exact saved app-only network then reached
READY and AUH3 CONNECTED on the same installed N10, without new credentials.
Therefore public scan cache absence is not treated as proof of AP absence.
N11 preserves exact SSID/passphrase, uses fresh scan evidence as acceleration
only, and after 20 s makes one Android specifier request even without a scan
match (90 s request timeout; no automatic retry after denial/unavailable).
The 90 s foreground wait remains bounded. Stop/forget invalidates callbacks.
Phone stop now revokes relay immediately, serializes group query/removal
until verified absent or 20 s timeout, then closes only its own channel.
No delayed remove from a dead service. Start button disabled during teardown.
Unconfirmed removal is explicitly reported. Compatibility 2.4 GHz is the
new default, automatic band selectable before start; actual GO frequency
and client count shown. No other group removal, no consent bypass.
Physical N11 validation required. Both APKs built; three new regressions.

## N12 / authenticated Bluetooth readiness for longer interruption
N11 physical results: both APKs installed through Shubi, Puck installed
bytes matched local candidate. Explicit 5 GHz group stop confirmed, 2.4 GHz
new group at 2462 MHz, client=1, both AUH3 authenticated. A 32 s group
interruption reproduced auto request failure; one saved exact request
restored authentication. A subsequent short stop/restart transaction
(3.56 s from stop action through restart action) recovered Puck app-only
READY and AUH3 CONNECTED without any Puck input. Second short transaction
3.05 s; phone observation expired in shared-device queue, so no second PASS.
N11 push/PR CI succeeded (47521131580, 47521136793).
N12 optional readiness channel: selected bonded peer stored encrypted and
bound to the PB3 profile token. Existing pairs may explicitly choose their
already bonded peer once on each device; new explicit provisioning records
the selected peer. No automatic bonding or discovery of arbitrary devices.
Secure RFCOMM with independent 32-byte client/server challenges and
domain-separated HMAC authenticates readiness only. No Wi-Fi credential,
media, Internet permission or AUH3 payload is sent. Phone listener lives
only inside the explicitly started local group service. On Puck loss,
configured mode waits up to 180 s for authenticated group readiness, then
issues a single exact-network Android request; no retry after denial.
Probe deadline 6 s, spacing 8 s, cancellation invalidates pending callbacks.
Without configured bond, N11 bounded fallback remains. Actual Bluetooth
readiness and extended interruption acceptance require device verification.
Local N12 build20 and build21 produced both APKs but full unit tests failed
in existing Windows SOCKS loopback tests (timeout/reset). Three new HMAC
tests passed. Preserve both failure logs; do not claim local full PASS.
