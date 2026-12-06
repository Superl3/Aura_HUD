package io.github.superl3.aurahud.assistant.realtime

import io.github.superl3.aurahud.contract.AudioFrame
import io.github.superl3.aurahud.contract.DataOrigin
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.selects.select
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject
import java.util.Base64

/** P owns capture/leases and playback/focus/AEC. I never opens Android devices. */
data class RealtimeAudioSample(val mediaEpoch: Long, val frame: AudioFrame, val missingFrames:Long=0)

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
    /** Recoverable local output termination, only after sink cleanup. Fatal
     * output errors, unknown heads and revoked authorization throw instead. */
    fun interruption(itemId:String):RealtimeIssue? = null
    suspend fun finish()
}

/** New connection per explicit start. send must fail if transport cannot accept now. */
enum class AudioSendResult { ACCEPTED, CONGESTED, REJECTED }

interface RealtimeTransport : AutoCloseable {
    val events: Flow<String>
    fun send(json: String): Boolean
    fun sendVisual(json:String):Boolean = send(json)
    /** Optional live PCM may be omitted under congestion; no queued retry. */
    fun sendAudio(json:String):AudioSendResult =
        if(send(json)) AudioSendResult.ACCEPTED else AudioSendResult.REJECTED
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
    val lastMediaAcceptedNanos:Long?=null,
    val missingAudioFrames:Long=0, val omittedAudioFrames:Long=0, val skippedImages:Int=0, val unknownUsageTurns:Int=0,
    val congestedAudioFrames:Long=0, val cancelPending:Boolean=false, val droppedRequests:Int=0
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
    private val halfDuplex: Boolean = false,
    private val mediaDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val mutable = MutableStateFlow(RealtimeStatus())
    val state: StateFlow<RealtimeStatus> = mutable.asStateFlow()
    private var generation = 0L
    private var operation: Job? = null
    private var currentMode: RealtimeMode? = null
    private var summaries: Channel<Unit>? = null
    private var interrupts: Channel<Long>? = null
    // Public methods and the controller actor share Main confinement. A manual
    // interrupt owns one particular turn; it cannot target a future question.
    private var activeTurn:Long?=null
    private var turnSerial=0L
    private var summaryEligible=false
    private var summaryOutstanding=false
    private sealed interface Signal {
        data class Wire(val text: String) : Signal
        data class Audio(val sample: RealtimeAudioSample) : Signal
        data class Tool(val turn: Long, val requests: List<Pair<String, ToolOutcome>>) : Signal
        data class Failed(val issue: RealtimeIssue) : Signal
        data object Tick : Signal
        data class Interrupt(val turn:Long) : Signal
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
        activeTurn=null
        summaryEligible=false
        summaryOutstanding=false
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
        activeTurn=null
        summaryEligible=false
        summaryOutstanding=false
        operation?.cancel()
        mutable.value = RealtimeStatus(generation, RealtimeStatus.Phase.STOPPED)
    }
    suspend fun awaitStopped() { operation?.join() }
    fun interrupt(): Boolean {
        val target=activeTurn ?: return false
        if(interrupts?.trySend(target)?.isSuccess!=true) return false
        activeTurn=null // duplicate input cannot cancel a later queued question
        summaryEligible=false
        return true
    }
    /** Summary never auto-responds to conversation speech. Queue an explicit summary
     * only when the user selects this action in the current approved session. */
    fun requestSummary(): Boolean {
        if (currentMode != RealtimeMode.SUMMARY || !summaryEligible || summaryOutstanding ||
            state.value.phase != RealtimeStatus.Phase.LISTENING || state.value.cancelPending) return false
        if(summaries?.trySend(Unit)?.isSuccess!=true) return false
        summaryOutstanding=true
        return true
    }
    private fun fail(gen: Long, issue: RealtimeIssue) {
        if (generation == gen) mutable.value = mutable.value.copy(phase = RealtimeStatus.Phase.FAILED,
            caption = "", issue = issue, cancelPending=false)
    }
    private suspend fun runSession(gen: Long, mode: RealtimeMode, source: VisualSource) = coroutineScope {
        // Wire ordering is preserved by one collector. Suspending enqueue propagates
        // pressure to the bounded socket; local interrupt has its own conflated lane.
        // At most eight 512KB messages here; the socket owns the larger bounded burst.
        val channel = Channel<Signal>(8)
        val urgent = Channel<Long>(Channel.CONFLATED)
        val ticks = Channel<Unit>(Channel.CONFLATED)
        val summary = Channel<Unit>(Channel.CONFLATED)
        val dropped = AtomicLong()
        val omitted = AtomicLong()
        // Half-duplex is based on capture time, not when a queued PCM frame
        // reaches the controller. Long.MAX_VALUE while the sink owns output.
        val mutedThrough = AtomicLong(Long.MIN_VALUE)
        val audioQueue = Channel<Signal.Audio>(12, kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
            onUndeliveredElement = { dropped.addAndGet(1 + it.sample.missingFrames) })
        summaries = summary
        interrupts = urgent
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
        var turnId:Long?=null
        var responseId: String? = null
        var audioItem: String? = null
        var audioIndex = 0
        var audioItemBytes = 0L
        var latestImage: VisualSample? = null
        var lastImageOffer = 0L
        var toolTurn = 0L
        var pendingToolIds = emptyList<String>()
        var queuedTools = emptyList<Pair<String, HudToolRequest?>>()
        val startedTools = mutableSetOf<String>()
        var activeToolCallId: String? = null
        val cancelEvents = mutableSetOf<String>()
        var cancelledAudioId: String? = null
        var cancelledAudioIndex = 0
        var cancelledAudioTruncated = false
        var eventSequence = 0
        var followup = false
        var imageItem: String? = null
        var responseCount = 0
        var lastAudioTime = 0L
        var itemSequence = 0
        var toolCount = 0
        val callIds = mutableSetOf<String>()
        val committedIds = mutableSetOf<String>()
        var configured = false
        fun releaseAudioGate() {
            if(halfDuplex && mutedThrough.get()==Long.MAX_VALUE) {
                mutedThrough.set(nowNanos())
                pcm.reset()
            }
        }
        fun checkConsent() {
            if (generation != gen || !consentNow().permits(source)) throw RealtimeFailure(RealtimeIssue.CONSENT)
            if (media.epoch != epoch) throw RealtimeFailure(RealtimeIssue.MEDIA)
        }
        fun sendText(text: String) {
            checkConsent()
            if (wire?.send(text) != true) {
                checkConsent()
                throw RealtimeFailure(RealtimeIssue.BACKPRESSURE)
            }
        }
        fun send(event: JSONObject) = sendText(event.toString())
        fun clientId() = "aura_" + gen + "_" + (++eventSequence)
        fun truncate(id:String, index:Int, played:Int) {
            send(RealtimeGa.event("conversation.item.truncate", "event_id" to clientId(), "item_id" to id,
                "content_index" to index, "audio_end_ms" to played))
        }
        fun update(block: (RealtimeStatus) -> RealtimeStatus) {
            if (generation == gen) mutable.value = block(mutable.value)
        }
        fun flushAudioDiagnostics() {
            val losses=dropped.getAndSet(0)
            val omissions=omitted.getAndSet(0)
            if(losses>0 || omissions>0) {
                pcm.reset()
                update { it.copy(missingAudioFrames=it.missingAudioFrames+losses,
                    omittedAudioFrames=it.omittedAudioFrames+omissions) }
            }
        }
        fun endTurn() {
            turnId=null
            activeTurn=null
        }
        fun matchingInterrupt():Boolean {
            val target=urgent.tryReceive().getOrNull() ?: return false
            return target==turnId
        }
        fun droppedRequest() {
            update { it.copy(droppedRequests=it.droppedRequests+1,issue=RealtimeIssue.CANCELLED) }
        }
        fun deleteImage() {
            imageItem?.let { send(RealtimeGa.event("conversation.item.delete", "item_id" to it)) }
            imageItem = null
        }
        suspend fun requestResponse(withImage: Boolean) {
            if (responseCount >= limits.maxResponses ||
                mutable.value.estimatedMicroDollars + 512*20L > limits.maxEstimatedMicroDollars)
                throw RealtimeFailure(RealtimeIssue.LIMIT)
            check(!pending)
            val next=++turnSerial
            turnId=next
            activeTurn=next
            summaryEligible=false
            update { it.copy(phase=RealtimeStatus.Phase.THINKING,issue=null,cancelPending=false) }
            if (withImage) {
                deleteImage()
                if (source != VisualSource.NONE) {
                    val now = nowNanos()
                    latestImage?.let { frames.offer(it, source, epoch, now) }
                    latestImage = null
                    val frame = frames.takeForQuestion(now)
                    val id = "visual_" + gen + "_" + (++itemSequence)
                    val encoded = frame?.let {
                        withContext(mediaDispatcher) {
                            RealtimeGa.userItem("Current approved visual snapshot; use only for this question.", it)
                                .also { item -> item.getJSONObject("item").put("id", id) }.toString()
                        }
                    }
                    checkConsent()
                    if(matchingInterrupt()) {
                        // This interrupt explicitly targets the request being
                        // prepared, not the preceding cancelled response.
                        endTurn()
                        droppedRequest()
                        update { it.copy(phase=RealtimeStatus.Phase.LISTENING,caption="") }
                        return
                    }
                    val accepted = frame!=null && encoded!=null &&
                        nowNanos()-frame.timestampNanos in 0..FramePolicy.FRESH_NS &&
                        wire?.sendVisual(encoded)==true
                    if(accepted) frames.markSent(checkNotNull(frame), nowNanos())
                    if(!accepted) {
                        val fallback=RealtimeGa.userItem("No fresh visual input is available for this question.")
                        fallback.getJSONObject("item").put("id",id)
                        send(fallback)
                    }
                    imageItem = id
                    update { it.copy(images = it.images+if(accepted) 1 else 0,
                        skippedImages=it.skippedImages+if(frame!=null && !accepted) 1 else 0,
                        lastMediaAcceptedNanos=if(accepted) nowNanos() else it.lastMediaAcceptedNanos) }
                }
                update { it.copy(caption = "") }
            }
            send(RealtimeGa.event("response.create"))
            responseCount++
            pending = true
            cancelled = false
            cancelledAudioId = null
            cancelledAudioTruncated = false
            responseId = null
            update { it.copy(phase = RealtimeStatus.Phase.THINKING, issue = null,cancelPending=false) }
        }
        suspend fun interruptCurrent(issue:RealtimeIssue?=null) {
            // Invalidate tool/turn authority before suspending on sink cleanup.
            endTurn()
            summaryEligible=false
            ++toolTurn
            activeToolCallId = null
            toolJob?.cancel()
            toolJob = null
            followup = false
            queuedTools = emptyList()
            val id = audioItem
            // Stop actual playback first. Only send a duration measured by the sink.
            val played = id?.let { playback.stopAndPlayedMs(it).coerceIn(0, (audioItemBytes / 48).toInt()) }
            if (pending && !cancelled) {
                val eventId = clientId()
                cancelEvents.add(eventId)
                val event = RealtimeGa.event("response.cancel", "event_id" to eventId)
                responseId?.let { event.put("response_id", it) }
                send(event)
                cancelled = true
            }
            if (id != null && played != null && (pending || played * 48L < audioItemBytes)) {
                truncate(id, audioIndex, played)
                if(pending) {
                    cancelledAudioId = id
                    cancelledAudioIndex = audioIndex
                    cancelledAudioTruncated = true
                }
            }
            audioItem = null
            audioItemBytes = 0
            releaseAudioGate()
            for (callId in pendingToolIds)
                send(RealtimeGa.functionOutput(callId, if(callId in startedTools)
                    "Interrupted; tool completion unknown. Do not retry without fresh approval."
                    else "Interrupted; tool not executed. Do not retry without fresh approval."))
            pendingToolIds = emptyList()
            startedTools.clear()
            if (!pending) deleteImage()
            update { it.copy(phase = if(pending) RealtimeStatus.Phase.THINKING else RealtimeStatus.Phase.LISTENING,
                caption = "",issue=issue ?: it.issue,cancelPending=pending && cancelled) }
        }
        suspend fun checkPlaybackInterruption():Boolean {
            val id=audioItem ?: return false
            val issue=playback.interruption(id) ?: return false
            checkConsent()
            interruptCurrent(issue)
            return true
        }
        suspend fun enqueue(signal: Signal) { channel.send(signal) }
        // A tool approval must not cover an audible response. RM still owns the
        // fresh affirmative input and side-effect checks.
        fun startQueuedTools() {
            if(queuedTools.isEmpty() || speakingUser || cancelled || pending || audioItem!=null) return
            val turn = toolTurn
            val requests = queuedTools
            queuedTools = emptyList()
            // Publish authoritative quiet tool phase before the dispatcher can enter RM's approval gate.
            update { it.copy(phase = RealtimeStatus.Phase.THINKING) }
            toolJob = launch {
                val result = requests.map { (id, req) ->
                    checkConsent()
                    activeToolCallId = id
                    val outcome = try {
                        if (req == null) ToolOutcome("Unsupported tool or arguments", true)
                        else if (!req.isCurrent()) ToolOutcome("Expired request", true)
                        else {
                            startedTools.add(id)
                            withTimeoutOrNull(10_000) { tools.dispatch(req) }
                                ?: ToolOutcome("Tool timed out; completion unknown", true)
                        }
                    } finally { if (toolTurn == turn) activeToolCallId = null }
                    id to outcome
                }
                enqueue(Signal.Tool(turn, result))
            }
        }
        fun classifyError(code: String): RealtimeIssue = when {
            code.contains("rate_limit") -> RealtimeIssue.RATE_LIMIT
            code.contains("auth") || code.contains("api_key") || code == "invalid_api_key" -> RealtimeIssue.AUTH
            code == "model" || code.contains("model_not_found") || code.contains("unsupported_model") -> RealtimeIssue.MODEL
            code == "configuration" -> RealtimeIssue.CONFIGURATION
            code == "limit" -> RealtimeIssue.LIMIT
            code == "network" -> RealtimeIssue.NETWORK
            else -> RealtimeIssue.PROTOCOL
        }
        var primaryFailure:Throwable?=null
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
            launch { while (isActive) { delay(100); ticks.trySend(Unit) } }
            val setupAt = nowNanos()
            var processed = 0
            while (isActive) {
                summaryEligible=ready && mode==RealtimeMode.SUMMARY && !pending && !speakingUser &&
                    audioItem==null && committedIds.isNotEmpty() && !summaryOutstanding
                if(++processed % 16 == 0) yield()
                val signal = select<Signal> {
                    urgent.onReceive { Signal.Interrupt(it) }
                    summary.onReceive { Signal.Summary }
                    ticks.onReceive { Signal.Tick }
                    channel.onReceive { it }
                    audioQueue.onReceive { it }
                }
                checkConsent()
                if(signal !is Signal.Failed && signal !is Signal.Interrupt) checkPlaybackInterruption()
                when (signal) {
                    is Signal.Failed -> throw RealtimeFailure(signal.issue)
                    Signal.Tick -> {
                        flushAudioDiagnostics()
                        if (!ready && nowNanos() - setupAt > 8_000_000_000L)
                            throw RealtimeFailure(RealtimeIssue.NETWORK)
                        if (!pending && audioItem?.let { !playback.hasPending(it) } == true) {
                            audioItem = null
                            audioItemBytes = 0
                            releaseAudioGate()
                            if (!followup && toolJob == null && queuedTools.isEmpty()) {
                                endTurn()
                                update { it.copy(phase = RealtimeStatus.Phase.LISTENING) }
                            }
                        }
                        startQueuedTools()
                        if (followup && !pending && audioItem == null && !speakingUser) {
                            followup = false
                            requestResponse(false)
                        }
                    }
                    is Signal.Interrupt -> if(signal.turn==turnId) interruptCurrent(RealtimeIssue.CANCELLED)
                    Signal.Summary -> {
                        summaryOutstanding=false
                        if (mode == RealtimeMode.SUMMARY && ready && !pending &&
                            !speakingUser && audioItem==null && committedIds.isNotEmpty()) {
                            update { it.copy(caption = "") }
                            requestResponse(false)
                        } else droppedRequest()
                    }
                    is Signal.Audio -> {
                        if (!ready) continue
                        val f = signal.sample.frame
                        val now = nowNanos()
                        if (signal.sample.mediaEpoch != epoch || f.origin != DataOrigin.DEVICE ||
                            f.monotonicNanos < readyAt || f.monotonicNanos <= lastAudioTime ||
                            f.monotonicNanos > now) throw RealtimeFailure(RealtimeIssue.MEDIA)
                        lastAudioTime = f.monotonicNanos
                        flushAudioDiagnostics()
                        val gap=signal.sample.missingFrames
                        if(gap>0) { pcm.reset(); update { it.copy(missingAudioFrames=it.missingAudioFrames+gap) } }
                        // S7 must establish echo cancellation before open-mic barge-in.
                        // No buffered echo samples can slip through when the sink drains.
                        if(halfDuplex && f.monotonicNanos<=mutedThrough.get()) {
                            pcm.reset()
                            update { it.copy(omittedAudioFrames=it.omittedAudioFrames+1) }
                            continue
                        }
                        if(now-f.monotonicNanos>250_000_000L) {
                            pcm.reset()
                            update { it.copy(missingAudioFrames=it.missingAudioFrames+1) }
                            continue
                        }
                        val encoded = withContext(mediaDispatcher) {
                            val bytes = pcm.convert(f.pcm, f.sampleRateHz, f.channels)
                                ?: throw RealtimeFailure(RealtimeIssue.MEDIA)
                            bytes.size to RealtimeGa.audio(bytes).toString()
                        }
                        checkConsent()
                        if(nowNanos()-f.monotonicNanos !in 0..250_000_000L) {
                            pcm.reset()
                            update { it.copy(missingAudioFrames=it.missingAudioFrames+1) }
                            continue
                        }
                        // An interrupt arriving during off-main encoding wins before send.
                        if(matchingInterrupt()) {
                            interruptCurrent(RealtimeIssue.CANCELLED)
                            pcm.reset()
                            update { it.copy(omittedAudioFrames=it.omittedAudioFrames+1) }
                            continue
                        }
                        val total = mutable.value.sentAudioBytes + encoded.first
                        if (total > limits.maxAudioBytes) throw RealtimeFailure(RealtimeIssue.LIMIT)
                        checkConsent()
                        when(wire?.sendAudio(encoded.second) ?: AudioSendResult.REJECTED) {
                            AudioSendResult.ACCEPTED -> update { it.copy(sentAudioBytes = total,lastMediaAcceptedNanos=nowNanos()) }
                            AudioSendResult.CONGESTED -> {
                                checkConsent()
                                // No stale replay or fabricated audio. Keep required
                                // control capacity, reset interpolation at the gap.
                                pcm.reset()
                                update { it.copy(omittedAudioFrames=it.omittedAudioFrames+1,
                                    congestedAudioFrames=it.congestedAudioFrames+1) }
                            }
                            AudioSendResult.REJECTED -> {
                                checkConsent()
                                throw RealtimeFailure(RealtimeIssue.BACKPRESSURE)
                            }
                        }
                    }
                    is Signal.Tool -> {
                        if (signal.turn != toolTurn) continue
                        toolJob = null
                        if (speakingUser || cancelled) continue
                        for ((id, outcome) in signal.requests) send(RealtimeGa.functionOutput(id,
                            if (outcome.permittedForExternalReturn) outcome.text.take(2048) else "Denied by user policy"))
                        pendingToolIds = emptyList()
                        startedTools.clear()
                        if (audioItem == null || !playback.hasPending(audioItem!!)) {
                            audioItem = null
                            audioItemBytes = 0
                            requestResponse(false)
                        } else followup = true
                    }
                    is Signal.Wire -> {
                        if (signal.text.length > 512_000) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                        val e = withContext(mediaDispatcher) { JSONObject(signal.text) }
                        checkConsent()
                        // The locally requested cancel must not wait behind the wire burst.
                        if(matchingInterrupt()) interruptCurrent(RealtimeIssue.CANCELLED)
                        checkPlaybackInterruption()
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
                                capture = launch(mediaDispatcher) {
                                    try { media.audio().collect { sample ->
                                        val f = sample.frame
                                        if (f.pcm.size > 4800 || sample.missingFrames !in 0..6000L)
                                            throw RealtimeFailure(RealtimeIssue.MEDIA)
                                        // Validate provenance again on Main at the send boundary.
                                        // A blocked frame is intentionally omitted, not a queue loss.
                                        if(halfDuplex && f.monotonicNanos<=mutedThrough.get() &&
                                            sample.mediaEpoch==epoch && f.origin==DataOrigin.DEVICE) {
                                            dropped.addAndGet(sample.missingFrames)
                                            omitted.incrementAndGet()
                                            return@collect
                                        }
                                        audioQueue.send(Signal.Audio(sample.copy(frame=f.copy(pcm=f.pcm.copyOf()))))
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
                                summaryEligible=false
                                if(queuedQuestion) droppedRequest()
                                queuedQuestion = false
                                interruptCurrent()
                            }
                            "input_audio_buffer.committed" -> if (ready) {
                                val itemId = e.optString("item_id")
                                if (!itemId.matches(Regex("[A-Za-z0-9_-]{1,128}"))) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                if (!committedIds.add(itemId)) continue
                                // Dedup is independent of response count (SUMMARY has no auto responses).
                                if (committedIds.size > limits.sessionSeconds*50) throw RealtimeFailure(RealtimeIssue.LIMIT)
                                speakingUser = false
                                if (mode != RealtimeMode.SUMMARY) {
                                    // A commit without a prior speech_started must still not
                                    // overlap old playback/approval with a fresh response.
                                    if (pending || audioItem!=null || pendingToolIds.isNotEmpty()) {
                                        interruptCurrent()
                                        if(pending) {
                                            if(queuedQuestion) droppedRequest()
                                            queuedQuestion = true
                                        } else requestResponse(true)
                                    } else requestResponse(true)
                                }
                            }
                            "response.created" -> if (pending) {
                                responseId = e.optJSONObject("response")?.optString("id")
                                    ?.takeIf { it.isNotBlank() } ?: throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                            }
                            "response.output_audio.delta" -> if (pending &&
                                e.optString("response_id") == responseId) {
                                val id = e.optString("item_id")
                                if (!id.matches(Regex("[A-Za-z0-9_-]{1,128}"))) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                if(cancelled) {
                                    // The first audio delta can arrive after a cancel sent
                                    // before response.created. Never play it; truncate to 0
                                    // when response.done proves the item is materialized.
                                    if(cancelledAudioId!=null && cancelledAudioId!=id)
                                        throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                    cancelledAudioId=id
                                    cancelledAudioIndex=e.optInt("content_index")
                                    continue
                                }
                                if (audioItem != null && audioItem != id)
                                    throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                val raw = e.optString("delta")
                                if (raw.length > 128_000) throw RealtimeFailure(RealtimeIssue.BACKPRESSURE)
                                val bytes = withContext(mediaDispatcher) { Base64.getDecoder().decode(raw) }
                                checkConsent()
                                if(matchingInterrupt()) interruptCurrent(RealtimeIssue.CANCELLED)
                                checkPlaybackInterruption()
                                if(cancelled) {
                                    if(cancelledAudioId==null) { cancelledAudioId=id; cancelledAudioIndex=e.optInt("content_index") }
                                    continue
                                }
                                if (bytes.isEmpty() || bytes.size % 2 != 0) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                val total = mutable.value.receivedAudioBytes + bytes.size
                                if (total > limits.maxOutputBytes) throw RealtimeFailure(RealtimeIssue.LIMIT)
                                audioItem = id
                                audioItemBytes += bytes.size
                                audioIndex = e.optInt("content_index")
                                if(halfDuplex) mutedThrough.set(Long.MAX_VALUE)
                                if (!playback.offer(id, bytes)) {
                                    // An actual sink terminal event is not a full
                                    // ring. Reconcile its confirmed head first.
                                    checkConsent()
                                    if(checkPlaybackInterruption()) continue
                                    throw RealtimeFailure(RealtimeIssue.BACKPRESSURE)
                                }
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
                                if(status !in setOf("completed", "cancelled", "incomplete", "failed"))
                                    throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                val usage = response.optJSONObject("usage")
                                if(!response.isNull("usage") && usage==null) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                fun tokens(key:String, max:Long):Long? {
                                    if(usage==null || usage.isNull(key)) return null
                                    val n=usage.opt(key)
                                    if(n !is Number || n.toDouble()!=n.toLong().toDouble() || n.toLong() !in 0..max)
                                        throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                    return n.toLong()
                                }
                                val input=tokens("input_tokens",128_000)
                                val output=tokens("output_tokens",32_000)
                                val unknown=input==null || output==null
                                update { it.copy(estimatedMicroDollars = it.estimatedMicroDollars +
                                    (input ?: 0)*10 + (output ?: 0)*20 + if(unknown) 512*20L else 0,
                                    unknownUsageTurns=it.unknownUsageTurns+if(unknown) 1 else 0) }
                                if (mutable.value.estimatedMicroDollars >= limits.maxEstimatedMicroDollars)
                                    throw RealtimeFailure(RealtimeIssue.LIMIT)
                                if(wasCancelled && !cancelledAudioTruncated)
                                    cancelledAudioId?.let { truncate(it,cancelledAudioIndex,0) }
                                cancelledAudioId=null
                                cancelledAudioTruncated=false
                                val details=response.optJSONObject("status_details")
                                val reason=details?.optString("reason").orEmpty()
                                val error=details?.optJSONObject("error")
                                val code=error?.optString("code").orEmpty().ifBlank { error?.optString("type").orEmpty() }
                                // Cancellation must not mask fatal provider/auth failures.
                                val turnIssue=when(status) {
                                    "completed" -> if(wasCancelled) mutable.value.issue else null
                                    "cancelled" -> if(wasCancelled) mutable.value.issue else RealtimeIssue.CANCELLED
                                    "incomplete" -> when(reason) {
                                        "max_output_tokens" -> RealtimeIssue.LIMIT
                                        "content_filter" -> RealtimeIssue.CONTENT_FILTER
                                        else -> RealtimeIssue.TURN_FAILED
                                    }
                                    else -> when(val classified=classifyError(code)) {
                                        RealtimeIssue.AUTH,RealtimeIssue.MODEL,RealtimeIssue.CONFIGURATION,
                                        RealtimeIssue.NETWORK -> throw RealtimeFailure(classified)
                                        RealtimeIssue.RATE_LIMIT,RealtimeIssue.LIMIT -> classified
                                        else -> RealtimeIssue.TURN_FAILED
                                    }
                                }
                                if(!wasCancelled && status in setOf("completed","incomplete")) {
                                    audioItem?.let(playback::complete)
                                    if(audioItem?.let { !playback.hasPending(it) }==true) {
                                        audioItem=null
                                        audioItemBytes=0
                                        releaseAudioGate()
                                    }
                                }
                                if(!wasCancelled && status in setOf("cancelled","failed")) {
                                    val id=audioItem
                                    if(id!=null) {
                                        val played=playback.stopAndPlayedMs(id).coerceIn(0,(audioItemBytes/48).toInt())
                                        if(played*48L<audioItemBytes) truncate(id,audioIndex,played)
                                    }
                                    audioItem=null
                                    audioItemBytes=0
                                    releaseAudioGate()
                                }
                                val turn = ++toolTurn
                                val requests = mutableListOf<Pair<String, HudToolRequest?>>()
                                val out = response.optJSONArray("output")
                                val mayExecute = !wasCancelled && !speakingUser && !queuedQuestion && status=="completed"
                                if(out!=null) for(i in 0 until out.length()) {
                                    val item=out.optJSONObject(i) ?: continue
                                    if(item.optString("type")!="function_call") continue
                                    val id=item.optString("call_id")
                                    if(!id.matches(Regex("[A-Za-z0-9_-]{1,128}")) || !callIds.add(id))
                                        throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                    if(++toolCount>12) throw RealtimeFailure(RealtimeIssue.LIMIT)
                                    if(!mayExecute) {
                                        // Every completed call is explicitly closed. Incomplete
                                        // calls have no executable arguments; remove their item
                                        // instead of inventing a successful function result.
                                        if(item.optString("status")=="completed")
                                            send(RealtimeGa.functionOutput(id,"Interrupted or failed; tool not executed. Do not retry without fresh approval."))
                                        else {
                                            val itemId=item.optString("id")
                                            if(!itemId.matches(Regex("[A-Za-z0-9_-]{1,128}")))
                                                throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                                            send(RealtimeGa.event("conversation.item.delete","item_id" to itemId))
                                        }
                                        continue
                                    }
                                    requests.add(id to if (mode==RealtimeMode.ASSISTANT)
                                        RealtimeGa.toolRequest(gen,item) {
                                            generation==gen && toolTurn==turn &&
                                                consentNow().permits(source) && media.epoch==epoch &&
                                                id==activeToolCallId && id in pendingToolIds
                                        } else null)
                                }
                                if (queuedQuestion) {
                                    queuedQuestion = false
                                    // This request is a new user commit, never an automatic paid retry.
                                    requestResponse(true)
                                    continue
                                }
                                if(requests.isNotEmpty()) {
                                    pendingToolIds=requests.map { it.first }
                                    queuedTools=requests
                                    startQueuedTools()
                                }
                                if(toolJob==null && queuedTools.isEmpty()) deleteImage()
                                if(audioItem==null && toolJob==null && queuedTools.isEmpty()) endTurn()
                                update { it.copy(
                                    phase=when {
                                        audioItem?.let(playback::hasPending)==true -> RealtimeStatus.Phase.SPEAKING
                                        toolJob!=null || queuedTools.isNotEmpty() -> RealtimeStatus.Phase.THINKING
                                        else -> RealtimeStatus.Phase.LISTENING
                                    }, issue=turnIssue,cancelPending=false) }
                            }
                            "error" -> {
                                val error=e.optJSONObject("error")
                                val code=error?.optString("code").orEmpty().ifBlank { error?.optString("type").orEmpty() }
                                val eventId=error?.optString("event_id").orEmpty()
                                if(code=="response_cancel_not_active" &&
                                    (cancelEvents.remove(eventId) || eventId.isEmpty() && cancelled)) continue
                                // A truncate rejection means server context is no longer
                                // known to match what was heard: do not continue/retry blindly.
                                throw RealtimeFailure(classifyError(code))
                            }
                        }
                    }
                }
            }
        } catch(t:Throwable) {
            primaryFailure=t
            throw t
        } finally {
            ++toolTurn
            activeToolCallId = null
            pendingToolIds = emptyList()
            if (generation == gen) currentMode = null
            endTurn()
            summaryEligible=false
            summaryOutstanding=false
            summaries = null
            interrupts = null
            urgent.cancel()
            ticks.cancel()
            summary.cancel()
            capture?.cancel()
            visual?.cancel()
            toolJob?.cancel()
            audioQueue.cancel()
            channel.cancel()
            wire?.close()
            frames.clear()
            // Stop the speaker before waiting for media teardown, even on revocation.
            try {
                withContext(NonCancellable) {
                    try { audioItem?.let { playback.stopAndPlayedMs(it) } }
                    finally { playback.finish() }
                }
            } catch(cleanup:Throwable) {
                // Preserve the original consent/network failure. The speaker
                // still quarantines its ownership on unconfirmed release.
                val original=primaryFailure
                if(original==null) throw cleanup
                if(original!==cleanup) original.addSuppressed(cleanup)
            } finally {
                coroutineContext.cancelChildren()
            }
        }
    }
}
