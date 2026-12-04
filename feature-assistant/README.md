# D — Speech, translation & AI

Base: 3ced939706acd3290df41852f1654d7c6235e115 (verified remote main).
S stock evidence: API 34; 16 kHz mono mic PCM acquired; normal and on-device speech
recognizer availability true. Actual transcription, offline language packs and
Gemini coexistence NOT_TESTED. Reviewed all seven docs and required stock matrices,
S4 and S5.2 evidence; S5.2 native VIEW rendering remains A/M responsibility.

## API selection

- Android SpeechRecognizer.createOnDeviceSpeechRecognizer (API 31), partial/final
  callbacks, one bounded utterance. No default recognizer fallback; no assumption
  that EXTRA_PREFER_OFFLINE alone guarantees local processing.
- RecognizerIntent.EXTRA_AUDIO_SOURCE (API 33) takes a ParcelFileDescriptor,
  plus channel count, encoding and sampling rate. Official documentation permits
  recognition implementations not to support this input and to open the mic instead.
  Therefore actual external PCM support on Puck is NOT_TESTED, and no production PCM
  pipe is attempted. RecognizerOwnedAudio is an explicit marker, not a fake PCM source.
- triggerModelDownload with ModelDownloadListener (API 34) is explicit opt-in.
  Scheduled/download failure is not ready. Recognition may still report model unavailable.
- ML Kit translate 17.0.3, ko/en, local models **optional source only**.
  Google's device restrictions list phones/tablets/laptops/desktops, not XR Puck.
  Default APK excludes the entire ML Kit dependency and returns TRANSLATION_NOT_APPROVED;
  no SDK initialization or model download. Enable -PauraMlKitTranslationApproved=true
  only after M establishes device eligibility or obtains Google's written permission.
  The approved build requires Google translation attribution and ML Kit metrics
  disclosure; input/output text stays on-device but SDK sends utilization metrics.
  A non-ML-Kit offline translation backend remains a future integration option.
  English built in; Korean pack is downloaded only via explicit prepareKoreanModel(true) (Wi-Fi required).
  Model download is network-dependent, may continue in SDK after cancellation;
  translation itself does not send conversation text to remote service.
- Gemini generateContent REST v1beta, fixed HTTPS endpoint, x-goog-api-key header,
  user-selected model, no default model availability assumption. Personal session-only
  BYOK; distributed production use should use a backend. No persistence, no logs,
  no automatic retries or sends. JVM strings cannot be guaranteed erased from memory.

Official references:
- https://developer.android.com/reference/android/speech/SpeechRecognizer
- https://developer.android.com/reference/android/speech/RecognizerIntent#EXTRA_AUDIO_SOURCE
- https://developer.android.com/reference/android/speech/ModelDownloadListener
- https://developers.google.com/ml-kit/language/translation/android
- https://developers.google.com/ml-kit/language/translation/translation-terms
- https://developers.google.com/ml-kit/terms
- https://ai.google.dev/api/generate-content
- https://ai.google.dev/gemini-api/docs/api-key

## M integration required

Shared app Manifest: RECORD_AUDIO (runtime), INTERNET, ACCESS_NETWORK_STATE and
queries/intent/action android.speech.RecognitionService for service visibility.
Default CI intentionally has no ML Kit dependency. M must confirm device eligibility,
Google attribution and metrics disclosure before enabling optional source set;
then review manifest/transitive dependencies and move pin to shared catalog.
No shared files changed by D.
App must provide explicit start/stop, source/target language, model preparation,
masked in-memory model/key entry, per-request text preview/approval, typed fallback.
Use one app-wide MicrophoneGate and wrap B AudioSource with gate.guard exactly once;
all PCM consumers must receive that guarded instance, no raw B source escape.
Create AndroidSpeechProvider with same gate, pass RecognizerOwnedAudio into
AssistantController. Long-term request M-owned contract for recognizer-managed vs
external PCM mode and app-wide mic ownership without feature-to-feature dependency.
Android system/Gemini can independently claim the mic; in-process gate cannot
arbitrate external apps. Do not invoke Gemini's voice activity alongside this module.
Observe state on activity Main scope and feed hudAction to A's single renderer.
On hide, pause, feature exit, permission loss or disconnect, call controller.clear()
and settings.clear(); cancel any model preparation job. M owns permission prompts
and all session lifecycle wiring. The module is not a standalone APK.
Never auto-start recording, model download or network request.

## Current limitations and test plan

Conversate is manually initiated one-utterance-at-a-time, not continuous recording.
Partial/final captions, debounced latest-only translation, bounded memory history
(max 12 final utterances / 4000 chars), explicit local excerpt or consented AI summary.
Local excerpt is not a semantic model summary. Stop aborts, not graceful stopListening.
No capture after timeout or service error; explicit restart. No automatic online speech.
ML Kit Task cancellation prevents publication, not necessarily native computation or
model download. HTTPS cancellation can be bounded by transport timeouts; a sent request
cannot be recalled. No guaranteed zeroization of service buffers. No third-party data
sent without UI approval. Gemini direct common-contract respond() fails closed; only respondApproved() can
send after independent per-request approval. M must supply actual preview/approval UI.

Device gate: exact integrated APK SHA; ko/en partial and final quality, airplane mode
with installed/missing speech/translation packs, model preparation, microphone denial
and revoke, B PCM/recognizer mutual exclusion, external Gemini conflict and recovery,
pause/hide/stop/restart, no raw transcript/audio logs, native VIEW HUD plus capture,
network loss, unset/invalid key, API response limits and service availability.
Use synthetic phrases and user-approved requests only. Do not collect conversation
payloads or credentials as evidence. All these new module device checks NOT_TESTED.
