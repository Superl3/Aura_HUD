package io.github.superl3.aurahud.assistant

import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class AssistantMode { VOICE, TRANSLATION, CONVERSATE, ASSISTANT }
enum class AssistantPhase { IDLE, LISTENING, TRANSLATING, READY, REQUESTING, UNAVAILABLE, ERROR }

data class AssistantState(
    val mode: AssistantMode = AssistantMode.VOICE,
    val phase: AssistantPhase = AssistantPhase.IDLE,
    val transcript: TranscriptData? = null,
    val translation: TranslationData? = null,
    val answer: AssistantResponse? = null,
    val issue: AssistantIssue? = null,
    val conversationCount: Int = 0
) {
    fun hudAction(uiLanguageTag: String): HudAction {
        val ko = uiLanguageTag.startsWith("ko", ignoreCase = true)
        if (issue != null) {
            val message = issue.label(ko)
            val original = transcript?.text?.takeIf { it.isNotBlank() }
            return HudAction.ShowContent(HudContent.Message(
                if (original == null) message else message + "\n" + shortHudText(original, 130),
                transcript?.origin ?: DataOrigin.DEVICE))
        }
        answer?.let { return HudAction.ShowContent(HudContent.Assistant(it)) }
        translation?.let { return HudAction.ShowContent(HudContent.Translation(
            it.copy(text = shortHudText(it.text)))) }
        transcript?.let { return HudAction.ShowContent(HudContent.Transcript(
            it.copy(text = shortHudText(it.text)))) }
        val status = when (phase) {
            AssistantPhase.LISTENING -> if (ko) "듣는 중…" else "Listening…"
            AssistantPhase.TRANSLATING -> if (ko) "번역 중…" else "Translating…"
            AssistantPhase.REQUESTING -> if (ko) "응답 요청 중…" else "Requesting…"
            else -> if (ko) "음성 시작" else "Start voice"
        }
        return HudAction.ShowContent(HudContent.Message(status, DataOrigin.DEVICE))
    }
}

private fun AssistantIssue.label(ko: Boolean): String = when (this) {
    AssistantIssue.CONSENT_REQUIRED -> if (ko) "녹음 동의 필요" else "Recording consent required"
    AssistantIssue.PERMISSION_REQUIRED -> if (ko) "마이크 권한 필요" else "Microphone permission required"
    AssistantIssue.MIC_BUSY -> if (ko) "마이크 사용 중" else "Microphone busy"
    AssistantIssue.PCM_UNSUPPORTED -> if (ko) "외부 PCM 미지원" else "External PCM unsupported"
    AssistantIssue.SPEECH_UNAVAILABLE -> if (ko) "기기 내 음성 인식 불가" else "On-device speech unavailable"
    AssistantIssue.LANGUAGE_UNSUPPORTED -> if (ko) "지원하지 않는 언어" else "Unsupported language"
    AssistantIssue.MODEL_MISSING -> if (ko) "언어 모델 설치 필요" else "Install language model"
    AssistantIssue.NO_SPEECH -> if (ko) "인식된 음성 없음" else "No speech recognized"
    AssistantIssue.AUDIO_ERROR -> if (ko) "마이크 오류" else "Microphone error"
    AssistantIssue.NETWORK_UNAVAILABLE -> if (ko) "인터넷 연결 없음" else "No internet connection"
    AssistantIssue.TIMEOUT -> if (ko) "시간 초과" else "Timed out"
    AssistantIssue.TRANSLATION_NOT_APPROVED -> if (ko) "이 기기의 번역 제공자 미승인" else "Translation provider not approved"
    AssistantIssue.SOURCE_LANGUAGE_REQUIRED -> if (ko) "원본 언어 선택 필요" else "Select source language"
    AssistantIssue.API_KEY_REQUIRED -> if (ko) "API 키 설정 필요" else "API key required"
    AssistantIssue.SERVICE_NOT_CONFIGURED -> if (ko) "AI 서비스 미설정" else "AI service not configured"
    AssistantIssue.CLOUD_CONSENT_REQUIRED -> if (ko) "텍스트 전송 동의 필요" else "Approve sending text"
    AssistantIssue.EMPTY_INPUT -> if (ko) "입력 없음" else "No input"
    AssistantIssue.CANCELLED -> if (ko) "취소됨" else "Cancelled"
    AssistantIssue.CLOUD_MODEL_MISSING -> if (ko) "\uc6b4\uc601\uc790 AI \ubaa8\ub378 \ud655\uc778 \ud544\uc694" else "Cloud model unavailable"
    AssistantIssue.RATE_LIMIT -> if (ko) "AI \uc694\uccad \ud55c\ub3c4 \ucd08\uacfc" else "AI rate limit"
    AssistantIssue.BILLING_REQUIRED -> if (ko) "AI \uacb0\uc81c \ud655\uc778 \ud544\uc694" else "AI billing required"
    AssistantIssue.CLOUD_CONFIGURATION -> if (ko) "AI API \ud0a4 \ub610\ub294 \uc124\uc815 \uc624\ub958" else "AI key or configuration error"
    AssistantIssue.OUTPUT_LIMIT -> if (ko) "AI \uc751\ub2f5 \ud55c\ub3c4 \ub3c4\ub2ec" else "AI output limit"
    AssistantIssue.CONTENT_BLOCKED -> if (ko) "AI \uc751\ub2f5 \ucc28\ub2e8" else "AI response blocked"
    AssistantIssue.SERVICE_ERROR -> if (ko) "서비스 오류" else "Service error"
}

