package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import org.junit.Assert.*
import org.junit.Test

class NaturalHudRoutingTest {
    private val gen=TrackingGeneration()
    private val time=1_000_000_000L
    private val select=InputEvent(InputSource.HAND_TRACKING,InputKind.SELECT,time)
    private fun snapshot(side:HandSide=HandSide.LEFT,kind:InputKind=InputKind.SELECT)=TrackingSnapshot(
        generation=gen,headPose=HeadPose(0f,0f,0f,0f,0f,0f,1f,time,DataOrigin.DEVICE),
        headOrientationUsable=true,handAvailability=Availability.AVAILABLE,pinchHands=setOf(side),
        naturalGesture=NaturalGestureSnapshot(NaturalGesturePhase.OPEN_DWELL,NaturalGesturePhase.OPEN_DWELL,
            null,NaturalGestureReceipt(side,kind,time)))
    private fun menu(feature:FeatureId)=HudState(HudMode.MENU,HudContent.Menu(listOf(feature)))

    @Test fun handRoutesEitherSideExactlyOnceAndRejectsLostSideAndEpoch() {
        for(side in HandSide.entries) {
            val s=snapshot(side)
            val router=NaturalHudRouting()
            assertNull(router.hand(select,s.copy(pinchHands=emptySet()),gen,time,menu(FeatureId.MEMO),HudOwner.UTILITY))
            assertNull(router.hand(select,s,TrackingGeneration(),time,menu(FeatureId.MEMO),HudOwner.UTILITY))
            assertNull(router.hand(select,s,gen,time+301_000_000L,menu(FeatureId.MEMO),HudOwner.UTILITY))
            assertEquals(select,router.hand(select,s,gen,time+20,menu(FeatureId.MEMO),HudOwner.UTILITY))
            assertNull(router.hand(select,s,gen,time+30,menu(FeatureId.MEMO),HudOwner.UTILITY))
        }
    }
    @Test fun hiddenAssistantAndSensitiveSelectionsCannotReplayAfterStateChange() {
        for((state,owner) in listOf(HudState() to HudOwner.UTILITY,
            menu(FeatureId.MEMO) to HudOwner.ASSISTANT, menu(FeatureId.ASSISTANT) to HudOwner.UTILITY,
            menu(FeatureId.VOICE) to HudOwner.UTILITY, menu(FeatureId.CONVERSATE) to HudOwner.UTILITY,
            menu(FeatureId.TRANSLATION) to HudOwner.UTILITY)) {
            val r=NaturalHudRouting(); val s=snapshot()
            assertNull(r.hand(select,s,gen,time,state,owner))
            assertNull(r.hand(select,s,gen,time+10,menu(FeatureId.MEMO),HudOwner.UTILITY))
        }
    }
    @Test fun retiredGenerationCannotReplayEvenWithHigherReceiptTimestamp() {
        val router=NaturalHudRouting()
        val old=snapshot()
        assertNotNull(router.hand(select,old,gen,time,menu(FeatureId.MEMO),HudOwner.UTILITY))
        val new=TrackingGeneration()
        val nextTime=time+1_000_000_000L
        val next=old.copy(generation=new,naturalGesture=old.naturalGesture!!.copy(
            receipt=NaturalGestureReceipt(HandSide.LEFT,InputKind.SELECT,nextTime)))
        val event=select.copy(monotonicNanos=nextTime)
        assertNotNull(router.hand(event,next,new,nextTime,menu(FeatureId.MEMO),HudOwner.UTILITY))
        val later=nextTime+1_000_000L
        val replay=old.copy(naturalGesture=old.naturalGesture.copy(
            receipt=NaturalGestureReceipt(HandSide.LEFT,InputKind.SELECT,later)))
        assertNull(router.hand(select.copy(monotonicNanos=later),replay,gen,later,
            menu(FeatureId.MEMO),HudOwner.UTILITY))
    }
    @Test fun wristOneShotTargetAndLossAndDifferentEpoch() {
        for(side in HandSide.entries) {
            val target=if(side==HandSide.LEFT) WristHudTarget.DASHBOARD else WristHudTarget.QUICK_MENU
            val s=snapshot(side).copy(naturalGesture=null,wristGesture=WristGestureSnapshot(
                WristGesturePhase.LATCHED,side,WristGestureReceipt(side,target,time)))
            val r=NaturalHudRouting()
            assertNull(r.wrist(s,TrackingGeneration(),time))
            assertNull(r.wrist(s.copy(pinchHands=emptySet()),gen,time))
            assertNull(r.wrist(s.copy(headPose=null),gen,time))
            assertEquals(target,r.wrist(s,gen,time))
            assertNull(r.wrist(s,gen,time+1))
        }
    }
}
