# R2 — AuraHUD 독립 기술 감사 보고서

- 감사일: 2026-12-05
- 대상: `Superl3/Aura_HUD`, 브랜치 `review/r2-audit-20261205`, 커밋 `48545bd026fcb2dd3bca999769461f9d566d4fa0`
- 감사 방식: 단일 체크아웃 소스 정독 + 호스트 전용 테스트 실행. 기기 조작, 실제 유료 AI 요청, 페어링/VPN/권한 변경, 브랜치 수정·병합은 하지 않았다. 이 보고서는 동결 브랜치 밖(독립 파일)에 둔다.

---

## 0. 결론 (Executive disposition)

**판정: BLOCKING DEFECTS — 현재 상태로 S7 최종 후보 빌드에 들어가면 안 된다.**

실제 사용을 직접 막는 P0 결함이 2건 있다.

1. **R2-001**: 캡처 FGS가 `startForeground()` 전에 `stopSelf()`로 빠지는 경로가 여럿 있다. 알림 채널을 꺼 두면 녹화나 AI를 시작할 때마다 프로세스가 크래시하는 결정론적 트리거가 있다.
2. **R2-002**: AI 음성 재생 큐가 8청크(최대 약 1.6초)뿐이고 넘치면 세션이 치명 종료된다. OpenAI Realtime은 실시간보다 빠르게 오디오를 보내므로 보통 길이의 음성 답변에서 `BACKPRESSURE`로 세션이 끝날 가능성이 높다.

여기에 "녹화 + 실시간 AI 동시 사용"의 안정성을 해치는 P1 결함·위험이 묶여 있다.

- R2-003: PCM 한 프레임만 빠져도 세션 종료
- R2-004: 늦게 난 오류 하나로 녹화 전체 삭제
- R2-005: 도구 승인과 중단 입력이 충돌
- R2-006: 오디오 타임라인 드리프트
- R2-007: 이벤트 큐 버스트 시 치명 종료

호스트 테스트는 대부분 통과하지만, 이 결함들이 사는 경로(`MediaCaptureService`, `PuckRealtimePlayback`, `PuckRealtimeMedia`, `Mp4Capture`, `CameraPipeline`, `PcmInput`, `runCapture`)에는 **단위 테스트가 하나도 없다**. 테스트 개수(280개)는 이 위험을 반영하지 못한다.

P0 2건과 P1의 R2-003~R2-007을 고친 뒤 회귀 테스트를 추가하면 **"S7 조건부 진행"** 수준으로 내려갈 수 있다고 판단한다. 나머지 P1은 S7 시나리오로 판별할 미검증 항목이다.

---

## 1. 실행한 명령과 결과

| 항목 | 명령 / 환경 | 결과 |
|---|---|---|
| 스냅샷 정합성 | `git rev-parse HEAD^{tree}`, `git diff --stat b57b78d 48545bd` | 생산 소스 트리 `acaf619` 일치. 감사 커밋은 docs/evidence/tools만 변경(22파일). **제품 코드 변경 없음 확인** |
| Gateway 단위 테스트 | Python 3.14 venv, `aiohttp==3.13.3`, `python -m unittest test_gateway` | 4/4 OK |
| S7 synthetic replay | `python -B tools/audit/s7/replay.py` | 8/8 OK (루프백 fake upstream) |
| Kotlin/Java 단위 테스트 | Gradle 9.6.0(공식 배포본 다운로드), JDK 17.0.20, SDK 36, `gradle --no-daemon testDebugUnitTest --continue` | 280개 실행. 실패는 wireless-bridge 루프백 테스트 1건뿐이며 간헐적이다(아래 참고). 나머지 모듈은 모두 PASS |
| wireless-bridge 반복 실행 | `:wireless-bridge:testDebugUnitTest --rerun` 8회 | 3회 실패(`refusedEgressIsDistinguishedFromAuthentication` SocketTimeout, `healthNeverDialsUplink` Connection reset 등), 5회 통과 |
| Native C++ host test | `run-host-tests.sh` / `mailbox_test.cpp` | **미실행**: 이 호스트에 g++/clang/cl이 없음 |
| APK 조립·매니페스트 게이트 | `:app:assembleDebug`, HEV `build.sh`, `collect_integration_evidence.py` | **미실행**: HEV 빌드에 Linux와 NDK 29가 필요하고, 이 호스트에는 NDK 27만 있음 |

모듈별 단위 테스트 수(tests/failures): app 29/0, companion-transport 31/0, core-contract 18/0, feature-assistant 27/0, feature-utility 31/0, hardware 63/0, hud-renderer 31/0, phone-companion 1/0, system-control 21/0, wireless-bridge 28/1(간헐).

**환경 메모**
- 이 호스트는 사용자 `PATH`에 따옴표가 섞인 항목(`...DSCModules"`)이 있어 Gradle 테스트 워커 JVM이 `ClassNotFoundException: Files\Sunshine;C:\Program`으로 죽었다. `PATH`를 정리해 재실행했다. 저장소 결함이 아니다.
- wireless-bridge의 간헐 실패: 동일 바이트 시퀀스를 독립 하니스로 약 230회 재생하고, 프로젝트 코드 없이 순수 JDK로 재현(바이트 단위 write + `readFully`, 300 스트림 중 74개 손상)한 결과, 이 Windows 호스트의 루프백 스트림 손상(필터 드라이버 추정)이 원인으로 보인다. `SocksRelay.connect()`는 거부된 egress에 대해 `reply(out,4,…)`를 정상적으로 쓴다. 다만 **Linux CI에서 반복 실행해 flakiness가 없는지는 별도로 확인해야 한다**. 결론: 제품 결함 아님, 신뢰도 중간.

**한계**
- 실제 기기·provider·Wi-Fi Direct·VPN 동작은 검증하지 않았다.
- OpenAI 모델 ID와 일부 GA 프로토콜 세부(R2-012, R2-023)는 감사자 지식 기준이며 실제 호출로 확인하지 않았다.
- APK 빌드, 매니페스트 병합 결과, 서명은 이 호스트에서 재현하지 못했다.

---

## 2. 결함 목록

