# R3 — targeted independent re-review of R2 integrated repairs

**HOLD S7 / NOT A DEVICE OR RELEASE CANDIDATE.** This is the one integrated source tree for R3. Use the exact commit provided by the coordinator, not moving lane branches or older PRs. Do not assemble a new tree from the individual PRs.

Repository: Superl3/Aura_HUD
Branch: integration/r2-integrated-review
Audited R2 baseline: 48545bd026fcb2dd3bca999769461f9d566d4fa0
Remediation intake: 9b661c1af4724b587b8216f6630a48459bfb2f81
Five-lane merge before integration fixes: 47d32838427e3885d6215201e7ebc5f0e454a75c

## Read order

1. [Integrated handoff / disposition and evidence](docs/audit/R2-INTEGRATION-HANDOFF.md).
2. [Original independent audit (unchanged)](docs/reviews/R2-INDEPENDENT-AUDIT.md) and [original remediation gates](docs/audit/R2-REMEDIATION-GATES.md).
3. Inspect the production code and relevant regression tests in this checkout; use the lane handoffs linked in the integrated handoff for specific issues only.
4. [Historical S7 physical evidence](evidence/stock-device/s7/README.md), [N evidence](docs/integration/N-HANDOFF.md), and R2 audit status are historical observations, not proof of this candidate.
5. Independently examine the delta from audited SHA to this integrated commit, focusing on R2-001..032 and N10->accepted N. Produce one R3-INDEPENDENT-REVIEW.md with exact reviewed SHA, issue-by-issue dispositions, remaining P0/P1, evidence and proposed minimal corrections.

## Specific re-review priorities

- Real API34 FGS startup and binding/promotion legality: failed/late permission/channel/stop/duplicate starts; no capture before ownership+promotion. Check the actual ProcessMedia and MediaCaptureService path and Robolectric tests. Device behavior remains pending.
- End-to-end playback: bounded bytes, fast 20s burst, actual player completion/played duration, PCM sequence and freshness, cancellation and generation gates. RM must not approve a tool while audio plays. Check authoritative controller phase before dispatch and fresh F2 input; Enter never approves. Confirm private payload/tool dispatch paths after revoked consent.
- RP media recovery: startup scan gate, valid-prefix salvage, timestamps, queue and overrun telemetry, invalid/orphan handling, 30min/3GiB cap and export policy. Camera/mic/encoder teardown uncertainty must retain ownership.
- Optional tracking failure, READY reentry, hidden layer and revision fencing, async raster. Debug and release real native fault injection.
- N11/N12 plus R2 N changes: AUH4 compatibility, monotonic one-shots, TLS preauth pool, SOCKS saturation/health and group ownership; evaluate reentry and revoke. No AUH3 fallback; both apps updated together only with compatible approved signer.
- Strict wrapper/locks/checksums/HEV provenance. Local Windows bridge failure is not waived; examine exact Linux integrated CI and eight-round evidence. Stable S7 signer is unprovisioned. Do not read secrets or deploy actual provider.

No real device operations, live paid API requests, other worktree modification, main merge or automatic fixes. All host tests may use synthetic fixtures only. Distinguish code correction, risk mitigation, host tests and physical verification. Audit this checkout only. New independent R3 report is not part of the frozen R2 audit.
