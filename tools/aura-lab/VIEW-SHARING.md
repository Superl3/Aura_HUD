# AURA + Puck  |  기본 녹화와 Gemini Live 시야 검증 지시서

목표는 착용자에게 보이는 UI의 크기와 위치를 유지하면서, 기본 녹화와 기본 Gemini Live에 담기는 주변 현실 영역을 넓히는 것이다. 별도 AI 클라이언트, 가상 카메라, 화면 재촬영 방식은 제외한다. 이 패키지는 원인 측정용이며 펌웨어나 녹화 동작을 변경하지 않는다.

## 1. 근거와 미확인 사항

- [Google Gemini Live](https://support.google.com/gemini/answer/16665938)는 유선 안경에서 디밍을 끄고 시야 공유를 켜면 물리 공간과 디지털 콘텐츠가 공유된다고 설명한다. full view는 센서 전 영역, 단일 합성 버퍼, 1대1 픽셀 매핑을 보장하지 않는다.
- [AOSP SystemUI ScreenMediaRecorder](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/packages/SystemUI/src/com/android/systemui/screenrecord/ScreenMediaRecorder.java)는 MediaProjection에서 가상 디스플레이를 만들고 MediaRecorder의 입력 Surface로 출력한다. AURA의 XR 전용 녹화기가 이 클래스를 쓰는지, 그 앞에서 어떤 현실 영상을 합성하는지는 별도 검증 대상이다.
- [AURA 모듈 조사 기준 커밋](https://github.com/shinyquagsire23/xreal-aura-kernel-patches/tree/af9ae49e406d376186706c08a6d079303c3f5fe3/modules)에는 주사율, 팬, 슈퍼샘플링 모듈이 있다. DP-in mirroring은 외부 입력이다. xr-ss는 앱과 눈별 렌더 타깃 및 패널 밀도를 조정한다. 두 경로 모두 공유 전용 화각 조절의 근거가 되지 않는다.
- [MultiSet 실측](https://multiset.ai/post/xreal-aura-camera-access-frames-intrinsics)은 한 기기의 Camera2 ID 0, active array 1920×1080, 수평 약 74도와 수직 약 46도를 보고했다. 정지 이미지 실험이다. [공식 70도](https://tutorials.xreal.com/docs/aura/specifications/)는 광학 디스플레이 대각선이다. 서로 다른 축의 숫자로 크롭을 확정하지 않는다. 이전 44%는 가정에 따른 계산이다.
- [Camera2 결과 필드](https://developer.android.com/reference/android/hardware/camera2/CaptureResult)에서 zoomRatio, cropRegion, stabilization 및 스트림 종횡비를 구별한다. dumpsys에 요청별 메타데이터가 항상 나오지는 않는다. 한 앱의 Camera2 요청은 다른 시스템 클라이언트에 적용되지 않는다.

## 2. 기기 준비

압축을 풀고 해당 폴더에서 PowerShell을 연다. PC에 Python 3.14, OpenCV 4.13 및 adb가 있는 것을 확인했다. 다른 환경에서 측정 모듈이 없을 때만 python -m pip install opencv-python numpy 를 실행한다. 퍽을 착용한 상태로 ADB 디버깅을 승인한다. 다른 기기의 ADB 연결을 해제할 필요는 없다.

~~~powershell
adb devices -l
python -B test_aura.py
python aura.py scan
~~~

목록에 device:axrpuck이 정확히 있어야 한다. 두 연결이 있으면 python aura.py scan --serial "해당ID" 를 사용한다. 다른 제품명으로 나오면 먼저 모델과 빌드를 확인한다. 스크립트는 자동 대체하지 않는다.

## 3. 상태 비교

알림과 개인정보가 없는 고정 장면에서 디밍을 끈다. 화면에 작은 가상 창 하나를 띄운다. 녹화와 공유는 직접 시스템 UI로 조작하고 각 상태가 유지되는 동안 Enter를 누른다. 녹화 및 카메라 표시, 권한, 보호된 화면 정책은 그대로 둔다. Gemini 공유는 실제로 Google에 전송될 수 있으므로 테스트 도표만 보이게 한다.

| 파일 | 상태 | 분리하려는 신호 |
|---|---|---|
| idle | 모두 종료 | 상주 추적과 기본 출력 |
| record | 기본 화면 녹화만 | 녹화 가상 화면, 카메라 클라이언트와 인코더 |
| after | 녹화 종료 | 종료 후에도 남는 기록 |
| live | Gemini Live 음성만 | 음성과 앱 자체의 변화 |
| view | 시야 공유 켬 | 영상 공유로 추가되는 변화 |
| end | 모두 종료 | 종료된 자원 확인 |

results의 시간별 폴더에 필터링한 JSON과 diff.txt가 생긴다. 화면이나 음성을 수집하지 않는다. 앱 이름, 창 제목, 기기 정보가 남을 수 있어 원본을 공개하지 않는다. 상태 수집은 비동기라 완벽히 같은 순간은 아니다. 두 차례 반복한다. UNAVAILABLE, 빈 결과 또는 과거 카메라 이벤트는 비활성 증거가 아니다. diff는 문자열 일치 후보만 보여 준다. ID가 매번 바뀌므로 JSON의 인접 줄과 활성 상태를 대조한다.

## 4. 크롭 실측

1. PC에서 board.png를 전체 화면으로 띄운다. 넓은 모니터에서는 늘리지 말고 중앙에 둔다. 카메라 영상의 가로와 세로 절반 이상을 표식이 차지하도록 한다. 반사와 모아레를 줄이고 자세를 고정한다.
2. 기본 카메라 동영상과 기본 XR 화면 녹화로 각각 6초 이상 촬영한다. 가능하면 동일한 화면 비율과 안정화 조건을 쓴다. 별도로 기본 사진도 찍어 비교한다. 퍽의 기본 카메라 영상도 이미 잘릴 수 있으므로 상대 비교로 해석한다. 큰 가상 창이 표식을 가리지 않게 한다.
3. 두 파일을 PC로 복사해 다음 명령을 실행한다. 녹화 중 움직였으면 다시 찍는다.

~~~powershell
python aura.py measure --ref camera.mp4 --test record.mp4 --out run1
python aura.py measure --ref camera.mp4 --test record.mp4 --ref-sec 4 --sec 4 --out run2
python aura.py measure --ref photo.jpg --test record.mp4 --out photoCheck
~~~

coverage.png의 빨간 선은 기준 영상 위의 녹화 범위다. coverage.json의 width_ratio와 height_ratio가 각각 0.80, 0.90이면 기준 가로의 80%, 세로의 90%를 담았다. area_ratio가 0.72이면 28%가 빠진 셈이다. corners_in_reference로 한쪽 치우침을 확인한다. 1보다 크면 기준이 더 좁거나 자세가 바뀌었을 수 있다. 표식 9개 이상, 인라이어 75% 이상, 양축 45% 이상 분포가 필요하다. 검은 여백이나 분할 화면이 있으면 유효 영상만 먼저 잘라야 한다. 평면 아핀 근사라서 자세 변화, 렌즈 보정, 투시 차이가 크면 오차가 생긴다. 중앙 잔차가 낮아도 반복 결과가 다르면 결론을 보류한다.

## 5. Gemini Live에 실제로 보이는 주변부

~~~powershell
python trials.py
~~~

trials 아래 새 폴더에 무작위 숫자판 6장과 answers.json이 생성된다. PC 모니터는 퍽에 미러링하지 않는다. 카메라에만 보이도록 배치한다. 먼저 기본 녹화에서 바깥쪽 숫자가 사라지고 카메라 영상에서는 읽히는 거리인지 확인한다. Gemini에 정답을 보여주지 않는다.

> 중앙 숫자를 먼저 읽고, 왼쪽 끝부터 오른쪽 끝까지 보이는 두 자리 숫자를 순서대로 읽어줘. 맨 위와 맨 아래도 각각 말해줘. 안 보이면 추측하지 말고 모른다고 해줘.

장마다 바꿔 몇 초 기다린 후 질문한다. 중앙을 맞힌 회차만 평가한다. 기본 녹화 밖의 서로 다른 숫자를 여러 번 정확히 읽으면 Gemini가 그 방향으로 더 넓게 본다는 증거다. 읽지 못한 것은 OCR, 압축, 시간차 때문일 수 있다. 실패 횟수를 화각으로 환산하지 않는다. 별도로 가상 창에만 표시한 짧은 문구도 읽게 해서 현실과 UI 동시 인식을 확인한다.

## 6. 다음 구현자를 위한 판정 순서

| 관찰 | 다음 조사 | 판단 한계 |
|---|---|---|
| 두 모드에 같은 활성 가상 화면 소유자와 CPM의 같은 출력 이름이 등장 | 화면 ID, 레이어 이름, 출력 크기, 시작 및 종료 시점 대조 | 공통 서비스만으로 동일 프레임을 증명할 수 없다 |
| 녹화에만 MediaProjection이 생기고 공유에 별도 카메라 클라이언트가 나타남 | 녹화와 공유를 독립 경로로 추적 | 시스템 프록시도 가능하다 |
| 카메라 스트림 단계부터 좁은 cropRegion이나 줌이 관측됨 | 해당 클라이언트가 지원하는 줌, 영상 안정화, 비율 설정부터 시험 | active array와 출력 해상도만으로 크롭을 계산하지 않는다 |
| 같은 원본인데 현실만 좁고 UI는 같은 위치 | 현실 영상 투영, 카메라 보정과 합성 전 viewport 점검 | UI 재배치가 결과를 바꿀 수 있다 |
| 현실과 UI가 함께 잘림 | 합성 이후 source rect, 대상 화면의 비율과 인코더 입력 비교 | 해상도만 키우면 화각이 유지될 수 있다 |
| Gemini만 바깥 숫자를 읽음 | 기본 녹화 쪽으로 수정 범위를 한정 | 모델 내부 전처리는 장치 상태로 확인할 수 없다 |

기기 빌드, 활성 출력의 소유자, 변경 가능한 실제 키, 원래 값과 복원 명령을 먼저 기록한다. 공개 설정이 있으면 해당 출력에 한해 한 번에 하나만 바꾼다. A/B/A로 원복까지 검증한다. 화면에 보이는 영역보다 넓은 현실을 합성할 때는 원래 UI의 각도와 중심이 맞아야 한다. 가장자리를 단순히 늘리거나 검은 여백을 추가한 결과는 제외한다. 디밍, 공유 종료, 녹화 표시 및 보호 콘텐츠 동작이 달라지면 즉시 복원한다. 근거 없는 전역 FOV, HAL 또는 서비스 패치는 적용하지 않는다.

## 7. 이전 화질 작업과 분리

기준 측정 동안 순정 설정 또는 현재 설정을 유지한다. 기존 모듈 사용자만 adb shell xr-ss status 및 adb shell xr-hz status 로 상태를 기록한다. [모듈 설명](https://github.com/shinyquagsire23/xreal-aura-kernel-patches/tree/HEAD/modules/supersample)에 있는 1.33배 렌더링 및 [AOSP 앱별 역스케일](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/wm/CompatModePackages.java)은 글자 품질 실험으로 별도 취급한다. 일반 앱에서 실제 버퍼 확대가 되는지, 프레임 저하가 없는지는 독립적으로 확인한다. 녹화 화각 조사에는 루팅, 부트로더 언락, 초기화가 필요하지 않다.