분류
- **DEFECT**: 소스로 입증됨
- **RISK**: 코드상 경로는 있으나 빈도나 영향을 장비로 확인해야 함
- **UNVERIFIED**: 기기나 실제 provider 관측이 필요함

심각도
- **P0**: 실제 녹화·AI·동의 안전을 막음
- **P1**: 중대함
- **P2**: 경미함

담당 표기는 AUDIT.md의 소유자 약어(M3/P/I/N/U/X/V2/S7, E3, G)를 따른다.

### P0

#### R2-001 — 캡처 FGS가 `startForeground` 전에 종료되어 프로세스 크래시
- **분류/신뢰도**: DEFECT(코드). 플랫폼 크래시는 API 28+에서 알려진 동작이며 S7 확인 권장. 신뢰도 높음.
- **담당**: M3
- **위치**
  - `app/src/main/kotlin/io/github/superl3/aurahud/MediaCaptureService.kt:18-43, 71-74` `onStartCommand`
  - 트리거: `ProcessMedia.kt` `reserve`(`startForegroundService`), `pending`(8초 만료·stopping·토큰 불일치 시 null), `stop`
- **경로**: `ProcessMedia.reserve`는 항상 `activity.startForegroundService(...START...)`를 호출한다. 서비스 쪽에서 `startForeground`에 도달하지 못하고 빠지는 경로는 다음과 같다.
  1. `val next=ProcessMedia.pending(...)`이 null이면 `if(run==null) stopSelf(startId)`로 끝난다. Stop을 서비스 기동 전에 누르거나, 서비스 기동이 8초를 넘으면 이 경로를 탄다.
  2. `if(!ProcessMedia.hasPermissions(...)) throw SecurityException()` 이후 catch에서 `stopSelf(startId)`로 끝난다. `reserve`와 `onStartCommand` 사이에 권한이 철회되면 발생한다.
  3. `getNotificationChannel(CHANNEL)?.importance==IMPORTANCE_NONE -> throw SecurityException()`가 **`startForeground`(40행)보다 먼저** 실행된다. 사용자가 "AuraHUD capture" 채널을 꺼 두면 매번 이 경로를 탄다. `reserve`는 `POST_NOTIFICATIONS` 권한만 보고 채널은 보지 않는다.
  4. `startForeground` 자체가 `ForegroundServiceStartNotAllowedException`이나 타입 `SecurityException`을 던지면 같은 catch로 간다.
- **영향**: `startForegroundService`로 시작된 서비스가 `startForeground` 없이 내려가면 시스템이 `RemoteServiceException`("did not then call startForeground")으로 앱 프로세스를 죽인다. HUD, XR 세션, 진행 중인 AI까지 함께 종료된다. 3번은 결정론적이어서 "녹화 버튼만 누르면 앱이 죽는다"로 보인다.
- **최소 수정**
  - START 분기 진입 즉시 최소 알림으로 `startForeground`를 먼저 호출하고, 그다음 검증하고 실패 시 `stopForeground`와 `stopSelf`를 한다. 권한이 없으면 카메라·마이크 타입을 붙일 수 없으므로, 권한과 채널 검사를 `reserve()` 쪽으로 앞당겨 `startForegroundService` 자체를 호출하지 않는 편이 가장 단순하다.
  - `ProcessMedia.stop`에서 `session==null`이면 즉시 `finish(run,null)`을 호출해, 8초 동안 MEDIA_BUSY가 유지되고 거짓 `FOREGROUND_START_TIMEOUT`이 뜨는 것도 함께 제거한다.
- **회귀 테스트**: Robolectric 또는 계측 테스트로 다음을 확인한다.
  - (a) 채널을 IMPORTANCE_NONE으로 둔 뒤 `startRecording`을 호출하면 크래시 없이 이슈 `FOREGROUND_CAPTURE_FAILED`가 남는다.
  - (b) `startRecording` 직후 루퍼가 돌기 전에 `stopCurrent`를 호출해도 크래시가 없고 `busy()==false`이다.
- **S7 판별**: 채널을 끈 상태에서 녹화를 시작하고 logcat에서 `did not then call startForeground`를 확인한다.

#### R2-002 — AI 음성 재생 큐 8청크, 초과 시 세션 치명 종료
- **분류/신뢰도**: DEFECT(코드). provider 송신 속도는 UNVERIFIED. 신뢰도: 코드 높음, 영향 중상.
- **담당**: M3/I
- **위치**: `app/.../PuckRealtimePorts.kt:67` `Channel<PlaybackPcm>(8)`, `:92-95` `offer`, `feature-assistant/.../realtime/RealtimeSession.kt:386`
- **경로**
  - delta마다 최대 9600바이트(24kHz mono 기준 200ms) 청크를 `trySend`하고, 실패하면 `return false`를 반환한다. 그러면 `if (!playback.offer(id, bytes)) throw RealtimeFailure(RealtimeIssue.BACKPRESSURE)`로 이어진다.
  - 큐는 바이트가 아니라 **청크 수**로 제한된다. 작은 delta도 슬롯을 하나씩 차지하므로 실제 여유는 1.6초보다 짧을 수 있다.
  - 소비자 `PcmSpeaker.play`는 약 100ms AudioTrack 버퍼에 실시간 속도로만 쓴다. 첫 청크는 오디오 포커스와 AudioTrack 생성을 기다린다.
  - Gateway(`gateway.py:191`)는 바이트를 세기만 하고 페이싱은 하지 않는다.
- **영향**: 2초 이상의 일반 음성 답변에서 세션이 `AI: BACKPRESSURE`로 실패한다. 핵심 요구사항 2(음성 응답)를 막는다. S7 synthetic replay는 오디오 delta를 1개만 보내므로 이 문제를 잡지 못한다.
- **최소 수정**: 큐를 바이트 기준으로 바꾸고 상한을 `RealtimeLimits.maxOutputBytes`(2.88MB, 이미 세션 상한)에 맞춘다. 즉 응답 전체를 버퍼링할 수 있게 한다. 세션 상한을 넘을 때만 실패시킨다.
- **회귀 테스트**: fake upstream이 20초 분량 delta를 1초 안에 보내고 fake speaker는 1배속으로 소비한다. 모든 `offer`가 true이고, 결과가 COMPLETED이며, 중간 interrupt 시 played-ms가 정확해야 한다.

