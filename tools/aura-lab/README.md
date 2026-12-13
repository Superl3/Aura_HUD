# AURA + Compute Puck 실기 가이드

목표는 한 번의 착용으로 앱별 해상도, 평면 창, 머리 고정 화면, 기본 녹화와 Gemini 시야 공유의 병목을 구분하는 것이다. 이 폴더는 독립된 PC 도구와 실험용 APK다. 기존 AuraHUD, 휴대폰 동반 앱, 커널 설정과 S7 검증 기록은 수정하지 않는다. 저장소의 과거 퍽 기록은 axrpuck API 34다. 현재 연결된 기기와 빌드는 실행 때 다시 읽는다.

## 1. 바로 시작하기

Windows 압축본은 전체를 한 폴더에 풀고 **Survey.cmd**를 더블클릭한다. 이 첫 진단에는 APK 설치, 관리자 권한, 루팅, Shizuku, 카메라 촬영이 필요 없다. 소스 체크아웃에서는 아래처럼 시작한다. 모든 명령은 이 폴더 기준이다.

~~~powershell
Set-Location tools/aura-lab
python --version
adb devices -l
python -X utf8 -B lab.py survey
~~~

- Windows Python 3.10 이상과 Android platform-tools를 PATH에 둔다. 유선 디버깅이 가능한 퍽 또는 설정의 무선 디버깅을 사용한다. 무선은 페어링 화면의 IP와 페어링 포트로 adb pair를 실행하고 표시되는 코드로 승인한다. 그다음 기본 무선 디버깅 화면의 연결 포트로 adb connect를 실행한다. 두 포트는 다를 수 있다.
- adb devices -l 에서 device:axrpuck 상태가 device여야 한다. 휴대폰만 보이면 중지한다. 퍽 두 연결은 lab.py에 --serial "해당ID"를 지정하거나 GUI 사용 전 하나로 줄인다. 별도 ADB 서버를 쓰는 환경에서는 해당 서버를 사용하는 터미널에서 실행한다.
- 카메라에 사람이 들어오지 않는 자리에서 개인 창과 알림을 닫는다. 진단은 영상이나 음성을 자동 수집하지 않는다. 결과에는 창 이름, 패키지명, 빌드 정보 등이 있을 수 있다. results, profiles, trials는 로컬에만 두고 외부 공유 시 점검한다.
- 실행 결과는 results/날짜-시각/REPORT.md와 단계별 JSON에 남는다. 미확인은 서비스 없음, 권한 거부, 필터 불일치, 시간 초과 등을 포함한다. 0으로 해석하지 않는다. 같은 경로의 이전 결과를 덮어쓰지 않는다.

## 2. 권장 실험 순서

|순서|실행|착용자가 할 일|확인할 것|
|---|---|---|---|
|A|Survey.cmd|평소 설정과 같은 밝기로 고정 화면 유지|16종 조회 세 번, CPM·화면·카메라·발열 변화|
|B|아래 scale 명령|저장된 같은 글자 페이지를 유지|기본 → 125% → 133% → 원복 네 상태|
|C|Start.cmd로 Flat 설치 후 flat 명령|평면/머리 고정 × 1920/3840 전환|네 상태의 선명도, 위치, 프레임 저하|
|D|python aura.py scan|기본 녹화와 Gemini를 따로 시작·종료|6상태 차이, 공통 출력 후보|
|E|아래 media 명령|고정 촬영한 기준·비교 영상 복사|여러 영상 × 여러 시점 화각 유지율|

상태마다 조회는 최대 4개씩 병렬 실행한다. 같은 설정을 서로 덮어쓰는 실험은 한 번에 하나만 실행한다. GUI와 CLI로 동시에 같은 패키지를 변경하지 않는다. 측정 자체가 부하를 주므로 결과는 진단용이며 정밀 성능 벤치마크가 아니다.

### B. 일반 앱별 슈퍼샘플링

Chrome 예시다. 앱에 미저장 작업이 있으면 저장한다. Chrome이 없으면 Start.cmd → 퍽 연결에서 확인한 일반 런처 앱 패키지로 바꾼다. 페이지 자동 복귀가 안 되는 앱은 --wait 20을 주고 각 단계에서 같은 화면을 다시 연다. 폰트 크기, 페이지 줌, 창 크기, 시선 거리는 유지한다.

~~~powershell
python -X utf8 lab.py survey --package com.android.chrome
python -X utf8 lab.py scale --package com.android.chrome --levels 1.25 1.33 --wait 12 --apply-and-restore
~~~

두 번째 명령은 대상 앱이 종료·재실행될 수 있는 유일한 자동 배율 실험이다. 기존 compat 설정이나 판독 불가, 발열 상태 미확인 또는 SEVERE 이상이면 배율 변경을 중지한다. 단계마다 적용값을 다시 읽고 마지막에 원복을 시도한다. 중단은 Ctrl+C를 한 번만 누르고 복구 메시지를 확인한다. 강제 종료·연결 단절 시 자동 복구를 보장할 수 없다. 같은 폴더·기기로 재연결하고 Start.cmd → 패키지 선택 → 원복 → 현재값으로 확인한다. profiles 폴더를 보존한다. APK 삭제는 배율 원복이 아니다.

