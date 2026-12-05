package io.github.superl3.aurahud.assistant.realtime

import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

@OptIn(ExperimentalCoroutinesApi::class)
class RealtimeControllerTest {
    private class Wire : RealtimeTransport {
        private val input = Channel<String>(Channel.UNLIMITED)
        override val events = input.receiveAsFlow()
        val sent = mutableListOf<JSONObject>()
        var closed = false
        var reject = false
        var rejectVisual = false
        override fun send(json: String): Boolean {
            if (closed || reject) return false
            sent.add(JSONObject(json))
            return true
        }
        override fun sendVisual(json:String)=!rejectVisual && send(json)
        fun event(type: String, vararg args: Pair<String, Any?>) {
            check(input.trySend(RealtimeGa.event(type, *args).toString()).isSuccess)
        }
        fun count(type: String) = sent.count { it.optString("type") == type }
        fun last(type: String) = sent.last { it.optString("type") == type }
        override fun close() { closed = true; input.close() }
    }
    private class Media : RealtimeMedia {
        override var epoch = 17L
        val pcm = Channel<RealtimeAudioSample>(Channel.UNLIMITED)
        val image = Channel<VisualSample>(Channel.UNLIMITED)
        var audioCalls = 0
        var imageCalls = 0
        override fun audio() = pcm.receiveAsFlow().also { audioCalls++ }
        override fun visuals(source: VisualSource) = image.receiveAsFlow().also { imageCalls++ }
    }
    private class Speaker : RealtimePlayback {
        var pending = false
        var count = 0
        var stopped = 0
        var finished = 0
        var totalBytes=0L
        var completed=0
        override fun offer(itemId: String, pcm24Mono: ByteArray): Boolean {
            pending = true; count++; totalBytes+=pcm24Mono.size; return true
        }
        override suspend fun stopAndPlayedMs(itemId: String): Int { pending = false; stopped++; return 5 }
        override fun complete(itemId:String) { completed++ }
        override fun hasPending(itemId: String) = pending
        override suspend fun finish() { finished++; pending = false }
    }
    private class Fixture(val scope: TestScope,
        val dispatcher: HudToolDispatcher = HudToolDispatcher { ToolOutcome("12:00", true) },
        halfDuplex:Boolean=false) {
        var allowed = RealtimeConsent(true, true, true, false)
        val media = Media()
        val speaker = Speaker()
        val wire = Wire()
        var connections = 0
        fun now() = 10_000_000_000L + scope.testScheduler.currentTime * 1_000_000L
        val controller = RealtimeController(scope, RealtimeConnector { connections++; wire },
            media, speaker, dispatcher, { allowed }, ::now,
            halfDuplex=halfDuplex, mediaDispatcher=StandardTestDispatcher(scope.testScheduler))
        fun start(source: VisualSource = VisualSource.REAL_CAMERA, mode: RealtimeMode = RealtimeMode.ASSISTANT) {
            assertTrue(controller.start(mode, source))
            scope.runCurrent()
            wire.event("session.created")
            scope.runCurrent()
            assertEquals(1, wire.count("session.update"))
            assertEquals(0, media.audioCalls)
            wire.event("session.updated")
            scope.runCurrent()
            assertEquals(1, media.audioCalls)
            scope.advanceTimeBy(20)
            scope.runCurrent()
        }
        fun stop() { controller.stop(); scope.runCurrent() }
        fun frame(timestamp: Long = now() - 10_000_000, epoch: Long = media.epoch,
            source: VisualSource = VisualSource.REAL_CAMERA, origin: DataOrigin = DataOrigin.DEVICE) =
            VisualSample(source, epoch, timestamp, 320, 240,
                byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte()), ByteArray(64), origin)
        fun question(id: String) {
            wire.event("input_audio_buffer.speech_started")
            wire.event("input_audio_buffer.committed", "item_id" to id)
            scope.runCurrent()
        }
        fun created(id: String) {
            wire.event("response.created", "response" to RealtimeGa.obj("id" to id))
            scope.runCurrent()
        }
        fun audio(id: String, item: String) {
            wire.event("response.output_audio.delta", "response_id" to id, "item_id" to item,
                "content_index" to 0, "delta" to Base64.getEncoder().encodeToString(ByteArray(960)))
            scope.runCurrent()
        }
        fun done(id: String, status: String = "completed", output: JSONArray = JSONArray()) {
            wire.event("response.done", "response" to RealtimeGa.obj("id" to id, "status" to status,
                "output" to output, "usage" to RealtimeGa.obj("input_tokens" to 5, "output_tokens" to 5)))
            scope.runCurrent()
        }
    }

    @Test fun separateConsentAndNoCaptureBeforeReady() = runTest {
        val f = Fixture(this)
        assertFalse(f.controller.start(RealtimeMode.ASSISTANT, VisualSource.APPROVED_SCREEN))
        assertEquals(RealtimeIssue.CONSENT, f.controller.state.value.issue)
        assertEquals(0, f.connections)
        f.start()
        f.allowed = f.allowed.copy(cameraUpload = false)
        advanceTimeBy(101)
        runCurrent()
        assertEquals(RealtimeIssue.CONSENT, f.controller.state.value.issue)
        assertTrue(f.wire.closed)
        assertEquals(1, f.speaker.finished)
    }

    @Test fun pcmAndFreshImageAndDeletion() = runTest {
        val f = Fixture(this)
        f.start()
        f.media.pcm.send(RealtimeAudioSample(f.media.epoch, AudioFrame(ByteArray(640), 16000, 1, f.now()-1, DataOrigin.DEVICE)))
        f.media.image.send(f.frame())
        runCurrent()
        assertEquals(960, Base64.getDecoder().decode(f.wire.last("input_audio_buffer.append").getString("audio")).size)
        f.question("q1")
        val content = f.wire.last("conversation.item.create").getJSONObject("item").getJSONArray("content")
        assertEquals("input_image", content.getJSONObject(1).getString("type"))
        assertEquals(1, f.controller.state.value.images)
        f.created("r1")
        f.done("r1")
        assertEquals(1, f.wire.count("conversation.item.delete"))
        f.question("q2")
        assertEquals(1, f.wire.last("conversation.item.create").getJSONObject("item").getJSONArray("content").length())
        assertEquals(1, f.controller.state.value.images)
        f.stop()
    }

    @Test fun staleWrongSourceMockAndEpochNeverSelected() = runTest {
        val policy = FramePolicy(2)
        val f = Fixture(this)
        listOf(f.frame(f.now()-1_000_000_001L), f.frame(epoch = 18),
            f.frame(source = VisualSource.APPROVED_SCREEN), f.frame(origin = DataOrigin.MOCK),
            f.frame(f.now()+1)).forEach {
            policy.offer(it, VisualSource.REAL_CAMERA, 17, f.now())
            assertNull(policy.takeForQuestion(f.now()))
        }
        policy.offer(f.frame(), VisualSource.REAL_CAMERA, 17, f.now())
        assertNotNull(policy.takeForQuestion(f.now()))
        assertNull(policy.takeForQuestion(f.now()))
    }

    @Test fun bargeInStopsTruncatesAndIgnoresOldResponse() = runTest {
        val f = Fixture(this)
        f.start(VisualSource.NONE)
        f.question("q1")
        f.created("r1")
        f.audio("r1", "a1")
        assertEquals(1, f.speaker.count)
        f.wire.event("response.output_audio_transcript.delta", "response_id" to "r1", "delta" to "answer")
        runCurrent()
        assertEquals("answer", f.controller.state.value.caption)
        f.wire.event("input_audio_buffer.speech_started")
        runCurrent()
        assertEquals(1, f.speaker.stopped)
        assertEquals(1, f.wire.count("response.cancel"))
        assertEquals(5, f.wire.last("conversation.item.truncate").getInt("audio_end_ms"))
        f.audio("r1", "a1")
        assertEquals(1, f.speaker.count)
        f.wire.event("input_audio_buffer.committed", "item_id" to "q2")
        runCurrent()
        assertEquals(1, f.wire.count("response.create"))
        f.done("r1", "cancelled")
        assertEquals(2, f.wire.count("response.create"))
        f.created("r2")
        f.audio("r1", "a1")
        assertEquals(1, f.speaker.count)
        f.audio("r2", "a2")
        assertEquals(2, f.speaker.count)
        f.stop()
    }

    @Test fun toolsAreAllowlistedAndPrivateOutputDenied() = runTest {
        val requests = mutableListOf<HudToolRequest>()
        val f = Fixture(this, HudToolDispatcher { requests.add(it); ToolOutcome("PRIVATE", false) })
        f.start(VisualSource.NONE)
        f.question("q1")
        f.created("r1")
        fun call(id: String, name: String, args: String) = RealtimeGa.obj(
            "type" to "function_call", "status" to "completed", "call_id" to id,
            "name" to name, "arguments" to args)
        f.done("r1", output = JSONArray()
            .put(call("a", "get_notifications", "{}"))
            .put(call("b", "start_recording", """{"force":true}"""))
            .put(call("c", "android_shell", "{}")))
        assertEquals(listOf(HudTool.NOTIFICATIONS), requests.map { it.tool })
        assertTrue(requests.single().tool.externalResultApproval)
        assertFalse(f.wire.sent.any { it.toString().contains("PRIVATE") })
        assertEquals(2, f.wire.count("response.create"))
        f.stop()
    }

    @Test fun interruptionCancelsToolAndDoesNotReplayResult() = runTest {
        var cancelled = false
        var permit: HudToolRequest? = null
        val f = Fixture(this, HudToolDispatcher {
            permit = it
            assertTrue(it.isCurrent())
            try { awaitCancellation() } finally { cancelled = true }
        })
        f.start(VisualSource.NONE)
        f.question("q1")
        f.created("r1")
        f.done("r1", output = JSONArray().put(RealtimeGa.obj(
            "type" to "function_call", "status" to "completed", "call_id" to "a",
            "name" to "write_memo", "arguments" to """{"text":"synthetic"}""")))
        f.wire.event("input_audio_buffer.speech_started")
        runCurrent()
        assertTrue(cancelled)
        assertFalse(permit!!.isCurrent())
        assertEquals(1, f.wire.count("response.create"))
        assertTrue(f.wire.last("conversation.item.create").toString().contains("Interrupted"))
        f.stop()
    }

    @Test fun authRateAndBackpressureStopWithoutAutoReconnect() = runTest {
        val f = Fixture(this)
        f.start(VisualSource.NONE)
        f.wire.event("error", "error" to RealtimeGa.obj("code" to "rate_limit_exceeded"))
        runCurrent()
        assertEquals(RealtimeIssue.RATE_LIMIT, f.controller.state.value.issue)
        assertTrue(f.wire.closed)
        assertEquals(1, f.connections)
        val g = Fixture(this)
        g.start(VisualSource.NONE)
        g.wire.reject = true
        g.media.pcm.send(RealtimeAudioSample(g.media.epoch, AudioFrame(ByteArray(640), 16000, 1, g.now()-1, DataOrigin.DEVICE)))
        runCurrent()
        assertEquals(RealtimeIssue.BACKPRESSURE, g.controller.state.value.issue)
        assertTrue(g.wire.closed)
    }

    @Test fun mediaEpochChangeAndMockAudioStop() = runTest {
        val f = Fixture(this)
        f.start(VisualSource.NONE)
        f.media.epoch++
        advanceTimeBy(101)
        runCurrent()
        assertEquals(RealtimeIssue.MEDIA, f.controller.state.value.issue)
        val g = Fixture(this)
        g.start(VisualSource.NONE)
        g.media.pcm.send(RealtimeAudioSample(g.media.epoch, AudioFrame(ByteArray(640), 16000, 1, g.now()-1, DataOrigin.MOCK)))
        runCurrent()
        assertEquals(RealtimeIssue.MEDIA, g.controller.state.value.issue)
        assertEquals(0, g.wire.count("input_audio_buffer.append"))
    }
    @Test fun summaryRequiresExplicitRequestAndTranslationHasNoTools() = runTest {
        val f = Fixture(this)
        f.start(VisualSource.NONE, RealtimeMode.SUMMARY)
        f.question("q1")
        f.question("q2")
        assertEquals(0, f.wire.count("response.create"))
        assertTrue(f.controller.requestSummary())
        runCurrent()
        assertEquals(1, f.wire.count("response.create"))
        f.stop()
        val g = Fixture(this)
        assertFalse(g.controller.start(RealtimeMode.TRANSLATE_KO_EN, VisualSource.REAL_CAMERA))
        g.start(VisualSource.NONE, RealtimeMode.TRANSLATE_KO_EN)
        val config = g.wire.last("session.update").getJSONObject("session")
        assertEquals(0, config.getJSONArray("tools").length())
        assertEquals("none", config.getString("tool_choice"))
        g.stop()
    }

    @Test fun queuedPreviousEpochOrPreReadyPcmNeverUploads() = runTest {
        val f = Fixture(this)
        f.start(VisualSource.NONE)
        f.media.pcm.send(RealtimeAudioSample(f.media.epoch - 1,
            AudioFrame(ByteArray(640), 16000, 1, f.now()-1, DataOrigin.DEVICE)))
        runCurrent()
        assertEquals(RealtimeIssue.MEDIA, f.controller.state.value.issue)
        assertEquals(0, f.wire.count("input_audio_buffer.append"))
        val g = Fixture(this)
        g.start(VisualSource.NONE)
        g.media.pcm.send(RealtimeAudioSample(g.media.epoch,
            AudioFrame(ByteArray(640), 16000, 1, g.now()-30_000_000, DataOrigin.DEVICE)))
        runCurrent()
        assertEquals(RealtimeIssue.MEDIA, g.controller.state.value.issue)
        assertEquals(0, g.wire.count("input_audio_buffer.append"))
    }

    @Test fun summaryTwentyFiveCommitsWithoutAutomaticResponses() = runTest {
        val f=Fixture(this)
        f.start(VisualSource.NONE, RealtimeMode.SUMMARY)
        repeat(25) { f.question("q$it") }
        assertEquals(RealtimeStatus.Phase.LISTENING, f.controller.state.value.phase)
        assertEquals(0,f.wire.count("response.create"))
        assertTrue(f.controller.requestSummary())
        runCurrent()
        assertEquals(1,f.wire.count("response.create"))
        f.stop()
    }

    @Test fun wireBurstAndFastTwentySecondsAudioPreserveOrderAndBytes() = runTest {
        val f=Fixture(this)
        f.start(VisualSource.NONE)
        f.question("q")
        f.created("r")
        val raw=Base64.getEncoder().encodeToString(ByteArray(3200) { (it%127).toByte() })
        // 300 deltas without allowing the controller to run = exactly 20s.
        repeat(300) {
            f.wire.event("response.output_audio.delta","response_id" to "r","item_id" to "a",
                "content_index" to 0,"delta" to raw)
        }
        f.wire.event("response.done","response" to RealtimeGa.obj("id" to "r","status" to "completed",
            "usage" to RealtimeGa.obj("input_tokens" to 20,"output_tokens" to 20)))
        runCurrent()
        assertEquals(960000L,f.speaker.totalBytes)
        assertEquals(960000L,f.controller.state.value.receivedAudioBytes)
        assertEquals(300,f.speaker.count)
        assertEquals(1,f.speaker.completed)
        assertNull(f.controller.state.value.issue)
        f.speaker.pending=false
        advanceTimeBy(101);runCurrent()
        assertEquals(RealtimeStatus.Phase.LISTENING,f.controller.state.value.phase)
        f.stop()
    }

    @Test fun fastWireBurstInterruptHasPriorityAndLateCallNeverExecutes() = runTest {
        var calls=0
        val f=Fixture(this,HudToolDispatcher { calls++; ToolOutcome("private",false) })
        f.start(VisualSource.NONE)
        f.question("q")
        f.created("r")
        f.audio("r","a")
        repeat(300) {
            f.wire.event("response.output_audio_transcript.delta","response_id" to "r","delta" to "x")
        }
        assertTrue(f.controller.interrupt())
        val late=RealtimeGa.obj("type" to "function_call","status" to "completed","call_id" to "late",
            "name" to "get_memos","arguments" to "{}")
        f.wire.event("response.done","response" to RealtimeGa.obj("id" to "r","status" to "cancelled",
            "output" to JSONArray().put(late),"usage" to null))
        runCurrent()
        assertEquals(1,f.wire.count("response.cancel"))
        assertEquals(5,f.wire.last("conversation.item.truncate").getInt("audio_end_ms"))
        assertEquals(0,calls)
        assertTrue(f.wire.last("conversation.item.create").toString().contains("not executed"))
        assertEquals(1,f.controller.state.value.unknownUsageTurns)
        assertEquals(1,f.wire.count("response.create"))
        // Correlated cancel-not-active can arrive after done.
        val cancelId=f.wire.last("response.cancel").getString("event_id")
        f.wire.event("error","error" to RealtimeGa.obj("code" to "response_cancel_not_active","event_id" to cancelId))
        runCurrent()
        assertEquals(RealtimeStatus.Phase.LISTENING,f.controller.state.value.phase)
        f.stop()
    }

    @Test fun audioBeforeToolApprovalMustDrainAndInterruptInvalidatesUnstartedCalls() = runTest {
        val calls=mutableListOf<String>()
        val f=Fixture(this,HudToolDispatcher { calls.add(it.callId); ToolOutcome("synthetic",true) })
        f.start(VisualSource.NONE)
        f.question("q")
        f.created("r")
        f.audio("r","a")
        val out=JSONArray().put(RealtimeGa.obj("type" to "function_call","status" to "completed",
            "call_id" to "first","name" to "get_time","arguments" to "{}"))
            .put(RealtimeGa.obj("type" to "function_call","status" to "completed",
                "call_id" to "second","name" to "get_battery","arguments" to "{}"))
        f.done("r",output=out)
        assertTrue(calls.isEmpty())
        assertTrue(f.controller.interrupt())
        runCurrent()
        assertTrue(calls.isEmpty())
        val results=f.wire.sent.filter { it.optString("type")=="conversation.item.create" }
        assertEquals(2,results.size)
        assertTrue(results.all { it.toString().contains("not executed") })
        f.stop()
    }

    @Test fun incompleteAndRateLimitedTurnsDoNotKillSessionOrRetry() = runTest {
        val f=Fixture(this)
        f.start(VisualSource.NONE)
        f.question("q1");f.created("r1")
        f.wire.event("response.done","response" to RealtimeGa.obj("id" to "r1","status" to "incomplete",
            "status_details" to RealtimeGa.obj("reason" to "max_output_tokens"),"usage" to null))
        runCurrent()
        assertEquals(RealtimeIssue.LIMIT,f.controller.state.value.issue)
        assertEquals(RealtimeStatus.Phase.LISTENING,f.controller.state.value.phase)
        assertEquals(1,f.wire.count("response.create"))
        f.question("q2");f.created("r2")
        f.wire.event("response.done","response" to RealtimeGa.obj("id" to "r2","status" to "failed",
            "status_details" to RealtimeGa.obj("error" to RealtimeGa.obj("code" to "rate_limit_exceeded")),
            "usage" to RealtimeGa.obj("input_tokens" to 1,"output_tokens" to null)))
        runCurrent()
        assertEquals(RealtimeIssue.RATE_LIMIT,f.controller.state.value.issue)
        assertEquals(RealtimeStatus.Phase.LISTENING,f.controller.state.value.phase)
        assertEquals(2,f.controller.state.value.unknownUsageTurns)
        assertEquals(2,f.wire.count("response.create"))
        f.question("q3")
        assertEquals(3,f.wire.count("response.create"))
        assertNull(f.controller.state.value.issue)
        f.stop()
    }

    @Test fun gapAndStaleAudioAreCountedNotFabricatedAndImageCongestionDegrades() = runTest {
        val f=Fixture(this)
        f.start()
        fun frame(ts:Long,gap:Long=0)=RealtimeAudioSample(f.media.epoch,
            AudioFrame(ByteArray(640),16000,1,ts,DataOrigin.DEVICE),gap)
        f.media.pcm.send(frame(f.now()-1))
        runCurrent()
        advanceTimeBy(20);runCurrent()
        f.media.pcm.send(frame(f.now()-1))
        runCurrent()
        advanceTimeBy(40);runCurrent()
        f.media.pcm.send(frame(f.now()-1,1))
        runCurrent()
        assertEquals(2880L,f.controller.state.value.sentAudioBytes)
        assertEquals(1L,f.controller.state.value.missingAudioFrames)
        advanceTimeBy(300);runCurrent()
        f.media.pcm.send(frame(f.now()-260_000_000))
        runCurrent()
        assertEquals(2L,f.controller.state.value.missingAudioFrames)
        assertEquals(3,f.wire.count("input_audio_buffer.append"))
        f.media.image.send(f.frame())
        f.wire.rejectVisual=true
        runCurrent()
        f.question("q1")
        assertEquals(0,f.controller.state.value.images)
        assertEquals(1,f.controller.state.value.skippedImages)
        assertEquals(1,f.wire.last("conversation.item.create").getJSONObject("item").getJSONArray("content").length())
        f.created("r1");f.done("r1")
        f.wire.rejectVisual=false
        f.question("q2")
        assertEquals(0,f.controller.state.value.images) // never replay skipped JPEG
        f.stop()
    }

    @Test fun interruptBeforeCreatedTruncatesFirstLateAudioToZero()=runTest {
        val f=Fixture(this)
        f.start(VisualSource.NONE)
        f.question("q")
        assertTrue(f.controller.interrupt())
        runCurrent()
        assertEquals(1,f.wire.count("response.cancel"))
        f.created("r")
        f.audio("r","late_audio")
        assertEquals(0,f.speaker.count)
        f.done("r","cancelled")
        assertEquals("late_audio",f.wire.last("conversation.item.truncate").getString("item_id"))
        assertEquals(0,f.wire.last("conversation.item.truncate").getInt("audio_end_ms"))
        assertEquals(RealtimeStatus.Phase.LISTENING,f.controller.state.value.phase)
        f.stop()
    }

    @Test fun queuedToolsRunInOrderOnlyAfterActualDrain()=runTest {
        val calls=mutableListOf<String>()
        lateinit var f:Fixture
        f=Fixture(this,HudToolDispatcher { request ->
            assertTrue(request.isCurrent())
            // RM reads this before presenting a sensitive tool preview.
            assertEquals(RealtimeStatus.Phase.THINKING, f.controller.state.value.phase)
            assertFalse(f.speaker.pending)
            calls.add(request.callId)
            ToolOutcome("synthetic",true)
        })
        f.start(VisualSource.NONE)
        f.question("q");f.created("r");f.audio("r","a")
        val out=JSONArray().put(RealtimeGa.obj("type" to "function_call","status" to "completed",
            "call_id" to "first","name" to "get_time","arguments" to "{}"))
            .put(RealtimeGa.obj("type" to "function_call","status" to "completed",
                "call_id" to "second","name" to "get_battery","arguments" to "{}"))
        f.done("r",output=out)
        assertEquals(emptyList<String>(),calls)
        assertEquals(1,f.wire.count("response.create"))
        f.speaker.pending=false
        advanceTimeBy(101);runCurrent()
        assertEquals(listOf("first","second"),calls)
        val results=f.wire.sent.filter { it.optString("type")=="conversation.item.create" }
        assertEquals(listOf("first","second"),results.map{it.getJSONObject("item").getString("call_id")})
        assertEquals(2,f.wire.count("response.create"))
        f.stop()
    }

    @Test fun halfDuplexOmissionIsNotLossAndBufferedEchoCannotEscapeAfterDrain()=runTest {
        val f=Fixture(this,halfDuplex=true)
        f.start(VisualSource.NONE)
        f.question("q");f.created("r");f.audio("r","a")
        fun pcm(ts:Long)=RealtimeAudioSample(f.media.epoch,
            AudioFrame(ByteArray(640),16000,1,ts,DataOrigin.DEVICE))
        f.media.pcm.send(pcm(f.now()-1));runCurrent()
        assertEquals(0,f.wire.count("input_audio_buffer.append"))
        f.done("r")
        f.speaker.pending=false
        val beforeDrain=f.now()
        advanceTimeBy(101);runCurrent()
        f.media.pcm.send(pcm(beforeDrain));runCurrent()
        advanceTimeBy(20);runCurrent()
        f.media.pcm.send(pcm(f.now()-1));runCurrent()
        assertEquals(1,f.wire.count("input_audio_buffer.append"))
        assertEquals(2L,f.controller.state.value.omittedAudioFrames)
        assertEquals(0L,f.controller.state.value.missingAudioFrames)
        f.stop()
    }

    @Test fun revokedConsentInvalidatesQueuedToolAndPrivateResult()=runTest {
        var called=0
        val f=Fixture(this,HudToolDispatcher { called++; ToolOutcome("PRIVATE",true) })
        f.start(VisualSource.NONE)
        f.question("q");f.created("r");f.audio("r","a")
        f.done("r",output=JSONArray().put(RealtimeGa.obj("type" to "function_call","status" to "completed",
            "call_id" to "private","name" to "get_memos","arguments" to "{}")))
        assertEquals(0,called)
        f.allowed=f.allowed.copy(micUpload=false)
        f.speaker.pending=false
        advanceTimeBy(101);runCurrent()
        assertEquals(0,called)
        assertEquals(RealtimeIssue.CONSENT,f.controller.state.value.issue)
        assertFalse(f.wire.sent.any{it.toString().contains("PRIVATE")})
        assertTrue(f.wire.closed)
    }
}
