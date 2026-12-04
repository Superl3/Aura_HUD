package io.github.superl3.aurahud.assistant

import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantControllerTest {
    private fun speech(vararg data: TranscriptData) = object : SpeechProvider {
        override fun transcribe(audio: AudioSource, languageTag: String) = flow {
            for (item in data) { emit(item); delay(400) }
        }
    }
    private fun datum(text: String, final: Boolean, lang: String = "ko-KR",
        origin: DataOrigin = DataOrigin.MOCK) = TranscriptData(text, lang, final, origin)

    @Test fun koreanPartialThenFinal() = runTest {
        val controller = AssistantController(this,
            speech(datum("모의", false), datum("모의 자막", true)), FakeAudioSource(),
            FakeTranslationProvider(), FakeAssistantProvider())
        assertTrue(controller.start(AssistantMode.VOICE, "ko", micConsent = true))
        runCurrent()
        assertFalse(controller.state.value.transcript!!.isFinal)
        assertEquals(AssistantPhase.LISTENING, controller.state.value.phase)
        advanceUntilIdle()
        val result = controller.state.value.transcript!!
        assertEquals("모의 자막", result.text)
        assertTrue(result.isFinal)
        assertEquals(DataOrigin.MOCK, result.origin)
        assertEquals(AssistantPhase.READY, controller.state.value.phase)
        assertTrue(controller.state.value.hudAction("ko") is HudAction.ShowContent)
    }

    @Test fun englishFinal() = runTest {
        val controller = AssistantController(this, speech(datum("Mock transcript", true, "en-US")),
            FakeAudioSource(), FakeTranslationProvider(), FakeAssistantProvider())
        assertTrue(controller.start(AssistantMode.VOICE, "en-US", micConsent = true))
        advanceUntilIdle()
        assertEquals("en-US", controller.state.value.transcript!!.languageTag)
        assertTrue(controller.state.value.transcript!!.isFinal)
    }

    @Test fun consentRequiredBeforeStarting() = runTest {
        var calls = 0
        val provider = object : SpeechProvider {
            override fun transcribe(audio: AudioSource, languageTag: String): Flow<TranscriptData> {
                calls++
                return emptyFlow()
            }
        }
        val controller = AssistantController(this, provider, FakeAudioSource(),
            FakeTranslationProvider(), FakeAssistantProvider())
        assertFalse(controller.start(AssistantMode.VOICE, "ko", micConsent = false))
        assertEquals(AssistantIssue.CONSENT_REQUIRED, controller.state.value.issue)
        assertEquals(0, calls)
    }

    @Test fun translationCancelsStalePartial() = runTest {
        val started = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val translator = object : TranslationProvider {
            override suspend fun translate(text: String, sourceLanguageTag: String?, targetLanguageTag: String):
                ProviderResult<TranslationData> {
                started.add(text)
                try { delay(1000) } catch (e: CancellationException) {
                    cancelled.add(text)
                    throw e
                }
                return ProviderResult.Success(TranslationData("translation:" + text, sourceLanguageTag,
                    targetLanguageTag, DataOrigin.MOCK), DataOrigin.MOCK)
            }
        }
        val controller = AssistantController(this, speech(datum("partial", false), datum("final", true)),
            FakeAudioSource(), translator, FakeAssistantProvider())
        assertTrue(controller.start(AssistantMode.TRANSLATION, "ko", "en", true))
        advanceUntilIdle()
        assertEquals(listOf("partial", "final"), started)
        assertEquals(listOf("partial"), cancelled)
        assertEquals("translation:final", controller.state.value.translation!!.text)
        assertEquals(DataOrigin.MOCK, controller.state.value.translation!!.origin)
    }

    @Test fun translationModelMissingPreservesOriginal() = runTest {
        val translator = object : TranslationProvider {
            override suspend fun translate(text: String, sourceLanguageTag: String?, targetLanguageTag: String):
                ProviderResult<TranslationData> = ProviderResult.Unavailable("MODEL_MISSING")
        }
        val controller = AssistantController(this, speech(datum("original", true)), FakeAudioSource(),
            translator, FakeAssistantProvider())
        controller.start(AssistantMode.TRANSLATION, "ko", "en", true)
        advanceUntilIdle()
        assertEquals(AssistantIssue.MODEL_MISSING, controller.state.value.issue)
        assertEquals("original", controller.state.value.transcript!!.text)
        assertNull(controller.state.value.translation)
    }

    @Test fun lifecycleClearsAndCancels() = runTest {
        var released = false
        val provider = object : SpeechProvider {
            override fun transcribe(audio: AudioSource, languageTag: String): Flow<TranscriptData> = flow {
                try { emit(datum("partial", false)); awaitCancellation() }
                finally { released = true }
            }
        }
        val controller = AssistantController(this, provider, FakeAudioSource(),
            FakeTranslationProvider(), FakeAssistantProvider())
        controller.start(AssistantMode.CONVERSATE, "ko", micConsent = true)
        runCurrent()
        assertFalse(controller.start(AssistantMode.VOICE, "en", micConsent = true))
        controller.clear()
        advanceUntilIdle()
        assertTrue(released)
        assertEquals(AssistantState(), controller.state.value)
        assertFalse(controller.busy)
    }

    @Test fun stopDiscardsPartialAndCanRestart() = runTest {
        val controller = AssistantController(this, speech(datum("partial", false), datum("final", true)),
            FakeAudioSource(), FakeTranslationProvider(), FakeAssistantProvider())
        controller.start(AssistantMode.VOICE, "ko", micConsent = true)
        runCurrent()
        controller.stop()
        advanceUntilIdle()
        assertNull(controller.state.value.transcript)
        assertTrue(controller.start(AssistantMode.VOICE, "ko", micConsent = true))
        advanceUntilIdle()
        assertEquals("final", controller.state.value.transcript!!.text)
    }

    @Test fun conversateOnlyExplicitSummaryAndClear() = runTest {
        val controller = AssistantController(this, speech(datum("first", false), datum("final", true)),
            FakeAudioSource(), FakeTranslationProvider(), FakeAssistantProvider())
        controller.start(AssistantMode.CONVERSATE, "ko", micConsent = true)
        advanceUntilIdle()
        assertEquals(1, controller.state.value.conversationCount)
        assertNull(controller.state.value.answer)
        assertTrue(controller.summarize("ko", false))
        assertTrue(controller.state.value.answer!!.text.startsWith("기기 내 발췌:"))
        assertEquals(DataOrigin.MOCK, controller.state.value.answer!!.origin)
        controller.clear()
        assertEquals(0, controller.state.value.conversationCount)
        assertNull(controller.state.value.answer)
    }

    @Test fun noAutomaticCloudRequestAndExplicitConsent() = runTest {
        var calls = 0
        val assistant = object : AssistantProvider {
            override suspend fun respond(prompt: String, languageTag: String): ProviderResult<AssistantResponse> {
                calls++
                return ProviderResult.Success(AssistantResponse("answer", DataOrigin.REMOTE_SERVICE),
                    DataOrigin.REMOTE_SERVICE)
            }
        }
        val controller = AssistantController(this,
            speech(datum("question", true, origin = DataOrigin.DEVICE)), FakeAudioSource(),
            FakeTranslationProvider(), assistant)
        controller.start(AssistantMode.ASSISTANT, "ko", micConsent = true)
        advanceUntilIdle()
        assertEquals(0, calls)
        assertFalse(controller.sendVoiceQuestion(false))
        assertEquals(AssistantIssue.CLOUD_CONSENT_REQUIRED, controller.state.value.issue)
        assertEquals(0, calls)
        assertTrue(controller.sendVoiceQuestion(true))
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals("answer", controller.state.value.answer!!.text)
    }

    @Test fun permissionDeniedAndRecovery() = runTest {
        var denied = true
        val provider = object : SpeechProvider {
            override fun transcribe(audio: AudioSource, languageTag: String): Flow<TranscriptData> = flow {
                if (denied) throw AssistantException(AssistantIssue.PERMISSION_REQUIRED)
                emit(datum("final", true))
            }
        }
        val controller = AssistantController(this, provider, FakeAudioSource(),
            FakeTranslationProvider(), FakeAssistantProvider())
        controller.start(AssistantMode.VOICE, "ko", micConsent = true)
        advanceUntilIdle()
        assertEquals(AssistantIssue.PERMISSION_REQUIRED, controller.state.value.issue)
        denied = false
        assertTrue(controller.start(AssistantMode.VOICE, "ko", micConsent = true))
        advanceUntilIdle()
        assertEquals(AssistantPhase.READY, controller.state.value.phase)
    }
}
