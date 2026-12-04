package io.github.superl3.aurahud.contract

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

object FakeData {
    fun dashboard() = DashboardData(0L, 75, 2, DataOrigin.MOCK)
    fun notification() = NotificationData("mock-1", "Demo", "MOCK", "Synthetic notification", 0L, DataOrigin.MOCK)
}

class FakeHeadPoseProvider : HeadPoseProvider {
    override fun poses(): Flow<HeadPose> = flowOf(HeadPose(0f, 0f, 0f, 0f, 0f, 0f, 1f, 0L, DataOrigin.MOCK))
}
class FakeInputProvider : InputProvider {
    private val bus = MutableSharedFlow<InputEvent>()
    override fun events() = bus.asSharedFlow()
    suspend fun emit(kind: InputKind, monotonicNanos: Long = 0L) =
        bus.emit(InputEvent(InputSource.MOCK, kind, monotonicNanos))
}
class FakeAudioSource : AudioSource {
    override fun frames(): Flow<AudioFrame> = flow {
        emit(AudioFrame(ByteArray(320), 16000, 1, 0L, DataOrigin.MOCK))
    }
}
class FakeCameraSource : CameraSource {
    override fun frames(): Flow<CameraFrame> = flow {
        emit(CameraFrame(byteArrayOf(0, 0, 0, -1), 1, 1, 0L, DataOrigin.MOCK))
    }
}
class FakeHardwareProvider : HardwareProvider {
    override val capabilities: StateFlow<HardwareCapabilities> =
        MutableStateFlow(HardwareCapabilities(
            Availability.AVAILABLE, Availability.AVAILABLE, Availability.AVAILABLE,
            Availability.AVAILABLE, Availability.AVAILABLE, DataOrigin.MOCK)).asStateFlow()
    override val headPose = FakeHeadPoseProvider()
    override val input = FakeInputProvider()
    override val audio = FakeAudioSource()
    override val camera = FakeCameraSource()
}
class FakeSpeechProvider : SpeechProvider {
    override fun transcribe(audio: AudioSource, languageTag: String) =
        flowOf(TranscriptData(if (languageTag.startsWith("ko")) "모의 자막" else "Mock transcript",
            languageTag, true, DataOrigin.MOCK))
}
class FakeTranslationProvider : TranslationProvider {
    override suspend fun translate(text: String, sourceLanguageTag: String?, targetLanguageTag: String) =
        ProviderResult.Success(TranslationData(
            if (targetLanguageTag.startsWith("ko")) "모의 번역" else "Mock translation",
            sourceLanguageTag, targetLanguageTag, DataOrigin.MOCK), DataOrigin.MOCK)
}
class FakeAssistantProvider : AssistantProvider {
    override suspend fun respond(prompt: String, languageTag: String) =
        ProviderResult.Success(AssistantResponse(
            if (languageTag.startsWith("ko")) "모의 응답" else "Mock response",
            DataOrigin.MOCK), DataOrigin.MOCK)
}
class FakeCompanionTransport : CompanionTransport {
    private val status = MutableStateFlow(ConnectionState.DISCONNECTED)
    private val received = MutableSharedFlow<CompanionMessage>()
    override val connection = status.asStateFlow()
    override val incoming = received.asSharedFlow()
    override suspend fun connect(peer: CompanionPeer): ProviderResult<Unit> {
        if (peer.id.isBlank()) return ProviderResult.Failure("Missing peer ID")
        status.value = ConnectionState.CONNECTED
        return ProviderResult.Success(Unit, DataOrigin.MOCK)
    }
    override suspend fun disconnect() { status.value = ConnectionState.DISCONNECTED }
    override suspend fun send(message: CompanionMessage): ProviderResult<Unit> =
        if (status.value == ConnectionState.CONNECTED) ProviderResult.Success(Unit, DataOrigin.MOCK)
        else ProviderResult.Unavailable("Disconnected")
    suspend fun injectNotification() {
        if (status.value == ConnectionState.CONNECTED) received.emit(CompanionMessage.Notification(FakeData.notification()))
    }
}