|증거|판정 방법|
|---|---|
|단계별 compat.json|설정 반영 여부만 판정한다. 적용 거부 시 커널 변경 없이 C로 진행한다.|
|windows.tsv|동일 창의 요청 폭·높이와 global scale을 비교한다. 창 크기는 최종 버퍼와 다를 수 있다.|
|각 단계 window.txt|같은 앱의 레이어 이름 바로 아래 activeBuffer 또는 bufferSize를 찾는다. 다른 창과 섞인 줄은 제외한다.|
|REPORT.md|열 단계, 앱 누적 jank, p95와 CPM을 따로 본다. 재실행마다 프레임 표본 수가 다르며 앱 수치가 XR FPS를 의미하지 않는다.|
|육안|작은 한글 획과 대각선, 스크롤 떨림, 터치 정렬을 비교한다. 같은 크기에서 선명도가 좋아지고 프레임과 조작이 안정적인 가장 낮은 배율을 선택한다.|

정상 원복 뒤 유지하려는 값만 Start.cmd에서 적용한다. 1.25에서 효과가 없다면 먼저 버퍼와 원본 콘텐츠 한계를 확인한다. 전역 xr-ss, 주사율 변경, 2배 배율을 동시에 실험하지 않는다. 앱별 설정 기록과 구현 제약은 [프로필 설명](START-HERE.md)에 있다.

### C. 2D 화면 네 상태 비교

ZIP에 포함된 개발용 AuraFlat.apk를 사용한다. Git 체크아웃에는 바이너리가 없으므로 최초 한 번 빌드한다. PowerShell 7과 JDK 17, Android SDK 35, Build Tools 35.0.1, NDK 27.0.12077973이 필요하다. 기존 AuraHUD APK 설치는 필요 없다.

~~~powershell
pwsh -NoProfile -File flat/build.ps1
.\Start.cmd
~~~

1. 퍽 연결 → APK 설치 → Flat 열기. local.aura.flat 패키지만 설치·업데이트한다. 서명 불일치 시 자동 삭제하지 않는다.
2. 테스트 패턴 1920×1200을 평면 창에서 먼저 확인한다. 머리 고정은 46°부터 시작한다. 검은 화면이나 어지러움이 있으면 즉시 시스템 홈으로 나온다.
3. 설정으로 돌아오고 동일한 일반 앱을 선택한다. 기존 compat 배율을 원복한 상태로 아래 명령을 실행한다. 실기에서 각 상태를 직접 열고 화면이 안정되면 PC에서 Enter를 누른다. 불가능한 상태는 s로 표시한다.

~~~powershell
python -X utf8 lab.py flat --package com.android.chrome --wait 8
~~~

4. 순서는 일반 1920×1200@240 → 일반 3840×2400@480 → 머리 고정 1920 → 머리 고정 3840이다. 패턴만 보려면 --package 옵션을 생략한다. 앱이 기본 화면에 남으면 PC 도구에서 창에 앱 실행을 시도한다. 테스트 패턴은 성공하고 앱만 실패하면 보조 디스플레이 실행 정책부터 조사한다. 터치패드는 PC에서 같은 가로 해상도로 맞춘다.
5. 머리 고정 모드는 단일 양안 공유 Quad이며 Android XR 최종 합성을 유지한다. 직접 패널 출력, CAS, Shizuku 및 퍽 입력 전달은 포함하지 않는다. 진단은 adb -s SERIAL logcat -d -s AuraFlat OpenXR-Loader AndroidRuntime 으로 확인한다. 로그는 공유 전에 가린다.

### D와 E. 기본 녹화와 기본 Gemini Live

[상세 시야 가이드](VIEW-SHARING.md)를 따른다. 디밍을 끄고 도표만 보이는 환경에서 실행한다. scan은 사용자에게 여섯 번 상태 전환을 요청하며 자동 녹화나 AI 전송을 하지 않는다. Gemini에서 사용자가 공유를 켜면 실제 시야가 서비스로 전송될 수 있다.

~~~powershell
python -X utf8 aura.py scan
python -X utf8 trials.py
python -X utf8 lab.py media --ref camera.mp4 --test record1.mp4 record2.mp4 --seconds 2 4 6
~~~

영상 분석과 표식 생성에는 OpenCV와 NumPy가 필요하다. 미설치 시 python -m pip install opencv-python numpy 로 준비한다. board.png를 모니터에 띄우고 같은 위치에서 기본 카메라와 기본 화면 녹화로 각각 8초 이상 정지 촬영한다. media는 잘못된 프레임을 건너뛰고 성공 개수와 면적 중앙값을 출력한다. 위치 변화와 검은 여백은 크롭처럼 측정될 수 있다. 실패나 Gemini 오독을 크롭 증거로 쓰지 않는다. 녹화와 AI가 같은 서비스를 사용해도 동일 버퍼인지 별도 검증해야 한다.

## 로컬 검증

python -X utf8 -B -m unittest -v 로 전체 테스트를 실행한다. 호스트 모의 테스트는 실기 성공을 의미하지 않는다. 앱 실행·실제 버퍼·가독성·열·기본 Gemini 입력 범위는 착용 실험으로 판정한다. 기존 실험을 정리하려면 적용한 프로필을 먼저 원복하고 필요할 때만 Aura Flat을 제거한다.
