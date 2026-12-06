package io.github.superl3.aurahud

import io.github.superl3.aurahud.assistant.realtime.*
import io.github.superl3.aurahud.hardware.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Exercises the exact app adapter instantiated by M3, substituting only the
 * Android AudioTrack sink/clock and shared camera/PCM device ingress. */
@OptIn(ExperimentalCoroutinesApi::class)
class PuckRealtimePortsTest {
    private class SlowSink {
        val heard=ByteArrayOutputStream()
        var state=PlaybackState()
        var releases=0
        suspend fun play(gen:Long,frames:Flow<PlaybackPcm>,allowed:()->Boolean):PlaybackEnd {
            state=PlaybackState(generation=gen,playing=true,presentedSamples=0,releaseConfirmed=false)
            try {
                frames.collect { f ->
                    check(f.generation==gen && f.bytes.size<=9600 && allowed())
                    // Simulate an AudioTrack that advances by 1ms/24 samples.
                    // Written bytes may be much farther ahead than presented.
                    state=state.copy(writtenSamples=state.writtenSamples+f.bytes.size/2)
                    for(at in f.bytes.indices step 48) {
                        delay(1)
                        check(allowed())
                        val end=minOf(at+48,f.bytes.size)
                        heard.write(f.bytes,at,end-at)
                        state=state.copy(presentedSamples=heard.size().toLong()/2)
                    }
                }
                return PlaybackEnd.COMPLETED
            } finally {
                releases++
                state=state.copy(playing=false,releaseConfirmed=true)
            }
        }
    }

    @Test fun twentySecondsFastDeltasDrainExactlyAndKeepOwner()=runTest {
        val sink=SlowSink()
        val playback=PuckRealtimePlayback(this,sink::play,{sink.state},{true})
        val expected=ByteArray(960000){ (it%251).toByte() }
        // 1,000 20ms deltas arrive without a single sink scheduling turn.
        for(i in expected.indices step 960)
            assertTrue("offer at $i",playback.offer("a",expected.copyOfRange(i,i+960)))
        playback.complete("a")
        assertTrue(playback.hasPending("a"))
        assertFalse(playback.offer("overlap",ByteArray(960)))
        runCurrent()
        advanceTimeBy(19999);runCurrent()
        assertTrue(playback.hasPending("a"))
        advanceTimeBy(2);runCurrent()
        assertFalse(playback.hasPending("a"))
        assertArrayEquals(expected,sink.heard.toByteArray())
        assertEquals(20000,playback.stopAndPlayedMs("a"))
        assertEquals(1,sink.releases)
    }

    @Test fun interruptionReturnsPresentedNotWrittenAndDropsTail()=runTest {
        val sink=SlowSink()
        val playback=PuckRealtimePlayback(this,sink::play,{sink.state},{true})
        repeat(300){ assertTrue(playback.offer("a",ByteArray(3200){1})) }
        playback.complete("a")
        runCurrent()
        advanceTimeBy(53);runCurrent()
        assertTrue(sink.state.writtenSamples>sink.state.presentedSamples!!)
        assertEquals(53,playback.stopAndPlayedMs("a"))
        assertEquals(1,sink.releases)
        advanceTimeBy(500);runCurrent()
        assertEquals(53*48,sink.heard.size())
        assertFalse(playback.hasPending("a"))
    }

    @Test fun byteBudgetAtomicRejectAndNoPartialDelta()=runTest {
        val sink=SlowSink()
        val playback=PuckRealtimePlayback(this,sink::play,{sink.state},{true},maxBytes=9600)
        val original=ByteArray(9580){7}
        assertTrue(playback.offer("a",original))
        assertFalse(playback.offer("a",ByteArray(22){9}))
        assertTrue(playback.offer("a",ByteArray(20){8}))
        playback.complete("a")
        advanceTimeBy(201);runCurrent()
        assertArrayEquals(original+ByteArray(20){8},sink.heard.toByteArray())
        playback.finish()
    }

    @Test fun cancelBeforeSinkStartsCannotInventPresentedTime()=runTest {
        val sink=SlowSink()
        val playback=PuckRealtimePlayback(this,sink::play,{sink.state},{true})
        assertTrue(playback.offer("a",ByteArray(960)))
        assertEquals(0,playback.stopAndPlayedMs("a"))
        assertEquals(0,sink.releases)
        assertEquals(0,sink.heard.size())
    }

    @Test fun unknownOrUnreleasedPlaybackHeadFailsClosed()=runTest {
        val sink=SlowSink()
        val playback=PuckRealtimePlayback(this,sink::play,{sink.state.copy(presentedSamples=null)},{true})
        assertTrue(playback.offer("a",ByteArray(960)))
        runCurrent()
        try {
            playback.stopAndPlayedMs("a")
            fail("missing presented head must never invent duration")
        } catch(e:RealtimeFailure) { assertEquals(RealtimeIssue.MEDIA,e.issue) }
        assertEquals(1,sink.releases)
    }

    @Test fun adapterReportsGapAndRejectsWrongGrantAndEpochAfterStall()=runTest {
        val bus=Channel<MediaPcm>(12)
        var generation=17L
        var approved=true
        val adapter=PuckRealtimeMedia({generation},31,false,{bus.receiveAsFlow()},{emptyFlow()},
            {true},{true},{approved},StandardTestDispatcher(testScheduler))
        val seen=mutableListOf<RealtimeAudioSample>()
        val job=launch {
            adapter.audio().collect { sample -> seen.add(sample); if(seen.size==1) delay(60) }
        }
        fun sample(seq:Long,gen:Long=17,grant:Long=31)=MediaPcm(gen,grant,seq,seq*20_000_000,
            16000,1,ByteArray(640){seq.toByte()})
        runCurrent()
        bus.send(sample(1));runCurrent()
        bus.send(sample(2));bus.send(sample(3,grant=30));bus.send(sample(4));bus.send(sample(5,gen=16))
        advanceTimeBy(61);runCurrent()
        assertEquals(listOf(1,2,4),seen.map{it.frame.pcm[0].toInt()})
        assertEquals(listOf(0L,0L,1L),seen.map{it.missingFrames})
        approved=false
        bus.send(sample(6));runCurrent()
        assertEquals(-1L,adapter.epoch)
        assertEquals(3,seen.size)
        generation=18
        job.cancelAndJoin()
    }

    @Test fun actualApprovedTransportGatesVisualAndRequiredSendOnRevocation() {
        var approved=true
        var closed=false
        val sent=mutableListOf<String>()
        val wire=object:RealtimeTransport {
            override val events=emptyFlow<String>()
            override fun send(json:String):Boolean { sent.add("required:$json");return true }
            override fun sendVisual(json:String):Boolean { sent.add("image:$json");return true }
            override fun sendAudio(json:String):AudioSendResult { sent.add("pcm:$json");return AudioSendResult.ACCEPTED }
            override fun close(){ closed=true }
        }
        val transport=ApprovedRealtimeTransport(wire,{approved},wire::close)
        assertTrue(transport.send("pcm"))
        assertTrue(transport.sendVisual("image"))
        assertEquals(AudioSendResult.ACCEPTED,transport.sendAudio("live"))
        approved=false
        assertFalse(transport.send("stale_pcm"))
        assertFalse(transport.sendVisual("stale_image"))
        assertEquals(AudioSendResult.REJECTED,transport.sendAudio("stale_audio"))
        assertEquals(listOf("required:pcm","image:image","pcm:live"),sent)
        transport.close()
        assertTrue(closed)
    }
}