### P1

#### R2-003 — PCM 한 프레임만 빠져도 실시간 세션 종료
- **분류/신뢰도**: RISK(코드상 경로 입증, 빈도는 기기 측정 필요). 신뢰도 중상.
- **담당**: P/M3
- **위치**
  - `hardware/.../MediaEngineTypes.kt:121-122`: `MutableSharedFlow(replay=0, extraBufferCapacity=1, DROP_OLDEST)`
  - `app/.../PuckRealtimePorts.kt:24-28`: `if(previous?.let { sample.sequence!=it+1 }==true) throw RealtimeFailure(MEDIA)`
  - `SharedMediaEngine.kt:444-447`: `pcmSequence.incrementAndGet()`가 `canSend` 판정보다 먼저 실행됨
  - 수집기는 `ProcessMedia.scope` = `Dispatchers.Main.immediate`
- **경로**: 20ms 프레임(초당 50개)에 여유 슬롯이 1개뿐이다. 메인 스레드는 UI, HUD 래스터, JSON/Base64 인코딩까지 맡고 있어, 약 40ms 넘게 멈추면 프레임이 하나 떨어진다. 그러면 시퀀스 갭이 생기고 세션이 치명 종료된다. `canSend`가 거부한 프레임도 시퀀스 번호를 소비하므로 똑같이 갭이 된다.
- **영향**: 간헐적인 `AI: MEDIA` 실패. 녹화와 AI를 동시에 쓰는 핵심 시나리오의 안정성을 떨어뜨린다.
- **최소 수정**
  - PCM 버스 버퍼를 약 250~500ms(12~25프레임)로 늘린다.
  - 시퀀스 번호는 실제로 발행된 프레임에만 부여한다.
  - 갭은 드롭 카운터로 보고하고 세션을 유지한다.
  - 수집과 인코딩을 Main 밖 전용 디스패처로 옮긴다.
- **회귀 테스트**: 50프레임마다 60ms 멈추는 구독자, 그리고 시퀀스 1,2,4 입력에서도 세션이 유지되고 드롭 1건이 보고되어야 한다.

#### R2-004 — 녹화 중 늦게 발생한 오류 하나로 MP4 전체 삭제
- **분류/신뢰도**: DEFECT. 신뢰도 높음.
- **담당**: P
- **위치**: `hardware/.../SharedMediaEngine.kt:474-478` `runCapture` finally, `Mp4Capture.kt:216-232` `closeAndConfirm`
- **경로**
  - `graceful` 집합에 `CAMERA_ERROR`, `AUDIO_ERROR`, `ENCODER_ERROR`가 없다. 이 경우 `finish()`를 건너뛰고 `closeAndConfirm()`으로 가는데, 이 함수는 muxer를 stop한 뒤 `.partial`을 `delete()`한다.
  - 트리거:
    - `onDisconnected`(다른 클라이언트의 카메라 선점)
    - 5초 캡처·이미지 watchdog
    - `AudioRecord.read()<0` 또는 3초 무음
    - 일반 `catch(_: Exception) { reason = stage }`(PTS `require` 위반 포함)
  - 부수 결함:
    - `Mp4Capture.kt:207-210`: 최종 `Files.move`가 실패하면 이미 finalize된 파일까지 `closeAndConfirm`이 지운다.
    - `ProcessMedia.stop`이 `ledger.stop`을 `session.stop()`보다 먼저 호출해, 사용자 정지가 `AUTHORIZATION_REVOKED`로 기록될 수 있다.
- **영향**: 1시간 녹화도 마지막 순간의 일시적 오류 하나로 전부 사라진다. "미완성 미디어를 내보내지 않는다"는 원칙과, 이미 유효하게 기록된 미디어를 보존하는 것은 별개의 문제다.
- **최소 수정**: muxer가 시작되었고 `videoPts.count>0`이면, 모든 종료 사유에서 시간 제한을 둔 EOS → `stop()` → rename을 시도한다. 결과는 "오류로 종료(파일 보존)"로 표시한다. 파일은 finalize에 실패했을 때만 지운다.
- **회귀 테스트**: 녹화 10초 후 `onDisconnected`나 AudioRecord dead-object를 주입하면, 재생 가능한 `.mp4`가 남고 `end=CAMERA_ERROR`여야 한다.

#### R2-005 — 도구 승인과 "중단"이 같은 Enter/SELECT를 공유하고 승인 지연(arming)이 없음
- **분류/신뢰도**: DEFECT(동의 UX). 신뢰도 높음.
- **담당**: M3
- **위치**: `app/.../HudActivity.kt:661-668` `assistantSelect`, `:570-579` `confirmRealtimeTool`, `:558` 안내 문구 `"Enter: interrupt"`
- **경로**: AI가 말하는 동안 HUD에는 "Enter: interrupt"가 표시된다. 오디오와 `function_call`이 함께 온 응답이면 `response.done`에서 승인 프롬프트("Replace memo? … Enter: approve")가 즉시 그 자리를 덮는다. 그다음 SELECT는 `toolApproval?.let { … pending.accepted.complete(true) }`를 interrupt보다 먼저 처리하며, 입력 시각이 프롬프트 표시 시각보다 늦은지 확인하지 않는다.
- **영향**: 중단하려고 누른 Enter(터치패드나 키)가 메모나 알림 발췌의 외부 전송, 또는 메모 덮어쓰기를 **승인**할 수 있다. 제스처 SELECT는 ASSISTANT 소유자일 때 차단되므로 키·터치 입력에 해당한다.
- **최소 수정**
  - 프롬프트가 표시된 시각을 기록하고, 그 뒤 약 600ms 안의 SELECT나 표시 이전 타임스탬프의 입력은 무시한다.
  - 승인 프롬프트 동안에는 재생을 멈추고 별도 확인 동작을 요구한다.
- **회귀 테스트**: 도구 요청 후 50ms에 SELECT를 보내면 거부, 800ms에 보내면 승인되어야 한다.

