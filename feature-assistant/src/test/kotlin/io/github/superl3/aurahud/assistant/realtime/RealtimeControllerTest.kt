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
        override fun send(json: String): Boolean {
            if (closed || reject) return false
            sent.add(JSONObject(json))
            return true
        }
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
        override fun offer(itemId: String, pcm24Mono: ByteArray): Boolean {
            pending = true; count++; return true
        }
        override suspend fun stopAndPlayedMs(itemId: String): Int { pending = false; stopped++; return 5 }
        override fun hasPending(itemId: String) = pending
        override suspend fun finish() { finished++; pending = false }
    }
    private class Fixture(val scope: TestScope,
        val dispatcher: HudToolDispatcher = HudToolDispatcher { ToolOutcome("12:00", true) }) {
        var allowed = RealtimeConsent(true, true, true, false)
        val media = Media()
        val speaker = Speaker()
        val wire = Wire()
        var connections = 0
        fun now() = 10_000_000_000L + scope.testScheduler.currentTime * 1_000_000L
        val controller = RealtimeController(scope, RealtimeConnector { connections++; wire },
            media, speaker, dispatcher, { allowed }, ::now)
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
}
