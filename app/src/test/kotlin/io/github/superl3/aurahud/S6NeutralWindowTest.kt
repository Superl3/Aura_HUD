package io.github.superl3.aurahud

import io.github.superl3.aurahud.contract.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class S6NeutralWindowTest {
    private fun pose(ms: Long, pitch: Float = 0f): HeadPose {
        val a = Math.toRadians(pitch.toDouble()) / 2
        return HeadPose(0f,0f,0f,sin(a).toFloat(),0f,0f,cos(a).toFloat(),
            ms*1_000_000L,DataOrigin.DEVICE)
    }
    @Test fun onlyFreshStableUprightSamplesArm() {
        val w=S6NeutralWindow(); val g=TrackingGeneration()
        for (t in 0L..1100L step 100L)
            assertFalse(w.sample(g,pose(t),t*1_000_000L))
        assertTrue(w.sample(g,pose(1200),1_200_000_000L))
    }
    @Test fun staleRepeatedTiltedAndChangedGenerationCannotArm() {
        val w=S6NeutralWindow(); val g=TrackingGeneration()
        for (i in 0..14) assertFalse(w.sample(g,pose(0),i*100_000_000L))
        w.reset()
        for (t in 0L..1400L step 100L)
            assertFalse(w.sample(g,pose(t,35f),t*1_000_000L))
        w.reset()
        for (t in 0L..1000L step 100L) assertFalse(w.sample(g,pose(t),t*1_000_000L))
        val fresh=TrackingGeneration()
        assertFalse(w.sample(fresh,pose(1100),1_100_000_000L))
        assertFalse(w.sample(fresh,pose(1200,10f),1_200_000_000L))
        assertFalse(w.sample(fresh,pose(1300),1_300_000_000L))
        assertFalse(w.sample(fresh,null,1_400_000_000L))
    }
}