#### R2-006 — 오디오 타임라인 앵커를 재동기화하지 않아 신선도 게이트 탈락과 A/V 드리프트 발생
- **분류/신뢰도**: RISK(장시간 기기 측정 필요). 신뢰도 중상.
- **담당**: P
- **위치**: `hardware/.../MediaEngineTypes.kt:155-163` `AudioTimeline.firstSample`, `PcmAudio.kt:83`, `SharedMediaEngine.kt:144-145`(`MediaFanout` 250ms 신선도)
- **경로**: 앵커를 한 번만 정하고 이후는 `anchor + duration(position)`으로 계산한다. 측정한 하드웨어 타임스탬프는 `maxErrorUs`에만 기록하고 보정에는 쓰지 않는다. 오디오 클럭이 시스템 클럭과 수십~100ppm 어긋나면 수 분 안에 age가 음수가 되거나 250ms를 넘는다. 그 순간부터 모든 PCM이 `canSend`에서 조용히 탈락하고, AI는 오류 없이 "귀머거리" 상태가 된다. MP4에서도 2시간 기준 약 0.36~0.7초의 A/V 드리프트가 생긴다.
- **연관 위험**: 인코더가 정체된 동안(`:426-431`, 최대 2초) 마이크를 읽지 않는다. 약 320ms짜리 AudioRecord 버퍼가 overrun하면 샘플이 소실되고 타임라인이 영구적으로 밀린다.
- **최소 수정**
  - 하드웨어 타임스탬프 쪽으로 청크당 제한된 폭만큼 앵커를 slew한다.
  - AI 신선도 판단은 읽은 시각 기준으로 한다.
  - `maxErrorUs`가 임계를 넘으면 오류로 노출한다.
  - 인코더가 정체돼도 1초 링 버퍼로 계속 읽는다.
- **회귀 테스트**: +100ppm 클럭으로 30분을 시뮬레이션해 age가 범위 안에 있고 `canSend`를 통과하는지 확인한다. 500ms 인코더 정체에서도 타임스탬프가 불연속이 되지 않아야 한다.
- **S7**: 30분 동시 녹화+AI에서 `ffprobe`로 A/V 오프셋을 재고, AI 입력 프레임 수를 시간에 따라 추적한다.

#### R2-007 — 수신 이벤트·제어 큐(24)가 넘치면 치명 종료
- **분류/신뢰도**: RISK. 신뢰도 중간.
- **담당**: I
- **위치**: `feature-assistant/.../realtime/GatewayTransport.kt:63, 70-73`(`Channel<String>(24)`가 넘치면 `close(BACKPRESSURE)`), `RealtimeSession.kt:236-240` `enqueue`(제어 채널 24, 초당 50개 오디오 프레임과 초당 10회 tick이 공유)
- **영향**: provider의 delta·transcript 버스트와 메인 스레드 지연이 겹치면 큐가 넘쳐 세션이 종료된다. R2-002, R2-003과 같은 계열의 "과잉 치명화" 문제다.
- **최소 수정**: 수신 큐는 바이트 기준으로 크게(예: 256 이벤트 이상) 잡고, 오디오 프레임은 제어 신호와 분리된 큐로 보낸다.
- **회귀 테스트**: Main을 50ms 지연시킨 상태에서 소형 이벤트 300개를 한꺼번에 주입해도 세션이 유지되어야 한다.

#### R2-008 — 선택 기능인 핸드트래킹의 오류 하나가 HUD 세션 전체를 종료
- **분류/신뢰도**: RISK(경로 입증). 신뢰도: 경로 높음, 빈도 중간.
- **담당**: X
- **위치**: `hud-renderer/src/main/cpp/NativeTracking.h:96-101` `ensureHands`, `:218-219, 235-236` `sample`, `:180` `destroyHands(true)`, `native_hud.cpp:296-320, 377-394`
- **경로**: `xrCreateHandTrackerEXT`, `xrLocateSpace`, `xrLocateHandJointsEXT`가 실패하면 `check()`가 throw하고, 이는 frame upload failed → worker 반환 2 → `RUNTIME_FAILURE`(terminal)로 이어진다. 포커스 상실이나 STOPPING 때 `destroyHands(true)`는 try 블록 밖에서 엄격 검사를 해 세션을 끝낸다.
- **최소 수정**: 세션·인스턴스 손실이 아닌 XR 오류는 트래킹을 `suspend()`하고 지원 플래그를 false로 바꾼 뒤 로그만 남긴다. 이벤트 루프에서는 `destroyHands(false)`를 쓴다.
- **회귀 테스트**: fake create/locate가 `XR_ERROR_LIMIT_REACHED`나 `XR_ERROR_TIME_INVALID`를 반환해도 예외가 없고, 손은 unsupported로 표시되며 세션은 유지되어야 한다.

#### R2-009 — 포그라운드에서 런타임이 STOPPING을 시작하면 HUD가 영구 종료
- **분류/신뢰도**: UNVERIFIED(기기 필요). 신뢰도 중간.
- **담당**: X
- **위치**: `native_hud.cpp:304-307`(STOPPING이면 `xrEndSession` 후 `done=true`), `NativeHudRenderer.kt:122-137` `finished`(포그라운드면 `fail(SESSION_ENDED)`가 terminal로 처리됨)
- **영향**: 안경 재연결이나 디스플레이 슬립 등으로 STOPPING→IDLE→READY 순환이 일어나도 자동 복귀하지 못하고 Controls와 RETRY로 떨어진다. OpenXR은 IDLE에서 READY를 다시 기다리는 것을 기대한다.
- **최소 수정**: `xrEndSession` 후에도 이벤트 폴링을 계속하고, READY가 오면 `xrBeginSession`을 다시 호출한다. 루프는 EXITING, LOSS_PENDING, 취소일 때만 끝낸다.
- **S7**: MainActivity가 resumed 상태일 때 안경을 분리·재연결하거나 슬립시키고, READY 재진입 여부와 `SESSION_ENDED`가 나지 않는지 확인한다.

