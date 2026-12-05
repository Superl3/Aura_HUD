package io.github.superl3.aurahud.assistant.realtime

import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.junit.Assert.*
import org.junit.Test

/** Production listener/queue with a deterministic OkHttp edge. */
class GatewaySocketTest {
    private class Socket:WebSocket {
        var queued=0L
        var cancelled=false
        val sent=mutableListOf<String>()
        override fun request()=Request.Builder().url("https://example.invalid").build()
        override fun queueSize()=queued
        override fun send(text:String):Boolean {
            sent.add(text);queued+=text.toByteArray(Charsets.UTF_8).size
            return !cancelled
        }
        override fun send(bytes:ByteString)=false
        override fun close(code:Int,reason:String?)=true
        override fun cancel(){ cancelled=true }
    }
    @Test fun callbackBurstPreservesOrderAfterReaderStall()=runTest {
        val socket=Socket()
        val wire=GatewaySocket()
        wire.attach(socket)
        val expected=List(300){ "event-$it:"+ "x".repeat(4268) }
        expected.forEach { wire.onMessage(socket,it) }
        assertFalse(socket.cancelled)
        assertEquals(expected,wire.events.take(expected.size).toList())
        wire.close()
        assertTrue(socket.cancelled)
    }
    @Test fun byteAndItemCapsAbortInsteadOfPlayingQueuedData()=runTest {
        for(messages in listOf(List(17){"x".repeat(500_000)},List(4097){"x"})) {
            val socket=Socket()
            val wire=GatewaySocket()
            wire.attach(socket)
            messages.forEach { wire.onMessage(socket,it) }
            assertTrue(socket.cancelled)
            try {
                wire.events.first()
                fail("overflow must not drain stale queued payload")
            } catch(e:RealtimeFailure) { assertEquals(RealtimeIssue.BACKPRESSURE,e.issue) }
            wire.close()
        }
    }
    @Test fun optionalImageSkipsCongestionButRequiredControlHasReservedSpace() {
        val socket=Socket()
        val wire=GatewaySocket()
        wire.attach(socket)
        socket.queued=33_000
        assertFalse(wire.sendVisual("x".repeat(260_000)))
        assertTrue(wire.send("response.cancel"))
        assertEquals(listOf("response.cancel"),socket.sent)
        socket.queued=0
        assertTrue(wire.sendVisual("x".repeat(260_000)))
        assertTrue(wire.send("conversation.item.truncate"))
        socket.queued=384_000
        assertFalse(wire.send("required"))
        wire.close()
        assertFalse(wire.sendVisual("late"))
        assertFalse(wire.send("late"))
    }
}
