package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class NaturalGestureFeedbackTest {
    private val gen=TrackingGeneration()
    private val time=1_000_000_000L
    private val ev=InputEvent(InputSource.HAND_TRACKING,InputKind.SELECT,time)
    private fun snapshot()=TrackingSnapshot(generation=gen,
        headPose=HeadPose(0f,0f,0f,0f,0f,0f,1f,time,DataOrigin.DEVICE),headOrientationUsable=true,
        handAvailability=Availability.AVAILABLE,pinchHands=setOf(HandSide.LEFT),
        naturalGesture=NaturalGestureSnapshot(NaturalGesturePhase.OPEN_DWELL,NaturalGesturePhase.UNAVAILABLE,
            null,NaturalGestureReceipt(HandSide.LEFT,InputKind.SELECT,time)))

    @Test fun acceptedBlockedAndLossAreDistinctAndLocalized() {
        val p=NaturalGestureFeedbackPresenter(); val s=snapshot()
        p.recordHand(ev,s,false,time)
        assertEquals("입력 제한",p.current(s,time,Locale.KOREA).detail)
        p.recordHand(ev,s,true,time)
        assertEquals("Selected",p.current(s,time,Locale.US).detail)
        val lost=s.copy(pinchHands=emptySet(),naturalGesture=NaturalGestureSnapshot(
            NaturalGesturePhase.UNAVAILABLE,NaturalGesturePhase.UNAVAILABLE,null,null))
        assertEquals(NaturalFeedbackTone.UNAVAILABLE,p.current(lost,time+1,Locale.US).tone)
        assertNotEquals("Selected",p.current(s,time+2,Locale.US).detail)
        p.recordHand(ev,s,true,time)
        assertNotEquals("Selected",p.current(s.copy(generation=TrackingGeneration()),time+1,Locale.US).detail)
    }
    @Test fun phasesAndMissingGeometryAreNotInferredFromTwoTips() {
        val p=NaturalGestureFeedbackPresenter(); val s=snapshot()
        val missing=s.copy(naturalGesture=NaturalGestureSnapshot(NaturalGesturePhase.UNAVAILABLE,
            NaturalGesturePhase.UNAVAILABLE,null,null))
        assertEquals("Full hand joints required",p.current(missing,time,Locale.US).detail)
        val drag=s.copy(naturalGesture=NaturalGestureSnapshot(NaturalGesturePhase.DRAG,
            NaturalGesturePhase.READY,HandSide.LEFT,null))
        assertEquals("Move / release",p.current(drag,time,Locale.US).detail)
        val ambiguous=s.copy(wristGesture=WristGestureSnapshot(WristGesturePhase.AMBIGUOUS,null,null))
        assertEquals("Input cancelled",p.current(ambiguous,time,Locale.US).label)
        val wrist=s.copy(wristGesture=WristGestureSnapshot(WristGesturePhase.HOLD,HandSide.RIGHT,null))
        assertEquals("오른쪽 손목",p.current(wrist,time,Locale.KOREA).label)
    }
    @Test fun expiredReceiptCannotRemainRecognized() {
        val p=NaturalGestureFeedbackPresenter(); val s=snapshot()
        p.recordHand(ev,s,true,time)
        assertEquals(NaturalFeedbackTone.RECOGNIZED,p.current(s,time+1,Locale.US).tone)
        assertNotEquals(NaturalFeedbackTone.RECOGNIZED,p.current(s,time+1_301_000_000L,Locale.US).tone)
    }
}
