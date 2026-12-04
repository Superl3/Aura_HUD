package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

class HardwareTest {
    private fun ms(v:Long)=v*1_000_000L

    @Test fun pinchRequiresOpenDwellAndRelease() {
        val d=PinchDetector(PinchConfig(enabled=true))
        assertFalse(d.sample(.01f,ms(0)))
        assertFalse(d.sample(.05f,ms(30)))
        assertFalse(d.sample(.05f,ms(110)))
        assertFalse(d.sample(.024f,ms(120)))
        assertFalse(d.sample(.030f,ms(170)))
        assertFalse(d.sample(.024f,ms(180)))
        assertTrue(d.sample(.024f,ms(260)))
        assertFalse(d.sample(.024f,ms(340)))
        assertFalse(d.sample(.04f,ms(420)))
        assertFalse(d.sample(.024f,ms(500)))
    }

    @Test fun pinchTrackingLossAndStaleSamplesRequireRearm() {
        val d=PinchDetector(PinchConfig(enabled=true))
        d.sample(.05f,ms(0)); d.sample(.05f,ms(80)); d.sample(.01f,ms(90))
        assertFalse(d.sample(null,ms(100)))
        assertFalse(d.sample(.01f,ms(180))); assertFalse(d.sample(.01f,ms(270)))
        d.sample(.05f,ms(300)); d.sample(.05f,ms(380)); d.sample(.01f,ms(390))
        assertFalse(d.sample(.01f,ms(800)))
        assertFalse(d.sample(Float.NaN,ms(810)))
    }

    @Test fun intentionalHeadLookAndNodOnly() {
        val d=HeadGestureDetector(GestureConfig(lookUp=true,nod=true,dwellMs=100))
        assertNull(d.sample(40f,ms(0)))
        d.sample(0f,ms(20)); d.sample(0f,ms(120))
        d.sample(30f,ms(130)); assertNull(d.sample(15f,ms(180)))
        d.sample(30f,ms(200)); assertEquals(InputKind.TOGGLE,d.sample(30f,ms(300)))
        assertNull(d.sample(30f,ms(400)))
        d.sample(0f,ms(420)); d.sample(0f,ms(520))
        d.sample(-25f,ms(530)); d.sample(-25f,ms(630))
        assertEquals(InputKind.SELECT,d.sample(0f,ms(700)))
    }

    @Test fun headLossAndDefaultDisabled() {
        val d=HeadGestureDetector(GestureConfig(lookUp=true,dwellMs=100))
        d.sample(0f,ms(0)); d.sample(0f,ms(100)); d.sample(40f,ms(110)); d.sample(null,ms(120))
        assertNull(d.sample(40f,ms(230)))
        val off=HeadGestureDetector(GestureConfig())
        off.sample(0f,ms(0)); off.sample(0f,ms(250)); off.sample(60f,ms(260))
        assertNull(off.sample(60f,ms(510)))
    }

    @Test fun normalizedQuaternionAndInvalidPose() {
        val p=normalizedPose(JointPose(1f,2f,3f,.70710677f,0f,0f,.70710677f),12L)!!
        assertEquals(90f,pitchDegrees(p),.05f)
        assertEquals(DataOrigin.DEVICE,p.origin)
        assertNull(normalizedPose(JointPose(0f,0f,0f,0f,0f,0f,0f),0))
        assertNull(normalizedPose(JointPose(Float.NaN,0f,0f,0f,0f,0f,1f),0))
    }

    @Test fun duplicateInputAcrossSources() {
        val gate=InputGate()
        fun e(s:InputSource,k:InputKind,t:Long)=InputEvent(s,k,ms(t))
        assertTrue(gate.accept(e(InputSource.HAND_TRACKING,InputKind.SELECT,100)))
        assertFalse(gate.accept(e(InputSource.PUCK_TOUCHPAD,InputKind.SELECT,400)))
        assertFalse(gate.accept(e(InputSource.HEAD_GESTURE,InputKind.BACK,90)))
        assertTrue(gate.accept(e(InputSource.PUCK_TOUCHPAD,InputKind.SELECT,600)))
        assertFalse(gate.accept(e(InputSource.PUCK_TOUCHPAD,InputKind.NEXT,650)))
        gate.reset()
        assertTrue(gate.accept(e(InputSource.PUCK_TOUCHPAD,InputKind.NEXT,650)))
    }

