# Camera / audio matrix
Shell CameraService: 7 devices, 2 normal/public API1 mapped IDs 0,1.
Providers: auracamerahal IDs 0,2,3,4; avatar ID1; vendor_qti ID5; depthcamerahal ID11.
DEVICE_VERIFIED ordinary app Camera2 list [0,1,11].
ID0: LENS_FACING_BACK=1, five YUV_420_888 sizes. ID1: FRONT=0, four sizes. ID11: BACK=1, zero YUV sizes; depth output not verified.
Camera permission granted by user. DEVICE_VERIFIED ID0 opened twice and received one 320x240 YUV_420_888 frame (format 35, three planes) each time. The probe selects minimum advertised size. Image content, RGB color accuracy, maximum resolution and sustained throughput NOT_TESTED. Metadata only; no image saved.
AudioManager GET_DEVICES_ALL succeeded: type18 source/sink, type25 source, type16 source, type28 source. Raw Android type numbers are retained rather than guessing route semantics.
Audio policy lists built-in microphones, speaker, USB audio in/out; BLE/A2DP/SCO declarations do not prove connected endpoints.
DEVICE_VERIFIED MIC_TEST: 16,000 PCM samples at requested 16 kHz mono, recording state 3, routeType 15 (TYPE_BUILTIN_MIC verified from Android SDK 35 constants); signal quality, speech content and exact physical mic location NOT_TESTED. DEVICE_VERIFIED ToneGenerator.startTone=true; physical audibility NOT_TESTED. Bluetooth adapter=true enabled=true LE scanner=true; scanning/connect/GATT NOT_TESTED.
SpeechRecognizer isRecognitionAvailable=true; isOnDeviceRecognitionAvailable=true. Actual Korean/English transcript and offline operation NOT_TESTED.
Gemini simultaneous access NOT_TESTED.
