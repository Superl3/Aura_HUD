package io.github.superl3.aurahud.renderer

import io.github.superl3.aurahud.contract.*
import org.junit.Assert.*
import org.junit.Test

class FullHandTrackingIngressTest {
    private class Sink : FullHandTrackingSink {
        var legacy = 0
        var generation: TrackingGeneration? = null
        var ended: TrackingGeneration? = null
        var frames = 0
        var frame: NativeTrackingFrame? = null
        var left: NativeHandJoints? = null
        var right: NativeHandJoints? = null
        override fun onTrackingStarted(session: NativeTrackingSession) { generation=session.generation }
        override fun onTrackingFrame(frame: NativeTrackingFrame) { legacy++ }
        override fun onTrackingFrameWithJoints(frame: NativeTrackingFrame, left: NativeHandJoints?, right: NativeHandJoints?) {
            frames++; this.frame=frame; this.left=left; this.right=right
        }
        override fun onTrackingEnded(generation: TrackingGeneration) { ended=generation }
    }
    @Test fun exactSameFrameAndLegacyTipsWithNoScratchRetention() {
        val sink=Sink()
        val bridge=NativeTrackingIngress(sink)
        bridge.start(true,true)
        assertTrue(bridge.wantsFullJoints)
        val flags=IntArray(52){15}
        flags[1]=1 or 4
        val values=FloatArray(364){it.toFloat()}
        bridge.frame(100,200,31,IntArray(5){15},FloatArray(35){it.toFloat()},flags,values)
        assertEquals(1,sink.frames)
        assertEquals(0,sink.legacy)
        val frame=checkNotNull(sink.frame)
        assertSame(sink.generation,frame.generation)
        assertEquals(100L,frame.receivedElapsedRealtimeNanos)
        assertEquals(200L,frame.predictedDisplayTimeXr)
        assertSame(frame.leftHand!!.thumbTip,sink.left!![NativeHandJoint.THUMB_TIP])
        assertSame(frame.rightHand!!.indexTip,sink.right!![NativeHandJoint.INDEX_TIP])
        assertEquals(0f,sink.left!![NativeHandJoint.PALM].x,0f)
        assertEquals(182f,sink.right!![NativeHandJoint.PALM].x,0f)
        assertEquals(357f,sink.right!![NativeHandJoint.LITTLE_TIP].x,0f)
        assertFalse(sink.left!![NativeHandJoint.WRIST].usablePosition)
        assertTrue(sink.left!![NativeHandJoint.WRIST].usableOrientation)
        values.fill(-1f); flags.fill(0)
        assertEquals(182f,sink.right!![NativeHandJoint.PALM].x,0f)
        bridge.frame(101,201,2,IntArray(5),FloatArray(35),flags,values)
        assertNull(sink.left); assertNull(sink.right)
        assertFalse(sink.frame!!.leftHand!!.active)
        bridge.end()
        assertSame(sink.generation,sink.ended)
    }
    @Test fun sidecarCannotLeakAcrossEpochOrUnsupportedHand() {
        val old=Sink(); val fresh=Sink()
        var epoch=1L
        val bridge=EpochTrackingIngress({ if(it==1L) old else fresh },{epoch})
        bridge.start(1,true,true)
        assertTrue(bridge.wantsFullJoints(1))
        epoch=2L
        assertFalse(bridge.wantsFullJoints(1))
        assertFalse(bridge.frame(1,1,2,31,IntArray(5),FloatArray(35),IntArray(52),FloatArray(364)))
        bridge.start(2,true,false)
        assertSame(old.generation,old.ended)
        assertTrue(bridge.frame(2,3,4,31,IntArray(5),FloatArray(35),IntArray(52),FloatArray(364)))
        assertEquals(0,old.frames)
        assertEquals(1,fresh.frames)
        assertNull(fresh.left); assertNull(fresh.right)
        assertNotSame(old.generation,fresh.generation)
    }
    @Test fun legacyCallbackStillAcceptsFivePosesAndMalformedSidecarFailsClosed() {
        val sink=Sink(); val bridge=NativeTrackingIngress(sink)
        bridge.start(true,true)
        bridge.frame(1,2,0,IntArray(5),FloatArray(35))
        assertEquals(1,sink.legacy)
        try {
            bridge.frame(3,4,31,IntArray(5),FloatArray(35),IntArray(51),FloatArray(357))
            fail("malformed sidecar")
        } catch (_: IllegalArgumentException) { }
        assertEquals(0,sink.frames)
        val ordinary=object: NativeTrackingSink {
            override fun onTrackingStarted(session: NativeTrackingSession)=Unit
            override fun onTrackingFrame(frame: NativeTrackingFrame)=Unit
            override fun onTrackingEnded(generation: TrackingGeneration)=Unit
        }
        assertFalse(NativeTrackingIngress(ordinary).wantsFullJoints)
    }
}
