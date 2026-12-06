# R4 감사 증거 요약과 원본 보존 안내

[감사 보고서](R4-TARGETED-INDEPENDENT-REVIEW.md)의 검증 결과를 재검토할 수 있도록 **실행 대상, 결과, 재현 조건, 공개 CI 위치 및 증거 식별 해시**를 기록한다. 이 파일에는 원시 호스트 로그, 전체 APK binary manifest, 사용자 경로가 포함된 환경 metadata, MP4 binary를 첨부하지 않는다.

감사 대상: `62de850305968fb2724d418f9f3554f5bdd29ca8`. 감사일: **2026-12-06 KST**. 아래 결과는 공개 보고서용 요약이며 원본 로그인 것처럼 취급하면 안 된다.

## CI

종료 시 인증된 GitHub API로 재확인한 PR #35는 OPEN/draft, base `17f776b297fac6e18f2d43c0e1e647ec5ec9af19`, head `62de850305968fb2724d418f9f3554f5bdd29ca8`, merge `9490ab149b713a76b37a11b2b80d0065a19ab3b9`였다. 두 commit의 Git tree는 `4a7567f0d2272436aba23c4c0277c37a6abf0111`로 같았다. PR은2 commits/6 changed files/+221/-30이다. 이번 감사는 PR을 수정·병합하거나 review/comment를 제출하지 않았다.

