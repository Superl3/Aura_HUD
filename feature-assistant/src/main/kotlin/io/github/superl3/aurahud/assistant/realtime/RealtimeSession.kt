package io.github.superl3.aurahud.assistant.realtime

import io.github.superl3.aurahud.contract.AudioFrame
import io.github.superl3.aurahud.contract.DataOrigin
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.util.Base64

/** P owns capture/leases and playback/focus/AEC. I never opens Android devices. */
data class RealtimeAudioSample(val mediaEpoch: Long, val frame: AudioFrame)

interface RealtimeMedia {
    val epoch: Long
    fun audio(): Flow<RealtimeAudioSample>
    fun visuals(source: VisualSource): Flow<VisualSample>
}

/** Nonblocking bounded sink. Return false rather than queue unbounded audio.
 * stopAndPlayedMs atomically drops queued audio and returns actually played time
 * for this item. finish() releases the AI-owned output lease, not recording. */
interface RealtimePlayback {
    fun offer(itemId: String, pcm24Mono: ByteArray): Boolean
    suspend fun stopAndPlayedMs(itemId: String): Int
    fun complete(itemId: String) = Unit
    /** True while any samples of this item remain queued or audible. */
    fun hasPending(itemId: String): Boolean
    suspend fun finish()
}

/** New connection per explicit start. send must fail if transport cannot accept now. */
interface RealtimeTransport : AutoCloseable {
    val events: Flow<String>
    fun send(json: String): Boolean
    override fun close()
}
fun interface RealtimeConnector { suspend fun connect(): RealtimeTransport }

data class ToolOutcome(val text: String, val permittedForExternalReturn: Boolean)
fun interface HudToolDispatcher {
    /** M3 validates explicit action approval and generation at commit time.
     * Result of a private query must carry separate external-return approval. */
    suspend fun dispatch(request: HudToolRequest): ToolOutcome
}
data class RealtimeStatus(
    val generation: Long = 0, val phase: Phase = Phase.IDLE,
    val source: VisualSource = VisualSource.NONE, val caption: String = "",
    val images: Int = 0, val sentAudioBytes: Long = 0, val receivedAudioBytes: Long = 0,
    val estimatedMicroDollars: Long = 0, val issue: RealtimeIssue? = null,
    val lastMediaAcceptedNanos:Long?=null
) {
    enum class Phase { IDLE, CONNECTING, LISTENING, THINKING, SPEAKING, STOPPED, FAILED }
}

class RealtimeFailure(val issue: RealtimeIssue) : IllegalStateException(issue.name)

/** One controller on M's main scope. start/stop are main-confined; all wire/state
 * mutation is serialized in runSession. Media producers must transfer owned copies.
 * No reconnect or payload replay without a new explicit start and fresh consent. */
