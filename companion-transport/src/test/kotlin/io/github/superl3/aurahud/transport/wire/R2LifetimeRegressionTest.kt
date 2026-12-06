package io.github.superl3.aurahud.transport.wire

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.TimeUnit

class R2LifetimeRegressionTest {
    @Test fun elevenHundredOneShotsOnSameMailboxAndOldReplay() {
        val tx = Mailbox()
        val rx = Mailbox()
        var received = 0
        var first: Wire.Frame.Data? = null
        repeat(1100) { index ->
            val payload = if (index % 3 == 0) Payload.Text(TextKind.MEMO, "test $index")
                else if(index % 3 == 1) Payload.Auxiliary(AuxKind.RECORDING, 12345, UUID.randomUUID(), 4)
                else Payload.AuxiliaryEnd(UUID.randomUUID())
            assertTrue(tx.enqueue(payload))
            val frame = tx.snapshot().single()
            if (first == null) first = frame
            assertTrue("frame $index", rx.accept(frame) { received++; true })
            tx.acknowledge(frame.id)
        }
        assertEquals(1100, received)
        assertTrue(rx.accept(first!!) { fail("old replay reached callback"); false })
        assertEquals(1100, received)
    }
    @Test fun expiryMatchesAuxOfferAndTextQueueLifetimes() {
        var now = 0L
        val tx = Mailbox(clock = { now })
        val aux = tx.enqueueTracked(Payload.Auxiliary(AuxKind.RECORDING,12345,UUID.randomUUID(),4))!!
        val text = tx.enqueueTracked(Payload.Text(TextKind.MEMO,"memo"))!!
        now = TimeUnit.SECONDS.toNanos(20)
        assertFalse(tx.stillPending(aux)); assertTrue(tx.stillPending(text))
        now = TimeUnit.MINUTES.toNanos(2)
        assertFalse(tx.stillPending(text)); assertTrue(tx.snapshot().isEmpty())
    }
    @Test fun groupsNeverResurrectAfterDenialOrEndEvenUnderNewFrameId() {
        val ids = OrderedIds()
        val replay = AuxiliaryGroupReplay()
        val old = ids.next()
        assertTrue(replay.first(old)); replay.end(old)
        repeat(1100) { val id = ids.next(); assertTrue(replay.first(id)); replay.end(id) }
        assertFalse(replay.first(old))
        val denied = ids.next(); assertTrue(replay.first(denied)); assertFalse(replay.first(denied))
    }
    @Test fun staleOrdinalAfterTwoMinuteQueueExpiryCannotRedeliver() {
        var now=0L
        val tx=Mailbox(clock={now});val rx=Mailbox(clock={now})
        assertTrue(tx.enqueue(Payload.Text(TextKind.MEMO,"old")))
        val first=tx.snapshot().single()
        assertTrue(rx.accept(first){true})
        now=TimeUnit.MINUTES.toNanos(3)
        assertTrue(tx.snapshot().isEmpty())
        assertTrue(tx.enqueue(Payload.Text(TextKind.MEMO,"fresh")))
        assertTrue(rx.accept(tx.snapshot().single()){true})
        assertTrue(rx.accept(first){fail("expired replay");false})
        val foreign=Wire.Frame.Data(OrderedIds().next(),first.bytes)
        assertFalse(rx.accept(foreign){fail("foreign namespace");false})
    }
}
