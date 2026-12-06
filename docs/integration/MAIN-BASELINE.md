# Main consolidation - 2026-12-06

Canonical ongoing development: main. This is a source-history consolidation, not a release approval. Do not re-merge old feature/integration/audit branches. Preserve exact audit snapshots and historical evidence, including failures. Use [S7](../../S7.md) as the single current test entry point.

## Scope and evidence

- Prior main: 3ced939706acd3290df41852f1654d7c6235e115 (ancestor of latest S7; no divergent main changes).
- Latest verified S7: 64749b8a7c19f62e1ac64b1ec367f6ae7a80616b; CI [47556737012](https://github.com/Superl3/Aura_HUD/actions/runs/47556737012) SUCCESS. Contains the complete R4 product tree plus the latest paired identity/install and native non-capture evidence.
- Sole historical non-ancestor branch: test/s7-final-17f776b at 4ade618df65b71edfb54421e1ec35f3e69995799. Its only unique changes are three historical Stage0 failure evidence files; merged without conflicts. Read [original failure](../../evidence/stock-device/s7/S7-FINAL.md) in historical context, not as current HOLD Stage0 status. Its successor retests passed.
- Product source stays 6ca1f5d20e5a03a3d2efc33a10cc261bc775484e. [R4 acceptance](../audit/R4-ACCEPTANCE.md), [full CI evidence](../audit/R4-ACCEPTANCE-CI.json), [paired APK identities](../audit/R4-ACCEPTANCE-APK.json), [actual standalone retest](../../evidence/stock-device/s7/S7-R4-01-RETEST.md) and [latest paired installation checkpoint](../../evidence/stock-device/s7/S7-STAGE1-R4.md) remain exact evidence.
- Exact prior R4 source CI: 409/409 JVM, 104/104 repeated Linux socket cases; actual Puck synthetic codec/terminal corruption diagnostic passed. Both R4 default APKs (versionCode16) were verified installed with the historical test signer and matching hashes at the S7 checkpoint. Native startup, display submissions, control reentry, idle hide and consent cancellation observed. No optical/perception or actual capture proof.
- Remaining gates: actual camera-only and A/V short recording, FGS/permission/recovery and decode; real provider (separate approval), AUH4 payload/stress/recovery, 5/30-minute sustained media, wearer UX/optics. No release signing or release authorization. Previously retained signed APK paths were not found on the current connected host at last check; no guarantee those binaries or original test key are accessible here. CI artifacts have separate ephemeral signatures. No private media or signing key stored in Git. No device actions in consolidation.
- Source and build/test scripts of latest S7 are unchanged: only README, S7 entrypoint, this provenance document and three historical evidence files are added/changed. New CI results must be interpreted by exact commit/run. Use PR merge commit to preserve ancestry, not squash or force-push.

## Original remote tips at intake

All 46 listed tips (including original main and both S7 branches) are ancestors of the proposed consolidation. References are historical; existing audit freezes and commits remain available. Do not re-open old superseded PRs to reconstruct the baseline.

| Original branch | Exact SHA |
|---|---|
| audit/r4-targeted-independent-review | `38eaec9d439c9160478e708d056da9507e047783` |
| evidence/stock-device | `0c385175468a08b23389fd79e5331742f2122732` |
| feature/a2-renderer | `fd447a465f3b8b26c8d52d2357895c61a73bc5ad` |
| feature/assistant | `0f239ae585f2e4f96f64036031c13e1d249a9d25` |
| feature/b2-hardware | `59a75ce4bd4925a5bec75332994e78a925be0a3f` |
| feature/c2-utility | `0039aac59826be75e9698dea8548e9952f702357` |
| feature/companion | `5066d95a0faef0fcc9b92630d3f323e46af9584e` |
| feature/d2-assistant | `59a75ce4bd4925a5bec75332994e78a925be0a3f` |
| feature/e2-companion | `59a75ce4bd4925a5bec75332994e78a925be0a3f` |
| feature/e3-ai-companion | `a61c98c3f85fc9b12eeef71a1e10cb3e6df838d1` |
| feature/hardware | `171d74e81f20776dbf5a17ed795b8f84d56cf261` |
| feature/hud-renderer | `bbe25ab71ed8df31ec175af7718988529f049482` |
| feature/i-realtime-ai | `d8dd77962327dbb8771cec57552cf5bbd930bfc0` |
| feature/m3-contracts | `583ea5e71083e3068ed7a7daea88a2a9a99e661a` |
| feature/n-unified-connectivity | `73824d1a9060d28af0ebb75d9ca76ddd8173b556` |
| feature/p-media-engine | `359874ca193b523fb54753883773c4e5100af272` |
| feature/s7-product-ui | `b46ac0afd0df298b0f5361088482f92d3ef3e2f9` |
| feature/u-natural-ux | `a0a996682d9168e5a601ede93b5f181eaaa7c40d` |
| feature/utility | `8b2cfe9ab7d896d9dd1b914d8b979cb8fa444845` |
| feature/v-system-control | `c06bf4519a5037c0249631854ae374ae9197694c` |
| feature/x-openxr-expansion | `c35e2cf19af012e93656d315651e0b1cef11f3ae` |
| fix/r2-composition | `44154fcfe80f5e5abd3bd73658888422d340816b` |
| fix/r2-media | `a4b7f6b5e6bf40ecdcffbc4658ce3970c24d2aa2` |
| fix/r2-realtime | `f90f27c1b9385b4c53603bb9736c6c60890cfcd2` |
| fix/r2-xr-resilience | `9edc667f989652d5132e5d733f0b1914e92e270f` |
| fix/r3-media | `91953cb7ba6fe56f24e895b71c654343e77d58b0` |
| fix/r3-network | `08b099990d0c8b4398d7e37bdbad9e837b6924c6` |
| fix/r3-realtime | `a4ef2b183dfa2f0a0a9ec3303f3aeeff63f14620` |
| fix/r3-xr | `5771218d3208779c46344b2181a749b932bc7fdd` |
| fix/s7-r3-03 | `62de850305968fb2724d418f9f3554f5bdd29ca8` |
| integration/m-contract-v2 | `4e46f52ae7ab536a962f3c6e6626f5bbb6e3c4f9` |
| integration/m-live-composition | `20bff97022b709c20e4e4c5d741aa18c81505d84` |
| integration/m-review-20261205 | `4a9100a28012919b48fb5d3bf92a41977d2130d0` |
| integration/m2-live-rc | `1caecd24643c825dca4283619a035cf2f6de8e7c` |
| integration/m2-recovery-preview | `063e44eedbfe2d735ab8c7f46038de2a2b20d28a` |
| integration/m3-ai-media | `4b8019419dc2c947ae84d814ec0f2ed063aea270` |
| integration/r2-integrated-review | `f626eaaa3a56592b9221f1d5ba019ce3ad7a6eec` |
| integration/r2-remediation | `9b661c1af4724b587b8216f6630a48459bfb2f81` |
| integration/r3-integrated-review | `17f776b297fac6e18f2d43c0e1e647ec5ec9af19` |
| integration/r3-remediation | `0678cd3451cc640baf9a85e35a89f8745c8b534c` |
| integration/r4-acceptance | `efd4ab66e88863d40ad3866eacd07115b4f38e62` |
| main | `3ced939706acd3290df41852f1654d7c6235e115` |
| review/r2-audit-20261205 | `48545bd026fcb2dd3bca999769461f9d566d4fa0` |
| test/s6-input-probe | `4b8019419dc2c947ae84d814ec0f2ed063aea270` |
| test/s7-final-17f776b | `4ade618df65b71edfb54421e1ec35f3e69995799` |
| test/s7-final-r4 | `64749b8a7c19f62e1ac64b1ec367f6ae7a80616b` |
