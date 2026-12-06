# N R2 ? Verification results

## Exact source and handoff

- Common remediation reference: `9b661c1af4724b587b8216f6630a48459bfb2f81`.
- N10 ancestor: `47a2c1e263282188f7b5fb31932700cfc8e87d6f`.
- N12 input: `54e533d1e4ccc44a1e6d9c601b03c848a3036de8`.
- **Accepted for N host verification / targeted audit:** `a19e360b1de96798346b6a9587d3210f5a76e547`. This is the actual source tested by push CI, not this documentation-only follow-up.
- [N10-to-tested-N delta](https://github.com/Superl3/Aura_HUD/compare/47a2c1e263282188f7b5fb31932700cfc8e87d6f...a19e360b1de96798346b6a9587d3210f5a76e547) (includes N11/N12). [R2-only delta](https://github.com/Superl3/Aura_HUD/compare/54e533d1e4ccc44a1e6d9c601b03c848a3036de8...a19e360b1de96798346b6a9587d3210f5a76e547).
- Read-only merge-tree preview against the exact common reference succeeded (tree e86ea58dcb92e4f7568a5d5d102dd800c4f70042); not an integrated build or actual merge. RM coordinates integration once after targeted review. Existing draft [PR #23](https://github.com/Superl3/Aura_HUD/pull/23) kept on its original target; no modifications to the common base, main, frozen audit, other worktrees or physical devices.

## Test and CI results

| Evidence | Source | Result |
|---|---|---|
| N12 red regression | 54e533d | R2-010: EOFException on authenticated health handshake after 64 data sessions; R2-017: AssertionError frame 1026 |
| Windows build3 | a19e360 code | 299 tests, 53 suites; 0 failed/errors/skipped; both debug APKs assembled |
| [Linux push CI 47528467406](https://github.com/Superl3/Aura_HUD/actions/runs/47528467406) | a19e360 exact checkout | SUCCESS; downloaded XML: 299 tests, 53 suites, 0 failed/errors/skipped |
| [Linux PR CI 47528473192](https://github.com/Superl3/Aura_HUD/actions/runs/47528473192) | merge checkout 40e873d9ca860f91fab066e05384b0a70b7bafa6, head a19e360 | SUCCESS; downloaded XML: 299 tests, 53 suites, 0 failed/errors/skipped |
| [N Linux repeated sockets 47528467495](https://github.com/Superl3/Aura_HUD/actions/runs/47528467495) | a19e360 exact checkout | SUCCESS; downloaded per-round logs/XML: 8/8 exits 0, 10 tests per round, 80 total, 0 failed/errors/skipped |

All push CI steps succeeded, including native host regression, synthetic gateway regression, pinned N VPN engine and licenses, all module tests, integration evidence, standard Puck/phone APK and explicit natural gesture trial build. Integration evidence artifact 15936960034 and unit test artifact 15936790690 belong to the exact tested code. The repeated socket artifact contains source_sha and all eight round logs/XML. This is N-only CI, not acceptance of the full R2 integration.

Windows build1 retained one pre-existing SOCKS UDP authentication connection reset and one new TLS-test assertion (fatal TLS alert byte 21 before EOF); the latter was corrected to verify bounded drain and closure. Build2 saw a compile mismatch while the final GroupShutdown edit was being made; build3 was stable after edits. Linux 80/80 is evidence against recurrence in those Linux executions, not proof of the cause of the intermittent Windows failure. No ignored tests or lowered acceptance thresholds.

### Exact push debug APK build provenance

From run 47528467406 build-info.txt:

- Puck: SHA-256 `4b2bd14a7c2ff1b04761cd5ad06ad56c72bdbffe28498caf7045cc1ade67a8ec` (artifact 15936790679).
- Phone: SHA-256 `3c33b0aac9c28e50a91ebfd4b55a6abd41fe03173e62bb8bf22d4d9476db531a` (artifact 15936606091).
- Natural trial is separate artifact 15936193065. These are build provenance, not an installation/signer acceptance record.

## R2 item ledger

| ID | Tested fix SHA | N host disposition | Remaining device/integration gate |
|---|---|---|---|
| R2-010 | a19e360 | Reproduced then fixed; actual saturation/health/half-close/revoke socket regressions pass | Real HEV/VPN saturation, genuine network loss, consecutive probe and revocation behavior |
| R2-017 | a19e360 | Reproduced then fixed; 1100 one-shot and 1100 group operations, stale replay and queue expiry tests pass | Paired AUH4 update, AUH3 mismatch fails closed, saved credentials, real lane/reconnect/consent |
| R2-025 | a19e360 | Code fix, diagnostic decision tests pass; Android UI/service runtime not tested | API34 location off, redacted SSID and exact private network state, no unauthorized VPN start |
| R2-026 | a19e360 | Bounded mitigation; actual pinned TLS slow-source test, timeout and cancellation pass | Android TLS and network churn, no competing authenticated session |
| R2-027 | 1787c81 + a19e360 | N11 serialized stop retained; extra create/removal epoch decision tests pass | Actual Android delayed create/remove callbacks, unrelated group and unconfirmed timeout; N12 recovery recheck |
| R2-032 | a19e360 | N portion PASS: independent Linux 8 rounds / 80 actual socket tests; full N push/PR CI PASS | RM exact integrated CI/repetition, independent audit and all release gates |

Full per-item design and limitations: [N-R2-HANDOFF.md](N-R2-HANDOFF.md). AUH4 is a deliberate paired compatibility gate (not an authentication downgrade); no device update or reset performed. Native OpenXR remains unchanged. N11/N12 physical evidence is historical only. Final R2 release/device status remains HOLD pending RM/re-audit/S7.