private fun reasonIssue(reason: String): AssistantIssue =
    AssistantIssue.entries.firstOrNull { it.name == reason } ?: AssistantIssue.SERVICE_ERROR

/**
 * Activity-scoped, main-thread confined (including public methods and scope).
 * Only start() with explicit consent captures one utterance; never auto-restarts.
 * Stop cancels the current operation; clear on hide/pause/feature exit/disconnect.
 * No persistence, no raw audio, no external transmission except explicit request methods.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantController(
    private val scope: CoroutineScope,
    private val speech: SpeechProvider,
    private val audio: AudioSource,
    private val translation: TranslationProvider,
    private val assistant: AssistantProvider
) {
    private val mutable = MutableStateFlow(AssistantState())
    val state: StateFlow<AssistantState> = mutable.asStateFlow()
    private val conversation = ArrayDeque<TranscriptData>()
    private var operation: Job? = null
    private var generation = 0L

    val busy: Boolean get() = operation?.isCompleted == false

    fun start(mode: AssistantMode, languageTag: String, targetLanguageTag: String? = null,
        micConsent: Boolean): Boolean {
        if (busy || !scope.isActive) return false
        if (mode != AssistantMode.CONVERSATE || mutable.value.mode != mode) conversation.clear()
        mutable.value = AssistantState(mode = mode, conversationCount = conversation.size)
        if (!micConsent) return reject(AssistantIssue.CONSENT_REQUIRED)
        val language = speechLanguage(languageTag) ?: return reject(AssistantIssue.LANGUAGE_UNSUPPORTED)
        val target = if (mode == AssistantMode.TRANSLATION)
            targetLanguageTag?.let(::speechLanguage) ?: return reject(AssistantIssue.LANGUAGE_UNSUPPORTED)
            else null
        val token = ++generation
        mutable.value = mutable.value.copy(phase = AssistantPhase.LISTENING)
        operation = scope.launch(start = CoroutineStart.LAZY) {
            var finalSeen = false
            try {
                val completed = withTimeoutOrNull(45_000) {
                    speech.transcribe(audio, language)
                        .filter { it.text.isNotBlank() }
                        .transformWhile { emit(it); !it.isFinal }
                        .onEach { raw ->
                            if (generation != token) return@onEach
                            val data = raw.copy(text = raw.text.take(2000))
                            finalSeen = data.isFinal
                            if (mode == AssistantMode.CONVERSATE && data.isFinal) append(data)
                            mutable.value = AssistantState(mode,
                                if (data.isFinal) AssistantPhase.READY else AssistantPhase.LISTENING,
                                transcript = data, conversationCount = conversation.size)
                        }.collectLatest { raw ->
                            if (target == null || generation != token) return@collectLatest
                            val data = mutable.value.transcript ?: return@collectLatest
                            if (!raw.isFinal) delay(250)
                            if (generation != token || mutable.value.transcript != data) return@collectLatest
                            mutable.value = mutable.value.copy(phase = if (data.isFinal)
                                AssistantPhase.TRANSLATING else AssistantPhase.LISTENING)
                            val result = translation.translate(data.text, data.languageTag, target)
                            currentCoroutineContext().ensureActive()
                            if (generation != token || mutable.value.transcript != data) return@collectLatest
                            when (result) {
                                is ProviderResult.Success -> {
                                    val value = if (data.origin == DataOrigin.MOCK || result.origin == DataOrigin.MOCK)
                                        result.value.copy(origin = DataOrigin.MOCK) else result.value
                                    mutable.value = mutable.value.copy(translation = value,
                                        phase = if (data.isFinal) AssistantPhase.READY else AssistantPhase.LISTENING)
                                }
                                is ProviderResult.Unavailable -> failure(reasonIssue(result.reason), false)
                                is ProviderResult.Failure -> failure(reasonIssue(result.reason), true)
                            }
                        }
                    true
                } ?: false
                if (generation == token) {
                    if (!completed) failure(AssistantIssue.TIMEOUT, false)
                    else if (!finalSeen) failure(AssistantIssue.NO_SPEECH, false)
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                if (generation == token) failure(AssistantIssue.TIMEOUT, false)
            } catch (e: CancellationException) { throw e }
            catch (e: AssistantException) {
                if (generation == token) failure(e.issue, false)
            } catch (_: Exception) {
                if (generation == token) failure(AssistantIssue.SERVICE_ERROR, true)
            }
        }
        operation?.start()
        return true
    }

    /** Abort current operation; partial data is discarded; final utterances may be kept while visible. */
    fun stop() {
        ++generation
        operation?.cancel()
        val final = mutable.value.transcript?.takeIf { it.isFinal }
        mutable.value = AssistantState(mutable.value.mode,
            if (final != null) AssistantPhase.READY else AssistantPhase.IDLE,
            transcript = final, conversationCount = conversation.size)
    }

    /** Mandatory on lifecycle pause/hide/feature exit. M also clears SessionGeminiSettings. */
    fun clear() {
        ++generation
        operation?.cancel()
        conversation.clear()
        mutable.value = AssistantState()
    }

    /** Voice question only after a final transcript and an independent send confirmation. */
    fun sendVoiceQuestion(userApprovedExternalText: Boolean): Boolean {
        if (busy || mutable.value.mode != AssistantMode.ASSISTANT) return false
        val data = mutable.value.transcript?.takeIf { it.isFinal }
            ?: return reject(AssistantIssue.EMPTY_INPUT)
        return request(data.text, data.languageTag, data.origin, userApprovedExternalText)
    }

    /** Typed fallback for microphone denied/unavailable; no microphone access. */
    fun sendTypedQuestion(text: String, languageTag: String, userApprovedExternalText: Boolean): Boolean {
        if (busy) return false
        conversation.clear()
        mutable.value = AssistantState(AssistantMode.ASSISTANT)
        return request(text, languageTag, DataOrigin.DEVICE, userApprovedExternalText)
    }

    /** Explicit summary action. Offline path is clearly labeled excerpts, not AI inference. */
    fun summarize(languageTag: String, userApprovedExternalText: Boolean): Boolean {
        if (busy || mutable.value.mode != AssistantMode.CONVERSATE) return false
        val language = speechLanguage(languageTag) ?: return reject(AssistantIssue.LANGUAGE_UNSUPPORTED)
        if (conversation.isEmpty()) return reject(AssistantIssue.EMPTY_INPUT)
        val origin = if (conversation.any { it.origin == DataOrigin.MOCK }) DataOrigin.MOCK else DataOrigin.DEVICE
        if (!userApprovedExternalText) {
            val prefix = if (language == "ko-KR") "기기 내 발췌: " else "Local excerpts: "
            val samples = if (conversation.size <= 2) conversation.toList()
                else listOf(conversation.first(), conversation.last())
            val excerpt = samples.joinToString(" / ") { shortHudText(it.text, 95) }
            mutable.value = mutable.value.copy(phase = AssistantPhase.READY, issue = null,
                answer = AssistantResponse(shortHudText(prefix + excerpt), origin))
            return true
        }
        val instruction = if (language == "ko-KR") "다음 대화를 핵심 두 문장으로 요약하세요:\n"
            else "Summarize the following conversation in two short sentences:\n"
        return request(instruction + conversation.joinToString("\n") { it.text },
            language, origin, true)
    }

    private fun request(prompt: String, languageTag: String, origin: DataOrigin,
        approved: Boolean): Boolean {
        if (busy || !scope.isActive) return false
        if (!approved) return reject(AssistantIssue.CLOUD_CONSENT_REQUIRED)
        val language = speechLanguage(languageTag) ?: return reject(AssistantIssue.LANGUAGE_UNSUPPORTED)
        if (prompt.isBlank() || prompt.length > 6000) return reject(AssistantIssue.EMPTY_INPUT)
        // A synthetic conversation never reaches a real external provider.
        if (origin == DataOrigin.MOCK && assistant !is FakeAssistantProvider)
            return reject(AssistantIssue.SERVICE_NOT_CONFIGURED)
        val token = ++generation
        mutable.value = mutable.value.copy(phase = AssistantPhase.REQUESTING, issue = null, answer = null)
        operation = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = withTimeoutOrNull(30_000) {
                    if (assistant is GeminiAssistantProvider) assistant.respondApproved(prompt, language, approved)
                    else assistant.respond(prompt, language)
                }
                    ?: ProviderResult.Unavailable(AssistantIssue.TIMEOUT.name)
                currentCoroutineContext().ensureActive()
                if (generation != token) return@launch
                when (result) {
                    is ProviderResult.Success -> mutable.value = mutable.value.copy(
                        phase = AssistantPhase.READY, answer = result.value.copy(
                            text = shortHudText(result.value.text),
                            origin = if (origin == DataOrigin.MOCK || result.origin == DataOrigin.MOCK)
                                DataOrigin.MOCK else result.value.origin))
                    is ProviderResult.Unavailable -> failure(reasonIssue(result.reason), false)
                    is ProviderResult.Failure -> failure(reasonIssue(result.reason), true)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (generation == token) failure(AssistantIssue.SERVICE_ERROR, true) }
        }
        operation?.start()
        return true
    }

    private fun append(data: TranscriptData) {
        conversation.addLast(data)
        while (conversation.size > 12 || conversation.sumOf { it.text.length } > 4000)
            conversation.removeFirst()
    }
    private fun reject(issue: AssistantIssue): Boolean {
        failure(issue, false)
        return false
    }
    private fun failure(issue: AssistantIssue, error: Boolean) {
        mutable.value = mutable.value.copy(
            phase = if (error) AssistantPhase.ERROR else AssistantPhase.UNAVAILABLE,
            issue = issue, translation = null, answer = null)
    }
}
