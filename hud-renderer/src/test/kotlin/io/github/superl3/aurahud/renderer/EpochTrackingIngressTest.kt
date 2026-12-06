package io.github.superl3.aurahud.renderer

import io.github.superl3.aurahud.contract.*
import org.junit.Assert.*
import org.junit.Test

class EpochTrackingIngressTest {
    private class Sink : NativeTrackingSink {
        val starts = mutableListOf<NativeTrackingSession>()
        val frames = mutableListOf<NativeTrackingFrame>()
        val ends = mutableListOf<TrackingGeneration>()
        override fun onTrackingStarted(session: NativeTrackingSession) { starts += session }
        override fun onTrackingFrame(frame: NativeTrackingFrame) { frames += frame }
        override fun onTrackingEnded(generation: TrackingGeneration) { ends += generation }
    }
    @Test fun foregroundReplacementDoesNotForwardOldFramesToNewSink() {
        val first = Sink()
        val second = Sink()
        var epoch = 1L
        val bridge = EpochTrackingIngress({ mapOf(1L to first, 2L to second)[it] }, { epoch })
        bridge.start(1, true, true)
        assertTrue(bridge.frame(1, 10, 100, 0, IntArray(5), FloatArray(35)))
        epoch = 2
        assertFalse(bridge.frame(1, 11, 101, 0, IntArray(5), FloatArray(35)))
        bridge.start(2, true, false)
        assertEquals(listOf(first.starts.single().generation), first.ends)
        assertFalse(bridge.frame(1, 12, 102, 0, IntArray(5), FloatArray(35)))
        assertTrue(bridge.frame(2, 13, 103, 0, IntArray(5), FloatArray(35)))
        assertEquals(1, first.frames.size)
        assertSame(second.starts.single().generation, second.frames.single().generation)
        bridge.end()
        assertEquals(listOf(second.starts.single().generation), second.ends)
    }
    @Test fun stopAndReadyInSameForegroundCreateFreshTrackingGeneration() {
        val sink = Sink()
        val bridge = EpochTrackingIngress({ sink }, { 1L })
        bridge.start(1, true, true)
        assertTrue(bridge.frame(1, 10, 100, 0, IntArray(5), FloatArray(35)))
        val old = sink.starts.single().generation
        bridge.end()
        assertFalse(bridge.frame(1, 11, 101, 0, IntArray(5), FloatArray(35)))
        bridge.start(1, true, false)
        assertTrue(bridge.frame(1, 12, 102, 0, IntArray(5), FloatArray(35)))
        assertNotSame(old, sink.starts.last().generation)
        assertSame(sink.starts.last().generation, sink.frames.last().generation)
        assertEquals(listOf(old), sink.ends)
        assertFalse(sink.starts.last().handSupported)
    }
    @Test fun foregroundChangedDuringLookupRejectsStart() {
        val sink = Sink()
        var epoch = 1L
        val bridge = EpochTrackingIngress({ epoch = 2; sink }, { epoch })
        bridge.start(1, true, true)
        assertTrue(sink.starts.isEmpty())
        assertFalse(bridge.frame(2, 10, 100, 0, IntArray(5), FloatArray(35)))
        bridge.end()
        assertTrue(sink.ends.isEmpty())
    }
}
