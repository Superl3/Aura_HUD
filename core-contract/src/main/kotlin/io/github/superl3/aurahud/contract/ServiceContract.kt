package io.github.superl3.aurahud.contract

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

sealed interface ProviderResult<out T> {
    data class Success<T>(val value: T, val origin: DataOrigin) : ProviderResult<T>
    data class Unavailable(val reason: String) : ProviderResult<Nothing>
    data class Failure(val reason: String) : ProviderResult<Nothing>
}

interface SpeechProvider {
    /** Cold stream. Caller grants mic consent and cancels collection when capture stops. */
    fun transcribe(audio: AudioSource, languageTag: String): Flow<TranscriptData>
}
interface TranslationProvider {
    suspend fun translate(text: String, sourceLanguageTag: String?, targetLanguageTag: String):
        ProviderResult<TranslationData>
}
interface AssistantProvider {
    suspend fun respond(prompt: String, languageTag: String): ProviderResult<AssistantResponse>
}

enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, FAILED }
data class CompanionPeer(val id: String)
sealed interface CompanionMessage {
    data class Notification(val data: NotificationData) : CompanionMessage
    data class Dashboard(val data: DashboardData) : CompanionMessage
    data class DismissNotification(val id: String) : CompanionMessage
}
interface CompanionTransport {
    val connection: StateFlow<ConnectionState>
    val incoming: Flow<CompanionMessage>
    suspend fun connect(peer: CompanionPeer): ProviderResult<Unit>
    suspend fun disconnect()
    suspend fun send(message: CompanionMessage): ProviderResult<Unit>
}
