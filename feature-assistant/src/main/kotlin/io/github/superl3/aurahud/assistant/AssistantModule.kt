package io.github.superl3.aurahud.assistant

import android.content.Context
import io.github.superl3.aurahud.contract.*

object AssistantModule {
    fun createMockSpeech(): SpeechProvider = FakeSpeechProvider()
    fun createMockTranslation(): TranslationProvider = FakeTranslationProvider()
    fun createMockAssistant(): AssistantProvider = FakeAssistantProvider()

    fun createSpeech(context: Context, gate: MicrophoneLeaseProvider): AndroidSpeechProvider =
        AndroidSpeechProvider(context, gate)

    fun createTranslation(): MlKitTranslationProvider = MlKitTranslationProvider()

    fun createAssistant(context: Context, settings: SessionGeminiSettings): AssistantProvider =
        GeminiAssistantProvider(settings) { validatedNetwork(context.applicationContext) }
}
