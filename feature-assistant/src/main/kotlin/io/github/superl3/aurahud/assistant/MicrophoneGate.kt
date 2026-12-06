package io.github.superl3.aurahud.assistant

import io.github.superl3.aurahud.contract.AudioFrame
import io.github.superl3.aurahud.contract.AudioSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import java.util.concurrent.atomic.AtomicReference

enum class MicOwner { SPEECH_RECOGNIZER, PCM_SOURCE }

enum class AssistantIssue {
    CONSENT_REQUIRED, PERMISSION_REQUIRED, MIC_BUSY, PCM_UNSUPPORTED,
    SPEECH_UNAVAILABLE, LANGUAGE_UNSUPPORTED, MODEL_MISSING, NO_SPEECH,
    AUDIO_ERROR, NETWORK_UNAVAILABLE, TIMEOUT, SERVICE_ERROR,
    SOURCE_LANGUAGE_REQUIRED, TRANSLATION_NOT_APPROVED, API_KEY_REQUIRED, SERVICE_NOT_CONFIGURED,
    CLOUD_CONSENT_REQUIRED, EMPTY_INPUT, CANCELLED,
    CLOUD_MODEL_MISSING, RATE_LIMIT, BILLING_REQUIRED, CLOUD_CONFIGURATION, OUTPUT_LIMIT, CONTENT_BLOCKED
}

class AssistantException(val issue: AssistantIssue) : IllegalStateException(issue.name)

/** One instance per Puck app. Both recognizer and B's PCM path must use this instance. */
class MicrophoneGate {
    private val current = AtomicReference<Lease?>(null)
    val owner: MicOwner? get() = current.get()?.owner

    inner class Lease internal constructor(val owner: MicOwner) : AutoCloseable {
        override fun close() { current.compareAndSet(this, null) }
    }

    fun tryAcquire(owner: MicOwner): Lease? {
        val lease = Lease(owner)
        return if (current.compareAndSet(null, lease)) lease else null
    }

    /** Cold wrapper: lease outlives upstream cancellation/cleanup. */
    fun guard(source: AudioSource): AudioSource = object : AudioSource {
        override fun frames(): Flow<AudioFrame> = flow {
            val lease = tryAcquire(MicOwner.PCM_SOURCE)
                ?: throw AssistantException(AssistantIssue.MIC_BUSY)
            try { emitAll(source.frames()) } finally { lease.close() }
        }
    }
}

/**
 * Explicit recognizer-owned route pending M's shared contract change.
 * Never collect frames from this marker; actual AudioSource input is rejected, not silently ignored.
 */
object RecognizerOwnedAudio : AudioSource {
    override fun frames(): Flow<AudioFrame> = flow {
        throw AssistantException(AssistantIssue.PCM_UNSUPPORTED)
    }
}

internal fun speechLanguage(tag: String): String? = when (tag.lowercase()) {
    "ko", "ko-kr" -> "ko-KR"
    "en", "en-us" -> "en-US"
    else -> null
}