    @Test fun padTapLongSwipeAndCancel() {
        val d=PadGesture(12f,60f,500)
        d.down(0f,0f,0); assertEquals(InputKind.SELECT,d.up(2f,2f,100))
        d.down(0f,0f,0); assertEquals(InputKind.LONG_PRESS,d.up(0f,0f,600))
        d.down(0f,0f,0); assertEquals(InputKind.SWIPE_UP,d.up(5f,-80f,200))
        d.down(0f,0f,0); assertEquals(InputKind.NEXT,d.up(-90f,10f,200))
        d.down(0f,0f,0); d.move(30f,30f); assertNull(d.up(0f,0f,100))
        d.down(0f,0f,0); d.reset(); assertNull(d.up(0f,0f,100))
    }

    @Test fun pcmSignedLittleEndianAndOwnedBytes() {
        val input=shortArrayOf(0,32767,-32768,-1,0x1234)
        val output=pcm16le(input,input.size)
        input.fill(0)
        assertArrayEquals(byteArrayOf(0,0,-1,127,0,-128,-1,-1,0x34,0x12),output)
    }

    @Test fun yuvStrideCropAndIndependentOutput() {
        val y=ByteBuffer.wrap(byteArrayOf(16,235.toByte(),0,0,16,235.toByte(),0,0))
        val u=ByteBuffer.wrap(byteArrayOf(128.toByte(),0))
        val v=ByteBuffer.wrap(byteArrayOf(128.toByte(),0))
        val rgba=yuvToRgba(2,2,0,0,YuvPlane(y,4,1),YuvPlane(u,2,2),YuvPlane(v,2,2))
        val black=byteArrayOf(0,0,0,-1); val white=byteArrayOf(-1,-1,-1,-1)
        assertArrayEquals(black+white+black+white,rgba)
        assertArrayEquals(white+white,yuvToRgba(1,2,1,0,YuvPlane(y,4,1),YuvPlane(u,2,2),YuvPlane(v,2,2)))
        y.put(0,50); assertArrayEquals(black+white+black+white,rgba)
    }

    @Test fun gateDenialDoesNotOpenSource()=runTest {
        val active=MutableStateFlow<Long?>(1)
        val busy=AtomicBoolean()
        var opened=false
        var status=Availability.UNKNOWN
        val frames=gatedCapture(active,busy,{false},{_,s->status=s},{},{flow { opened=true; emit(1) }})
        assertTrue(frames.toList().isEmpty()); assertFalse(opened)
        assertEquals(Availability.PERMISSION_REQUIRED,status); assertFalse(busy.get())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun gateRevocationAndLifecycleReleaseSource()=runTest {
        val active=MutableStateFlow<Long?>(1)
        val busy=AtomicBoolean()
        var allowed=true
        var closed=0
        var status=Availability.UNKNOWN
        val stream=gatedCapture(active,busy,{allowed},{_,s->status=s},{},{
            flow { try { emit(1); awaitCancellation() } finally { closed++ } }
        })
        val first=launch { stream.collect() }
        runCurrent(); assertTrue(busy.get())
        assertTrue(stream.toList().isEmpty())
        allowed=false; advanceTimeBy(101); runCurrent(); first.join()
        assertEquals(Availability.PERMISSION_REQUIRED,status); assertEquals(1,closed); assertFalse(busy.get())
        allowed=true
        val second=launch { stream.collect() }
        runCurrent(); active.value=null; runCurrent(); second.join()
        assertEquals(2,closed); assertFalse(busy.get())
        assertTrue(stream.toList().isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun downstreamCancellationKeepsLeaseUntilSourceCleanupCompletes()=runTest {
        val active=MutableStateFlow<Long?>(1)
        val busy=AtomicBoolean()
        val cleanupStarted=CompletableDeferred<Unit>()
        val cleanupMayFinish=CompletableDeferred<Unit>()
        var opened=0
        var released=false
        val stream=gatedCapture(active,busy,{true},{_,_->},{},{
            flow {
                opened++
                try { emit(1); awaitCancellation() }
                finally {
                    withContext(NonCancellable) {
                        cleanupStarted.complete(Unit)
                        cleanupMayFinish.await()
                        released=true
                    }
                }
            }
        })
        val first=launch { stream.collect() }
        var second: Job?=null
        try {
            runCurrent()
            first.cancel()
            runCurrent()
            assertTrue(cleanupStarted.isCompleted)
            assertFalse(released)
            assertFalse(first.isCompleted)
            assertTrue("Capture must remain owned during device cleanup",busy.get())
            second=launch { stream.collect() }
            runCurrent()
            assertEquals("A replacement producer must not open yet",1,opened)
            assertTrue(second.isCompleted)
        } finally {
            cleanupMayFinish.complete(Unit)
            first.cancelAndJoin()
            second?.cancelAndJoin()
        }
        assertTrue(released)
        assertFalse(busy.get())
        assertTrue("A new owner may acquire only after cleanup",busy.compareAndSet(false,true))
        busy.set(false)
    }
}
