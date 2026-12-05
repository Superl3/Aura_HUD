package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class TrackingControllerTest {
    private fun ns(ms: Long) = ms * 1_000_000
    private fun head(pitch: Float = 0f, position: Boolean = true,
        orientation: Boolean = true, tracked: Boolean = true, scale: Float = 2f): NativePoseSample {
        val a=Math.toRadians(pitch.toDouble())/2
        return NativePoseSample(if(position) 1f else Float.NaN,2f,3f,
            (sin(a)*scale).toFloat(),0f,0f,(cos(a)*scale).toFloat(),
            position,orientation,position && tracked,orientation && tracked)
    }
    private fun hand(distance: Float, active: Boolean = true, tracked: Boolean = true): NativeHandSample {
        fun tip(x: Float) = NativePoseSample(x,0f,0f,Float.NaN,0f,0f,0f,
            positionValid=true,orientationValid=false,positionTracked=tracked,orientationTracked=false)
        return NativeHandSample(active,tip(0f),tip(distance))
    }
    private inner class Rig(
        gestures: GestureConfig = GestureConfig(lookUp=true,nod=true,dwellMs=100),
        pinch: PinchConfig = PinchConfig(enabled=true)
    ) {
        var now = 0L
        var hp = true
        var hand = true
        val events = mutableListOf<InputKind>()
        val poses = mutableListOf<HeadPose>()
        val states = mutableListOf<TrackingSnapshot>()
        val tracker = TrackingController(gestures, pinch, { now }, { hp to hand }, { states.add(it) },
            { poses.add(it) }, { _,k,_ -> events.add(k) })
        val snapshot get() = tracker.snapshot
        fun start(headSupported: Boolean = true, handSupported: Boolean = true): TrackingGeneration {
            val g=TrackingGeneration()
            tracker.onTrackingStarted(NativeTrackingSession(g,headSupported,handSupported))
            return g
        }
        fun send(g: TrackingGeneration, ms: Long, h: NativePoseSample?=head(),
            left: NativeHandSample?=null, right: NativeHandSample?=null, receipt: Long=ms) {
            now=ns(ms)
            tracker.onTrackingFrame(NativeTrackingFrame(g,ns(receipt),Long.MIN_VALUE,h,left,right))
        }
    }

    @Test fun oldGenerationCannotReplaceCurrentOrEndIt() {
        val r=Rig(); r.tracker.start(); val old=r.start()
        r.send(old,1); val fresh=r.start()
        assertNull(r.snapshot.headPose)
        r.send(fresh,2); val saved=r.snapshot
        r.send(old,3,head(60f)); r.tracker.onTrackingEnded(old)
        r.tracker.onTrackingStarted(NativeTrackingSession(old,true,true))
        assertEquals(saved,r.snapshot)
        r.tracker.onTrackingEnded(fresh)
        assertNull(r.snapshot.headPose)
        assertEquals(Availability.UNAVAILABLE,r.snapshot.headAvailability)
        r.send(fresh,4); assertNull(r.snapshot.headPose)
    }

    @Test fun orientationOnlyDrivesPitchButNeverInventsPosition() {
        val r=Rig(); r.tracker.start(); val g=r.start()
        r.send(g,1,head(position=false)); r.send(g,101,head(position=false))
        assertTrue(r.snapshot.headOrientationUsable)
        assertEquals(Availability.UNAVAILABLE,r.snapshot.headAvailability)
        assertNull(r.snapshot.headPose)
        assertTrue(r.poses.isEmpty())
        r.send(g,110,head(32f,position=false)); r.send(g,210,head(32f,position=false))
        assertEquals(listOf(InputKind.TOGGLE),r.events)
        r.send(g,230,head(0f,scale=3f))
        assertEquals(1f,r.snapshot.headPose!!.qw,0.0001f)
        assertEquals(Availability.AVAILABLE,r.snapshot.headAvailability)
    }

    @Test fun invalidUntrackedAndStaleFramesDoNotReuseLastPose() {
        val r=Rig(); r.tracker.start(); val g=r.start()
        r.send(g,1)
        r.send(g,2,head().copy(qx=Float.NaN))
        assertFalse(r.snapshot.headOrientationUsable); assertNull(r.snapshot.headPose)
        r.send(g,3); r.send(g,4,head(tracked=false))
        assertEquals(Availability.UNAVAILABLE,r.snapshot.headAvailability)
        r.send(g,5); r.send(g,6,head().copy(qw=0f))
        assertNull(r.snapshot.headPose)
        r.send(g,7); r.now=ns(308); r.tracker.refresh()
        assertNull(r.snapshot.headPose)
        assertEquals(Availability.UNAVAILABLE,r.snapshot.headAvailability)
        r.send(g,500,receipt=100)
        assertNull(r.snapshot.headPose)
        r.send(g,501,receipt=1000) // future receipt is not allowed to poison the watermark
        assertNull(r.snapshot.headPose)
        r.send(g,502); assertNotNull(r.snapshot.headPose)
    }

    @Test fun nonmonotonicAndDuplicateReceiptNeverReplayGesture() {
        val r=Rig(); r.tracker.start(); val g=r.start()
        r.send(g,10); r.send(g,110); r.send(g,120,head(35f))
        val s=r.snapshot
        r.send(g,121,head(0f),receipt=120)
        r.send(g,122,head(0f),receipt=119)
        assertEquals(s,r.snapshot)
        r.send(g,220,head(35f)); r.send(g,320,head(35f))
        assertEquals(listOf(InputKind.TOGGLE),r.events)
    }

    @Test fun pinchRequiresActiveTrackedPositionsAndFreshOpenDwellAfterLoss() {
        val r=Rig(); r.tracker.start(); val g=r.start()
        r.send(g,1,left=hand(.06f)); r.send(g,81,left=hand(.06f))
        assertEquals(setOf(HandSide.LEFT),r.snapshot.pinchHands)
        assertTrue(r.snapshot.handSamples.isEmpty()) // invalid rotations are not fabricated
        r.send(g,90,left=hand(.01f))
        r.send(g,100,left=hand(.01f,active=false))
        assertTrue(r.snapshot.pinchHands.isEmpty())
        r.send(g,190,left=hand(.01f)); r.send(g,270,left=hand(.01f))
        assertTrue(r.events.isEmpty())
        r.send(g,300,left=hand(.06f)); r.send(g,380,left=hand(.06f))
        r.send(g,390,left=hand(.01f)); r.send(g,470,left=hand(.01f))
        assertEquals(listOf(InputKind.SELECT),r.events)
        r.send(g,480,left=hand(.01f,tracked=false))
        assertTrue(r.snapshot.pinchHands.isEmpty())
        assertEquals(Availability.UNAVAILABLE,r.snapshot.handAvailability)
    }

    @Test fun knownUnsupportedOutranksPermissionAndGrantRefresh() {
        val r=Rig(); r.hp=false; r.hand=false; r.tracker.start()
        assertEquals(Availability.UNKNOWN,r.snapshot.headAvailability)
        r.start(false,false)
        assertEquals(Availability.UNAVAILABLE,r.snapshot.headAvailability)
        assertEquals(Availability.UNAVAILABLE,r.snapshot.handAvailability)
        r.tracker.refresh()
        r.hp=true; r.hand=true; r.now=ns(10); r.tracker.refresh()
        assertEquals(Availability.UNAVAILABLE,r.snapshot.headAvailability)
        assertEquals(Availability.UNAVAILABLE,r.snapshot.handAvailability)
        r.tracker.stop()
        assertEquals(Availability.UNKNOWN,r.snapshot.headAvailability)
    }

    @Test fun permissionRevokeClearsCurrentAndGrantCannotReplayPreGrantReceipt() {
        val r=Rig(); r.hp=false; r.hand=false; r.tracker.start(); val g=r.start()
        assertEquals(Availability.PERMISSION_REQUIRED,r.snapshot.headAvailability)
        r.send(g,10,left=hand(.06f)); assertNull(r.snapshot.headPose)
        r.hp=true; r.hand=true; r.now=ns(20); r.tracker.refresh()
        assertEquals(Availability.UNKNOWN,r.snapshot.headAvailability)
        r.send(g,21,left=hand(.06f),receipt=19)
        assertNull(r.snapshot.headPose); assertTrue(r.snapshot.pinchHands.isEmpty())
        r.send(g,22,left=hand(.06f)); assertNotNull(r.snapshot.headPose)
        r.hp=false; r.hand=false; r.now=ns(23); r.tracker.refresh()
        assertEquals(Availability.PERMISSION_REQUIRED,r.snapshot.headAvailability)
        assertNull(r.snapshot.headPose); assertTrue(r.snapshot.pinchHands.isEmpty())
        r.hp=true; r.hand=true; r.now=ns(24); r.tracker.refresh()
        assertEquals(Availability.UNKNOWN,r.snapshot.headAvailability)
        r.send(g,25); assertNotNull(r.snapshot.headPose)
    }

    @Test fun explicitNeutralCalibrationAndReferenceChangeRequireFreshRearm() {
        val r=Rig(); r.tracker.start(); val g=r.start()
        r.send(g,1,head(18f)); assertTrue(r.tracker.calibrateNeutral())
        r.send(g,2,head(18f)); r.send(g,102,head(18f))
        r.send(g,112,head(50f)); r.send(g,212,head(50f))
        assertEquals(listOf(InputKind.TOGGLE),r.events)
        val next=r.start()
        r.send(next,222,head(50f)); r.send(next,322,head(50f))
        assertEquals(1,r.events.size)
    }

    @Test fun managedExplicitLossErrorAndUnknownSupport() {
        val r=Rig(); r.tracker.start(); r.tracker.attachManaged(true,null)
        r.now=ns(1); r.tracker.managedHead(head(),r.now)
        assertNotNull(r.snapshot.headPose)
        assertEquals(Availability.UNKNOWN,r.snapshot.handAvailability)
        r.now=ns(2); r.tracker.managedHead(null,r.now)
        assertNull(r.snapshot.headPose)
        assertEquals(Availability.UNAVAILABLE,r.snapshot.headAvailability)
        r.tracker.managedFailure(null); r.tracker.refresh()
        assertEquals(Availability.ERROR,r.snapshot.headAvailability)
        r.tracker.stop(); r.tracker.start()
        r.tracker.managedHead(head(),ns(3))
        assertNull(r.snapshot.headPose)
    }

    @Test fun mailboxDropsDelayedCallbacksAndBoundedOverflowInvalidatesBatch() {
        val mailbox=NativeTrackingMailbox(2)
        mailbox.reset(1)
        val sink=mailbox.sink(1)
        val a=TrackingGeneration(); val b=TrackingGeneration()
        sink.onTrackingStarted(NativeTrackingSession(a,true,true))
        fun frame(g: TrackingGeneration,t: Long)=NativeTrackingFrame(g,t,null,head(),null,null)
        sink.onTrackingFrame(frame(a,1)); val dequeued=mailbox.drain()
        sink.onTrackingStarted(NativeTrackingSession(b,true,true))
        assertFalse(mailbox.current(dequeued))
        sink.onTrackingFrame(frame(a,2)); sink.onTrackingEnded(a)
        sink.onTrackingStarted(NativeTrackingSession(a,true,true))
        sink.onTrackingFrame(frame(b,3)); sink.onTrackingFrame(frame(b,4)); sink.onTrackingFrame(frame(b,5))
        val current=mailbox.drain()
        assertSame(b,current.session!!.generation)
        assertTrue(current.gap)
        assertEquals(listOf(5L),current.frames.map { it.frame.receivedElapsedRealtimeNanos })
        sink.onTrackingEnded(b)
        assertFalse(mailbox.current(current))
        assertNull(mailbox.drain().session)
        mailbox.reset(2)
        val delayed=TrackingGeneration()
        sink.onTrackingStarted(NativeTrackingSession(delayed,true,true))
        assertNull(mailbox.drain().session)
        val next=mailbox.sink(2)
        val c=TrackingGeneration(); next.onTrackingStarted(NativeTrackingSession(c,true,false))
        sink.onTrackingEnded(c); sink.onTrackingFrame(frame(c,6))
        assertSame(c,mailbox.drain().session!!.generation)
    }
    @Test fun sameForegroundXrRestartRetiresOldGenerationAndPendingFrames() {
        val mailbox=NativeTrackingMailbox(4)
        mailbox.reset(7)
        val sink=mailbox.sink(7)
        val a=TrackingGeneration()
        val b=TrackingGeneration()
        fun frame(g:TrackingGeneration,t:Long)=NativeTrackingFrame(g,t,null,head(),null,null)
        sink.onTrackingStarted(NativeTrackingSession(a,true,true))
        sink.onTrackingFrame(frame(a,1))
        val before=mailbox.drain()
        sink.onTrackingFrame(frame(a,2))
        sink.onTrackingEnded(a)
        assertFalse(mailbox.current(before))
        assertTrue(mailbox.drain().frames.isEmpty())
        sink.onTrackingStarted(NativeTrackingSession(b,true,false))
        sink.onTrackingFrame(frame(a,3))
        sink.onTrackingStarted(NativeTrackingSession(a,true,true))
        sink.onTrackingEnded(a)
        sink.onTrackingFrame(frame(b,4))
        val fresh=mailbox.drain()
        assertSame(b,fresh.session!!.generation)
        assertFalse(fresh.session!!.handSupported)
        assertEquals(listOf(4L),fresh.frames.map { it.frame.receivedElapsedRealtimeNanos })
    }
    @Test fun expandedMailboxOwnsBoundedSameFrameJointCopyAndRejectsOldGeneration() {
        val mailbox=NativeTrackingMailbox(2)
        mailbox.reset(7)
        val sink=mailbox.sink(7)
        val a=TrackingGeneration(); val b=TrackingGeneration()
        sink.onTrackingStarted(NativeTrackingSession(a,true,true))
        val sample=hand(.06f)
        val pose=head()
        val joints=mutableMapOf("PALM" to pose,"WRIST" to pose,"EXTRA" to pose)
        fun frame(g:TrackingGeneration,t:Long)=NativeTrackingFrame(g,t,null,pose,sample,null)
        sink.onTrackingFrameWithJoints(frame(a,1),joints,joints)
        joints.clear()
        val first=mailbox.drain().frames.single()
        assertEquals(setOf("PALM","WRIST"),first.leftJoints.keys)
        assertTrue(first.rightJoints.isEmpty())
        sink.onTrackingStarted(NativeTrackingSession(b,true,true))
        sink.onTrackingFrameWithJoints(frame(a,2),mapOf("PALM" to pose),emptyMap())
        sink.onTrackingFrameWithJoints(frame(b,3),mapOf("PALM" to pose),emptyMap())
        sink.onTrackingFrame(frame(b,4))
        sink.onTrackingFrame(frame(b,5))
        val batch=mailbox.drain()
        assertTrue(batch.gap)
        assertSame(b,batch.frames.single().frame.generation)
        assertEquals(5L,batch.frames.single().frame.receivedElapsedRealtimeNanos)
        assertTrue(batch.frames.single().leftJoints.isEmpty())
    }
    @Test fun expandedPacketThroughRealControllerSelectsBothHandsAndPublishesExactReceiptFirst() {
        fun joint(x:Float,y:Float,z:Float)=NativePoseSample(x,y,z,0f,0f,0f,1f,true,true,true,true)
        for(side in HandSide.entries) {
            val r=Rig(pinch=PinchConfig(enabled=true,naturalInteraction=true))
            r.tracker.start(); val g=r.start()
            val mailbox=NativeTrackingMailbox()
            mailbox.reset(1); val sink=mailbox.sink(1)
            sink.onTrackingStarted(NativeTrackingSession(g,true,true))
            val sign=if(side==HandSide.LEFT) 1f else -1f
            val joints=mapOf("PALM" to joint(0f,0f,-.4f),"WRIST" to joint(0f,-.07f,-.4f),
                "INDEX_METACARPAL" to joint(sign*.018f,.01f,-.376f),
                "LITTLE_METACARPAL" to joint(-sign*.018f,.01f,-.424f),
                "MIDDLE_TIP" to joint(0f,.09f,-.4f),"RING_TIP" to joint(-sign*.01f,.08f,-.4f),
                "LITTLE_TIP" to joint(-sign*.025f,.07f,-.4f))
            fun send(ms:Long,distance:Float,expanded:Boolean=true) {
                r.now=ns(ms)
                val hand=NativeHandSample(true,joint(-distance/2,.05f,-.4f),joint(distance/2,.05f,-.4f))
                val frame=NativeTrackingFrame(g,r.now,null,joint(0f,0f,0f),
                    if(side==HandSide.LEFT) hand else null,if(side==HandSide.RIGHT) hand else null)
                if(expanded) sink.onTrackingFrameWithJoints(frame,
                    if(side==HandSide.LEFT) joints else emptyMap(),if(side==HandSide.RIGHT) joints else emptyMap())
                else sink.onTrackingFrame(frame)
                mailbox.drain().frames.forEach(r.tracker::onTrackingPacket)
            }
            for(ms in 0L..300L step 100) send(ms,.06f)
            send(310,.01f); send(440,.01f); send(460,.06f)
            assertEquals(listOf(InputKind.SELECT),r.events)
            val receipt=r.snapshot.naturalGesture!!.receipt!!
            assertEquals(side,receipt.side); assertEquals(ns(460),receipt.monotonicNanos)
            assertTrue(r.snapshot.naturalGesture!!.matches(InputEvent(InputSource.HAND_TRACKING,
                InputKind.SELECT,ns(460)),ns(460),setOf(side)))
            send(470,.06f,expanded=false)
            assertNull(r.snapshot.naturalGesture!!.receipt)
            val next=r.start()
            assertSame(next,r.snapshot.generation)
            assertNull(r.snapshot.naturalGesture!!.receipt)
        }
    }
    @Test fun naturalModeNeverFallsBackToLegacyPinchOnMissingJoints() {
        val r=Rig(pinch=PinchConfig(enabled=true,naturalInteraction=true,wristInvocation=true))
        r.tracker.start(); val g=r.start()
        for(ms in 0L..400L step 100) r.send(g,ms,left=hand(.06f))
        for(ms in 500L..800L step 100) r.send(g,ms,left=hand(.01f))
        r.send(g,900,left=hand(.06f))
        assertTrue(r.events.isEmpty())
        assertEquals(NaturalGesturePhase.UNAVAILABLE,r.snapshot.naturalGesture!!.left)
        assertNull(r.snapshot.wristGesture!!.receipt)
    }
    @Test fun trialRequiresCalibrationAndNodBackAndReferenceReset() {
        val r=Rig(GestureConfig(lookUp=true,nod=true,dwellMs=100,
            requireCalibration=true,nodAction=InputKind.BACK))
        r.tracker.start(); val g=r.start()
        r.send(g,1); r.send(g,101)
        r.send(g,110,head(35f)); r.send(g,210,head(35f))
        assertTrue(r.events.isEmpty())
        r.send(g,220,head()); assertFalse(r.tracker.calibrateNeutral(TrackingGeneration()))
        assertTrue(r.tracker.calibrateNeutral(g))
        assertTrue(r.snapshot.headCalibrated)
        r.send(g,230); r.send(g,330)
        r.send(g,340,head(32f)); r.send(g,440,head(32f))
        assertEquals(listOf(InputKind.TOGGLE),r.events)
        r.send(g,450); r.send(g,550)
        r.send(g,560,head(-30f)); r.send(g,660,head(-30f)); r.send(g,670)
        assertEquals(listOf(InputKind.TOGGLE,InputKind.BACK),r.events)
        val new=r.start()
        assertFalse(r.snapshot.headCalibrated)
        r.send(new,680); r.send(new,780)
        r.send(new,790,head(35f)); r.send(new,890,head(35f))
        assertEquals(2,r.events.size)
    }

    @Test fun trialHandActionsStayDistinctAndCalibrationResetsOpenDwell() {
        val r=Rig(pinch=PinchConfig(enabled=true,leftAction=InputKind.NEXT,rightAction=InputKind.SELECT))
        r.tracker.start(); val g=r.start()
        r.send(g,1,left=hand(.06f),right=hand(.06f))
        r.send(g,81,left=hand(.06f),right=hand(.06f))
        assertTrue(r.tracker.calibrateNeutral(g))
        r.send(g,90,left=hand(.01f),right=hand(.01f))
        r.send(g,170,left=hand(.01f),right=hand(.01f))
        assertTrue(r.events.isEmpty())
        r.send(g,180,left=hand(.06f),right=hand(.06f))
        r.send(g,260,left=hand(.06f),right=hand(.06f))
        r.send(g,270,left=hand(.01f),right=hand(.06f))
        r.send(g,350,left=hand(.01f),right=hand(.06f))
        r.send(g,360,right=hand(.01f)); r.send(g,440,right=hand(.01f))
        assertEquals(listOf(InputKind.NEXT,InputKind.SELECT),r.events)
    }

    @Test fun feedbackUsesActualDwellRearmAndLossPhases() {
        val r=Rig(GestureConfig(lookUp=true,nod=true,dwellMs=100,requireCalibration=true))
        r.tracker.start(); val g=r.start()
        r.send(g,1,left=hand(.06f),right=hand(.06f))
        assertEquals(HeadGesturePhase.CALIBRATING,r.snapshot.headGesturePhase)
        assertTrue(r.tracker.calibrateNeutral(g))
        r.send(g,10,left=hand(.06f),right=hand(.06f))
        assertEquals(HeadGesturePhase.REARM,r.snapshot.headGesturePhase)
        assertEquals(PinchPhase.OPEN_HAND,r.snapshot.leftPinchPhase)
        r.send(g,110,left=hand(.06f),right=hand(.06f))
        assertEquals(HeadGesturePhase.READY,r.snapshot.headGesturePhase)
        assertEquals(PinchPhase.READY,r.snapshot.rightPinchPhase)
        r.send(g,120,head(35f),left=hand(.01f),right=hand(.06f))
        assertEquals(HeadGesturePhase.LOOK_UP,r.snapshot.headGesturePhase)
        assertEquals(PinchPhase.CLOSING,r.snapshot.leftPinchPhase)
        r.send(g,200,head(35f),left=hand(.01f),right=hand(.06f))
        assertEquals(PinchPhase.OPEN_HAND,r.snapshot.leftPinchPhase)
        r.send(g,220,head(35f))
        assertEquals(HeadGesturePhase.REARM,r.snapshot.headGesturePhase)
        assertEquals(PinchPhase.UNAVAILABLE,r.snapshot.leftPinchPhase)
        r.send(g,230); r.send(g,330)
        r.send(g,340,head(-30f))
        assertEquals(HeadGesturePhase.NOD_DOWN,r.snapshot.headGesturePhase)
        r.send(g,440,head(-30f))
        assertEquals(HeadGesturePhase.NOD_RETURN,r.snapshot.headGesturePhase)
        r.tracker.onTrackingEnded(g)
        assertEquals(HeadGesturePhase.UNAVAILABLE,r.snapshot.headGesturePhase)
        assertEquals(PinchPhase.UNAVAILABLE,r.snapshot.rightPinchPhase)
    }

}
