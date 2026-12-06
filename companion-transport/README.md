# E: Companion transport v1 (integration candidate)

Base 3ced939706acd3290df41852f1654d7c6235e115. Only E-owned paths are changed.
S verified BLE adapter/scanner acquisition, not scan/GATT. No live LAN test in S.
Local IPv4 Wi-Fi (same network, no WAN/server requirement), DNS-SD _aurahud._tcp.,
ephemeral TCP port bound to the Wi-Fi interface. Discovery is untrusted; exact SHA-256
certificate pinning and a random 256-bit shared secret inside TLS 1.2/1.3 authenticate
the two endpoints. Explicit Puck action opens a 180s enrollment window; phone requires
confirmation. The AH1 code is a secret, not a numeric PIN; transfer privately, do not log.
Pairing is persisted only on successful authentication, using AES-GCM and Android Keystore.
Single peer, no root, no proprietary APIs. A copied credential could impersonate the
phone; revoke at Puck. Local forget removes local credentials, not remote ones.

## M integration (required before live Puck use)
- Add INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE to app Manifest after review.
  No shared permission or app entrypoint modified by E. Check NSD multicast on API 34.
- Create one CompanionModule.create(applicationContext). Preserve createMock() only for
  explicitly labeled demos. Start disabled; startPaired() on explicit enable if saved,
  beginPairing() only on a local user action. Show PairingOffer.serviceName and .code
  only in secure local UI (FLAG_SECURE); dismiss on expiry/pair success or close.
  The 90-character code needs a secure QR/transfer UX before production. Do not expose
  in HUD logs, screenshots, telemetry or diagnostics.
- Collect connection, hasPairing, incoming and incomingText in owned lifecycle.
  CompanionPeer("phone") is a local identifier, not an authentication factor.
  connect() waits for authentication; startPaired() starts listening asynchronously.
  close()/disconnect() stop I/O, clear transient queues, preserve saved credential;
  forgetPhone() invalidates old credential and server identity. Pairing UI should
  explicitly confirm forget; phone should also forget locally. Keep Puck usable offline.
- incomingText is E-local typed event bridge (MEMO/TELEPROMPTER) because core-contract
  v0.1 has no corresponding CompanionMessage. M/C must route into explicit local
  import/review UI, not overwrite user memo or display an unsolicited HUD overlay.
- Clear companion notification snapshot/dashboard fields on disconnect; don't replace
  local Puck battery/time with phone values. Update snapshots by opaque ID, remove on
  DismissNotification; remote dismiss only on explicit action, phone opt-in required.
  The NotificationListenerService is phone-only. User can disable independently.
- Phone module compiles canonical wire sources via AndroidSourceSet.kotlin; no new
  library dependency or duplicate source files. If shared code grows M can approve a
  dedicated module. AGP docs: https://developer.android.com/build/migrate-to-built-in-kotlin
- Retain target 36/min 34 Puck, min 28 phone. Android 17 target 37 needs separate local
  network permission migration: https://developer.android.com/privacy-and-security/local-network-permission
- Phone connectedDevice foreground service uses CHANGE_WIFI_MULTICAST_STATE as documented
  prerequisite (temporary discovery multicast lock on old Android), user-started only:
  https://developer.android.com/about/versions/14/changes/fgs-types-required
  Service not restarted on reboot/process death. Grant notification access in Settings;
  no ADB permission grant. Phone notification POST_NOTIFICATIONS denial does not itself
  grant notification access or invalidate TLS.

## Boundaries and verification
Wire: bounded 32KiB frames, 64 pending, 1024 received ID history, max 2min pending,
process-lifetime ACK/dedup, resend unacked on re-connect. ACK means accepted by mailbox,
not rendered/saved. No durability or exactly-once across process death/history eviction.
No offline notification send; after reconnect active allowed notification snapshot.
Private titles may still be sensitive; allowlist empty, bodies/battery/dismiss off by
default, secret/ongoing/group summaries blocked. No raw notification keys on wire.
App filter changes drop pending payloads and reconnect; already delivered data cannot
be retroactively recalled, so M must clear companion snapshots on disconnect.
Phone notifications with system-restricted sensitive contents may be redacted by OS.
No BLE or Wi-Fi Direct implementation: Wi-Fi client isolation, multicast/IPv4 unavailable,
or out-of-range -> standalone Puck. BLE/GATT needs its own device tests before adoption.
No actual Keystore/TLS/NSD/FGS or two-device behavior claimed by JVM tests.

Device gate: compare exact APK SHA/OS; offline same-Wi-Fi discovery; wrong code/cert,
timeout and revocation; allowlist/secret filtering with synthetic notifications; battery
and text consent; drop/rejoin Wi-Fi and ACK retries; foreground/background and permission
revocation; unpair/relaunch; Puck local HUD remains independent. Record counts/status
only, no payloads or secrets. No Puck UI integration or hardware install in E branch.
