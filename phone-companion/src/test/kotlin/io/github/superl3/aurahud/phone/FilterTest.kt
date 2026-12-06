package io.github.superl3.aurahud.phone

import org.junit.Assert.*
import org.junit.Test

class FilterTest {
    @Test fun denyByDefaultAndSecretAlwaysBlocked() {
        val off = Filter(emptySet(), false, false, false)
        assertFalse(off.permits("allowed", false, false, false))
        val on = off.copy(allowed = setOf("allowed"), body = true)
        assertTrue(on.permits("allowed", false, false, false))
        assertFalse(on.permits("other", false, false, false))
        assertFalse(on.permits("allowed", true, false, false))
        assertFalse(on.permits("allowed", false, true, false))
        assertFalse(on.permits("allowed", false, false, true))
    }
}