| 결과 | exact push | PR merge tree |
|---|---|---|
| Run | [47547368576](https://github.com/Superl3/Aura_HUD/actions/runs/47547368576) | [47547809934](https://github.com/Superl3/Aura_HUD/actions/runs/47547809934) |
| Job |145758924723|145760322891|
| 상태 |SUCCESS|SUCCESS|
| 전체 XML 직접 집계 |405 tests/0 failures/0 errors/0 skipped|405/0/0/0|
| Linux 반복 XML 직접 집계 |8 rounds×13 cases, 각 round exit0|8 rounds×13 cases, 각 round exit0|
| 실제 native |TrackingSampler 포함 Debug/Release PASS|동일 PASS|
| HEV/패키징 |clean native build, verify, package gate PASS|동일 PASS|
| Standalone |APK 조립 PASS, 기기 실행 아님|동일|

[47542779739](https://github.com/Superl3/Aura_HUD/actions/runs/47542779739)는 `17f776b…`의 **PR #35 이전** CI다.

다음6개 ZIP을 실제 다운로드하고 SHA256를 GitHub API artifact digest와 대조했으며 모두 일치했다. 원 XML을 직접 파싱했고 각 round의 XML도 따로 읽었다. 아래 raw ZIP은 GitHub 원 run의 artifacts에 있다. 단순 성공 표시나 개발팀 집계의 재인용이 아니다.

| Run | 용도 | Artifact ID |
|---|---|---:|
| push | 전체 XML/HTML |15943509952|
| push | 8회 loopback |15944117408|
| push | integration evidence |15943802873|
| PR | 전체 XML/HTML |15944682532|
| PR | 8회 loopback |15943773381|
| PR | integration evidence |15944173286|

저장한 decoded 전체 job log text SHA256는 push `937f25f94cc46014825d42b4ab7c7403184d080bcc6a828f6c995255d0d20329`이다. 전체 metadata, 각 ZIP digest, decoded 로그 발췌 및 XML 집계는 로컬 원본 묶음의 `ci/`에 있다. signed 임시 다운로드 URL과 인증 정보는 보존하지 않았다. GitHub artifact retention이 종료돼도 감사 요약과 해당 식별자는 이 문서에 남는다.

## Host and APK

새 독립 checkout에서 JDK17.0.20.8/SDK36/Gradle9.6.0, strict checksum/locks를 유지하고 다음을 실행했다.

```text
gradle --offline --no-daemon --max-workers=2 --continue
  testDebugUnitTest :hardware:assembleDebugAndroidTest
  :phone-companion:assembleDebug :hud-renderer:extractNativeHostHeaders
```

**BUILD FAILED**, 2m02s, 291 tasks executed. 전체405개 중404 PASS/1 FAIL, errors0/skips0. wireless `SocksRelayTest.refusedEgressIsDistinguishedFromAuthentication:48`에서 CONNECT 전 auth read가 Connection reset으로 실패했다. 하드웨어95/95와 Phone/standalone 조립은 완료됐다. 실패 원본은 성공 재실행으로 덮어쓰지 않았다.

| 모듈 | tests | failures |
|---|---:|---:|
| app |63|0|
| companion-transport |38|0|
| core-contract |18|0|
| feature-assistant |45|0|
| feature-utility |31|0|
| hardware |95|0|
| hud-renderer |43|0|
| phone-companion |1|0|
| system-control |21|0|
| wireless-bridge |50|1|

원 UTF-16LE 전체 log SHA256: `8aad658a485ad8bd9bfc47e3a1a9b3e35a3e7b109cb7bd48bc68efe224c1ae12`. 원본 묶음의 `host-and-apk/host-suite.log`, `host-results.json`, 실패 XML에서 확인할 수 있다.

신규 push run의 실제4 APK를 다운로드해 bytes SHA256, SDK36 aapt badging/xmltree, apksigner v2 signature를 독립 확인했다.

| APK | package/versionCode | min/target | SHA256 |
|---|---|---|---|
| Default Puck |io.github.superl3.aurahud/16|34/36|`2b36eca55eade6c846712ab120702cab01b9355e4bceac51e1504567a6871a76`|
| Phone |io.github.superl3.aurahud.phone/16|28/36|`2ef085975fff7f028414478cf7d757e1f3436442929ab1fc7a1faff8df89a22e`|
| Natural trial |같은 Puck package/17|34/36|`56b31868b2f05025937a86ddc6eb90aceaa47687540f76249ffbd0f8eb132971`|
| Standalone |io.github.superl3.aurahud.hardware.test/version 미설정|34/36|`2d5cefb290811f3101b189391fb2d9717a34d313f6f6395e8b3f1f39705af41a`|

네 public certificate SHA256는 `82198139d285a10e9df06b018fdd3824e1a62bdec2981002d035f30413bc7bca`다. S7의 기록된 operator cert와 달라 업데이트 호환 후보로 승인하지 않았다. signing private key를 읽지 않았고 현재 설치된 기기를 조회하지 않았다.

실제 manifest는 Puck Native unmanaged MainActivity/nonexported Managed/camera|microphone FGS/보호된 VPN, Phone connectedDevice FGS, standalone self-target 및 CAMERA/RECORD_AUDIO/INTERNET 부재를 확인했다. full binary dump는 공개하지 않고 원본 묶음에 보존한다.

실제 default/natural APK ZIP의 HEV3 ABI ELF·license·receipt를 확인했다. upstream `0a05221275a51a884d93328c55fc2fbc9e9b6974`, NDK29.0.14206865, canonical exact-SHA Git source hashes 및 packaged output hashes가 일치했다. 첫 Windows raw checkout 비교는 CRLF 차이로 달랐고, exact Git blob과 대조해 원인을 확인했다. receipt/소스/production verifier를 바꾸지 않았다. 감사 Windows에서 HEV clean build를 새로 했다는 뜻은 아니다.

## Media

### R4-01

원 fixture는 저장소의 `hardware/src/androidTest/assets/r3-03-synthetic.mp4`,24,837 bytes, SHA256 `dbc697d7c9dc6fc6f584157aba4ac4af31fad4f413b91d5ba529e5d7ce1e4e5b`다. 실제 최초 실패 기록과 hash가 일치했다.

독립 변이는 byte offset2375의 마지막 AVC `stsz` big-endian32-bit 값135를24837로 교체한 것이다. 파일/box 크기는 유지된다. 마지막 sample의 offset24702에서 새 size만큼 읽으려면 EOF를 넘는다. 변이 SHA256: `f6afe13a664ff1d8c728d5f03fbe90734b0f54e02403bea9cea7567a0787f468`.

변경하지 않은 compiled 생산 `mp4Structure`는 원본/변이 둘 다 COMPLETE. 실제 `unknownSpanTailMatches`는 lastReadable2697177/end2770600/EOS=true를 주입하면 true, EOS=false이면 false였다. 실제 live 마지막2733900과 차이36723µs는5ms live 기준을 벗어난다.

strict FFmpeg decode 원본 exit0, 변이 exit183/corrupt input packet. ffprobe count는 양쪽75/23이었다. count가 있다고 decode 오류가 사라지는 것은 아니다. 원본에도 output DTS warning이 있었으며 지우지 않았다.

AOSP `android-14.0.0_r1` 원문을 canonical Gitiles TEXT로 읽고 다음 해시를 기록했다.

| 파일 | SHA256 |
|---|---|
| [NuMediaExtractor.cpp](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/media/libstagefright/NuMediaExtractor.cpp) |`6e4057059e83a043b86dbd9af9a02971b54d6e5106a4a6568d19db0aeb764813`|
| [MPEG4Extractor.cpp](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/media/module/extractors/mp4/MPEG4Extractor.cpp) |`203e5989752b4eee87864c766bba8f9435b029f106ed112d2ef678e616b4c70a`|
| [MPEG4Writer.cpp](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/media/libstagefright/MPEG4Writer.cpp) |`5cdfeb9a77742f596263ad8a898b8339728d2a8b003a68b73292e796963cbca5`|
| [MediaExtractor JNI](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-14.0.0_r1/media/jni/android_media_MediaExtractor.cpp) |`2c6630a391b3919b35540f95dfec9bbb7db6017310302d095f4990ecc737589f`|

**실제 Android MediaExtractor에 변이를 넣거나 Puck 승인을 재현하지 않았다.** EOS=true는 실제 helper 입력에 주입했고 AOSP 오류→sentinel 경로가 그 가능성을 뒷받침한다. 이 구분은 finding 판정의 일부다. 기기 firmware의 vendor 구현 fingerprint도 아니다.

### R4-02

실제 `recoverPartials` bytecode와 real `hardware/src/test/resources/r2/av.mp4` 사본을 사용했다. 사본은48h aged partial로 만들고 기존 validator 경계에2100ms 성공을 주입했다. filesystem/구조 parser/deadline/분류는 생산 코드다.

| scan | elapsed | recovered/retained | timedOut | scanLimited | partial |
|---|---:|---|---|---|---|
|1|2141ms|0/0|false|true|존재|
|2|2111ms|0/0|false|true|존재|

이 시간이 실제 Puck에서 관찰됐다는 주장은 아니다. classpath는 해당 HEAD의 `hardware/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes`와 검증된 Kotlin2.3.21 stdlib이다. 원본 묶음의 `media/recovery-retry-audit` 및 `media/mp4-helper-audit`에 전체 Java harness/compile/run이 있다.

### S7 실기 기록

기존 [S7-R3-03-RETEST.md](../../evidence/stock-device/s7/S7-R3-03-RETEST.md)와 [r3-03-02 runner](../../evidence/stock-device/s7/r3-03-02/runner.txt)는 각각5개 파일의 AVC75/AAC23 decoder output/EOS, negative checks, cleanup PASS를 보여준다. 이는 기록된 synthetic Android cases의 증거다. 이 감사가 기기에 연결한 결과나 모든 production capture 경로의 인증이 아니다.

## Native

변경하지 않은 production header와 pinned OpenXR/NDK JNI headers로 원 native Debug/Release4개 binaries를 실행해 모두 PASS였다. headers required인데 없는 경우 예상 exit2도 확인했다.

추가 `local_space_rearm_repro.cpp`는 첫 LOCAL reference-space create만 transient failure로 바꾼 실제 production `TrackingSampler` 호출이다. runtime stub을 정상으로 바꾼 뒤 `suspend()`와 성공한 begin 뒤 연결되는 `sessionBegan()` hook을 직접 호출했다. 실제 OpenXR `xrBeginSession`/compositor를 실행하지 않았다.

Debug/Release 모두 첫 실패 후와 새 begin hook 후 creates=1/head=0/hand=0이다. **진단 exit3이 이 재현의 기대 결과**다. 기존4개 원 테스트 PASS와 추가 실패 재현을 구별한다. 원본 묶음의 `native/`에 source/compile scripts/logs와 SHA256SUMS가 있다.

## Network

Windows 원 full-suite 실패 후 사전 고정 횟수의 대조 진단을 실행했다.

| 경로 | 결과 |
|---|---|
| exact compiled 원래 test method |17/20 PASS|
| 실제 relay + fragmented auth |9/10 PASS|
| 실제 relay + coalesced auth |10/10 PASS|
| Aura relay 없는 pure JDK + fragmented writes |18/20 PASS|
| pure JDK + coalesced writes |20/20 PASS|

pure JDK 대조군에도 auth prefix 중복이 관측돼 제품 parser/permit만으로 원인을 설명할 수 없었다. OS/JVM/filter 원인은 미확정이다. 패킷 capture, driver 변경 또는 실제 장치를 사용하지 않았다.

원 CRLF 진단 로그 SHA256 `cf693ded45bbca865faf5cac889c6bbc568041a02c9829cccff6aa8887c6fea1`; 보존한 LF 사본 `1fed4d4dabd1cef03d2a20f4b186a9cc739aa1874c8e2509dcddd95f966e5386`. CRLF 복원 시 원본과 일치한다. 원본 묶음의 `network/`에 전체 harness, exact compiled input hashes, 실패 포함 로그를 보존했다.

별도 HEV verifier5/5, UTF-8 gate PASS, profile gate4개 synthetic 입력 기대 결과, gateway/S7 synthetic replay12/12 PASS를 직접 실행했다. profile synthetic 입력과 실제 APK identity 검증을 구별한다. 외부 AI API를 호출하지 않았다.

## Retained evidence

전체 감사 보존본은 **로컬 전용 commit `8ed77068f8f34575f1f2379df495c29ad4a09935`**다. 이 commit을 GitHub에 게시하지 않았다. 이 공개 브랜치의 조상으로도 포함하지 않는다.

별도 제공 파일: `R4-Audit-Local-Evidence.zip`,100,462 bytes, SHA256:

```text
d8562330a5ce9aa6b385475351086a426b73fd8b333187838d65528e1e6eef9b
```

ZIP은 해당 commit의 감사 보고서와 `r4-evidence/`만 포함한다. 서명 키·비밀번호·사용자 scene/voice를 포함하지 않는다. 원시 호스트 로그에는 로컬 환경 경로 등이 있으므로 공개 저장소에는 요약만 기록했다. 자동 승인 검토가 원시 묶음 공개를 거부했으며, 그 거부를 우회해 다시 게시하지 않았다.

보존 묶음의50개 evidence byte hashes는 `r4-evidence/SHA256SUMS`에 있고 commit index와 원 bytes가 같은 것을 확인했다. 다음 검사는 해당 묶음을 별도로 받은 경우 수행할 수 있다.

```sh
cd docs/reviews/r4-evidence
sha256sum -c SHA256SUMS
```

증거 hash는 파일 식별·전송 무결성 기록이다. 개발팀 진술, 기기 동작 또는 제품 안전성 전체의 attestation이 아니다.
