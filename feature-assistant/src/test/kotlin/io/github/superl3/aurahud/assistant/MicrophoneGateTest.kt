package io.github.superl3.aurahud.assistant

import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MicrophoneGateTest {
    @Test fun exclusiveAndStaleLeaseCannotReleaseNewOwner() {
        val gate = MicrophoneGate()
        val speech = gate.tryAcquire(MicOwner.SPEECH_RECOGNIZER)!!
        assertNull(gate.tryAcquire(MicOwner.PCM_SOURCE))
        speech.close()
        val pcm = gate.tryAcquire(MicOwner.PCM_SOURCE)!!
        speech.close()
        assertEquals(MicOwner.PCM_SOURCE, gate.owner)
        assertNull(gate.tryAcquire(MicOwner.SPEECH_RECOGNIZER))
        pcm.close()
        assertNull(gate.owner)
    }

    @Test fun pcmLeaseHeldUntilUpstreamCleanup() = runTest {
        val gate = MicrophoneGate()
        var heldDuringCleanup = false
        val source = object : AudioSource {
            override fun frames(): Flow<AudioFrame> = flow {
                try { awaitCancellation() }
                finally { heldDuringCleanup = gate.owner == MicOwner.PCM_SOURCE }
            }
        }
        val job = launch { gate.guard(source).frames().collect() }
        runCurrent()
        assertEquals(MicOwner.PCM_SOURCE, gate.owner)
        assertNull(gate.tryAcquire(MicOwner.SPEECH_RECOGNIZER))
        job.cancelAndJoin()
        assertTrue(heldDuringCleanup)
        assertNull(gate.owner)
    }

    @Test fun pcmCannotOpenWhileSpeechOwnsMic() = runTest {
        val gate = MicrophoneGate()
        val lease = gate.tryAcquire(MicOwner.SPEECH_RECOGNIZER)!!
        var started = false
        val source = object : AudioSource {
            override fun frames(): Flow<AudioFrame> = flow { started = true }
        }
        try {
            gate.guard(source).frames().collect()
            fail("Expected MIC_BUSY")
        } catch (e: AssistantException) {
            assertEquals(AssistantIssue.MIC_BUSY, e.issue)
        } finally { lease.close() }
        assertFalse(started)
    }
}
