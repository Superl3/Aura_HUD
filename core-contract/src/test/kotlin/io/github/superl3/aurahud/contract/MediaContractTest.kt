package io.github.superl3.aurahud.contract
import org.junit.Assert.*
import org.junit.Test

class MediaContractTest {
    @Test fun localCaptureDoesNotGrantTransferAndRevokeDoesNotStopLocal() {
        val l=MediaGrantLedger(); val r=l.reserve(true)!!
        assertFalse(l.state.value.captureAllowed)
        assertTrue(l.activate(r))
        assertEquals(MediaAuthorization(true,true),l.state.value)
        val a=l.approveExternal(r,true,true)!!
        assertTrue(l.permits(r,a))
        assertTrue(l.revokeExternal(r,a))
        assertEquals(MediaAuthorization(true,true),l.state.value)
        val b=l.approveExternal(r,false,true)!!
        assertTrue(b.epoch>a.epoch)
        assertFalse(l.revokeExternal(r,a))
        assertNull(l.state.value.imageEpoch)
        assertEquals(b.epoch,l.state.value.pcmEpoch)
    }
    @Test fun stoppingRetainsCaptureReservationAndStaleOwnerCannotRevokeNew() {
        val l=MediaGrantLedger(); val a=l.reserve(false)!!
        val x=l.approveExternal(a,true,true)!!
        assertFalse(l.permits(a,x))
        assertTrue(l.activate(a))
        assertTrue(l.stop(a))
        assertNull(l.reserve(true))
        assertNull(l.approveExternal(a,true,true))
        assertEquals(MediaAuthorization(),l.state.value)
        assertTrue(l.finish(a))
        val b=l.reserve(true)!!; assertTrue(l.activate(b))
        val y=l.approveExternal(b,true,true)!!
        assertTrue(y.epoch>x.epoch)
        assertFalse(l.stop(a)); assertFalse(l.finish(a)); assertFalse(l.revokeExternal(a,x))
        assertTrue(l.permits(b,y))
    }
}
