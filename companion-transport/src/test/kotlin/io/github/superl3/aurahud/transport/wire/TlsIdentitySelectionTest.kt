package io.github.superl3.aurahud.transport.wire

import org.junit.Assert.*
import org.junit.Test

class TlsIdentitySelectionTest {
    private val old = ByteArray(32) { 1 }
    private val fresh = ByteArray(32) { 2 }
    private val both = mapOf("v1" to old, "v2" to fresh)
    @Test fun newEnrollmentUsesOnlyV2() {
        assertEquals("v2", selectIdentityAlias("v2", null, both))
        assertNull(selectIdentityAlias("v2", null, mapOf("v1" to old)))
    }
    @Test fun savedPinNeverSilentlyRotatesOrFallsBack() {
        assertEquals("v1", selectIdentityAlias("v2", old.copyOf(), both))
        assertEquals("v2", selectIdentityAlias("v2", fresh.copyOf(), both))
        assertNull(selectIdentityAlias("v2", old, mapOf("v2" to fresh)))
        assertNull(selectIdentityAlias("v2", ByteArray(32), both))
        assertNull(selectIdentityAlias("v2", fresh, mapOf("a" to fresh, "b" to fresh)))
    }
}
