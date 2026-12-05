package io.github.superl3.aurahud.renderer

import org.junit.Assert.*
import org.junit.Test

class HudColorTest {
    private fun encoded(c: Int,a: Int) = HudColor.encodedPremult(c,a).toInt() and 255
    @Test fun opaqueRampPreservesEncodedGrayAndTransparentIsZero() {
        for (c in 0..255) {
            assertEquals(c,encoded(c,255))
            assertEquals(0,encoded(c,0))
        }
    }
    @Test fun premultiplyInLinearLightNotEncodedSpace() {
        assertEquals(188,encoded(255,128))
        assertEquals(93,encoded(128,128))
        assertEquals(0,encoded(0,128))
        for (c in 0..255) for (a in 1..255)
            assertTrue(encoded(c,a)>=encoded(c,a-1))
    }
}