#### R2-010 — SOCKS 릴레이 동시 연결 64 = HEV 상한 64이고, 헬스 프로브 1회 실패로 VPN 전체 중단
- **분류/신뢰도**: RISK. 신뢰도 중상.
- **담당**: N
- **위치**: `wireless-bridge/.../SocksRelay.java:30` `Semaphore(64)`, `:77`(permit이 없으면 조용히 끊음), `:167` `downstream.get(300, SECONDS)`, `PuckVpnService.java:191` `max-session-count: 64`, `:159` 프로브 1회 실패 시 `finish("Relay lost…")`
- **경로**: HEV의 UDP 흐름(DNS 등)은 흐름마다 ASSOCIATE 제어 연결을 하나씩 연다. half-close된 TCP는 최대 300초 동안 permit을 쥐고 있다. 64개가 차면 신규 세션과 60초 헬스 프로브가 함께 거부되고, VPN이 중단되어 사용자가 다시 승인해야 한다.
- **최소 수정**
  - 릴레이 permit을 HEV 상한보다 크게(예: 96) 잡거나, 인증된 health 명령용 슬롯을 예약한다.
  - half-close 후 대기 시간을 약 30초로 줄인다.
  - 프로브는 2~3회 연속 실패했을 때만 종료한다.
- **회귀 테스트**: idle upstream으로 CONNECT 64개를 연 상태에서도 `SocksProbe.test`가 성공해야 한다. half-close 후 permit이 제한 시간 안에 반환되어야 한다.

#### R2-011 — MP4가 4GB를 넘을 때 손상 또는 절단 가능(기본 녹화 상한 2시간 안에서 도달)
- **분류/신뢰도**: UNVERIFIED. 신뢰도 중간.
- **담당**: P
- **위치**: `Mp4Capture.kt:58` 기본 `MediaMuxer(..., MUXER_OUTPUT_MPEG_4)`, `CameraPipeline.kt:122` 비트레이트(1080p30 기준 약 7.8Mbps), `MediaEngineTypes.kt:23` `maxDurationMillis=2h`
- **영향**: 약 70분에 4GiB에 도달한다. 표준 MPEG4Writer는 32비트 오프셋 한계에서 트랙을 멈출 수 있는데, 상태 화면은 계속 정상으로 보인다.
- **최소 수정**: 약 3.8GB 또는 일정 시간마다 세그먼트를 롤오버하거나, 기본 상한을 낮춘다.
- **S7**: 80분 녹화 후 `ffprobe`로 길이와 디코드를 확인한다.

#### R2-012 — Realtime 모델 ID `gpt-realtime-2.1-mini` 미확인, 모델 오류가 "network"로 매핑됨
- **분류/신뢰도**: UNVERIFIED. 감사자가 아는 GA 모델은 `gpt-realtime`과 `gpt-realtime-mini` 계열이다.
- **담당**: G/I
- **위치**: `feature-assistant/gateway/gateway.py:16-17`(`MODEL` 하드코딩, 다른 모델 거부), `RealtimePolicy.kt:135`, `gateway.py:244-246`(업스트림 핸드셰이크 실패를 "network"로 보고)
- **영향**: ID가 틀리면 모든 실제 AI 세션이 실패하는데, 원인은 네트워크 문제로 표시된다.
- **최소 수정**: 모델을 운영자 설정 값 하나로 만들고 기동 시 한 번 검증한다. model-not-found는 별도 오류 코드로 매핑한다.
- **G 단계 확인**: 승인된 운영자 게이트웨이에서 모델 존재 여부, 이미지 입력 지원, 가격을 확인한다.

### P2

