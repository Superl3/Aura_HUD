package io.github.superl3.aurahud.contract

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

enum class MicrophoneUse { PCM, SPEECH_RECOGNIZER }

interface MicrophoneLease : AutoCloseable {
    val use: MicrophoneUse
    /** Close only after the device/recognizer and all producer/monitor jobs have actually been cleaned up. */
    override fun close()
}

interface MicrophoneLeaseProvider {
    fun tryAcquire(use: MicrophoneUse): MicrophoneLease?
}

/**
 * Exactly one instance per Puck process, shared by B and D across Activity replacements.
 * No force-release/reset on lifecycle stop. Cancel and await the actual resource owner instead.
 * This excludes application-owned capture routes, not other Android apps or vendor services.
 */
class MicrophoneArbiter : MicrophoneLeaseProvider {
    private val current = AtomicReference<Lease?>(null)
    val owner: MicrophoneUse? get() = current.get()?.use

    private inner class Lease(override val use: MicrophoneUse) : MicrophoneLease {
        override fun close() { current.compareAndSet(this, null) }
    }

    override fun tryAcquire(use: MicrophoneUse): MicrophoneLease? {
        val lease = Lease(use)
        return if (current.compareAndSet(null, lease)) lease else null
    }
}

/** Explicit recognizer-owned input route; no external PCM support is implied. Never collect frames. */
object RecognizerAudioSource : AudioSource {
    override fun frames(): Flow<AudioFrame> = flow { error("PCM_UNSUPPORTED") }
}
