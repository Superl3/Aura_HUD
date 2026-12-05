package io.github.superl3.aurahud

import io.github.superl3.aurahud.assistant.realtime.*
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.hardware.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.app.Application
import java.util.Base64

/** Real controller + production PuckRealtimePlayback. Only device sink and network
 * edges are replaced; no fake playback implementation bypasses the adapter. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], application=Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class Ri3RealtimeCompositionTest {
    private class Sink {
        var state=PlaybackState()
        var requestedEnd:PlaybackEnd?=null
        var releaseConfirmed=true
        var nullHead=false
        var acquired=0
        var released=0
        var heardBytes=0
        suspend fun play(gen:Long,frames:Flow<PlaybackPcm>,allowed:()->Boolean):PlaybackEnd {
            acquired++
            state=PlaybackState(generation=gen,playing=true,presentedSamples=0,releaseConfirmed=false)
            var result=PlaybackEnd.CANCELLED
            try {
                try {
                    frames.collect { f ->
                        check(f.generation==gen)
                        state=state.copy(writtenSamples=state.writtenSamples+f.bytes.size/2)
                        for(at in f.bytes.indices step 48) {
                            delay(1)
                            val end=if(!allowed()) PlaybackEnd.REVOKED else requestedEnd
                            if(end!=null) throw EndSignal(end)
                            val n=minOf(48,f.bytes.size-at)
                            heardBytes+=n
                            state=state.copy(presentedSamples=state.presentedSamples!!+n/2)
                        }
                    }
                    result=PlaybackEnd.COMPLETED
                } catch(e:EndSignal) { result=e.end }
                return result
            } finally {
                released++
                state=state.copy(playing=false,end=result,
                    presentedSamples=if(nullHead) null else state.presentedSamples,
                    releaseConfirmed=releaseConfirmed)
            }
        }
        private class EndSignal(val end:PlaybackEnd):RuntimeException()
    }
    private class Wire:RealtimeTransport {
        private val incoming=Channel<String>(Channel.UNLIMITED)
        override val events=incoming.receiveAsFlow()
        val sent=mutableListOf<JSONObject>()
        var closed=false
        override fun send(json:String):Boolean {
            if(closed) return false
            sent.add(JSONObject(json));return true
        }
        override fun close(){ closed=true;incoming.close() }
        fun event(type:String,vararg args:Pair<String,Any?>) {
            val obj=JSONObject().put("type",type)
            args.forEach { (k,v)->obj.put(k,v ?: JSONObject.NULL) }
            check(incoming.trySend(obj.toString()).isSuccess)
        }
        fun count(type:String)=sent.count{it.optString("type")==type}
        fun last(type:String)=sent.last{it.optString("type")==type}
    }
    private class Fixture(val scope:TestScope,mode:RealtimeMode=RealtimeMode.ASSISTANT) {
        val wire=Wire()
        val sink=Sink()
        var allowed=true
        var epochValue=17L
        val pcm=Channel<RealtimeAudioSample>(Channel.UNLIMITED)
        val dispatched=mutableListOf<String>()
        val playback=PuckRealtimePlayback(scope,sink::play,{sink.state},{allowed})
        val controller=RealtimeController(scope,RealtimeConnector{wire},object:RealtimeMedia{
            override val epoch get()=epochValue
            override fun audio()=pcm.receiveAsFlow()
            override fun visuals(source:VisualSource)=emptyFlow<VisualSample>()
        },playback,HudToolDispatcher{request->
            check(request.isCurrent());dispatched.add(request.callId);ToolOutcome("synthetic",true)
        },{RealtimeConsent(allowed,allowed,false,false)},
            {10_000_000_000L+scope.testScheduler.currentTime*1_000_000L},
            halfDuplex=true,mediaDispatcher=StandardTestDispatcher(scope.testScheduler))
        init {
            assertTrue(controller.start(mode,VisualSource.NONE));scope.runCurrent()
            wire.event("session.created");scope.runCurrent()
            wire.event("session.updated");scope.runCurrent()
        }
        fun question(id:String) {
            wire.event("input_audio_buffer.speech_started")
            wire.event("input_audio_buffer.committed","item_id" to id);scope.runCurrent()
        }
        fun created(id:String) {
            wire.event("response.created","response" to JSONObject().put("id",id));scope.runCurrent()
        }
        fun audio(response:String,item:String,bytes:Int=9600) {
            wire.event("response.output_audio.delta","response_id" to response,"item_id" to item,
                "content_index" to 0,"delta" to Base64.getEncoder().encodeToString(ByteArray(bytes){7}))
            scope.runCurrent()
        }
        fun done(id:String,status:String="completed",output:JSONArray=JSONArray()) {
            wire.event("response.done","response" to JSONObject().put("id",id).put("status",status)
                .put("output",output).put("usage",JSONObject().put("input_tokens",1).put("output_tokens",1)))
            scope.runCurrent()
        }
        fun stop() { controller.stop();scope.runCurrent() }
        fun call()=JSONArray().put(JSONObject().put("type","function_call").put("status","completed")
            .put("call_id","private").put("name","get_memos").put("arguments","{}"))
    }
    @Test fun focusLossWhileGeneratingDoesNotKillSessionAndNextTurnPlays()=runTest {
        val f=Fixture(this)
        try {
            f.question("q1");f.created("r1");f.audio("r1","a1")
            advanceTimeBy(53);runCurrent()
            f.sink.requestedEnd=PlaybackEnd.FOCUS_LOST
            advanceTimeBy(60);runCurrent()
            assertFalse(f.wire.closed)
            assertEquals(1,f.wire.count("response.cancel"))
            assertEquals(53,f.wire.last("conversation.item.truncate").getInt("audio_end_ms"))
            f.done("r1","cancelled",f.call())
            assertTrue(f.dispatched.isEmpty())
            f.sink.requestedEnd=null
            f.question("q2");f.created("r2");f.audio("r2","a2",960)
            f.done("r2");advanceTimeBy(150);runCurrent()
            assertEquals(RealtimeStatus.Phase.LISTENING,f.controller.state.value.phase)
            assertEquals(2,f.sink.acquired);assertEquals(2,f.sink.released)
            assertEquals(53*48+960,f.sink.heardBytes)
        } finally { f.stop() }
    }
    @Test fun summaryCannotBeAcceptedDuringCancelPending()=runTest {
        val f=Fixture(this,RealtimeMode.SUMMARY)
        try {
            f.question("q1")
            assertTrue(f.controller.requestSummary());runCurrent();f.created("r1")
            assertTrue(f.controller.interrupt());runCurrent()
            assertTrue(f.controller.state.value.cancelPending)
            assertFalse("summary cannot silently disappear",f.controller.requestSummary())
            f.done("r1","cancelled")
            assertFalse(f.controller.state.value.cancelPending)
            assertTrue(f.controller.requestSummary())
            assertFalse("one outstanding explicit summary",f.controller.requestSummary())
            runCurrent()
            assertEquals(2,f.wire.count("response.create"))
        } finally { f.stop() }
    }
    @Test fun repeatedInterruptDuringCancelCannotSwallowNewCommit()=runTest {
        val f=Fixture(this)
        try {
            f.question("q1");f.created("r1");f.audio("r1","a1")
            assertTrue(f.controller.interrupt());runCurrent()
            f.question("q2")
            assertFalse("no old turn to interrupt",f.controller.interrupt())
            f.done("r1","cancelled")
            assertEquals(2,f.wire.count("response.create"))
        } finally { f.stop() }
    }
    @Test fun bareInvalidRequestIsProtocolNotConfiguration()=runTest {
        val f=Fixture(this)
        try {
            f.wire.event("error","error" to JSONObject().put("type","invalid_request_error"))
            runCurrent()
            assertEquals(RealtimeIssue.PROTOCOL,f.controller.state.value.issue)
        } finally { f.stop() }
    }

    @Test fun focusLossAfterResponseDoneStopsTailAndDiscardsQueuedTools()=runTest {
        val f=Fixture(this)
        try {
            f.question("q1");f.created("r1");f.audio("r1","a1")
            f.done("r1",output=f.call())
            assertTrue(f.dispatched.isEmpty())
            advanceTimeBy(23);runCurrent()
            f.sink.requestedEnd=PlaybackEnd.FOCUS_LOST
            advanceTimeBy(90);runCurrent()
            assertFalse(f.wire.closed)
            assertEquals(RealtimeIssue.AUDIO_FOCUS_LOST,f.controller.state.value.issue)
            assertEquals(RealtimeStatus.Phase.LISTENING,f.controller.state.value.phase)
            assertFalse(f.controller.state.value.cancelPending)
            assertEquals(0,f.wire.count("response.cancel"))
            assertEquals(23,f.wire.last("conversation.item.truncate").getInt("audio_end_ms"))
            assertTrue(f.dispatched.isEmpty())
            assertTrue(f.wire.last("conversation.item.create").getJSONObject("item")
                .getString("output").contains("not executed"))
        } finally { f.stop() }
    }

    @Test fun focusDeniedAndSinkCancelledAreLocalOnlyWhenHeadAndReleaseConfirmed()=runTest {
        for((end,issue) in listOf(PlaybackEnd.FOCUS_DENIED to RealtimeIssue.AUDIO_FOCUS_DENIED,
            PlaybackEnd.CANCELLED to RealtimeIssue.CANCELLED)) {
            val f=Fixture(this)
            try {
                f.question("q1");f.created("r1")
                f.sink.requestedEnd=end
                f.audio("r1","a1")
                advanceTimeBy(101);runCurrent()
                assertFalse(f.wire.closed)
                assertEquals(issue,f.controller.state.value.issue)
                assertTrue(f.controller.state.value.cancelPending)
                assertEquals(0,f.wire.last("conversation.item.truncate").getInt("audio_end_ms"))
                assertEquals(1,f.sink.released)
                f.done("r1","cancelled")
                assertFalse(f.controller.state.value.cancelPending)
            } finally { f.stop() }
        }
    }

    @Test fun revokedSinkNeverSendsTruncateEvenIfOuterConsentSnapshotStillTrue()=runTest {
        val f=Fixture(this)
        try {
            f.question("q1");f.created("r1");f.audio("r1","a1")
            advanceTimeBy(5);runCurrent()
            f.sink.requestedEnd=PlaybackEnd.REVOKED
            advanceTimeBy(101);runCurrent()
            assertTrue(f.wire.closed)
            assertEquals(RealtimeIssue.CONSENT,f.controller.state.value.issue)
            assertEquals(0,f.wire.count("conversation.item.truncate"))
            assertEquals(0,f.wire.count("response.cancel"))
            assertEquals(1,f.sink.released)
        } finally { f.stop() }
    }

    @Test fun revokeWithUnknownHeadPreservesConsentFailureAndFinishesOnce()=runTest {
        val f=Fixture(this)
        try {
            f.question("q1");f.created("r1");f.audio("r1","a1")
            advanceTimeBy(5);runCurrent()
            f.sink.nullHead=true
            f.sink.releaseConfirmed=false
            f.allowed=false
            advanceTimeBy(101);runCurrent()
            assertTrue(f.wire.closed)
            assertEquals(RealtimeIssue.CONSENT,f.controller.state.value.issue)
            assertEquals(0,f.wire.count("conversation.item.truncate"))
            assertEquals(0,f.wire.count("response.cancel"))
            assertEquals(1,f.sink.released)
            assertFalse(f.sink.state.releaseConfirmed)
        } finally { f.stop() }
    }

    @Test fun unknownHeadOnFocusLossFailsClosedWithoutInventedTruncate()=runTest {
        val f=Fixture(this)
        try {
            f.question("q1");f.created("r1");f.audio("r1","a1")
            f.sink.nullHead=true
            f.sink.requestedEnd=PlaybackEnd.FOCUS_LOST
            advanceTimeBy(101);runCurrent()
            assertTrue(f.wire.closed)
            assertEquals(RealtimeIssue.MEDIA,f.controller.state.value.issue)
            assertEquals(0,f.wire.count("conversation.item.truncate"))
            assertEquals(1,f.sink.released)
        } finally { f.stop() }
    }

    @Test fun secondItemInSameResponseFailsClosedAndOwnerReleasesOnce()=runTest {
        val f=Fixture(this)
        try {
            f.question("q1");f.created("r1");f.audio("r1","a1")
            f.audio("r1","a2")
            assertTrue(f.wire.closed)
            assertEquals(RealtimeIssue.PROTOCOL,f.controller.state.value.issue)
            assertEquals(1,f.sink.acquired)
            assertEquals(1,f.sink.released)
        } finally { f.stop() }
    }

    @Test fun twentySecondBurstThroughControllerAndActualPlaybackAdapter()=runTest {
        val f=Fixture(this)
        try {
            f.question("q1");f.created("r1")
            val raw=Base64.getEncoder().encodeToString(ByteArray(3200){7})
            repeat(300) {
                f.wire.event("response.output_audio.delta","response_id" to "r1","item_id" to "a1",
                    "content_index" to 0,"delta" to raw)
            }
            runCurrent()
            f.done("r1",output=f.call())
            assertEquals(960000L,f.controller.state.value.receivedAudioBytes)
            assertTrue(f.dispatched.isEmpty())
            advanceTimeBy(19999);runCurrent()
            assertTrue(f.dispatched.isEmpty())
            advanceTimeBy(102);runCurrent()
            assertEquals(960000,f.sink.heardBytes)
            assertEquals(listOf("private"),f.dispatched)
            assertEquals(1,f.sink.released)
            assertEquals(2,f.wire.count("response.create"))
        } finally { f.stop() }
    }

    @Test fun newerCommitSupersedesQueuedQuestionWithExplicitDropCount()=runTest {
        val f=Fixture(this)
        try {
            f.question("q1");f.created("r1")
            f.question("q2")
            assertTrue(f.controller.state.value.cancelPending)
            f.question("q3")
            assertEquals(1,f.controller.state.value.droppedRequests)
            f.done("r1","cancelled")
            assertEquals(2,f.wire.count("response.create"))
        } finally { f.stop() }
    }

    @Test fun manualInterruptAfterSinkRevokedCannotSendEvenBeforeNextTick()=runTest {
        val f=Fixture(this)
        try {
            f.question("q1");f.created("r1");f.audio("r1","a1")
            f.sink.requestedEnd=PlaybackEnd.REVOKED
            advanceTimeBy(2);runCurrent()
            assertEquals(1,f.sink.released)
            assertTrue(f.controller.interrupt())
            runCurrent()
            assertTrue(f.wire.closed)
            assertEquals(RealtimeIssue.CONSENT,f.controller.state.value.issue)
            assertEquals(0,f.wire.count("response.cancel"))
            assertEquals(0,f.wire.count("conversation.item.truncate"))
        } finally { f.stop() }
    }
}
