package io.github.superl3.aurahud.assistant.realtime

import kotlinx.coroutines.flow.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.*
import io.github.superl3.aurahud.contract.*
import org.json.JSONObject
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.junit.Assert.*
import org.junit.Test

/** Production listener/queue with a deterministic OkHttp edge. */
@OptIn(ExperimentalCoroutinesApi::class)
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

    @Test fun actualControllerAndSocketReserveControlUnderSlowVisualQueue()=runTest {
        val socket=Socket()
        val wire=GatewaySocket()
        wire.attach(socket)
        val pcm=Channel<RealtimeAudioSample>(12)
        val images=Channel<VisualSample>(1)
        var allowed=true
        fun now()=10_000_000_000L+testScheduler.currentTime*1_000_000L
        val playback=object:RealtimePlayback {
            override fun offer(itemId:String,pcm24Mono:ByteArray)=true
            override suspend fun stopAndPlayedMs(itemId:String)=0
            override fun hasPending(itemId:String)=false
            override suspend fun finish()=Unit
        }
        val controller=RealtimeController(this,RealtimeConnector{wire},object:RealtimeMedia {
            override val epoch=17L
            override fun audio()=pcm.receiveAsFlow()
            override fun visuals(source:VisualSource)=images.receiveAsFlow()
        },playback,HudToolDispatcher{error("unexpected tool")},{RealtimeConsent(allowed,allowed,allowed,false)},
            ::now,mediaDispatcher=StandardTestDispatcher(testScheduler))
        fun event(type:String,vararg args:Pair<String,Any?>) {
            wire.onMessage(socket,RealtimeGa.event(type,*args).toString())
            runCurrent()
        }
        fun count(type:String)=socket.sent.count{JSONObject(it).optString("type")==type}
        try {
            assertTrue(controller.start(RealtimeMode.ASSISTANT,VisualSource.REAL_CAMERA));runCurrent()
            event("session.created")
            socket.queued=0
            event("session.updated")
            advanceTimeBy(20);runCurrent()
            val jpeg=ByteArray(196608).also {
                it[0]=0xff.toByte();it[1]=0xd8.toByte();it[it.lastIndex-1]=0xff.toByte();it[it.lastIndex]=0xd9.toByte()
            }
            images.send(VisualSample(VisualSource.REAL_CAMERA,17,now()-1,320,240,jpeg,ByteArray(64),DataOrigin.DEVICE))
            runCurrent()
            event("input_audio_buffer.committed","item_id" to "q1")
            assertEquals(1,controller.state.value.images)
            assertTrue(socket.queued in 260_000L..320_000L)
            // 120 PCM frames (~2.4s) would exhaust old 384KB queue.
            repeat(120) {
                advanceTimeBy(20);runCurrent()
                pcm.send(RealtimeAudioSample(17,AudioFrame(ByteArray(640),16000,1,now()-1,DataOrigin.DEVICE)))
                runCurrent()
            }
            assertFalse(socket.cancelled)
            assertEquals(120L,controller.state.value.congestedAudioFrames)
            assertEquals(120L,controller.state.value.omittedAudioFrames)
            assertEquals(0L,controller.state.value.sentAudioBytes)
            assertEquals(0,count("input_audio_buffer.append"))
            event("response.created","response" to RealtimeGa.obj("id" to "r1"))
            assertTrue(controller.interrupt());runCurrent()
            assertEquals(1,count("response.cancel"))
            assertTrue(socket.queued<=384_000)
            event("response.done","response" to RealtimeGa.obj("id" to "r1","status" to "cancelled",
                "usage" to RealtimeGa.obj("input_tokens" to 1,"output_tokens" to 1)))
            assertEquals(1,count("conversation.item.delete"))
            // Writer drains, and the next fresh frame is sent; omitted ones are not replayed.
            socket.queued=0
            advanceTimeBy(20);runCurrent()
            pcm.send(RealtimeAudioSample(17,AudioFrame(ByteArray(640),16000,1,now()-1,DataOrigin.DEVICE)))
            runCurrent()
            assertEquals(960L,controller.state.value.sentAudioBytes)
            assertEquals(1,count("input_audio_buffer.append"))
            allowed=false
            advanceTimeBy(101);runCurrent()
            assertEquals(RealtimeIssue.CONSENT,controller.state.value.issue)
            assertTrue(socket.cancelled)
        } finally { controller.stop();runCurrent() }
    }

    @Test fun pcmBudgetAndImageHoldNeverConsumeControlReserve() {
        val socket=Socket()
        val wire=GatewaySocket()
        wire.attach(socket)
        val audio=RealtimeGa.audio(ByteArray(4800)).toString()
        repeat(14) { assertEquals(AudioSendResult.ACCEPTED,wire.sendAudio(audio)) }
        assertEquals(AudioSendResult.CONGESTED,wire.sendAudio(audio))
        assertTrue(socket.queued<=96_000)
        assertTrue(wire.send("response.cancel"))
        socket.queued=0
        assertTrue(wire.sendVisual("x".repeat(260_000)))
        socket.queued=100
        assertEquals(AudioSendResult.CONGESTED,wire.sendAudio(audio))
        socket.queued=0
        assertEquals(AudioSendResult.ACCEPTED,wire.sendAudio(audio))
        wire.close()
        assertEquals(AudioSendResult.REJECTED,wire.sendAudio(audio))
    }
}
