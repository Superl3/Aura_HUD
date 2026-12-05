package io.github.superl3.aurahud.hardware

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

/** Calls the exact EOF routine used by PcmSpeaker; only Android's head/threshold
 * boundary is simulated. No padded PCM, stop(), guessed duration or device I/O. */
@OptIn(ExperimentalCoroutinesApi::class)
class Ri3PlaybackDrainTest {
    @Test fun oddFrameTailBelowStartThresholdDrainsOnlyOnMeasuredHead()=runTest {
        var head=1000L
        var lowered=0
        val drain=async { drainPresentedTail(1003,{head},{lowered++},{true}) }
        runCurrent()
        assertEquals(1,lowered)
        advanceTimeBy(30);runCurrent()
        assertFalse(drain.isCompleted)
        head=1002
        advanceTimeBy(10);runCurrent()
        assertFalse(drain.isCompleted)
        head=1003
        advanceTimeBy(10);runCurrent()
        assertTrue(drain.await())
    }
    @Test fun drainedHeadDoesNotChangeThresholdAndStallDoesNotInventSuccess()=runTest {
        assertTrue(drainPresentedTail(3,{3},{fail("unnecessary threshold change")},{true}))
        var lowered=0
        val start=testScheduler.currentTime
        assertFalse(drainPresentedTail(3,{2},{lowered++},{true}))
        assertEquals(1,lowered)
        assertEquals(2000L,testScheduler.currentTime-start)
    }
    @Test fun revokeDuringTailWaitCancelsRatherThanCompleting()=runTest {
        var allowed=true
        var head=0L
        val drain=async { drainPresentedTail(1,{head},{},{allowed}) }
        runCurrent()
        allowed=false
        head=1
        advanceTimeBy(10);runCurrent()
        assertTrue(drain.isCancelled)
    }
}
