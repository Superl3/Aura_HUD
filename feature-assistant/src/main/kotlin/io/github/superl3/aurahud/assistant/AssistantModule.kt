package io.github.superl3.aurahud.assistant

import io.github.superl3.aurahud.contract.*

/** Session D implements real providers; no network call in bootstrap. */
object AssistantModule {
    fun createMockSpeech(): SpeechProvider = FakeSpeechProvider()
    fun createMockTranslation(): TranslationProvider = FakeTranslationProvider()
    fun createMockAssistant(): AssistantProvider = FakeAssistantProvider()
}
