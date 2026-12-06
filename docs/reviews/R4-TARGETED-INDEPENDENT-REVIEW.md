# R4 — R3 Remediation & S7 Targeted Independent Review

- 감사일: **2026-12-06 KST**
- Repository: **Superl3/Aura_HUD**
- 감사 대상: **`62de850305968fb2724d418f9f3554f5bdd29ca8`**, `fix/s7-r3-03`
- 검토 PR: [#35](https://github.com/Superl3/Aura_HUD/pull/35), 대상 `integration/r3-integrated-review`
- 감사 작업: 별도 clone에서 소스·호출 경로·테스트·실기 기록·정확한 CI 산출물을 재검증했다. 개발팀의 disposition은 입력 자료로만 사용했다. 제품 소스 수정, 다른 작업 디렉터리 변경, 기기/ADB, 외부 AI 호출, 키/비밀번호/사용자 데이터 열람, PR 병합 및 main 변경을 하지 않았다.
- 이 브랜치에는 이 보고서와 `R4-AUDIT-EVIDENCE-INDEX.md`만 추가한다. 원시 로그·APK manifest·환경 메타데이터·fixture 묶음은 별도 로컬 감사 보존본에 유지한다. 과거 감사 문서는 수정하지 않았다.

## 1. 최종 판정

| 대상 | 판정 | 근거와 의미 |
|---|---|---|
| **PR #35 통합** | **GO** | 관찰된 정상 synthetic MP4 오거부와 진단 cleanup 순서를 수정했다. live known-PTS 5ms 기준, 미검증 partial 비공개, 소유권 격리를 유지한다. 정확한 HEAD와 PR merge tree의 신규 전체 CI가 성공했다. 새로 입증된 P0/P1 또는 이 PR의 출시 차단 회귀는 없다. 아래 OPEN P2를 별도로 인계해야 한다. 이 판정은 병합 실행이 아니다. |
| **최종 생산 APK 실기 검증 진입** | **HOLD** | 코드/CI/standalone Stage 0 관문은 다음 단계 준비에 충분하다. 그러나 승인된 호환 signer로 만든 최종 Puck/Phone 쌍, 실제 설치 대상과의 업데이트 호환성, 새 소스/산출물로 갱신된 S7 안내가 확정되지 않았다. CI APK는 임시 인증서다. 제8절의 준비 조건을 충족하면 짧은 Stage 1부터 진행할 수 있다. |
| **제품 출시 및 main 병합** | **HOLD** | 최종 생산 APK의 FGS/권한, 실제 camera/mic/AudioTrack, AI 승인·전송, XR 광학/F2, AUH4/네트워크, 5분·최대 30분 A/V, wearer 검증이 남았다. OPEN P2의 수정 또는 명시적 위험 수용도 필요하다. |

**CLOSED는 원래 R3 finding의 코드/증거 결함이 해결됐다는 뜻이다. 제품 전체의 DEVICE_VERIFIED를 뜻하지 않는다.** R3-03의 원래 미실행/관찰된 오거부는 CLOSED로 판정하되, 새로 확인한 **R4-01 복구 무결성 위험은 OPEN**으로 분리한다. 미실행 실기만을 이유로 정상적인 소스 수정을 미완료 처리하지 않았다.

신규 감사 항목은 **P2 3건, P3 1건**이다. 이 중 R4-01은 AOSP 구현과 실제 생산 helper로 뒷받침한 위험이며, 해당 손상 파일의 Puck 승인까지 재현한 것은 아니다. R4-02/03은 실제 생산 함수/헤더를 호출해 재현했다. 별도로 원 R3-19의 4Hz channel 생성 잔여를 기록한다.

## 2. 정확한 소스와 증거 범위

| 역할 | 정확한 SHA / 확인 |
|---|---|
| 요청한 R3 비교 기준 / remediation intake | `0678cd3451cc640baf9a85e35a89f8745c8b534c` |
| R3 원문 자체가 감사한 이전 snapshot | `f626eaaa3a56592b9221f1d5ba019ce3ad7a6eec` — intake와 같은 식별자로 취급하지 않음 |
| R3 통합 기준 | `17f776b297fac6e18f2d43c0e1e647ec5ec9af19` |
| 통합 생산 코드 | `5e5187ba8d2031e26c054e39e7e1c7a5f7af2274`; `17f776b`까지는 문서 변경 |
| PR #35 수정 코드 | `8d1469742297f17c98f7718f882d176181921e77` |
| 수정+실기 증거 HEAD | **`62de850305968fb2724d418f9f3554f5bdd29ca8`**; `8d14697` 이후 두 실기 문서만 추가 |
| PR CI의 실제 checkout | `9490ab149b713a76b37a11b2b80d0065a19ab3b9` |
| HEAD와 PR merge의 tree | 둘 다 **`4a7567f0d2272436aba23c4c0277c37a6abf0111`**. Git object를 fetch하여 직접 비교 |
| 최초 S7 실패 증거 | `4ade618df65b71edfb54421e1ec35f3e69995799`의 `evidence/stock-device/s7`를 별도 읽음 |
| 원 R3 감사 문서 보존 | 79,386 bytes / SHA256 `a747c472fd430ae2f5dbd70712a9b2d9651be673bb290d4350093478b8a18aa9` 일치 |

`S7.md`, `R3-REMEDIATION.md`, 원 R3 감사, `docs/audit/R3-INTEGRATION-HANDOFF.md`, `R3-INTEGRATED-HOST.json`, RN/RP3/RI3/RX3 handoff/results, S7 retest와 runner를 읽고 실제 소스와 대조했다. 이전 통합 JSON의 **402 tests / remote CI pending**은 과거 snapshot이다. 현재 HEAD는 **405 tests**이고 아래 신규 CI로 판정했다.

수정 출처: RN `2d4eeedc377c4d14cfa77055ea08c8d0874480cf`, RP3 `807b7758e343e533989cf20d1011c53461ceded9`, RI3 `c88efff0ecdc367a4a0468dcdb1ad04a27ef1689`, RX3 `5771218d3208779c46344b2181a749b932bc7fdd`, RM composition `5e5187ba8d2031e26c054e39e7e1c7a5f7af2274`, S7 `8d1469742297f17c98f7718f882d176181921e77`. 원 intake에 이미 들어간 build/text 수정도 별도로 확인했다. 과거 브랜치를 다시 병합하지 않았다.

아래 모든 제품 소스 링크는 **감사 HEAD의 고정 SHA와 실제 라인 번호**를 가리킨다.

## 3. 기존 R3 전체 수정 전후 대응표

| ID | 수정 전 finding | 독립 판정 | 실제 수정 / 검증 근거 | 남은 범위 |
|---|---|---|---|---|
| R3-01 | 8 pre-auth 슬롯으로 9번째 정상 handshake reset | **CLOSED** | RN. [SocksRelay.java:31–49](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/wireless-bridge/src/main/java/io/github/superl3/puckbridge/SocksRelay.java#L31-L49)의 72 pre-auth / 64 data / bounded 273 workers; 실제 [RelayBurstRegressionTest.java:1–139](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/wireless-bridge/src/test/java/io/github/superl3/puckbridge/RelayBurstRegressionTest.java#L1-L139)가 32 greeting을 유지하고 병렬 authenticated probe와 32 CONNECT를 검사. 신규 Linux 반복 통과. | 실제 HEV DNS/HTTPS burst, 장기 자원·latency. Windows 실패는 제6.3절에 별도 보존 |
| R3-02 | camera/mic 종료 미확인 시 녹화 prefix 포기 | **CLOSED** | RP3+RM. [SharedMediaEngine.kt:562–610](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/SharedMediaEngine.kt#L562-L610) → [RecordingFinalization.kt:13–61](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/RecordingFinalization.kt#L13-L61) → [Mp4Capture.kt:198–276](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/Mp4Capture.kt#L198-L276). writer 봉쇄 후 PREFIX_ONLY 저장과 lease 반환을 분리. 실제 codec 진단도 이 finalize 경계를 호출. | CameraDevice/AudioRecord 실제 오류 및 반환 확인은 미실시. boolean close flags는 HAL fault injection 아님 |
| R3-03 | strict save validator Android 미실행; 후속 S7 정상 파일 오거부·cleanup 실패 | **CLOSED** | S7 `8d14697`. exact failing fixture, 실제 Android tail과 5개 AVC/AAC decoder EOS, cleanup-before-finish 확인. [RecordingRecovery.kt:45–140](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/RecordingRecovery.kt#L45-L140), [R2MediaInstrumentation.kt:28–91](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/androidTest/kotlin/io/github/superl3/aurahud/hardware/R2MediaInstrumentation.kt#L28-L91). 원래 결함 범위의 closure. | **새 R4-01 OPEN**: 오류와 자연 EOS 구별/선언된 마지막 sample 검증 한계. 정상 production 모든 경로/긴 녹화까지 승인하지 않음 |
| R3-04 | profile identity, action pin, HEV 생산 경로, stable signer | **PARTIALLY_FIXED** | intake+RM. [build.gradle.kts:32–55](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/build.gradle.kts#L32-L55), [build.gradle.kts:149–164](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/build.gradle.kts#L149-L164), [android-ci.yml:16–45](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/.github/workflows/android-ci.yml#L16-L45), [build.gradle.kts:35–71](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/build.gradle.kts#L35-L71). 실제 CI APK 4종 badging/manifest/v2 cert/hash와 HEV 확인 (제7절). | operator-compatible 최종 signer, 현재 설치된 Phone/Puck 확인, 승인된 upgrade/restore 후보 미확정 |
| R3-05 | 한글 녹화 제한 고지 `??` 손상 | **CLOSED** | [M3ControlsPanel.kt:68–74](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/M3ControlsPanel.kt#L68-L74)에 실제 한글 복원. [check_kotlin_text.py:11–26](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/tools/ci/check_kotlin_text.py#L11-L26) 직접 PASS. | 광학 가독성은 wearer 검증 |
| R3-06 | bound VPN도 metadata redaction/무관 callback에 종료 | **CLOSED** | [PuckVpnService.java:42–64](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/wireless-bridge/src/main/java/io/github/superl3/puckbridge/PuckVpnService.java#L42-L64), [PuckVpnService.java:133–187](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/wireless-bridge/src/main/java/io/github/superl3/puckbridge/PuckVpnService.java#L133-L187), [WifiIdentity.java:83–118](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/wireless-bridge/src/main/java/io/github/superl3/puckbridge/WifiIdentity.java#L83-L118). bound Network의 positive contradiction과 missing metadata 구분; 실제 onLost/revoke/health 실패 유지. | Android 위치/SSID redaction과 진짜 손실 callback |
| R3-07 | 640ms ingress가 2s stall budget보다 작음 | **CLOSED** | [MediaEngineTypes.kt:280–289](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/MediaEngineTypes.kt#L280-L289) 128×20ms=2.56s. [R3MediaRegressionTest.kt:285–319](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/test/kotlin/io/github/superl3/aurahud/hardware/R3MediaRegressionTest.kt#L285-L319) 실제 독립 IO worker의 100개 원본 chunk를 stall 중 수집. | 실제 codec/AudioRecord stall·30분 부하 |
| R3-08 | 큰 clock jump 뒤 stale PCM 영구화 | **CLOSED** | [MediaEngineTypes.kt:168–270](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/MediaEngineTypes.kt#L168-L270) 별도 anchor, advancing timestamp 5회 corroboration, ≤2ms 일치, bounded backlog, pending 중 외부 PCM 억제. [R3MediaRegressionTest.kt:125–175](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/test/kotlin/io/github/superl3/aurahud/hardware/R3MediaRegressionTest.kt#L125-L175). | HAL 매핑·drift. backward/reset 또는 증명 불가 시 fail closed 유지 |
| R3-09 | 짧은 AudioTrack tail의 실제 drain 미확인 | **DEVICE_VERIFICATION_REQUIRED** | [PcmAudio.kt:239–307](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/PcmAudio.kt#L239-L307) EOF threshold를 낮추되 실제 played head와 2s deadline 유지. 생산 helper 테스트는 통과. | **실제 AudioTrack은 실행하지 않음.** 원 finding이 실제 mixer/driver 미확인이므로 이 상태를 유지 |
| R3-10a | controller와 production playback 결합 테스트 부재 | **CLOSED** | [Ri3RealtimeCompositionTest.kt:82–143](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/test/kotlin/io/github/superl3/aurahud/Ri3RealtimeCompositionTest.kt#L82-L143) 실제 controller+PuckRealtimePlayback 구성과 focus 경계; [20s burst·second item:269–301](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/test/kotlin/io/github/superl3/aurahud/Ri3RealtimeCompositionTest.kt#L269-L301) 및 cleanup/unknown-head/revoke 검사. | controller와 playback adapter는 생산 코드; device sink·wire·media·tool-dispatch 경계는 synthetic. 실제 발화·driver는 S7 |
| R3-10b | image queue 중 PCM이 required TX 예산 소진 | **CLOSED** | [GatewayTransport.kt:128–154](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/feature-assistant/src/main/kotlin/io/github/superl3/aurahud/assistant/realtime/GatewayTransport.kt#L128-L154), [RealtimeSession.kt:501–530](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/feature-assistant/src/main/kotlin/io/github/superl3/aurahud/assistant/realtime/RealtimeSession.kt#L501-L530). PCM 96,000 / visual 320,000 / required 384,000 bytes, image pending 중 PCM 생략·counter·resampler reset. 실제 controller/socket 경계 테스트. | OkHttp in-flight와 실제 느린 링크; queueSize는 수신 ACK가 아님 |
| R3-10c | duck/focus loss가 AI session 전체를 오분류 종료 | **CLOSED** | [PuckRealtimePorts.kt:119–158](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/PuckRealtimePorts.kt#L119-L158), [RealtimeSession.kt:327–374](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/feature-assistant/src/main/kotlin/io/github/superl3/aurahud/assistant/realtime/RealtimeSession.kt#L327-L374). 확인된 head/release에만 local interrupt, measured truncate; revoke는 CONSENT, unknown head는 fatal. | 실제 AudioFocus/route/다음 turn 재생 |
| R3-11 | recovery 무제한 대기·재시도 차단·삭제/관리 문제 | **PARTIALLY_FIXED** | [RecordingRecovery.kt:174–253](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/RecordingRecovery.kt#L174-L253), [ProcessMedia.kt:55–71](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/ProcessMedia.kt#L55-L71). 2.5s caller wait, worker gate 유지, private retained/recovered, 자동 삭제 없음, retry·scan 상태 제공. | **R4-02** 느린 정상 검사 반복 무진행. 누적 inventory/승인된 정리 정책도 미구현; 현재는 명시적 보존 정책 |
| R3-12 | UDP echo 1회 종료로 close 검사가 공허함 | **CLOSED** | [SocksUdpTest.java:17–57](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/wireless-bridge/src/test/java/io/github/superl3/puckbridge/SocksUdpTest.java#L17-L57) echo loop, control close 뒤 data permit=0, 같은 echo에 직접 UDP 성공 후 old association timeout. 신규 Linux XML 확인. | 실제 HEV UDP 정리 |
| R3-13 | 일시 tracking 오류 영구 비활성화; latest raster 기아 | **PARTIALLY_FIXED** | 원 locate-head/hand create·locate 경로는 bounded fresh-begin rearm. [NativeTracking.h:182–249](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hud-renderer/src/main/cpp/NativeTracking.h#L182-L249), [LatestRaster.kt:14–40](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/LatestRaster.kt#L14-L40). 실제 native 4개 binaries와 Kotlin 테스트 통과. | **R4-03** 최초 LOCAL 생성 실패는 누락. 원 finding의 넓은 transient recovery 범위에 포함해 aggregate 판정은 PARTIALLY_FIXED. 실제 광학/재진입 미실시 |
| R3-14 | native sampler 테스트 silent skip | **CLOSED** | [run-host-tests.sh:6–27](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hud-renderer/src/test/cpp/run-host-tests.sh#L6-L27), [build.gradle.kts:49–70](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hud-renderer/build.gradle.kts#L49-L70), CI :nativeHostTest. 필수 헤더 누락 exit2 및 pinned headers Debug/Release 실제 sampler 재실행. | 물리 XR는 별도 |
| R3-15 | 실제 XR 표시 없이 민감 승인 가능성 | **CLOSED** | exact preview→actual xrEndFrame receipt→arm→F2→operation. [HudActivity.kt:588–700](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/HudActivity.kt#L588-L700), [native_hud.cpp:372–434](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hud-renderer/src/main/cpp/native_hud.cpp#L372-L434), [HudMailbox.h:94–147](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hud-renderer/src/main/cpp/HudMailbox.h#L94-L147). 제5.2절의 실제 경계 검토. | 광학 인지·물리 F2·전체 Activity/JNI 실기. receipt는 사용자가 읽었다는 증거가 아님 |
| R3-16 | AUH3/4 mismatch 무한 TLS_AUTH처럼 표시 | **CLOSED** | [Wire.kt:109–159](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/companion-transport/src/main/kotlin/io/github/superl3/aurahud/transport/wire/Wire.kt#L109-L159) pre-secret reject marker, AUH4 success 유지. old server EOF는 UNCONFIRMED. 실제 pinned TLS mismatch test. | 실제 paired/mixed-version 시험 |
| R3-17 | salvaged 파일 HUD는 ERROR, panel은 saved | **CLOSED** | [HudActivity.kt:356–362](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/HudActivity.kt#L356-L362), [RecordingUi.kt:10–18](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/RecordingUi.kt#L10-L18) exact completedFile + FAILED를 SALVAGED로 표현. | 실제 오류 표시/광학 확인 |
| R3-18 | Gemini400/invalid_request 오진 | **CLOSED** | [AssistantController.kt:65](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/feature-assistant/src/main/kotlin/io/github/superl3/aurahud/assistant/AssistantController.kt#L65), [RealtimeSession.kt:404–411](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/feature-assistant/src/main/kotlin/io/github/superl3/aurahud/assistant/realtime/RealtimeSession.kt#L404-L411) key-or-configuration 및 bare error→PROTOCOL. 실제 transport/controller 테스트. | 승인된 provider의 실제 응답은 미호출 |
| R3-19 | policy stop USER_STOP 오표시·STOPPING 미갱신·channel 4Hz 생성 | **PARTIALLY_FIXED** | first stop reason과 policy/permission 구분, STOPPING loop는 수정. [ProcessMedia.kt:96–104](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/ProcessMedia.kt#L96-L104), [MediaCaptureService.kt:49–68](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/MediaCaptureService.kt#L49-L68). | [MediaCaptureService.kt:107–111](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/MediaCaptureService.kt#L107-L111)의 createNotificationChannel은 여전히 poll마다 호출. RM의 P3 잔여; 제4.6절 |
| R3-20 | BT off/bond/listener 문제로 Wi-Fi recovery 180s 정지 | **CLOSED** | [RecoveryBeacon.java:101–125](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/wireless-bridge/src/main/java/io/github/superl3/puckbridge/RecoveryBeacon.java#L101-L125), [LocalWifiRecovery.java:43–54](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/wireless-bridge/src/main/java/io/github/superl3/puckbridge/LocalWifiRecovery.java#L43-L54), [PrivateWifiRequest.java:99–170](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/wireless-bridge/src/main/java/io/github/superl3/puckbridge/PrivateWifiRequest.java#L99-L170). availability 실패만 기존 exact saved WPA2 Android 요청으로 fallback; wrong proof는 terminal. | 실제 BT/권한/Android 승인. 180s wait와 기존 별도 90s platform request timeout을 혼동하지 않음 |
| R3-21 | 전체 CI 25분 budget 위험 | **CLOSED** | [android-ci.yml:16](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/.github/workflows/android-ci.yml#L16) 45분. 새 push 약7m07s, PR 약8m10s; timeout 아님. | 미래 cache miss/외부 저장소 장애까지 보장하지 않음 |
| R3-22 | join timeout 후 mic이 늦게 반환돼도 close 안 됨 | **CLOSED** | [PcmWorkerShutdown.kt:8–44](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/PcmWorkerShutdown.kt#L8-L44), [SharedMediaEngine.kt:254–280](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/SharedMediaEngine.kt#L254-L280). 실제 worker 종료 후 1회 close, late emission 차단, poisoned lease 유지. 실제 latch/arbiter 테스트. | 실제 HAL hung read/늦은 privacy indicator 종료 |
| R3-23 | recovery 설정이 메모리에만 있어 restart 오표시 | **CLOSED** | [NConnectionActivity.kt:76–91](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/NConnectionActivity.kt#L76-L91) persisted profile-bound 상태 직접 조회. **원 finding은 과장됨:** intake에도 provisioning:218와 onResume:279 reread가 있었다. 신규 재현으로 꾸미지 않음. | Android keystore/process recreation UI 검증 미실시 |
| R3-24 | 중복 interrupt가 다음 질문 삼킴; summary 허위 수락 | **CLOSED** | [RealtimeSession.kt:93–98](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/feature-assistant/src/main/kotlin/io/github/superl3/aurahud/assistant/realtime/RealtimeSession.kt#L93-L98), [RealtimeSession.kt:327–367](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/feature-assistant/src/main/kotlin/io/github/superl3/aurahud/assistant/realtime/RealtimeSession.kt#L327-L367), [RealtimeSession.kt:598–621](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/feature-assistant/src/main/kotlin/io/github/superl3/aurahud/assistant/realtime/RealtimeSession.kt#L598-L621). turn-scoped cancel, pending summary gate, drop counter; composition 회귀. | provider event timing/UX |
| R3-25 | audio release 미확인으로 도구 거부 사유 불명확 | **CLOSED** | [HudActivity.kt:595–615](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/HudActivity.kt#L595-L615) 별도 denial 제공, actual release gate 유지. | 실제 wearer 회복 피드백 |

25개 R3 번호 기준으로 CLOSED 20개, PARTIALLY_FIXED 4개(04·11·13·19), DEVICE_VERIFICATION_REQUIRED 1개(09)다. 표의 R3-10 세 행은 기존 R3-10a/b/c를 분리한 것으로, 행 수는 27개다. 원 finding 범위에서 OPEN/REGRESSION으로 판정한 항목은 없으며, 미해결 코드는 PARTIALLY_FIXED 또는 별도 R4 OPEN으로 추적한다.

## 4. PR #35 심층 검토와 신규 결함

### 4.1 정상 파일 오거부 수정: 타당하나 검증 범위가 제한됨

생산 경로는 다음 두 개로 나뉜다.

- **실시간 저장:** `Mp4Capture.finish` → muxer stop/release → `inspectMp4(file, withAudio, videoSpan, audioSpan)` → no-replace move. [Mp4Capture.kt:228–244](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/Mp4Capture.kt#L228-L244)의 writer가 실제 받아들인 first/last PTS span을 사용한다. [RecordingRecovery.kt:99–111](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/RecordingRecovery.kt#L99-L111)의 **5,000µs** 하한 검사는 유지됐다. 이 경로는 전체 decode나 모든 내부 sample 무결성 검사가 아니며, PR은 이를 새로 강화했다고 주장할 수 없다.
- **알 수 없는 span의 복구/진단:** [RecordingRecovery.kt:112–133](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/RecordingRecovery.kt#L112-L133). first sample을 확인한 다음 선언 end보다 1초 앞에서 PREVIOUS_SYNC seek, 최대 1,024 sample을 읽으며 tail 구간의 엄격한 PTS 증가와 끝 표시를 확인한다. 예전처럼 첫 near-tail sample에서 바로 성공하지 않는 점은 개선이다.

기본 남은 길이 ≤100,000µs는 유지된다. 이를 넘으면 previous sample이 있어야 하고, `end-last≤250,000`, `1≤last-previous≤250,000`, 두 길이 차이 ≤5,000µs를 모두 요구한다. 250ms는 제품의 보수적 **복구 정책**이며 모든 AVC/AAC 파일에 적용할 수 있는 매체 규격 한계가 아니다. 100ms 이하 기본 분기는 직전 interval의 250ms 상한을 적용하지 않으므로 비정상적으로 긴 앞선 sample까지 배제하는 cadence 검사가 아니다. 직전 PTS 차이는 마지막 packet의 실제 지속 시간을 독립적으로 증명하지 않는다. PTS와 duration이 같은 손상 table에 의존할 수도 있다.

AOSP MPEG4Writer는 명시적 마지막 duration이 없을 때 직전 interval을 마지막 sample에 사용할 수 있으므로 이 추론에는 플랫폼 근거가 있다. 하지만 variable cadence, EOS duration, edit list, frame drop, 잘못된 table에 대한 보증은 아니다. [AOSP14 원문과 해시](R4-AUDIT-EVIDENCE-INDEX.md#media), [Android MediaExtractor 계약](https://developer.android.com/reference/android/media/MediaExtractor)을 교차 확인했다.

**정상 파일의 false negative:** tail가250ms를 넘거나 직전 interval과 다르거나, sparse sync로 seek가 멀리 돌아가1,024개 안에 EOS에 도달하지 못하면 정상 파일도 거부될 수 있다. 그러면 unknown-span recovery는 private retained로 남기므로 공개보다 보존을 우선한다. B-frame 재정렬은 일반 MP4에서 가능하지만 이 생산 encoder는 [Mp4Capture.kt:70–76](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/Mp4Capture.kt#L70-L76)에서 B frames=0, write 시 PTS 증가를 강제한다. 일반 외부 MP4 validator로 확대해서는 안 된다.

**손상 파일의 false positive:** first와 tail window 밖의 corrupt/missing/nonmonotonic sample, byte 길이는 읽히지만 decode 불가한 payload, duration/sample table의 일관된 공동 손상은 이 검사만으로 배제할 수 없다. 아래 R4-01은 tail 자체에서도 남은 구체적인 위험이다.

**긴 녹화와 비용:** sample당 allocation은 ≤8MiB이고 검사 횟수는 track당 first+1,024개로 제한된다. 한 번에 전체 파일을 메모리로 읽지는 않는다. 그러나 매 sample 새 ByteBuffer를 만들므로 이론상 track당 1,025×8MiB≈8GiB의 누적 allocation까지 허용한다. 이는 동시 peak memory나 관찰된 사용량이 아니라 느슨한 총량 상한이다. 또한 1초 target seek가 실제1초만 읽는다는 보장은 없다. extractor 초기화/seek와 vendor JNI에는 hard execution deadline이 없다. recovery caller의2.5s timeout 후에도 worker가 camera gate를 계속 보유하는 점은 안전하지만, 긴 파일의 실제 시간·메모리 비용을 입증한 테스트는 아니다. live path에 unknown-span 스캔이 추가된 것은 아니다.

### 4.2 최초 실패·fixture·재시험 증거

[최초 S7 실패 기록](https://github.com/Superl3/Aura_HUD/blob/4ade618df65b71edfb54421e1ec35f3e69995799/evidence/stock-device/s7/S7-FINAL.md)과 당시 JSON/runner를 별도 읽었다. 최초 runner는 첫 saved prefix 이후 실패했고, 나머지 case와 Android decode는 실행됐다고 볼 수 없었다. ADB exit0도 PASS가 아니었다. finish 전에 cleanup을 하지 않아 synthetic file이 남은 사실도 기록돼 있다.

현재 asset `hardware/src/androidTest/assets/r3-03-synthetic.mp4`는 **24,837 bytes**, SHA256 **`dbc697d7c9dc6fc6f584157aba4ac4af31fad4f413b91d5ba529e5d7ce1e4e5b`**로 최초 retained synthetic file 기록과 일치한다. private scene/voice가 아닌 GL/zero-PCM fixture다. 본 감사의 ffprobe는 AVC75/AAC23을 확인했고 FFmpeg decode exit0이었다. 기존 output DTS warning도 보존했으며, FFmpeg를 Android decoder의 대체 증거로 사용하지 않았다.

[수정 retest](../../evidence/stock-device/s7/S7-R3-03-RETEST.md) / [runner](../../evidence/stock-device/s7/r3-03-02/runner.txt):

- 실제 AAC first=1,312µs, previous=2,480,687µs, last=2,593,062µs, end=2,706,812µs. 남은113,750µs는 원100ms보다 크고, 직전 interval112,375µs와 차이1,375µs라 새 조건에 들어간다.
- 첫 수정 실행은 stdout truncation으로 terminal result를 확인하지 못했으므로 full pass로 세지 않았다. 별도 repeat의 완전한 runner에는 **5개 파일 각각 AVC75/AAC23 decoder output과 EOS**, negative known-span/truncated checks, cleanup PASS, terminal PASS가 있다.
- local diagnostic code `8d14697`, APK SHA256 `bf2395e170ebabbbfab1e43e5183d292e1a9d0bc44abbfcac1196ef18985386d`, 공개 cert `dee8e80a12db624063c399a96536bfde366ec0211c51d824479f480e2f38d678`가 기록돼 있다. **신규 CI diagnostic과 다른 APK**다.
- [R2MediaInstrumentation.kt:79–91](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/androidTest/kotlin/io/github/superl3/aurahud/hardware/R2MediaInstrumentation.kt#L79-L91)은 성공/실패 모두 finally에서 자기 root 삭제·부재 확인을 마친 뒤 finish한다. catch된 진단 실패의 cleanup 순서는 수정됐다. OS kill/crash/hung native call까지 정리를 보장하지는 않는다.
- camera/mic close flags는 simulated acknowledgment다. 실제 CameraDevice/AudioRecord 오류 주입이 아니다. 모든 record case에는 beforeEos 예외가 설치돼 있어, **정상 CLOSED_INPUTS EOS 완료 전체를 시험한 것이 아니다**. 실제 camera·mic·FGS·장시간 recording·provider 검증도 아니다.
- 보존된 runner는 진단 stream의 정리된 텍스트이며, 이 감사가 기기에 연결해 raw instrumentation framing/설치 상태를 재관찰하지는 않았다. source의 terminal PASS 조건과 관측 count가 일치하므로 **해당 synthetic cases의 통과 증거로 수용**하되 더 넓은 보증으로 확대하지 않는다.
- host 새 테스트의 숫자(예:1,313/2,705,438)는 초기 host 해석에서 온 값으로 runner의 실제 Android 값과 완전히 같지 않다. 양쪽 모두 정책 범위에 있지만 host 수치만으로 실기 일치를 주장하지 않았다.

### 4.3 R4-01 — P2 / OPEN: EOS sentinel만으로 선언된 마지막 sample 판독을 증명할 수 없음

**담당 RP3/S7, RM evidence.** 위치:

- [RecordingRecovery.kt:18–43](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/RecordingRecovery.kt#L18-L43): top-level boxes만 확인.
- [RecordingRecovery.kt:52–61](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/RecordingRecovery.kt#L52-L61): remaining≤100ms이면 통과.
- [RecordingRecovery.kt:121–132](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/RecordingRecovery.kt#L121-L132): advance false와 -1/-1을 reachedEnd로 해석.
- [R2MediaInstrumentation.kt:121–129](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/androidTest/kotlin/io/github/superl3/aurahud/hardware/R2MediaInstrumentation.kt#L121-L129), [R2MediaInstrumentation.kt:215–239](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/androidTest/kotlin/io/github/superl3/aurahud/hardware/R2MediaInstrumentation.kt#L215-L239): decoder count>0만 검사하고 negative extractor read를 decoder EOS로 전달.

**구체적인 재현 조건과 근거:**

1. exact synthetic fixture에서 마지막 AVC `stsz` entry(offset2375)만135→24,837로 변경한다. box 크기/파일 길이는24,837 그대로다. 마지막 sample offset24,702에서 그 크기를 읽으려면 파일 끝을 넘는다. 변이 SHA256 **`f6afe13a664ff1d8c728d5f03fbe90734b0f54e02403bea9cea7567a0787f468`**.
2. 실제 compiled `mp4Structure`는 원본과 변이를 둘 다 COMPLETE로 판단했다. strict FFmpeg `-xerror`는 변이에 corrupt input packet으로 exit183; 원본 exit0. 손상이라는 조건과 단순 box 검사의 통과를 직접 확인했다.
3. AOSP14 `MPEG4Extractor.cpp:6514–6526`은 이 short read에 IO error를 반환한다. `NuMediaExtractor.cpp:510–514`는 원래 오류를 반환하지만 `advance:610–631`, `getSampleTrackIndex:766–769`, `getSampleTime:781–784`는 음수 결과를 EOS로 축약한다. 이 경로의 Java sentinel은 자연 EOS와 같을 수 있다. [고정 tag 원문 및 해시](R4-AUDIT-EVIDENCE-INDEX.md#media).
4. 그 경우 마지막으로 읽힌 video PTS는 실제 마지막2,733,900이 아닌 직전2,697,177µs다. 선언 end2,770,600과 차이 **73,423µs**는100ms 이내다. 실제 compiled `unknownSpanTailMatches`에 이 값과 EOS=true를 넣어 **true**를 확인했다. EOS=false는 false다.

**증거 수준:** malformed fixture/생산 structure·tail helper 실행과 AOSP 구현 경로를 결합한 위험 확인이다. **Puck의 실제 `inspectMp4`에 변이를 넣어 승인되는 것까지 실행하지 않았다.** EOS=true는 helper에 명시적으로 주입했다. 최초 고려한 “NAL length prefix 손상” 예시는 Android가 빈 sample로 반환해 size 검사에 걸릴 수 있어 폐기했고, 위 stsz short-read 예시만 finding에 사용한다.

**영향:** unknown-span recovery가 손상 파일을 private `.recovered`로 분류할 수 있다. 자동 export와 lastFile 공개 경로는 없다. 이 예시의 live known-span은 마지막 PTS가36,723µs 부족해5ms 기준에 못 미친다. 따라서 “모든 production save가 손상 파일을 공개한다”거나 P1으로 확대할 근거는 없다. 이전 `17f776b`도100ms 이내 첫 readable sample에서 성공했으므로 **PR #35 회귀가 아니다**.

**최소 수정/검증:** EOS sentinel 외에 선언된 terminal sample의 offset/size와 실제 파일·mdat 범위, 기대 PTS/count를 독립적으로 확인하는 bounded check를 추가하거나 불명확하면 retained로 유지한다. diagnostic은 fixture75/23 및 새 record의 실제 accepted TrackPts count와 처리 개수를 비교하고, 이 손상 fixture를 실제 Android negative case로 시험해야 한다. full-file decode를 일반 저장에 무조건 넣거나 tolerance를 더 늘리는 방식은 필요하지 않다.

증거: [helper 실행](R4-AUDIT-EVIDENCE-INDEX.md#media), [harness 재현 요약](R4-AUDIT-EVIDENCE-INDEX.md#media), [변이 fixture 식별·재현 방법](R4-AUDIT-EVIDENCE-INDEX.md#media), [FFmpeg 결과](R4-AUDIT-EVIDENCE-INDEX.md#media).

### 4.4 R4-02 — P2 / OPEN: 정상 validator가 2초를 넘으면 retry가 영구 무진행

**담당 RP3, RM 상태 연동.** [RecordingRecovery.kt:222–244](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/RecordingRecovery.kt#L222-L244).

age 조건을 만족하는 real MP4의 validation이2.1s 뒤 true로 반환해도,2s scan deadline 검사에서 rename 전에 break한다. outer2.5s timeout보다 짧아 caller에는 timedOut=false인데 recovered/retained 모두0이고 같은 partial이 남는다. 새 retry는 deadline만 새로 시작해 같은 파일을 반복할 수 있다.

실제 compiled `recoverPartials`, 실제 `r2/av.mp4`와 filesystem을 사용하고 기존 validator 경계에2100ms 성공을 주입한 독립 harness 결과:

```text
round=1 elapsedMs=2141 RecoveryResult(recovered=0, removed=0, retained=0, timedOut=false, scanLimited=true, failed=false) partialExists=true
round=2 elapsedMs=2111 RecoveryResult(recovered=0, removed=0, retained=0, timedOut=false, scanLimited=true, failed=false) partialExists=true
```

데이터 삭제나 공개는 없지만 해당 파일 및 안정된 열거 순서의 후속 후보를 계속 막을 수 있다. 물리 기기에서2.1s가 관찰됐다는 주장은 아니다. **최소 수정:** 아직 gate를 보유한 완료 검사 결과를 안전하게 분류한 뒤 다음 항목 진입을 중단하거나, 동일 slow file을 재검사하지 않도록 bounded disposition/cursor를 둔다. live validator가 반환하지 않았는데 gate를 반환하면 안 된다.

[실행 로그](R4-AUDIT-EVIDENCE-INDEX.md#media), [생산 함수 호출 재현 요약](R4-AUDIT-EVIDENCE-INDEX.md#media). RP3 통합 수정에서 도입된 잔여이며 PR #35의 tail 변경과 별개다.

### 4.5 R4-03 — P2 / OPEN: 최초 LOCAL reference space 생성 실패는 fresh begin에서도 복구되지 않음

**담당 RX3, RM 검증.** [NativeTracking.h:152–166](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hud-renderer/src/main/cpp/NativeTracking.h#L152-L166), [NativeTracking.h:182–193](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hud-renderer/src/main/cpp/NativeTracking.h#L182-L193).

첫 `xrCreateReferenceSpace(LOCAL)`에 일시 `XR_ERROR_RUNTIME_FAILURE`가 나면 local=null, head/hand 지원=false가 된다. 이후 runtime stub을 정상 반환으로 바꾸고 suspend 및 성공한 begin 뒤 연결되는 생산 `TrackingSampler.sessionBegan()` hook을 직접 호출해도 rearm은 existing local을 요구하고 hand 초기 실패도 retryable 상태로 기록되지 않아 재생성하지 않는다. 이 harness에서 실제 OpenXR `xrBeginSession`을 실행한 것은 아니다.

변경하지 않은 실제 production header와 pinned XR/JNI headers로 기존 fault harness의 LOCAL 반환값만 주입한 결과, Debug/Release 모두:

```text
first LOCAL error: creates=1 head=0 hand=0
after successful new begin: creates=1 head=0 hand=0
```

예상 진단 exit3으로 잔여를 재현했다. 기존 원본 native4개 binaries는 모두 PASS다. 기존 테스트는 reference-space create를 항상 성공시켰기 때문에 이 case가 빠져 있었다.

**영향/최소 수정:** 같은 worker의 선택적 head/hand 기능이 계속 꺼진다. VIEW HUD/단일 XR session/민감 승인 fail-closed는 유지되며 개인정보 우회는 아니다. 성공한 새 begin에서 초기 LOCAL 생성 실패만 제한적으로 재시도하고, permanent unsupported·unconfirmed destroy는 재시도하지 않도록 별도 retryability를 둔다. per-frame retry나 두 번째 XR session은 불필요하다.

[실제 header harness 재현 요약](R4-AUDIT-EVIDENCE-INDEX.md#native), [Debug](R4-AUDIT-EVIDENCE-INDEX.md#native), [Release](R4-AUDIT-EVIDENCE-INDEX.md#native). PR #35 이전부터 있던 관련 가용성 잔여다.

### 4.6 R4-04 — P3 / OPEN: S7 시작 문서가 실패 이전 source/diagnostic을 지시

**담당 RM/S7.** [S7.md:7](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/S7.md#L7), [S7.md:21–23](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/S7.md#L21-L23)는 여전히 production `5e5187b` 및 이전 diagnostic hash `885792cf…`를 안내한다. PR #35의 수정/재시험과 다른 대상이다. 새 운영자가 start-here 문서만 따르면 이전 실패 산출물을 선택하거나 잘못된 SHA로 기록할 수 있다.

최소 수정은 새 reviewed integration source와 승인된 산출물, Stage0 완료 retest 링크를 명시하고 기존 실패 pin을 historical로 표시하는 것이다. 과거 증거 파일 자체를 바꿀 필요는 없다. **다음 S7 handoff 전에 정리해야 하며 PR #35 코드 수정의 거절 사유는 아니다.**

**별도 R3-19 P3 잔여:** service250ms poll → `capturePolicyEnd` → `notificationsAllowed`가 매번 channel을 생성한다. [MediaCaptureService.kt:52–65](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/MediaCaptureService.kt#L52-L65), [MediaCaptureService.kt:107–111](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/MediaCaptureService.kt#L107-L111). RM은 시작 시 생성과 runtime revoke 판독을 분리하고, 채널 차단 감지는 그대로 유지해야 한다.

## 5. 통합 경계 검토

### 5.1 미디어 자원 수명과 R2 보존

`SharedMediaEngine` finally에서 outbound epoch를 닫고 STOPPING을 발행한 뒤 mic worker와 camera 종료를 시도한다. muxer writer는 main recording loop 한 개이며 mic worker는 ingress에만 쓴다. `RecordingWriterFence` CAS가 write/finalize/cleanup 동시 소유를 거부한다. 미확인 생산자는 한 번의 bounded nonblocking drain 후 muxer만 stop/release하고 known-span 검증을 거쳐 저장한다.

저장 성공과 자원 반환은 분리돼 있다. camera 종료가 미확인이면 recorder/codec/surface를 quarantine하고 camera gate를 닫지 않는다. camera가 확인됐을 때만 codec teardown을 시도하며 camera+codec 둘 다 확인돼야 lease를 반환한다. mic late return 뒤 close는 한 번 실행하되 poisoned lease를 재개방하지 않는다. [PcmWorkerShutdown.kt:8–44](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/PcmWorkerShutdown.kt#L8-L44)와 실제 arbiter 경계를 확인했다.

drain 실패는 issue로 보존하면서도 stop/validate/commit이 성공하면 검증된 prefix를 저장할 수 있다. stop/validate/move 실패는 private 원본을 남긴다. `Files.move`는 같은 부모에서 no replace이고, 빈 never-started file만 자동 삭제할 수 있다. permission/notification/외부 revoke 원인을 ledger stop 전에 latching한다. R2의 resumed activity 기반 bind→ordinary startService→typed foreground promotion→grant activation 경로가 유지되며 `startForegroundService` deadline 회귀를 찾지 못했다. 그러나 JNI 호출 자체의 hard cancellation, 실제 HAL 반환 또는 API34 OS 정책을 호스트로 인증한 것은 아니다.

### 5.2 AI 출력·동의·실제 표시 승인

`PuckRealtimePlayback`은 실제 job join, generation, measured head, releaseConfirmed를 확인한다. `PcmSpeaker`는 pause 뒤 head를 읽고 flush/stop/release한다. stop/flush로 reset된 head나 written count로 “들린 시간”을 만들지 않는다. confirmed focus interruption만 local cancel/truncate이며 revoked 상태에는 전송하지 않는다.

민감 승인 경로를 문서 대신 실제 연결로 확인했다.

`HudActivity.withRealtimeToolApproval` → `MainActivity.drawBackend` → `NativeRenderBinding` → `NativeHudHost/renderer` → mailbox/upload → 성공한 focused nonzero `xrEndFrame` → exact receipt → 600ms 지연 후 fresh F2 down/up → operation 직전 receipt/currentness 확인.

preview는 ticket별 identity와 exact DEVICE message에 묶인다. StaticLayout의 body coverage/ellipsis/width/height 검사, owner/hide epoch, session running/focus, >250ms freshness, receipt continuity가 모두 사용된다. receipt 손실/교체 뒤 silent rearm하지 않는다. Enter는 cancel, Managed는 receipt가 없어 denial이다. memo는 같은 내용 재조회, notifications는 같은 generation/revision, memo write는 mutex 내부 authorization predicate를 유지한다. preview는 실제 operation이 끝날 때까지 유지된다.

[M3RealtimeSession.kt:84–117](https://github.com/Superl3/Aura_HUD/blob/62de850305968fb2724d418f9f3554f5bdd29ca8/app/src/main/kotlin/io/github/superl3/aurahud/M3RealtimeSession.kt#L84-L117)의 모든 실제 enqueue 경계가 external grant/epoch/runtime permission/peer generation을 확인한다. 카메라/PCM 어댑터도 off-main 변환 전후 freshness와 grant를 재검사한다. local recording/AI-ready 구성이 외부 전송 동의가 되는 경로는 없다. 이미 socket에 넘긴 bytes를 revoke가 회수한다는 보장은 하지 않는다.

**한계:** app gate와 native frame boundary 테스트는 각각 실제 생산 로직이지만 전체 Activity→JNI→광학 출력 end-to-end가 아니다. xrEndFrame receipt는 runtime이 받아들인 제출 증거이며 착용자가 읽었다는 증거가 아니다. 실제 AudioTrack/오디오 포커스/F2 도달성과 원격 provider의 truncate 수용은 S7에 남는다.

### 5.3 네트워크와 cross-lane 계약

32개 정상 handshake와 health,64 data cap,72 admission,10s 절대 deadline, constant-time auth, UDP control lifetime를 확인했다. scheduler와 worker 수가 유한하며 무제한 cached pool로 되돌아가지 않았다. 이 테스트가 모든 공격적 churn에서 무손실을 보장하지는 않는다.

AUH4는 pin 확인 뒤 secret 교환이며 구버전 success fallback이 없다. pre-auth version notice는 사용자에게 “상대 시도”로 표시돼 인증된 peer identity로 사용되지 않는다. Bluetooth availability fallback은 저장된 exact SSID/WPA2 Android 승인 경로만 재사용하고, rejected proof를 READY로 바꾸지 않는다. bound metadata redaction만으로 VPN을 죽이지 않되 onLost/health/revoke는 종료한다. Phone egress는 선택된 Network와 EgressGate를 유지한다.

RP3 mic shutdown과 RI3 speaker EOF가 공유 `PcmAudio.kt`에 함께 들어간 상태를 확인했다. 새로운 두 번째 camera/mic/XR owner나 approval epoch reset 경로는 찾지 못했다. 통합 테스트 통과만으로 실제 Android callback 경쟁을 닫지는 않았다.

## 6. 실행한 시험, 실패 보존, 정확한 CI

### 6.1 직접 실행

새 독립 Windows clone에서 HEAD 고정, fresh build outputs, JDK17.0.20.8 / SDK36 / Gradle9.6.0, strict verification/locks 유지, offline, workers2.

```text
gradle --offline --no-daemon --max-workers=2 --continue
  testDebugUnitTest :hardware:assembleDebugAndroidTest
  :phone-companion:assembleDebug :hud-renderer:extractNativeHostHeaders
```

**BUILD FAILED, 2m02s, 291 tasks executed. 405개 중404 PASS/1 FAIL, errors0/skips0.** 실패는 wireless `SocksRelayTest.refusedEgressIsDistinguishedFromAuthentication:48`의 auth read Connection reset이다. 하드웨어95/95와 standalone/Phone assembly는 완료됐다. 전체 green으로 바꾸어 기록하지 않는다. [host 집계](R4-AUDIT-EVIDENCE-INDEX.md#host-and-apk), [실패 XML의 식별·요약](R4-AUDIT-EVIDENCE-INDEX.md#host-and-apk). [전체 Windows 원 로그의 식별·요약](R4-AUDIT-EVIDENCE-INDEX.md#host-and-apk) SHA256 `8aad658a485ad8bd9bfc47e3a1a9b3e35a3e7b109cb7bd48bc68efe224c1ae12`.

| 모듈 | Windows 실행 | 신규 Linux push | 신규 Linux PR |
|---|---:|---:|---:|
| app |63/63|63/63|63/63|
| companion-transport |38/38|38/38|38/38|
| core-contract |18/18|18/18|18/18|
| feature-assistant |45/45|45/45|45/45|
| feature-utility |31/31|31/31|31/31|
| hardware |95/95|95/95|95/95|
| hud-renderer |43/43|43/43|43/43|
| phone-companion |1/1|1/1|1/1|
| system-control |21/21|21/21|21/21|
| wireless-bridge |**49/50**|50/50|50/50|
| 합계 |**404/405**|**405/405**|**405/405**|

추가 직접 실행:

- exact pinned headers로 WSL native mailbox/frame/lifecycle/color/approval + 실제 TrackingSampler, Debug/Release **4/4 PASS**. [원본 로그 식별·결과](R4-AUDIT-EVIDENCE-INDEX.md#native). cloud mailbox만 먼저2개 실행한 결과를 별도 테스트4개에 중복 가산하지 않았다. required-header missing gate는 예상 exit2.
- 실제 gateway+S7 synthetic replay **12/12 PASS**; 외부 provider 호출 없음.
- 실제 HEV verifier 회귀 **5/5 PASS**, UTF-8 고지 gate PASS. profile checker의 정상/잘못된 code/package/name4개 synthetic 입력도 기대대로 처리. 실제 APK badging 검증은 제7절로 별도 수행.
- R4-02 실제 recovery 함수, R4-03 실제 native header fault, R4-01 실제 structure/tail helper 및 mutated real fixture를 실행했다. 각 주입/플랫폼 한계는 해당 finding에 명시했다.
- 최초 audit harness scaffolding의 classpath/return 오류는 제품 시험 실행 전 오류였고 scratch harness만 교정했다. 제품 소스/테스트는 수정하지 않았다. HEV 독립 ZIP 검사의 첫 비교는 Windows가 CRLF로 checkout한 .mk/.c bytes 때문에 달랐으며, exact Git blob의 canonical bytes와 receipt를 비교하여 원인을 확인했다. receipt/소스를 다시 쓰거나 기존 fail-closed verifier를 우회하지 않았다.

### 6.2 신규 CI와 artifact 신뢰성

| Run | 실제 소스 | 결과 / 독립 확인 |
|---|---|---|
| [47542779739](https://github.com/Superl3/Aura_HUD/actions/runs/47542779739) | `17f776b…` | 이전 통합 SUCCESS. **PR #35 이전**이므로 새 수정 통과 근거로 사용하지 않음 |
| [47547368576](https://github.com/Superl3/Aura_HUD/actions/runs/47547368576) | exact HEAD `62de850…` | **SUCCESS**, job145758924723. 2026-12-06 KST 약02:21:33–02:28:40 |
| [47547809934](https://github.com/Superl3/Aura_HUD/actions/runs/47547809934) | PR merge `9490ab1…`; HEAD와 동일 tree | **SUCCESS**, job145760322891. KST 약02:26:03–02:34:13 |

신규 두 run에서 native 실제 TrackingSampler, gateway, UTF8, HEV clean build/verify/package, eight-round sockets, unfiltered 전체 unit/build, standalone diagnostic build, Puck/Phone/natural APK 및 manifest/profile gate가 실행돼 성공한 것을 로그와 artifact로 확인했다. 진단 APK는 CI에서 **조립만** 했다.

각 run의 전체 XML은405/0fail/0error/0skip이다. 각 Linux 반복은8개 round 모두 exit0,5 suites/13 cases, 합계104 executions이다. 두 run을 합친208회는 distinct208개 테스트가 아니다. [XML 집계](R4-AUDIT-EVIDENCE-INDEX.md#ci), [push round summary](R4-AUDIT-EVIDENCE-INDEX.md#ci), [PR summary](R4-AUDIT-EVIDENCE-INDEX.md#ci).

다운로드 ZIP의 실제 SHA256를 GitHub artifact digest와 직접 대조했다.

| 용도 | push artifact ID | PR artifact ID |
|---|---:|---:|
| 전체 XML/HTML |15943509952|15944682532|
| 8회 loopback |15944117408|15943773381|
| integration evidence |15943802873|15944173286|

[push metadata/digests](R4-AUDIT-EVIDENCE-INDEX.md#ci), [PR metadata/digests](R4-AUDIT-EVIDENCE-INDEX.md#ci), [push 로그 확인 요약](R4-AUDIT-EVIDENCE-INDEX.md#ci), [PR 로그 확인 요약](R4-AUDIT-EVIDENCE-INDEX.md#ci). SHA256 pin과 strict lock/checksum 검증은 유지된다. Maven SHA sidecar와 self-recorded checksum은 publisher signature attestation이 아니다. Node20-targeted actions가 Node24로 강제 실행된 deprecation warning도 있었으나 두 run은 성공했다. 향후 action major migration은 이 PR의 필수 조건으로 추가하지 않는다.

### 6.3 Windows 실패의 제한된 원인 분리

auth read:48은 CONNECT:49를 보내기 전이다. 따라서 refused-egress close 때문에 생긴 RST라고 설명할 수 없다. 기존 실패를 없애려는 재시도 대신 사전 고정 횟수의 별도 진단을 실행했다.

| 경로 | 결과 |
|---|---:|
| 수정하지 않은 exact compiled 원래 test method |20회 중17 PASS/3 FAIL|
| 실제 relay + fragmented auth, 진단 counter |10회 중9 PASS/1 FAIL|
| 실제 relay + 같은 auth bytes 한 번의 write |10/10 PASS|
| Aura relay 없는 순수 JDK server/client + fragmented writes |20회 중18 PASS/2 FAIL|
| 같은 순수 JDK + coalesced writes |20/20 PASS|

순수 JDK 실패에서도 server가 auth prefix가 중복된 byte stream을 받았다. 제품 semaphore/parser를 전혀 쓰지 않는 대조군이므로 같은 종류의 현상이 호스트 전송 환경에서도 발생한다는 근거다. **구체적인 OS/JVM/드라이버/필터 원인은 확정하지 않았다.** capture/driver 변경을 하지 않았고 Linux local JVM이 없어 새 로컬 Linux 실행은 하지 않았다.

이 관측과 exact Linux 두 run의 성공을 결합해 PR #35 통합 차단으로 보지 않되, Windows full FAIL은 보존한다. [harness 재현 요약](R4-AUDIT-EVIDENCE-INDEX.md#network), [log](R4-AUDIT-EVIDENCE-INDEX.md#network), [input class hashes](R4-AUDIT-EVIDENCE-INDEX.md#network). 원 Windows log SHA256 `cf693ded45bbca865faf5cac889c6bbc568041a02c9829cccff6aa8887c6fea1`, 저장된 LF 사본 `1fed4d4dabd1cef03d2a20f4b186a9cc739aa1874c8e2509dcddd95f966e5386`; CRLF 복원 시 원본과 일치.

## 7. 실제 APK, manifest, 서명, 업데이트 호환성

신규 **push47547368576**의 APK4개를 다운로드해 bytes SHA256를 재계산하고 SDK36 `aapt dump badging/xmltree` 및 `apksigner verify --verbose --print-certs`로 직접 검증했다. 원 CI의 merged manifest만을 실제 binary manifest로 간주하지 않았다. [APK 결과](R4-AUDIT-EVIDENCE-INDEX.md#host-and-apk), [Puck binary manifest 검증 요약](R4-AUDIT-EVIDENCE-INDEX.md#host-and-apk), [Phone binary manifest 검증 요약](R4-AUDIT-EVIDENCE-INDEX.md#host-and-apk), [natural](R4-AUDIT-EVIDENCE-INDEX.md#host-and-apk), [diagnostic](R4-AUDIT-EVIDENCE-INDEX.md#host-and-apk).

| APK | package / versionCode | min / target | SHA256 |
|---|---|---|---|
| Puck default |`io.github.superl3.aurahud` /16|34/36|`2b36eca55eade6c846712ab120702cab01b9355e4bceac51e1504567a6871a76`|
| Phone |`io.github.superl3.aurahud.phone` /16|28/36|`2ef085975fff7f028414478cf7d757e1f3436442929ab1fc7a1faff8df89a22e`|
| Puck natural trial |같은 Puck package /17|34/36|`56b31868b2f05025937a86ddc6eb90aceaa47687540f76249ffbd0f8eb132971`|
| Standalone diagnostic |`io.github.superl3.aurahud.hardware.test` /version 미설정|34/36|`2d5cefb290811f3101b189391fb2d9717a34d313f6f6395e8b3f1f39705af41a`|

네 APK 모두 v2 signature 검증 성공. 공개 cert SHA256는 **`82198139d285a10e9df06b018fdd3824e1a62bdec2981002d035f30413bc7bca`**로 같은 CI debug 인증서다. S7 실기 기록의 cert `dee8e80a…`와 다르므로 이 CI APK를 그대로 업데이트 후보로 삼으면 안 된다. 이번 감사에서는 설치된 현재 기기 상태를 조회하지 않았다.

Puck 실제 manifest는 Native unmanaged full-space MainActivity, nonexported Managed fallback, camera|microphone FGS(type0xc0), BIND_VPN_SERVICE로 보호된 별도 `:n_vpn`을 유지한다. Phone Bridge/RelayService는 connectedDevice(type0x10)다. standalone은 self-target runner이며 CAMERA/RECORD_AUDIO/INTERNET permission이 없다. 선언 검증은 실제 API34 정책 동작의 검증과 구별한다.

default/natural APK의 embedded HEV receipt, upstream **`0a05221275a51a884d93328c55fc2fbc9e9b6974`**, NDK **29.0.14206865**, canonical source input hashes, submodule 기록,3 ABI ELF 및 packaged libraries/licenses hashes를 별도로 대조했다. [실제 ZIP 내용 검사](R4-AUDIT-EVIDENCE-INDEX.md#host-and-apk). clean native build 자체는 신규 Linux CI의 증거이고, 감사 Windows에서 새 HEV 빌드를 수행한 것은 아니다.

natural17은 default16과 같은 package이므로 side-by-side가 아니다. 명시적 opt-in과 **17보다 높은 compatible default 복원 APK** 계획이 필요하다. 배포된 S6/probe가18/19라면 그 실제 최고 code보다 높아야 한다. 다운그레이드·uninstall/data clear·서명 우회는 복원 계획이 아니다. 새 production signer provisioning/비밀번호를 읽거나 생성하지 않았다.

## 8. 최종 생산 APK 실기 진입을 위한 잔여 조건

### 8.1 짧은 Stage 1 시작 전 필요한 조건

1. RM이 PR #35의 **검토된 tree**를 통합하고 최종 candidate source를 고정한다. tree/source가 바뀌면 영향받는 diff와 정확한 CI를 확인한다. audit-only 문서 추가는 제품 소스 변경과 구별한다.
2. RM/S7가 R4-04를 해결해 `S7.md`에 새 candidate, standalone retest, 승인된 APK hash/profile/package/version/public cert를 명시한다. 이미 통과한 Stage0를 “R4를 했기 때문”에 무조건 반복할 필요는 없다. validator/codec/diagnostic 경로 변경 또는 구체적 증거 공백이 생기면 해당 부분만 재시험한다.
3. 운영자가 기존 signing interface로 호환 가능한 Puck/Phone pair를 마련한다. 현재 설치된 각 대상의 public cert/버전/데이터 보존과 업데이트 가능성을 **승인된 S7 구간에서** 확인한다. 이번 감사의 CI APK는 설치 후보가 아니다.
4. 기기 점유가 없는 승인된 단일 시나리오 구간과 camera/mic 장면·짧은 duration을 정한다. Stage1은 FGS/권한/로컬 저장·반환부터 실행한다. provider 권한·모델·계정·비용 한도는 **외부 AI를 사용하는 Stage2 전에** 별도로 필요하며 로컬 Stage1의 불필요한 선행 조건으로 묶지 않는다.
5. OPEN P2의 영향 경계를 인계한다. R4-01/02는 private recovery 관련이며, 이 상태에서 recovered 파일을 완전검증/자동 export한 것으로 취급하지 않는다. R4-03 발생 시 tracking degraded를 기록하고 정상 UX로 판정하지 않는다. 이 세 항목을 제한적 Stage1 진입의 새 P1로 바꾸지 않는다.

### 8.2 출시 전에 필요한 실제 증거

- **미디어/FGS:** 최종 default APK에서 API34 disabled channel/permission/early stop/restart, real outward camera A/V, 실제 close 미확인·late return의 저장/격리, normal EOS 및 error prefix decode, 원본 보존. 5분 후 최대30분 부하에서 PTS/drift/size/thermal/cleanup을 기록.
- **AI/승인:** 승인된 provider에서 >10s output, short/odd tail, audible stop/truncate, focus denial/loss/route, cancel/summary 다음 turn. 외부 이미지/음성·민감 tool 데이터의 동의 전송 경계. 실제 focused/unfocused/hidden/clipped/stale receipt/F2/Enter/Managed negative와 one-ticket one-operation.
- **네트워크:** AUH4 쌍과 mixed version, actual VPN DNS/HTTPS burst+health, UDP release, metadata redaction vs real loss, Bluetooth availability fallback, consent revoke/explicit stop. 이미 했던 전체 N 탐색을 반복하는 대신 final candidate의 이 경로를 시험.
- **UX/출시 운영:** 광학 가독성·physical F2/gesture, sleep/reentry, hidden indicator 정책, wearer natural opt-in 및 복원. 명시적 storage 관리와 OPEN P2에 대한 수정 또는 출시 위험 수용 기록.
- 최종 source/APK/profile/signature/installed identity에 모든 evidence를 묶는다. synthetic acknowledgment·host count·CI SUCCESS로 물리 관문을 대신하지 않는다.

## 9. 재현 자료와 감사 한계

[검증 결과와 보존 자료 안내](R4-AUDIT-EVIDENCE-INDEX.md#retained-evidence), [원본 보존 묶음 식별](R4-AUDIT-EVIDENCE-INDEX.md#retained-evidence).

원시 증거가 포함된 전체 커밋 `8ed77068f8f34575f1f2379df495c29ad4a09935`는 **로컬 전용 보존본**이다. 공개 저장소에는 원시 호스트 로그·전체 binary manifest·로컬 환경 메타데이터·MP4 binary를 올리지 않았다. 아래 index의 실행 결과·해시·원 CI 링크와 구별한다.

실행하지 않은 항목: 실제 Puck/Phone 접근·점유·설치, 이번 감사의 Android instrumentation 재실행, mutated MP4의 Puck negative case, actual Camera2/AudioRecord/AudioTrack/OpenXR compositor/FGS/Bluetooth/VPN, 최종 stable signing, 외부 AI/provider/과금, 장시간 및 wearer 시험. 금지된 작업을 수행하지 않았다.

소스와 테스트의 범위를 넘어선 “제품 안전 전체 입증”은 하지 않는다. **PR #35의 코드 수정은 통합할 수 있으며, 실제 생산 APK의 시험 및 출시 승인에는 위 별도 관문이 적용된다.**
