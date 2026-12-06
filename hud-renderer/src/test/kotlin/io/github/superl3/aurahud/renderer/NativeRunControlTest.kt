package io.github.superl3.aurahud.renderer
import org.junit.Assert.*
import org.junit.Test

class NativeRunControlTest {
    @Test fun cancelledWorkerCannotReadNewForegroundEpochOrInvalidateNewRun() {
        val control=NativeRunControl()
        val old=control.begin(1)
        assertTrue(control.current(old))
        control.invalidate(old)
        assertFalse(control.current(old))
        val next=control.begin(2)
        assertFalse(control.current(old))
        control.invalidate(old)
        assertTrue(control.current(next))
        control.invalidate(next)
        assertFalse(control.current(next))
    }
    @Test fun leaseCannotBeReplacedBeforeActualCleanupEvenAfterRunInvalidation() {
        val control=NativeRunControl()
        val lease=XrSessionOwnership.acquire(XrBackend.NATIVE)!!
        try {
            val old=control.begin(1)
            control.invalidate(old)
            assertNull(XrSessionOwnership.acquire(XrBackend.MANAGED))
            assertNull(XrSessionOwnership.acquire(XrBackend.NATIVE))
        } finally { lease.close() }
        val next=XrSessionOwnership.acquire(XrBackend.MANAGED)!!
        next.close()
    }
}
