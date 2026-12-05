# N wireless bridge candidate

Base: Superl3/Aura_HUD 583ea5e71083e3068ed7a7daea88a2a9a99e661a (M3 PR #22).
Prior implementation: Superl3/S3XRealOneProTool PR #8,
8cdebbc99113dc43f3199e1ee8098db03b9a8453, puck-wireless-bridge.
Derived Java SOCKS/relay, Wi-Fi identity, group watchdog and native VPN adapter
retain upstream Apache-2.0 license (UPSTREAM-LICENSE). HEV is pinned to
0a05221275a51a884d93328c55fc2fbc9e9b6974; source-build NDK 29.0.14206865
and upstream notices. Existing OpenXR NDK 27 remains untouched.

## Connection flow (candidate, Android 10+ group host; Puck API 34)
1. Phone Aura Companion > Wireless connection: start local connection. Wait for
   group/address ready. No cellular request or generic relay until explicit opt-in.
2. Bond phone and Puck using Android Bluetooth settings if not already bonded.
   Start Phone listens, select the Puck. Puck Controls > Wireless connection >
   Puck connects, select the phone. Reverse direction is supported.
3. Secure selected-bond RFCOMM exchanges PB3 (128-bit random WPA2 passphrase,
   192-bit SOCKS credential) and AH1 pin/secret (or saved-pair marker) in one
   session. Old PB1/PB2 formats are parsed only for compatibility tests, not
   imported. AUH3 TLS authentication is still mandatory. Both existing pairs
   must be saved or both fresh; reset both explicitly if mismatched.
4. Approve Android Wi-Fi save and join the exact private group. Some firmware
   requires Wi-Fi Settings and "stay connected without Internet". If save UI
   is unavailable, Puck Recovery can reveal only SSID/WPA2 in a secure dialog.
   No system proxy or repeated IP/port entry. Same-LAN manual pairing remains
   a separate advanced fallback.
5. Puck starts existing AUH3 listener, preferring provisioned Wi-Fi. NSD is
   network-scoped. UDP rendezvous on the exact group address is a bounded
   untrusted endpoint hint; it never conveys credentials and cannot bypass
   existing pinned TLS. Phone reconnect uses stored AUH3 credential; Puck
   explicitly starts saved connection. Current DHCP/default route can replace
   a stale saved group-owner IP; ambiguous/off-link routes fail closed.
6. Local notifications, AI relay, and recording transfer preserve M3/E3 consent.
   They work without device VPN. No auto-start of AI, file transfer or VPN.
7. Optional Internet: explicitly start phone Internet sharing and separately
   approve Puck Android VPN. Only a currently AUH3-authenticated peer matching
   the private group's current host can start it. Host binds TCP/UDP/DNS to
   cellular Network; stops pending connects on revoke. Native HEV lives in
   :n_vpn, other Puck apps route through tunnel; AuraHUD itself is excluded
   and uses separately authorized E3. Existing VPN may be displaced by Android.
   VPN does NOT guarantee kill switch; stopping/revoking can restore ordinary
   routing. VPN startup/health state is not proof of Internet connectivity.

## Build
CI builds immutable HEV source before APK assembly. Local offline build may
reuse HEV binaries and license assets from exact prior successful PR #8 CI
run 47299160757 artifact 15822897519 (same JNI adapter), not a new native build.
Extract only lib/*/libhev-socks5-tunnel.so to
wireless-bridge/build/generated/hev/jniLibs and assets/native-licenses/* to
wireless-bridge/build/generated/hev/assets. Verify pin and artifact identity.
Without these generated inputs local APK explicitly reports VPN unavailable;
the full integration evidence gate requires arm64 HEV and licenses.

## Hardware acceptance, not established by code or CI
Do not disrupt S7, remove existing apps, or change Wi-Fi with wireless-only
ADB and no independent recovery path. See docs/integration/N-HANDOFF.md.