| ID | 담당 | 분류 | 위치 | 내용 | 최소 수정 / 테스트 |
|---|---|---|---|---|---|
| R2-013 | P/M3 | DEFECT | `SharedMediaEngine.kt:59` `removeAbandonedPartials` | 호출하는 곳이 없음(grep 확인). 프로세스가 강제 종료되면 `.partial`(수 GB)이 영구히 남고, 결국 `LOW_STORAGE`로 녹화 시작이 거부됨. S7의 "force-stop 후 partial 잔존" 관측과 일치 | `ProcessMedia.reserve`(current==null)나 앱 시작 시 호출 / 오래된 partial을 만든 뒤 기동하면 삭제되는지 테스트 |
| R2-014 | M3/P | DEFECT(요구사항 1·3) | `ProcessMedia.kt:57-58` `aiImages=audio, aiPcm=audio`, `PcmAudio.kt:41` | 음성 포함 녹화는 항상 AI용 ImageReader와 `VOICE_COMMUNICATION`(AEC/NS) 입력을 강제함. 로컬 녹화 음질이 바뀌고, 이미지 watchdog이 R2-004의 삭제 트리거가 됨. 반대로 영상만 녹화할 때는 AI에 연결할 수 없고 UI 설명도 없음(`MEDIA_BUSY_OR_MODALITY_NOT_CONFIGURED`) | AI 표면은 명시적 사전 구성일 때만 붙이고, AI가 없으면 MIC/CAMCORDER 입력 사용. 패널에 제약 안내 |
| R2-015 | I | DEFECT | `RealtimeSession.kt:361` `committedIds.size > maxResponses+4` | SUMMARY 모드에서도 발화 커밋 16개를 넘으면 `LIMIT`로 세션 종료. 2분 대화에서 요약을 요청하기 전에 실패함 | SUMMARY에서는 오디오 바이트 상한만 적용 / 커밋 20개 후 `requestSummary()`가 성공해야 함 |
| R2-016 | I | DEFECT | `RealtimeSession.kt:410-411` | `status=="incomplete"`(512토큰 상한이나 content filter)면 세션 전체 `LIMIT`. `failed`는 rate limit이어도 `PROTOCOL`로 처리 | incomplete는 해당 턴만 종료, `status_details`로 이슈 분류 |
| R2-017 | E3/N | DEFECT | `companion-transport/.../wire/Wire.kt:276, 329-332` `seenOneShot` | 같은 소켓에서는 항목이 줄지 않음(`clear()`는 재연결 때만). 약 1024개(AI 작업 약 341회, 또는 Text 1025번째) 이후 lane이 조용히 열리지 않거나 텍스트가 거부되어 소켓이 닫힘 | ID를 2분 offer 수명 기준으로 만료 / 1100개 프레임이 모두 `receive`되는지 테스트 |
| R2-018 | M3 | DEFECT | `M3ControlsPanel.kt:226` | AI 전용 세션이 끝나도 "Recording saved"를 표시 | `lastWasRecording && completedFile!=null` 조건 추가 |
| R2-019 | X | DEFECT | `native_hud.cpp:364-373` | 업로드 중 새 publish가 들어오면 re-read한 revision이 업로드한 것과 달라 그 프레임에서 layer가 0이 됨(캡션·텔레프롬프터 깜빡임) | 업로드한 스냅샷 기준으로 `draw` 결정, re-read는 숨김·취소 감지에만 사용 |
| R2-020 | X/M3 | RISK(정직한 표시) | `HudActivity.kt:380-381`, `HudPresentation.kt:342` | HUD가 HIDDEN이면 녹화·AI 상태 칩도 사라짐(FGS 알림만 남음). SpeechRecognizer가 마이크를 쥐고 있을 때 mic은 UNKNOWN으로 표시 | 캡처나 AI가 활성이면 HIDDEN에서도 최소 칩 표시 |
| R2-021 | G | DEFECT | `gateway.py:45-57` `Tickets.issue`, `:198` | 실패하거나 중단된 연결도 시간당 3티켓 한도에 계산되어 3번 실패하면 잠김. `usage: null`이면 `int(None)` 오류가 limit/network로 보고됨 | 실제 consume된 티켓만 계산, protocol 코드 추가 |
| R2-022 | I | RISK | `GatewayTransport.kt:92` 384KB 송신 큐 | 느린 테더링에서 이미지(Base64 약 262KB)를 보내다 큐가 넘치면 세션이 치명 종료 | 큐가 차면 이미지 생략("No fresh visual input")으로 강등 |
| R2-023 | I | UNVERIFIED | `RealtimeSession.kt:221-227, 460-469` | `response_cancel_not_active`를 제외한 모든 error 이벤트가 치명. 생성 중 아이템 truncate를 GA가 거부하면 barge-in마다 세션이 죽음. 사용자가 말하는 중 `response.done`이 오면 `function_call`에 output을 보내지 않음(`:418`) | truncate는 취소 응답의 `done` 이후에 전송, 미실행 call_id에는 "not executed" output 전송 |
| R2-024 | I | DEFECT/RISK | `GeminiAssistantProvider.kt:96, 104-106, 124-133` | 2.5 계열은 512토큰에 thinking이 포함되어 빈 응답이 될 수 있음. 404가 "언어 모델 설치" 안내로, 429가 일반 오류로 표시됨 | thinkingBudget 설정, 404·429 고유 매핑 |
| R2-025 | N | DEFECT(경미) | `PuckVpnService.java:72` `manual=true` 고정 | `WifiNetworkSpecifier`, `requestNetwork`, `onUnavailable` 경로가 실행되지 않는 dead code. 위치가 꺼져 SSID가 가려지면 60초 뒤 "VPN startup timeout"이라는 오해 소지 있는 메시지 | dead 분기 제거 또는 게이트, "Location off/SSID 가려짐" 상태 노출 |
| R2-026 | E3/N | RISK | `PuckCompanionTransport.kt:215-266`, `AndroidLan.kt:172, 190-206` | 단일 스레드 accept에서 TLS 핸드셰이크를 인라인 처리(8초 타임아웃). 일반 홈 Wi-Fi 모드에서는 LAN의 아무 호스트나 연결을 지연시켜 정상 폰 인증을 막을 수 있음 | 핸드셰이크 워커 분리, 출발지별 인증 전 연결 제한 |
| R2-027 | N | RISK | `BridgeService.java:314, 392, 399-404` | stopping 중 그룹 생성 성공 콜백이 오면 `removeOwnGroup`이 `running` 조건 때문에 실행되지 않아 고아 P2P 그룹이 남을 수 있음 | stopping 분기에서 직접 `removeGroup`, 콜백 후 채널 종료 |
| R2-028 | P | RISK | `CameraPipeline.kt:177, 289` | 카메라 콜백과 watchdog 입력이 메인 루퍼에 묶여 있어 메인이 지연되면 `CAMERA_ERROR`가 되고, R2-004에 따라 녹화가 삭제됨 | 전용 카메라 `HandlerThread` |
| R2-029 | P | DEFECT | `PcmAudio.kt:45-49`, `CameraPipeline.kt:243-245` | `AudioRecord.Builder().build()`가 던지는 예외 때문에 MIC 폴백이 안 됨. 카메라 실패가 `AUTHORIZATION_REVOKED`로 표시됨 | 소스별 예외 처리, 실제 원인 기록 |
| R2-030 | X | RISK/UNVERIFIED | `native_hud.cpp:243`, `NativeHudRenderer.kt:147` | sRGB 데이터인데 `GL_RGBA8`을 우선해 감마가 틀어질 수 있음. 1024×512 래스터를 Main에서 250ms마다 재생성 | 기기 그레이 램프로 확인, 래스터를 백그라운드로 |

### 빌드·테스트 유효성

