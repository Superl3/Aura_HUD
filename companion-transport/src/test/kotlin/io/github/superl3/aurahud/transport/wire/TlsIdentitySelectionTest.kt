package io.github.superl3.aurahud.transport.wire

import org.junit.Assert.*
import org.junit.Test

class TlsIdentitySelectionTest {
    private val old = ByteArray(32) { 1 }
    private val rawRsa = ByteArray(32) { 2 }
    private val fresh = ByteArray(32) { 3 }
    private val all = mapOf("v1" to old, "v2" to rawRsa, "v3" to fresh)
    @Test fun newEnrollmentUsesOnlyV3() {
        assertEquals("v3", selectIdentityAlias("v3", null, all))
        assertNull(selectIdentityAlias("v3", null, mapOf("v1" to old, "v2" to rawRsa)))
    }
    @Test fun savedPinNeverSilentlyRotatesOrFallsBack() {
        assertEquals("v1", selectIdentityAlias("v3", old.copyOf(), all))
        assertEquals("v2", selectIdentityAlias("v3", rawRsa.copyOf(), all))
        assertEquals("v3", selectIdentityAlias("v3", fresh.copyOf(), all))
        assertNull(selectIdentityAlias("v3", old, mapOf("v3" to fresh)))
        assertNull(selectIdentityAlias("v3", ByteArray(32), all))
        assertNull(selectIdentityAlias("v3", fresh, mapOf("a" to fresh, "b" to fresh)))
    }
}