class RealtimeController(
    private val scope: CoroutineScope,
    private val connector: RealtimeConnector,
    private val media: RealtimeMedia,
    private val playback: RealtimePlayback,
    private val tools: HudToolDispatcher,
    private val consentNow: () -> RealtimeConsent,
    private val nowNanos: () -> Long,
    private val limits: RealtimeLimits = RealtimeLimits(),
    private val halfDuplex: Boolean = false
) {
    private val mutable = MutableStateFlow(RealtimeStatus())
    val state: StateFlow<RealtimeStatus> = mutable.asStateFlow()
    private var generation = 0L
    private var operation: Job? = null
    private var currentMode: RealtimeMode? = null
    private var inputs: Channel<Signal>? = null
    private sealed interface Signal {
        data class Wire(val text: String) : Signal
        data class Audio(val sample: RealtimeAudioSample) : Signal
        data class Tool(val turn: Long, val requests: List<Pair<String, ToolOutcome>>) : Signal
        data class Failed(val issue: RealtimeIssue) : Signal
        data object Tick : Signal
        data object Interrupt : Signal
        data object Summary : Signal
    }
    fun start(mode: RealtimeMode, source: VisualSource): Boolean {
        if (operation?.isCompleted == false || !scope.isActive) return false
        val gen = ++generation
        if (!consentNow().permits(source) || mode != RealtimeMode.ASSISTANT && source != VisualSource.NONE) {
            mutable.value = RealtimeStatus(gen, RealtimeStatus.Phase.FAILED, source, issue = RealtimeIssue.CONSENT)
            return false
        }
        currentMode = mode
        mutable.value = RealtimeStatus(gen, RealtimeStatus.Phase.CONNECTING, source)
        operation = scope.launch(start = CoroutineStart.LAZY) {
            try {
                withTimeout(limits.sessionSeconds * 1000L) { runSession(gen, mode, source) }
            } catch (_: TimeoutCancellationException) {
                if (generation == gen) fail(gen, RealtimeIssue.LIMIT)
            } catch (e: CancellationException) { throw e }
            catch (e: RealtimeFailure) { if (generation == gen) fail(gen, e.issue) }
            catch (_: Exception) { if (generation == gen) fail(gen, RealtimeIssue.PROTOCOL) }
        }
        operation?.start()
        return true
    }
    /** Invalidate first, then close asynchronously; start refuses until cleanup completes. */
    fun stop() {
        generation++
        currentMode = null
        operation?.cancel()
        mutable.value = RealtimeStatus(generation, RealtimeStatus.Phase.STOPPED)
    }
    suspend fun awaitStopped() { operation?.join() }
    fun interrupt(): Boolean {
        val channel = inputs ?: return false
        if (channel.trySend(Signal.Interrupt).isSuccess) return true
        stop()
        return false
    }
    /** Summary never auto-responds to conversation speech. Queue an explicit summary
     * only when the user selects this action in the current approved session. */
    fun requestSummary(): Boolean {
        if (currentMode != RealtimeMode.SUMMARY ||
            state.value.phase != RealtimeStatus.Phase.LISTENING) return false
        return inputs?.trySend(Signal.Summary)?.isSuccess == true
    }
    private fun fail(gen: Long, issue: RealtimeIssue) {
        if (generation == gen) mutable.value = mutable.value.copy(phase = RealtimeStatus.Phase.FAILED,
            caption = "", issue = issue)
    }
    private suspend fun runSession(gen: Long, mode: RealtimeMode, source: VisualSource) = coroutineScope {
        val channel = Channel<Signal>(24)
        inputs = channel
        val epoch = media.epoch
        val frames = FramePolicy(limits.imageCount)
        val pcm = Pcm24()
        var wire: RealtimeTransport? = null
        var capture: Job? = null
        var visual: Job? = null
        var toolJob: Job? = null
        var ready = false
        var readyAt = 0L
        var pending = false
        var cancelled = false
        var speakingUser = false
        var queuedQuestion = false
        var responseId: String? = null
        var audioItem: String? = null
        var audioIndex = 0
        var audioItemBytes = 0L
        var latestImage: VisualSample? = null
        var lastImageOffer = 0L
        var toolTurn = 0L
        var pendingToolIds = emptyList<String>()
        var activeToolCallId: String? = null
        var followup = false
        var overflow = false
        var imageItem: String? = null
        var responseCount = 0
        var lastAudioTime = 0L
        var itemSequence = 0
        var toolCount = 0
        val callIds = mutableSetOf<String>()
        val committedIds = mutableSetOf<String>()
        var configured = false
        fun checkConsent() {
            if (generation != gen || !consentNow().permits(source)) throw RealtimeFailure(RealtimeIssue.CONSENT)
            if (media.epoch != epoch) throw RealtimeFailure(RealtimeIssue.MEDIA)
        }
        fun send(event: JSONObject) {
            checkConsent()
            if (wire?.send(event.toString()) != true) throw RealtimeFailure(RealtimeIssue.BACKPRESSURE)
        }
        fun update(block: (RealtimeStatus) -> RealtimeStatus) {
            if (generation == gen) mutable.value = block(mutable.value)
        }
        fun deleteImage() {
            imageItem?.let { send(RealtimeGa.event("conversation.item.delete", "item_id" to it)) }
            imageItem = null
        }
        fun requestResponse(withImage: Boolean) {
            if (responseCount >= limits.maxResponses ||
                mutable.value.estimatedMicroDollars >= limits.maxEstimatedMicroDollars)
                throw RealtimeFailure(RealtimeIssue.LIMIT)
            check(!pending)
            if (withImage) {
                deleteImage()
                if (source != VisualSource.NONE) {
                    val now = nowNanos()
                    latestImage?.let { frames.offer(it, source, epoch, now) }
                    latestImage = null
                    val frame = frames.takeForQuestion(now)
                    val item = RealtimeGa.userItem(
                        if (frame == null) "No fresh visual input is available for this question."
                        else "Current approved visual snapshot; use only for this question.", frame)
                    val id = "visual_" + gen + "_" + (++itemSequence)
                    item.getJSONObject("item").put("id", id)
                    send(item)
                    imageItem = id
                    update { it.copy(images = frames.sent,lastMediaAcceptedNanos=if(frame!=null) now else it.lastMediaAcceptedNanos) }
                }
                update { it.copy(caption = "") }
            }
            send(RealtimeGa.event("response.create"))
            responseCount++
            pending = true
            cancelled = false
            responseId = null
            update { it.copy(phase = RealtimeStatus.Phase.THINKING) }
        }
        suspend fun interruptCurrent() {
            ++toolTurn
            activeToolCallId = null
            toolJob?.cancel()
            toolJob = null
            followup = false
            val id = audioItem
            val played = id?.let { playback.stopAndPlayedMs(it).coerceIn(0, (audioItemBytes / 48).toInt()) }
            if (pending && !cancelled) {
                send(RealtimeGa.event("response.cancel"))
                cancelled = true
            }
            if (id != null && played != null && (pending || played * 48L < audioItemBytes))
                send(RealtimeGa.event("conversation.item.truncate", "item_id" to id,
                    "content_index" to audioIndex, "audio_end_ms" to played))
            audioItem = null
            audioItemBytes = 0
            for (callId in pendingToolIds)
                send(RealtimeGa.functionOutput(callId, "Interrupted; tool completion unknown. Do not retry without fresh approval."))
            pendingToolIds = emptyList()
            if (!pending) deleteImage()
            update { it.copy(phase = RealtimeStatus.Phase.LISTENING, caption = "") }
        }
        fun enqueue(signal: Signal) {
            if (!channel.trySend(signal).isSuccess) {
                overflow = true
                channel.close(RealtimeFailure(RealtimeIssue.BACKPRESSURE))
            }
        }
        try {
            wire = withTimeoutOrNull(10_000) { connector.connect() }
                ?: throw RealtimeFailure(RealtimeIssue.NETWORK)
            checkConsent()
            val connected = wire
            launch {
                try {
                    connected.events.collect { enqueue(Signal.Wire(it)) }
                    enqueue(Signal.Failed(RealtimeIssue.NETWORK))
                } catch (e: CancellationException) { throw e }
                catch (e: RealtimeFailure) { enqueue(Signal.Failed(e.issue)) }
                catch (_: Exception) { enqueue(Signal.Failed(RealtimeIssue.NETWORK)) }
            }
            launch { while (isActive) { delay(100); enqueue(Signal.Tick) } }
            val setupAt = nowNanos()
            for (signal in channel) {
                if (overflow) throw RealtimeFailure(RealtimeIssue.BACKPRESSURE)
                checkConsent()
                when (signal) {
                    is Signal.Failed -> throw RealtimeFailure(signal.issue)
                    Signal.Tick -> {
                        if (!ready && nowNanos() - setupAt > 8_000_000_000L)
                            throw RealtimeFailure(RealtimeIssue.NETWORK)
                        if (!pending && audioItem?.let { !playback.hasPending(it) } == true) {
                            audioItem = null
                            audioItemBytes = 0
                            if (!followup && toolJob == null)
                                update { it.copy(phase = RealtimeStatus.Phase.LISTENING) }
                        }
                        if (followup && !pending && audioItem == null && !speakingUser) {
                            followup = false
                            requestResponse(false)
                        }
                    }
                    Signal.Interrupt -> { queuedQuestion = false; interruptCurrent() }
                    Signal.Summary -> if (mode == RealtimeMode.SUMMARY && ready && !pending &&
                        !speakingUser && committedIds.isNotEmpty()) {
                        update { it.copy(caption = "") }
                        requestResponse(false)
                    }
                    is Signal.Audio -> {
                        if (!ready) continue
                        val f = signal.sample.frame
                        val now = nowNanos()
                        if (signal.sample.mediaEpoch != epoch || f.origin != DataOrigin.DEVICE ||
                            f.monotonicNanos < readyAt || f.monotonicNanos <= lastAudioTime ||
                            f.monotonicNanos > now || now - f.monotonicNanos > 250_000_000L)
                            throw RealtimeFailure(RealtimeIssue.MEDIA)
                        lastAudioTime = f.monotonicNanos
                        // S7 must establish echo cancellation before open-mic barge-in.
                        // Explicit manual interrupt stays available in half-duplex.
                        if(halfDuplex && audioItem?.let(playback::hasPending)==true) continue
                        val bytes = pcm.convert(f.pcm, f.sampleRateHz, f.channels)
                            ?: throw RealtimeFailure(RealtimeIssue.MEDIA)
                        val total = mutable.value.sentAudioBytes + bytes.size
                        if (total > limits.maxAudioBytes) throw RealtimeFailure(RealtimeIssue.LIMIT)
                        send(RealtimeGa.audio(bytes))
                        update { it.copy(sentAudioBytes = total,lastMediaAcceptedNanos=nowNanos()) }
                    }
                    is Signal.Tool -> {
                        if (signal.turn != toolTurn) continue
                        toolJob = null
                        if (speakingUser || cancelled) continue
                        for ((id, outcome) in signal.requests) send(RealtimeGa.functionOutput(id,
                            if (outcome.permittedForExternalReturn) outcome.text.take(2048) else "Denied by user policy"))
                        pendingToolIds = emptyList()
                        if (audioItem == null || !playback.hasPending(audioItem!!)) {
                            audioItem = null
                            audioItemBytes = 0
                            requestResponse(false)
                        } else followup = true
                    }
                    is Signal.Wire -> {
                        if (signal.text.length > 512_000) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                        val e = JSONObject(signal.text)
                        val type = e.optString("type")
                        when (type) {
                            "session.created" -> if (!configured) {
                                send(RealtimeGa.configure(mode, source))
                                configured = true
                            }
                            "session.updated" -> if (!ready && configured) {
                                readyAt = nowNanos()
                                ready = true
                                update { it.copy(phase = RealtimeStatus.Phase.LISTENING) }
                                capture = launch {
                                    try { media.audio().collect { sample ->
                                        val f = sample.frame
                                        if (f.pcm.size > 4800) throw RealtimeFailure(RealtimeIssue.MEDIA)
                                        enqueue(Signal.Audio(RealtimeAudioSample(sample.mediaEpoch, f.copy(pcm = f.pcm.copyOf()))))
                                    }; enqueue(Signal.Failed(RealtimeIssue.MEDIA)) }
                                    catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { enqueue(Signal.Failed(RealtimeIssue.MEDIA)) }
                                }
                                if (source != VisualSource.NONE) visual = launch {
                                    try { media.visuals(source).conflate().collect { f ->
                                        val now = nowNanos()
                                        // Camera pressure never consumes the audio/control queue.
                                        if (f.source == source && f.mediaEpoch == epoch && f.origin == DataOrigin.DEVICE &&
                                            f.timestampNanos in readyAt..now && now - f.timestampNanos <= FramePolicy.FRESH_NS &&
                                            f.jpeg.size <= 196_608 && f.luma.size == 64 &&
                                            (lastImageOffer == 0L || now - lastImageOffer >= 150_000_000L)) {
                                            latestImage = VisualSample(f.source, f.mediaEpoch, f.timestampNanos,
                                                f.width, f.height, f.jpeg.copyOf(), f.luma.copyOf(), f.origin)
                                            lastImageOffer = now
                                        }
                                    } } catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { enqueue(Signal.Failed(RealtimeIssue.MEDIA)) }
                                }
                            }
                            "input_audio_buffer.speech_started" -> {
                                speakingUser = true
                                queuedQuestion = false
                                interruptCurrent()
                            }
                            "input_audio_buffer.committed" -> if (ready) {
                                val itemId = e.optString("item_id")
                                if (itemId.isBlank()) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                if (!committedIds.add(itemId)) continue
                                if (committedIds.size > limits.maxResponses + 4) throw RealtimeFailure(RealtimeIssue.LIMIT)
                                speakingUser = false
                                if (mode != RealtimeMode.SUMMARY) {
                                    if (pending) queuedQuestion = true else requestResponse(true)
                                }
                            }
                            "response.created" -> if (pending) {
                                responseId = e.optJSONObject("response")?.optString("id")
                                    ?.takeIf { it.isNotBlank() } ?: throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                            }
                            "response.output_audio.delta" -> if (pending && !cancelled &&
                                e.optString("response_id") == responseId) {
                                val id = e.optString("item_id")
                                if (id.isBlank()) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                if (audioItem != null && audioItem != id)
                                    throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                val raw = e.optString("delta")
                                if (raw.length > 128_000) throw RealtimeFailure(RealtimeIssue.BACKPRESSURE)
                                val bytes = Base64.getDecoder().decode(raw)
                                if (bytes.isEmpty() || bytes.size % 2 != 0) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                val total = mutable.value.receivedAudioBytes + bytes.size
                                if (total > limits.maxOutputBytes) throw RealtimeFailure(RealtimeIssue.LIMIT)
                                audioItem = id
                                audioItemBytes += bytes.size
                                audioIndex = e.optInt("content_index")
                                if (!playback.offer(id, bytes)) throw RealtimeFailure(RealtimeIssue.BACKPRESSURE)
                                update { it.copy(receivedAudioBytes = total, phase = RealtimeStatus.Phase.SPEAKING) }
                            }
                            "response.output_audio_transcript.delta", "response.output_text.delta" ->
                                if (pending && !cancelled && e.optString("response_id") == responseId)
                                    update { it.copy(caption = (it.caption + e.optString("delta")).takeLast(2000)) }
                            "response.done" -> {
                                val response = e.optJSONObject("response") ?: throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                if (!pending || response.optString("id") != responseId) continue
                                val wasCancelled = cancelled
                                pending = false
                                responseId = null
                                cancelled = false
                                val status = response.optString("status")
                                val usage = response.optJSONObject("usage")
                                // Conservative accounting: all uncached/repeated tokens counted at
                                // highest modality price for this model. Not a provider invoice.
                                if (usage != null) {
                                    val input = usage.optLong("input_tokens").coerceIn(0, 128_000)
                                    val output = usage.optLong("output_tokens").coerceIn(0, 32_000)
                                    update { it.copy(estimatedMicroDollars = it.estimatedMicroDollars + input*10 + output*20) }
                                }
                                if (mutable.value.estimatedMicroDollars >= limits.maxEstimatedMicroDollars)
                                    throw RealtimeFailure(RealtimeIssue.LIMIT)
                                if (status == "incomplete") throw RealtimeFailure(RealtimeIssue.LIMIT)
                                if (status !in setOf("completed", "cancelled")) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                if(!wasCancelled && status=="completed") audioItem?.let(playback::complete)
                                if(!wasCancelled && status=="cancelled") {
                                    audioItem?.let { playback.stopAndPlayedMs(it) }
                                    audioItem=null
                                }
                                if (queuedQuestion) { queuedQuestion = false; requestResponse(true); continue }
                                if (!wasCancelled && !speakingUser && status == "completed") {
                                    val turn = ++toolTurn
                                    val requests = mutableListOf<Pair<String, HudToolRequest?>>()
                                    val out = response.optJSONArray("output")
                                    if (out != null) for (i in 0 until out.length()) {
                                        val item = out.optJSONObject(i) ?: continue
                                        if (item.optString("type") != "function_call") continue
                                        val id = item.optString("call_id")
                                        if (!id.matches(Regex("[A-Za-z0-9_-]{1,128}")) || !callIds.add(id))
                                            throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                        if (++toolCount > 12) throw RealtimeFailure(RealtimeIssue.LIMIT)
                                        requests.add(id to if (mode == RealtimeMode.ASSISTANT)
                                            RealtimeGa.toolRequest(gen, item) {
                                                generation == gen && toolTurn == turn &&
                                                    consentNow().permits(source) && media.epoch == epoch &&
                                                    id == activeToolCallId && id in pendingToolIds
                                            } else null)
                                    }
                                    if (requests.isNotEmpty()) {
                                        pendingToolIds = requests.map { it.first }
                                        toolJob = launch {
                                            val result = requests.map { (id, req) ->
                                                checkConsent()
                                                activeToolCallId = id
                                                val outcome = try {
                                                    if (req == null) ToolOutcome("Unsupported tool or arguments", true)
                                                    else if (!req.isCurrent()) ToolOutcome("Expired request", true)
                                                    else withTimeoutOrNull(10_000) { tools.dispatch(req) }
                                                        ?: ToolOutcome("Tool timed out; completion unknown", true)
                                                } finally { if (toolTurn == turn) activeToolCallId = null }
                                                id to outcome
                                            }
                                            enqueue(Signal.Tool(turn, result))
                                        }
                                    }
                                }
                                if (toolJob == null) {
                                    deleteImage()
                                    update { it.copy(phase = if (audioItem?.let(playback::hasPending) == true)
                                        RealtimeStatus.Phase.SPEAKING else RealtimeStatus.Phase.LISTENING) }
                                }
                            }
                            "error" -> {
                                val code = e.optJSONObject("error")?.optString("code").orEmpty()
                                if (code == "response_cancel_not_active" && cancelled) continue
                                throw RealtimeFailure(when {
                                    code.contains("rate_limit") -> RealtimeIssue.RATE_LIMIT
                                    code.contains("auth") || code.contains("api_key") -> RealtimeIssue.AUTH
                                    code == "limit" -> RealtimeIssue.LIMIT
                                    code == "network" -> RealtimeIssue.NETWORK
                                    else -> RealtimeIssue.PROTOCOL
                                })
                            }
                        }
                    }
                }
            }
        } finally {
            ++toolTurn
            activeToolCallId = null
            pendingToolIds = emptyList()
            if (generation == gen) currentMode = null
            inputs = null
            channel.cancel()
            wire?.close()
            capture?.cancel()
            visual?.cancel()
            toolJob?.cancel()
            frames.clear()
            // Stop the speaker before waiting for media teardown, even on revocation.
            withContext(NonCancellable) {
                try { audioItem?.let { playback.stopAndPlayedMs(it) } }
                finally { playback.finish() }
            }
            coroutineContext.cancelChildren()
        }
    }
}
