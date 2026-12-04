package io.github.superl3.aurahud

import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.hardware.*
import io.github.superl3.aurahud.renderer.HudFeedbackTone
import org.junit.Assert.*
import org.junit.Test

class S6GestureIndicatorTest {
    private val g=TrackingGeneration()
    private val ready=TrackingSnapshot(generation=g,headOrientationUsable=true,
        headCalibrated=true,headAvailability=Availability.AVAILABLE,
        handAvailability=Availability.AVAILABLE,pinchHands=setOf(HandSide.LEFT,HandSide.RIGHT),
        headGesturePhase=HeadGesturePhase.READY,leftPinchPhase=PinchPhase.READY,rightPinchPhase=PinchPhase.READY)
    private val t=1_000_000_000L
    private val select=InputEvent(InputSource.HAND_TRACKING,InputKind.SELECT,t)
    @Test fun actualCandidateAndReturnPhasesAreDistinct() {
        val i=S6GestureIndicator()
        assertEquals("Gesture ready",i.current(ready,t,false).label)
        val closing=i.current(ready.copy(rightPinchPhase=PinchPhase.CLOSING),t,false)
        assertEquals("Right pinch",closing.label)
        assertEquals(HudFeedbackTone.CANDIDATE,closing.tone)
        val nod=i.current(ready.copy(headGesturePhase=HeadGesturePhase.NOD_RETURN),t,false)
        assertEquals("Return forward",nod.detail)
        assertEquals(HudFeedbackTone.CANDIDATE,nod.tone)
    }
    @Test fun receiptUsesRoutedActionExpiresAndDoesNotSurviveGenerationOrLoss() {
        val i=S6GestureIndicator()
        i.record(select,InputKind.TOGGLE,ready,t)
        assertEquals("Toggle recognized",i.current(ready,t,false).detail)
        assertEquals(HudFeedbackTone.RECOGNIZED,i.current(ready,t+1_200_000_000L,false).tone)
        assertEquals(HudFeedbackTone.NEUTRAL,i.current(ready,t+1_300_000_001L,false).tone)
        i.record(select,InputKind.SELECT,ready,t)
        assertNotEquals(HudFeedbackTone.RECOGNIZED,i.current(ready.copy(generation=TrackingGeneration()),t,false).tone)
        i.record(select,InputKind.SELECT,ready,t)
        val onlyLeft=ready.copy(pinchHands=setOf(HandSide.LEFT),rightPinchPhase=PinchPhase.UNAVAILABLE)
        assertFalse(i.handReady(select,onlyLeft))
        assertTrue(i.handReady(select.copy(kind=InputKind.NEXT),onlyLeft))
        assertNotEquals(HudFeedbackTone.RECOGNIZED,i.current(onlyLeft,t,false).tone)
        i.record(select,InputKind.SELECT,ready,t+300_000_001L)
        assertNotEquals(HudFeedbackTone.RECOGNIZED,i.current(ready,t+300_000_001L,false).tone)
    }
    @Test fun blockedInputIsNotReportedAsAcceptedAndResetClearsReceipt() {
        val i=S6GestureIndicator()
        i.record(select,null,ready,t)
        val blocked=i.current(ready,t,false)
        assertEquals("Not routed",blocked.detail)
        assertEquals(HudFeedbackTone.UNAVAILABLE,blocked.tone)
        i.reset()
        assertEquals(HudFeedbackTone.NEUTRAL,i.current(ready,t,false).tone)
    }
}
