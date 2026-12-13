# Aura Optimizer + Aura Flat · 실기 검증 전 빌드

PC 도구는 기존 Android 앱 패키지의 버퍼 배율을 바꾼다. 퍽의 Aura Flat은 별도의 가상 화면을 만들어 일반 앱 하나를 표시한다. 두 기능은 독립적이다. 루팅이나 기존 커널 모듈을 전제로 하지 않는다. 기본 녹화와 Gemini 자료는 VIEW-SHARING.md에 있다.

## 처음 실행

1. ZIP을 완전히 풀고 Start.cmd를 실행한다. Windows에서 Python 3와 adb가 필요하다. 테스트 시 Python 3.14와 tkinter를 사용했다. PC 도구와 APK는 녹화용 OpenCV 의존성이 없다.
2. 퍽에서 개발자 옵션과 ADB 연결을 승인하고 PC에서 adb devices -l 로 device:axrpuck이 한 대인지 확인한다. PC 도구의 퍽 연결을 누른다. USB와 무선이 동시에 잡히면 연결 하나만 사용한다.
3. 첫 실험은 두 기능을 따로 한다. 다른 앱에서 작업을 저장하고 시스템 UI를 제외한 일반 앱으로 시작한다. 앱별 해상도 변경은 대상 앱을 종료할 수 있다.

## 앱별 배율

- 목록에서 앱 선택 → 현재값 → 앱을 열고 버퍼 단서 저장 → 1.25× 적용 → 동일한 크기로 앱을 다시 열고 버퍼 단서 저장. 실행 중인 앱의 Android 설정이 유지되는 동안 PC가 계속 연결될 필요는 없다.
- Android 호환성 변경 DOWNSCALED_INVERSE와 DOWNSCALE_80을 조합하면 요청 배율은 1/0.8이다. 90부터 50까지 5단위로 총 9개를 지원한다. 2배는 픽셀 4배다. 동영상 디코더와 자체 렌더 타깃은 바뀌지 않을 수 있다.
- profiles 아래 기기별 JSON은 이 도구의 변경 기록이다. 파일을 원복 전까지 보존한다. 형식 불일치, 미평가 설정, 외부 변경이 있으면 적용하지 않는다. 변경할 때마다 dumpsys platform_compat를 다시 읽는다. 중단 시 같은 폴더에서 같은 장치에 연결하고 해당 앱을 선택해 원복한다. 연결이 끊겨 즉시 복구하지 못하면 다시 연결한 뒤 현재값을 먼저 확인한다.
- 원복은 이 도구로 설정한 역배율과 배율 플래그만 reset한다. 전체 compat reset, 시스템 DPI 변경, 루팅, 재부팅은 수행하지 않는다. PC 도구나 APK 삭제만으로 호환성 설정이 복원되지는 않는다.
- 상태가 true여도 실제 화질을 보증하지 않는다. 저장한 텍스트의 같은 창과 레이어에서 activeBuffer, bufferSize, mGlobalScale, mOverrideScale 등을 비교한다. 주변 줄은 다른 창에 속할 수 있다. 정보가 없으면 미확인으로 남긴다. 배포 빌드에서 셸 명령을 거부하면 적용을 중지한다.
- [AOSP 배율 계산](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/wm/CompatModePackages.java) · [Android 호환성 테스트 제한](https://developer.android.com/guide/app-compatibility/test-debug)

## 퍽에서 2D로 사용

1. PC 도구에서 APK 설치 후 Flat 열기. 앱 서랍에서도 Aura Flat을 열 수 있다. 카메라, 마이크, 인터넷 권한은 요청하지 않는다.
2. 테스트 패턴과 1920×1200을 선택하고 일반 평면 창에서 글자와 격자를 확인한다. 돌아와서 머리 고정 모드도 같은 방식으로 확인한다. 테스트 패턴은 가상 디스플레이 없이 직접 Surface를 검사한다.
3. 일반 앱을 선택하고 다시 연다. 가상 화면은 1920×1200@240, 2400×1500@300, 2560×1600@320, 2880×1800@360, 3840×2400@480을 지원하도록 구성했다. 같은 1280×800 dp를 목표로 한다. 앱별로 크기와 각도를 저장한다. 앱별 compat 배율을 추가로 적용하기 전 1배에서 확인한다.
4. 일반 평면 창은 Android TextureView에 맞춰 종횡비를 보존한다. 머리 고정 모드는 XR_KHR_android_surface_swapchain과 VIEW 기준 공간, 양쪽 눈이 공유하는 단일 Quad를 쓴다. 거리 1.5m와 수평각 36/46/54도다. 공간 추적과 최종 광학 합성은 Android XR에서 계속 수행한다. 직접 패널 출력, 광학 보정 해제 또는 픽셀 일치 모드가 아니다.
5. 앱이 안 뜨면 가상 화면을 열린 채로 PC 도구에서 해당 앱을 선택하고 창에 앱 실행을 누른다. Android가 보조 화면을 거부하거나 기존 창을 다시 사용할 수 있다. 보호 영상은 검게 보일 수 있다. 시스템이 제한한 경우 중단한다.
6. PC 가상 화면 가로 px를 APK 설정과 같게 맞춘다. 터치패드는 화면을 그대로 보여주지 않는 절대 좌표 패드다. 클릭과 드래그, 뒤로를 보낼 수 있다. 활성 AuraFlat 소유 화면이 한 개 확인될 때만 보낸다. 손 추적, 퍽 터치 직접 전달과 키보드 입력은 구현하지 않았다.
7. 머리 고정에서 종료는 시스템 뒤로 또는 홈을 사용한다. 응답하지 않으면 adb -s SERIAL shell am force-stop local.aura.flat 으로 렌더러를 닫는다. SERIAL은 퍽 ID로 교체한다. 가상 화면의 앱 작업이 끝날 수 있다. 재시작해 일반 창으로 테스트한다. 제거는 앱 설정에서 진행한다.

## 검증 및 빌드

- PC에서 python -B -m unittest -v 로 전체 테스트를 실행한다. 녹화 도구 테스트에만 OpenCV와 NumPy가 필요하다. 가상화면 생성, XR 확장, 컴포지터 프레임, 입력 전달, 화질은 실기 측정 대상이다.
- flat/build.ps1은 Windows PowerShell 7에서 실행한다. JDK 17, Android SDK 35, Build Tools 35.0.1, NDK 27.0.12077973을 사용한다. OpenXR Loader 1.1.65는 캐시 또는 Maven Central에서 고정 해시로 검증한다. 개발용 서명 키는 PC의 LOCALAPPDATA/AuraFlat/debug.p12에 보관하며 ZIP에 포함하지 않는다. 다른 PC에서 빌드하면 서명이 다를 수 있다.
- [OpenXR 시작 모드](https://developer.android.com/develop/xr/openxr/get-started) · [지원 확장](https://developer.android.com/develop/xr/openxr/extensions) · [VirtualDisplay](https://developer.android.com/reference/android/hardware/display/VirtualDisplay)