#### R2-031 — 빌드 재현성과 서명 분리 부재 (P1, DEFECT, 담당 M3/S7)
- **Gradle wrapper, 의존성 잠금, 검증이 없다.** `gradle/wrapper` 없음, `verification-metadata.xml` 없음, lockfile 없음. N10 push가 Maven 429로 실패한 것도 같은 맥락이다. `okhttp:4.12.0`은 버전 카탈로그 밖(`app/build.gradle.kts:67`)에 하드코딩되어 있다.
- **릴리스 서명 설정이 없다.** S7 APK는 CI 러너의 임시 debug 키로 서명된다. 실행마다 서명자가 달라 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`이 나거나 재설치가 필요해진다. 결과적으로 "정확한 APK/서명자 추적"과 데이터 보존이 충돌한다.
- **빌드 산출물 의존을 Gradle이 강제하지 않는다.** `app/build.gradle.kts:32-33`은 `wireless-bridge/build/generated/hev/jniLibs`를 소스셋으로 끌어오지만 이 디렉터리를 만드는 작업에 의존하지 않는다. `build.sh`를 돌리지 않으면 HEV `.so`가 빠진 APK가 성공적으로 빌드되고, 이전 실행의 stale `.so`가 섞일 수도 있다. 이를 잡는 것은 CI 증거 스크립트뿐이다.
- **CI 액션 참조가 태그 고정이다**(`actions/*@v4`, `android-actions/setup-android@v4`). SHA 고정을 권장한다.
- **natural-trial APK가 기본 APK와 구분되지 않는다.** applicationId와 versionCode(11)가 같고 versionName만 다르다.
- **최소 수정**
  - wrapper와 dependency verification 추가
  - S7 전용 고정 서명 키를 CI secret으로 분리(디버그와 구분)
  - HEV 산출물을 Gradle task 출력으로 선언하고 의존 연결
  - natural-trial은 `applicationIdSuffix` 또는 다른 versionCode 사용

#### R2-032 — 테스트가 실제 위험을 덮지 못함 (P1, DEFECT, 담당 각 모듈)
- **핵심 실행 경로에 테스트가 없다.** `MediaCaptureService`, `PuckRealtimePlayback`, `PuckRealtimeMedia`, `Mp4Capture`, `CameraPipeline`, `PcmInput`, `runCapture` 모두 test 소스에서 참조 0건(grep 확인). P0 2건이 바로 이 공백에 있다.
- **synthetic replay(8/8)는 실제 부하를 보여 주지 않는다.** 오디오 delta 1개, 합성 tool output 1개만 다루며, 실시간보다 빠른 오디오, 이벤트 버스트, 실제 `function_call` 흐름은 재현하지 않는다. 프로토콜 형태 검증으로는 유효하지만 R2-002, R2-007은 증명하지 못한다.
- **`mailbox_test.cpp`가 `assert(m.publish(...))`처럼 부수효과를 assert 안에 둔다.** `-DNDEBUG` 빌드에서는 검사할 대상 호출 자체가 사라진다. `run-host-tests.sh`는 상대 경로라서 `hud-renderer/`에서만 동작한다.
- **`tools/review/run-companion-replay-regression.sh`는 클래스패스 구분자로 `:`를 고정해 Windows에서 실행할 수 없다.**
- **루프백 소켓 테스트가 이 호스트에서 간헐 실패했다**(§1). Linux CI에서 반복 실행해 flakiness가 없는지 확인해야 한다.
- **최소 수정**: 위 P0와 P1 각 항목에 명시한 회귀 테스트 추가, `CHECK` 매크로 도입, fake upstream에 "고속 오디오 20초 + function_call + 버스트" 시나리오 추가.

---

## 3. 확인 결과 올바르게 구현된 부분

- **동의와 epoch**
  - `ApprovedRealtimeGateway.send`가 `wire.send` 직전에 `!closed && allowed()`(ledger `permits`, 실시간 권한, 폰 generation)를 동기적으로 검사한다. 컨트롤러 `checkConsent`도 `media.epoch`를 송신 직전에 다시 확인한다. **실제 송신 경계에서 철회가 반영된다.**
  - 로컬 녹화 grant와 외부 전송 grant는 독립적이다. AI를 끝내도 녹화는 계속되고, 녹화를 끝내면 AI는 fail-closed한다. 오래된 stop이나 revoke가 교체된 grant에 영향을 주지 않는다(identity 비교). epoch는 재사용되지 않는다.
- **도구 호출**
  - 현재 lease, turn, `call_id`에 묶여 있고 중복 `call_id`를 거부한다.
  - 사적 데이터 읽기(메모, 알림)는 명시 승인과 데이터 불변 재확인을 요구한다.
  - `RECORD_START`는 거부한다. interrupt 후에는 "새 승인 없이 재시도 금지"를 모델에 고지한다.
  - 시스템 제어는 AI 도구로 노출되지 않는다.
- **자격증명**: 메모리에만 두며, 비밀번호 입력 타입, `isSaveEnabled=false`, autofill 제외, `FLAG_SECURE`를 쓰고 `toString`에서 마스킹한다. 로그 노출은 발견하지 못했다.
- **Gateway**: 30초 일회용 티켓을 SHA-256 상수시간 비교로 검증하고 재사용을 거부한다. 단일 세션, 120초 하드 타임아웃, 엄격한 Base64와 JPEG 검증, 오류 정제(키·본문 비노출), localhost 바인딩을 갖췄다.
- **Realtime GA 형식**(감사자 지식 기준)
  - `session.type:"realtime"`
  - `audio/pcm` 24kHz(16kHz에서 3:2로 연속 재표본화)
  - `input_image` data URL
  - `response.output_audio.delta`
  - `function_call` → `function_call_output` → `response.create`
  - `truncate`의 `audio_end_ms` 클램프
- **카메라·인코더**
  - 카메라 close가 확인된 뒤에 EOS와 codec release를 진행한다.
  - ImageReader는 모든 경로에서 close되고(`maxImages 2`), JPEG 변환은 2Hz로 제한된다.
  - 두 출력 모두 `TIMESTAMP_BASE_MONOTONIC`을 쓴다.
  - 모든 트랙 포맷이 확보된 뒤에 muxer를 시작하고, 샘플이 0개면 stop을 막는다.
  - `.partial`은 같은 디렉터리에서 원자적으로 rename한다(덮어쓰기 없음).
- **마이크·스피커**: 프로세스 단일 CAS lease를 쓰고, 녹화와 AI가 단일 PCM 생산자를 공유하며, SpeechRecognizer와 상호 배제한다. half-duplex 게이트, 오디오 포커스 처리, `PcmSpeaker`의 정리 순서가 올바르다.
- **OpenXR**
  - READY/STOPPING/EXITING/LOSS_PENDING을 처리하고 `xrPollEvent`를 매번 소진한다.
  - Wait/Begin/EndFrame 쌍이 보장된다.
  - swapchain acquire/wait/release는 업로드 시에만 일어나고 쌍이 맞다.
  - ADDITIVE를 우선하고 VIEW 공간 quad를 쓴다.
  - 조인트 valid/tracked 플래그를 확인하고 300ms 넘은 샘플은 만료한다.
  - 눈 시선이나 팔 전체 추적을 주장하지 않는다.
- **제스처**: 오픈→클로즈 dwell, 25~45mm 히스테리시스, 양손 동시 핀치 취소, 1.5초 초과 거부, HIDDEN이나 비유틸리티 소유자일 때 핀치 무시, wrist 포즈 재무장.
- **유틸리티**: 메모는 `noBackupFilesDir`에 저장하고 `allowBackup=false`이다. 알림은 메모리에만 최대 50개 두고 정제한다. ML Kit 모델은 승인 후 Wi-Fi에서만 받는다.
- **N 연결**
  - SOCKS 릴레이: 특정 그룹 IP에 바인딩하고, 상수시간 인증을 하며, 사설·루프백·CGNAT 목적지를 차단한다. DNS는 한 번만 해석해 rebinding을 막고, UDP 소스를 고정한다.
  - VPN: 0/0과 ::/0 라우트로 IPv6 누설을 막고, 자기 패키지를 제외하며, `onRevoke`를 처리하고, `:n_vpn` 프로세스로 격리한다.
  - TLS: leaf SHA-256 핀을 쓰고 trust-all이 없다. 핀 검증 후에만 비밀을 전송한다.
  - 프레임은 256KB로 제한된다.
  - 녹화 전송: 길이와 SHA-256을 검증하고, 고정 경로라 path traversal이 없으며, 원자적으로 커밋한다.

---

## 4. 이전 상태 문서 대비 정정 사항

- R2-STATUS의 "Abnormal stop: private .partial 잔존, 원인 불명" → 원인은 **R2-013(정리 함수 미호출)**이다. 정리되지 않는 것이 정상 동작이다. 이후 "count zero"가 된 경위는 소스로 설명되지 않으므로 S7에서 다시 관측해야 한다.
- "Touch stop not proven delivered" → 소스상 알림 Stop은 `PendingIntent.getService` → `stopToken`으로 연결되어 있다. 다만 R2-001의 `stop()`과 서비스 기동 경합이 있다. S7에서 터치 정지 시나리오를 따로 검증해야 한다.
- "Shared producers and grants implemented/tested" → 원장과 grant 로직은 맞다. 그러나 실제 생산자와 소비자 경로(R2-002, R2-003, R2-006, R2-007)는 테스트되지 않았고 결함이 있다.
- "AI host Gateway 8/8" → 프로토콜 형태만 검증한다. 실시간 이상 속도의 오디오와 실제 function_call은 검증하지 않는다(R2-032).

---

## 5. Release / S7 게이트 체크리스트

**S7 진입 전 필수 (코드)**
- [ ] R2-001 FGS 순서 수정 + 채널 차단·조기 정지 회귀 테스트
- [ ] R2-002 재생 큐 바이트 기준 재설계 + 고속 오디오 회귀 테스트
- [ ] R2-003 PCM 버퍼·시퀀스·디스패처 수정
- [ ] R2-004 오류 종료 시 유효 MP4 보존
- [ ] R2-005 승인 arming 지연·입력 시각 검증
- [ ] R2-007 이벤트 큐 확장
- [ ] R2-013 partial 정리 호출
- [ ] R2-031 고정 S7 서명 키 + wrapper/dependency verification + HEV 산출물 의존
- [ ] Linux CI 전체 green(호스트 C++ 포함), 단위 테스트 반복 실행으로 flakiness 확인

**S7 기기 시나리오 (미검증 항목 판별)**
- [ ] 알림 채널 차단 상태에서 녹화·AI 시작 시 크래시 없음(R2-001)
- [ ] 실제 provider 장문(10초 이상) 음성 답변 완주, barge-in 반복(R2-002, R2-023)
- [ ] 30분 동시 녹화+AI: A/V 오프셋(ffprobe), AI 입력 프레임 연속성, 드롭 카운터(R2-003, R2-006)
- [ ] 녹화 중 카메라 선점이나 오디오 라우트 변경 후 파일 보존(R2-004)
- [ ] 80분 녹화 4GB 경계(R2-011)
- [ ] 안경 분리·재연결·슬립 후 HUD 자동 복귀(R2-009), 트래킹 오류 주입 불가 시 장시간 관측(R2-008)
- [ ] VPN 장시간 사용 중 DNS 다수 흐름 + idle 프로브(R2-010)
- [ ] 운영자 게이트웨이 모델 ID·이미지 입력·가격 확인(R2-012), 위치 OFF 상태 VPN 시작(R2-025)
- [ ] HUD 숨김 상태에서 녹화·AI 표시 확인(R2-020), sRGB 그레이 램프(R2-030)
- [ ] 강제 종료 후 재시작 시 partial 정리(R2-013), 알림 터치 정지 도달 확인

---

## 6. 우선순위 개선 계획

| 순위 | 항목 | 담당 | 규모 |
|---|---|---|---|
| 1 | R2-001 FGS 순서 / `reserve` 사전 검사 | M3 | 소 |
| 2 | R2-002 재생 큐 바이트 기준 | M3/I | 소 |
| 3 | R2-003 + R2-007 미디어·이벤트 큐 "과잉 치명화" 일괄 정리(버퍼 확대, 드롭 카운터, Main 탈출) | P/I/M3 | 중 |
| 4 | R2-004 + R2-013 + R2-029 녹화 보존·정리·원인 표기 | P | 중 |
| 5 | R2-005 승인 arming | M3 | 소 |
| 6 | R2-031 + R2-032 빌드 재현성·서명·누락 테스트 | M3/S7 | 중 |
| 7 | R2-006 오디오 앵커 slew, R2-028 카메라 스레드 | P | 중 |
| 8 | R2-008 + R2-009 OpenXR 회복력 | X | 중 |
| 9 | R2-010 릴레이 permit·프로브 | N | 소 |
| 10 | R2-015, R2-016, R2-021, R2-024 AI 정책 세부 | I/G | 소 |
| 11 | 나머지 P2(R2-014, R2-017~R2-020, R2-022, R2-025~R2-027, R2-030) | 각 담당 | 소 |

광범위한 재작성은 필요하지 않다. 소유권, 동의, epoch의 골격은 견고하다. 문제는 주로 **경계 조건에서 지나치게 치명적인 처리**와 **실제 Android 실행 경로에 대한 테스트 부재**에 몰려 있다.
