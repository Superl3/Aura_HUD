package io.github.superl3.aurahud.hardware

import org.junit.Assert.*
import org.junit.Test

class WristGestureTest {
    private fun ns(ms: Long)=ms*1_000_000L
    private fun w(strict:Boolean=true,relaxed:Boolean=true,x:Float=0f)=
        WristGeometry(strict,relaxed,Vec3(x,0f,.4f),Vec3(0f,0f,0f),Vec3(0f,0f,-1f),Vec3(1f,0f,0f))
    private fun frame(d:WristGestureDetector,side:HandSide,t:Long,g:WristGeometry?)=
        d.sample(ns(t),if(side==HandSide.LEFT) g else null,if(side==HandSide.RIGHT) g else null)
    @Test fun eachWristDwellOneShotAndNeutralRearm() {
        for(side in HandSide.entries) {
            val d=WristGestureDetector()
            for(t in 0L..600L step 100) frame(d,side,t,w())
            assertNull(d.snapshot().receipt)
            frame(d,side,650,w())
            val r=d.snapshot().receipt!!
            assertEquals(if(side==HandSide.LEFT) WristHudTarget.DASHBOARD else WristHudTarget.QUICK_MENU,r.target)
            assertEquals(side,r.side)
            assertEquals(WristGesturePhase.LATCHED,d.snapshot().phase)
            for(t in 700L..1300L step 100) frame(d,side,t,w())
            assertNull(d.snapshot().receipt)
            for(t in 1400L..1700L step 100) frame(d,side,t,w(false,false))
            for(t in 1800L..2500L step 100) frame(d,side,t,w())
            assertEquals(ns(2500),d.snapshot().receipt!!.monotonicNanos)
        }
    }
    @Test fun latchedReceiptInvalidatedByMissingJointGeometryAndNeedsNeutralRearm() {
        val d=WristGestureDetector()
        for(t in 0L..700L step 100) frame(d,HandSide.LEFT,t,w())
        assertNotNull(d.snapshot().receipt)
        frame(d,HandSide.LEFT,710,null)
        assertNull(d.snapshot().receipt)
        assertEquals(WristGesturePhase.REARM,d.snapshot().phase)
        for(t in 800L..1500L step 100) frame(d,HandSide.LEFT,t,w())
        assertNull(d.snapshot().receipt)
        for(t in 1600L..1900L step 100) frame(d,HandSide.LEFT,t,w(false,false))
        for(t in 2000L..2700L step 100) frame(d,HandSide.LEFT,t,w())
        assertNotNull(d.snapshot().receipt)
    }
    @Test fun ambiguityLossGapAndMovingWristFailClosed() {
        val d=WristGestureDetector()
        for(t in 0L..400L step 100) frame(d,HandSide.LEFT,t,w())
        d.sample(ns(450),w(),w())
        assertEquals(WristGesturePhase.AMBIGUOUS,d.snapshot().phase)
        for(t in 500L..1100L step 100) frame(d,HandSide.LEFT,t,w())
        assertNull(d.snapshot().receipt)
        d.reset()
        for(t in 0L..400L step 100) frame(d,HandSide.RIGHT,t,w())
        d.loss(HandSide.RIGHT)
        for(t in 500L..1200L step 100) frame(d,HandSide.RIGHT,t,w())
        assertNull(d.snapshot().receipt)
        d.reset()
        frame(d,HandSide.LEFT,0,w())
        frame(d,HandSide.LEFT,500,w())
        frame(d,HandSide.LEFT,750,w())
        assertNull(d.snapshot().receipt)
        for(t in 800L..1600L step 100) frame(d,HandSide.LEFT,t,w(x=if(t%200==0L) .08f else 0f))
        assertNull(d.snapshot().receipt)
    }
}
