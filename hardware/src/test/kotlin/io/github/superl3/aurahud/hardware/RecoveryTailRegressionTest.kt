package io.github.superl3.aurahud.hardware

import org.junit.Assert.*
import org.junit.Test

class RecoveryTailRegressionTest {
    @Test fun actualS7AudioEndIsSampleEndNotLastPts() {
        // Measured from the exact Puck synthetic file (microseconds).
        assertTrue(unknownSpanTailMatches(1313L, 2705438L, 2480688L, 2593063L, true))
        assertTrue(2705438L - 2593063L > 100_000L)
    }

    @Test fun extendedTailRequiresCorroborationAndActualEos() {
        assertFalse(unknownSpanTailMatches(0, 2_700_000, null, 2_585_000, true))
        assertFalse(unknownSpanTailMatches(0, 2_700_000, 2_565_000, 2_585_000, true))
        assertFalse(unknownSpanTailMatches(0, 2_700_000, 2_470_000, 2_585_000, false))
        assertFalse(unknownSpanTailMatches(0, 3_000_000, 2_400_000, 2_700_000, true))
    }

    @Test fun rejectsInvalidBoundsAndNonmonotonicTail() {
        assertFalse(unknownSpanTailMatches(-1, 200_000, 1, 190_000, true))
        assertFalse(unknownSpanTailMatches(0, 200_000, 195_000, 190_000, true))
        assertFalse(unknownSpanTailMatches(0, 200_000, 190_000, 201_000, true))
        assertFalse(unknownSpanTailMatches(0, 0, null, 0, true))
        assertFalse(unknownSpanTailMatches(0, 200_000, 100_000, 180_000, false))
        assertTrue(unknownSpanTailMatches(0, 200_000, 100_000, 180_000, true))
    }
}
