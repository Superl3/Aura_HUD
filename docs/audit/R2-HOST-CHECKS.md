# R2 checkout verification (2026-12-05)

Integrated production source: b57b78d6d05979287eea8c2c2a1cf7ddbabebf8d
Production tree: acaf619d063affac95ded12fd00cac50867745ee

- Relative Markdown links in AUDIT.md, README.md, R2-STATUS, R2-REPRODUCE and S7 index: PASS.
- All 11 exact input commit SHAs in R2-SNAPSHOT.json are ancestors of the production merge: PASS.
- Exact production commit/tree vs provenance manifest: PASS.
- Synthetic Gateway regression replay (4 existing + 4 S7 tests): 8/8 PASS, Python runner exit 0, 0.859s. Used isolated existing aiohttp venv; no live provider calls.
- Native mailbox/frame policy test: PASS, C++17 g++ with -Wall -Wextra -Werror -pthread. WSL Ubuntu-24.04. Bash script on Windows checkout initially failed because CRLF produced an invalid pipefail option; direct compile/run of the same source passed. No production code change.
- No real device operations, no APK installation, no provider credential access, no raw media copied. Android integrated build not run locally as part of snapshot assembly. Remote CI should independently verify the exact audit head; check its run rather than infer success from earlier module CI.

This is review preparation, not the independent review itself.
