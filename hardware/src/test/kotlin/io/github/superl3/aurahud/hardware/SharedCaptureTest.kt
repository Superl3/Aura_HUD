package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SharedCaptureTest {
    @Test fun recognizerAndPcmExcludeEachOtherIncludingSeparateProviders()=runTest {
        val arbiter=MicrophoneArbiter()
        val active=MutableStateFlow<Long?>(1)
        var opens=0
        fun stream()=pcmCapture(active,arbiter,{true},{_,_->},{}) { _,_ ->
            flow { opens++; emit(1); awaitCancellation() }
        }
        val recognizer=arbiter.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER)!!
        assertTrue(stream().toList().isEmpty()); assertEquals(0,opens)
        recognizer.close()
        val pcm=launch { stream().collect() }
        try {
            runCurrent()
            assertEquals(MicrophoneUse.PCM,arbiter.owner)
            assertNull(arbiter.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER))
            assertTrue(stream().toList().isEmpty())
            assertEquals(1,opens)
        } finally { pcm.cancelAndJoin() }
        val next=arbiter.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER)
        assertNotNull(next); next!!.close()
    }

    @Test fun leaseStaysHeldThroughNonCancellableCleanupEvenAcrossRestart()=runTest {
        val arbiter=MicrophoneArbiter()
        val active=MutableStateFlow<Long?>(1)
        val cleanupStarted=CompletableDeferred<Unit>()
        val finish=CompletableDeferred<Unit>()
        var opens=0
        val stream=pcmCapture(active,arbiter,{true},{_,_->},{}) { _,_ ->
            flow {
                opens++
                try { emit(1); awaitCancellation() }
                finally { withContext(NonCancellable) { cleanupStarted.complete(Unit); finish.await() } }
            }
        }
        val first=launch { stream.collect() }
        try {
            runCurrent()
            first.cancel()
            active.value=null
            active.value=2
            runCurrent()
            assertTrue(cleanupStarted.isCompleted)
            assertFalse(first.isCompleted)
            assertEquals(MicrophoneUse.PCM,arbiter.owner)
            assertNull(arbiter.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER))
            assertTrue(stream.toList().isEmpty())
            assertEquals(1,opens)
        } finally { finish.complete(Unit); first.cancelAndJoin() }
        assertNull(arbiter.owner)
        val next=arbiter.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER)
        assertNotNull(next); next!!.close()
    }

    @Test fun revokeStopsPcmAndHoldsLeaseUntilCleanupReturns()=runTest {
        val arbiter=MicrophoneArbiter()
        val active=MutableStateFlow<Long?>(1)
        var allowed=true
        var status=Availability.UNKNOWN
        val entered=CompletableDeferred<Unit>()
        val finish=CompletableDeferred<Unit>()
        val stream=pcmCapture(active,arbiter,{allowed},{_,s->status=s},{}) { _,_ ->
            flow {
                try { emit(1); awaitCancellation() }
                finally { withContext(NonCancellable) { entered.complete(Unit); finish.await() } }
            }
        }
        val first=launch { stream.collect() }
        try {
            runCurrent(); allowed=false
            advanceTimeBy(101); runCurrent()
            assertTrue(entered.isCompleted)
            assertEquals(Availability.PERMISSION_REQUIRED,status)
            assertEquals(MicrophoneUse.PCM,arbiter.owner)
            assertNull(arbiter.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER))
        } finally { finish.complete(Unit); first.cancelAndJoin() }
        assertNull(arbiter.owner)
        assertTrue(stream.toList().isEmpty())
    }

    @Test fun inactiveDeniedAndPermissionRaceDoNotOpenSource()=runTest {
        val arbiter=MicrophoneArbiter()
        val active=MutableStateFlow<Long?>(null)
        var allowed=true
        var opened=false
        val source: (Long,CaptureCleanup)->Flow<Int> = { _,_ -> flow { opened=true; emit(1) } }
        val stream=pcmCapture(active,arbiter,{allowed},{_,_->},{},source)
        assertTrue(stream.toList().isEmpty())
        active.value=1; allowed=false
        assertTrue(stream.toList().isEmpty())
        allowed=true
        val racing=object: MicrophoneLeaseProvider {
            override fun tryAcquire(use: MicrophoneUse): MicrophoneLease? {
                val lease=arbiter.tryAcquire(use)
                active.value=2
                return lease
            }
        }
        assertTrue(pcmCapture(active,racing,{true},{_,_->},{},source).toList().isEmpty())
        assertFalse(opened)
        assertNull(arbiter.owner)
    }

    @Test fun uncertainDeviceReleaseFailsClosed()=runTest {
        val arbiter=MicrophoneArbiter()
        val active=MutableStateFlow<Long?>(1)
        var status=Availability.UNKNOWN
        val stream=pcmCapture(active,arbiter,{true},{_,s->status=s},{}) { _,cleanup ->
            flow { try { emit(1) } finally { cleanup.unconfirmed() } }
        }
        assertEquals(listOf(1),stream.toList())
        assertEquals(Availability.ERROR,status)
        assertEquals(MicrophoneUse.PCM,arbiter.owner)
        assertNull(arbiter.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER))
    }
}
