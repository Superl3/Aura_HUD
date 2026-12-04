package io.github.superl3.aurahud.renderer
import io.github.superl3.aurahud.contract.*
import org.junit.Assert.*
import org.junit.Test

class NativeTrackingIngressTest {
    private class FakeSink: NativeTrackingSink {
        val starts=mutableListOf<NativeTrackingSession>()
        val frames=mutableListOf<NativeTrackingFrame>()
        val ends=mutableListOf<TrackingGeneration>()
        val order=mutableListOf<String>()
        override fun onTrackingStarted(session: NativeTrackingSession) { starts+=session; order+="start" }
        override fun onTrackingFrame(frame: NativeTrackingFrame) { frames+=frame; order+="frame" }
        override fun onTrackingEnded(generation: TrackingGeneration) { ends+=generation; order+="end" }
    }
    @Test fun exactFlagsAndSameFrameTimeArePreserved() {
        val sink=FakeSink()
        val bridge=NativeTrackingIngress(sink)
        bridge.start(true,true)
        val flags=intArrayOf(1 or 4,2 or 8,2 or 8,15,3)
        val values=FloatArray(35) { i -> i.toFloat() }
        bridge.frame(900,123456,31,flags,values)
        val frame=sink.frames.single()
        assertEquals(900L,frame.receivedElapsedRealtimeNanos)
        assertEquals(123456L,frame.predictedDisplayTimeXr)
        assertSame(sink.starts.single().generation,frame.generation)
        assertTrue(frame.head!!.usableOrientation)
        assertFalse(frame.head!!.usablePosition)
        assertTrue(frame.leftHand!!.usablePinch)
        assertFalse(frame.rightHand!!.usablePinch)
        assertEquals(7f,frame.leftHand!!.thumbTip!!.x,0f)
        assertEquals(28f,frame.rightHand!!.indexTip!!.x,0f)
        values.fill(0f); flags.fill(0)
        assertEquals(7f,frame.leftHand!!.thumbTip!!.x,0f)
        assertTrue(frame.leftHand!!.usablePinch)
        bridge.end()
        assertEquals(listOf("start","frame","end"),sink.order)
    }
    @Test fun unsupportedAndInactiveDoNotInventPose() {
        val sink=FakeSink()
        val bridge=NativeTrackingIngress(sink)
        bridge.start(false,false)
        bridge.frame(1,10,31,IntArray(5){15},FloatArray(35){1f})
        assertFalse(sink.starts.single().headSupported)
        assertFalse(sink.starts.single().handSupported)
        assertNull(sink.frames.last().head)
        assertNull(sink.frames.last().leftHand)
        bridge.start(true,true)
        bridge.frame(2,20,2,IntArray(5),FloatArray(35))
        assertNull(sink.frames.last().head)
        assertFalse(sink.frames.last().leftHand!!.active)
        assertNull(sink.frames.last().leftHand!!.thumbTip)
        assertNull(sink.frames.last().rightHand)
    }
    @Test fun restartAndFailureCleanupInvalidateEarlierGeneration() {
        val sink=FakeSink()
        val bridge=NativeTrackingIngress(sink)
        bridge.start(true,true)
        bridge.frame(1,100,0,IntArray(5),FloatArray(35))
        val first=sink.starts.single().generation
        bridge.end()
        bridge.frame(2,101,0,IntArray(5),FloatArray(35))
        assertEquals(1,sink.frames.size)
        bridge.start(true,true)
        val second=sink.starts.last().generation
        assertNotSame(first,second)
        bridge.frame(3,102,0,IntArray(5),FloatArray(35))
        assertSame(second,sink.frames.last().generation)
        bridge.end(); bridge.end()
        assertEquals(listOf(first,second),sink.ends)
        assertEquals(listOf("start","frame","end","start","frame","end"),sink.order)
    }
    @Test fun failedStartStillEndsGenerationExactlyOnce() {
        var ended=0
        val sink=object: NativeTrackingSink {
            override fun onTrackingStarted(session: NativeTrackingSession) { error("synthetic sink failure") }
            override fun onTrackingFrame(frame: NativeTrackingFrame)=Unit
            override fun onTrackingEnded(generation: TrackingGeneration) { ended++ }
        }
        val bridge=NativeTrackingIngress(sink)
        try { bridge.start(true,true); fail("expected failure") } catch (_: IllegalStateException) { }
        finally { bridge.end(); bridge.end() }
        assertEquals(1,ended)
    }
}
