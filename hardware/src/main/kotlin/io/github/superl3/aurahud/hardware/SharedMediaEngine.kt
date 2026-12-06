package io.github.superl3.aurahud.hardware

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.MediaCodec
import android.media.projection.MediaProjectionManager
import android.os.PowerManager
import android.os.SystemClock
import io.github.superl3.aurahud.contract.MicrophoneLease
import io.github.superl3.aurahud.contract.MicrophoneLeaseProvider
import io.github.superl3.aurahud.contract.MicrophoneUse
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*

/**
 * App/FGS-owned composition entry point. Never create an XR session, request permissions,
 * start an Activity/service, or upload media. M3 supplies consent, foreground-service
 * eligibility, process-scoped microphone arbiter, and a service-scoped CoroutineScope.
 *
 * The legacy camera provider shares CameraOwnership; SpeechRecognizer and legacy PCM
 * share the injected microphone arbiter. Do not collect the legacy providers in parallel
 * with this session. Consumers subscribe to the live session instead.
 */
class PuckMediaEngine(context: Context, private val microphone: MicrophoneLeaseProvider) {
    private val context = context.applicationContext
    val speaker = PcmSpeaker(this.context)

    /** Metadata only; no camera open. Device FOV still needs physical measurement. */
    fun cameraCapabilities(): List<CameraMediaInfo> =
        if (permitted(Manifest.permission.CAMERA))
            cameraInventory(context.getSystemService(CameraManager::class.java)
                ?: throw MediaFailure(MediaEnd.UNSUPPORTED))
        else emptyList()

    /** Availability of the ordinary Android approval API, not proof of XR compositor capture. */
    fun hasDigitalScreenRequestApi(): Boolean =
        context.getSystemService(MediaProjectionManager::class.java) != null

    fun start(scope: CoroutineScope, request: MediaCaptureRequest,
        authorization: StateFlow<MediaAuthorization>): MediaCaptureSession =
        MediaCaptureSession(context, microphone, request, authorization).also { it.start(scope) }

    /** Safe process startup recovery. Call off main and before capture reservation.
     * Only app-owned directory; no camera open, no .mp4 deletion, no external export.
     * Null means ownership unavailable or directory rejected, not a successful scan. */
    fun recoverAbandonedPartials(directory: File): RecoveryResult? {
        val dir = privateDirectory(context, directory) ?: return null
        val gate = CameraOwnership.acquire() ?: return null
        return recoverWithDeadline(gate) { cancelled ->
            recoverPartials(dir, System.currentTimeMillis(), cancelled)
        }
    }

    /** Compatibility: returns the number of resolved orphan candidates. */
    fun removeAbandonedPartials(directory: File): Int =
        recoverAbandonedPartials(directory)?.let { it.removed + it.recovered } ?: 0

    private fun permitted(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}

private fun privateDirectory(context: Context, dir: File): File? {
    val canonical = dir.canonicalFile
    val roots = listOfNotNull(context.filesDir, context.getExternalFilesDir(null))
    return canonical.takeIf { d -> roots.any { root -> d.toPath().startsWith(root.canonicalFile.toPath()) } }
}

/** Epoch fence prevents delayed conversion/read from retagging pre-consent frames. */
internal class EpochFence(private val now: () -> Long) {
    private var highest = 0L
    private var current: Long? = null
    private var since = 0L
    @Synchronized fun observe(read: () -> Long?): Long? {
        val proposed = read()
        if (proposed == null) { current = null; return null }
        if (proposed == current) return current
        if (proposed <= highest) { current = null; return null }
        highest = proposed
        current = proposed
        since = now()
        return current
    }
    @Synchronized fun permits(epoch: Long, timestamp: Long): Boolean =
        current == epoch && timestamp >= since
}

/** One explicit capture generation; user stop is separate from HUD visibility.
 * Dynamic AI authorization/reconnect epochs do not interrupt locally consented recording.
 */
class MediaCaptureSession internal constructor(
    private val context: Context,
    private val microphone: MicrophoneLeaseProvider,
    private val request: MediaCaptureRequest,
    private val authorization: StateFlow<MediaAuthorization>
) {
    val generation = MediaGeneration.next()
    private val mutableState = MutableStateFlow(MediaState(generation))
    val state: StateFlow<MediaState> = mutableState.asStateFlow()
    private val finished = CompletableDeferred<MediaState>()
    val completion: Deferred<MediaState> get() = finished
    private val stopping = AtomicBoolean()
    private val requestedStop = MediaStopReason()
    private val active = AtomicBoolean()
    private val imageFence = EpochFence(SystemClock::elapsedRealtimeNanos)
    private val pcmFence = EpochFence(SystemClock::elapsedRealtimeNanos)
    private val imageSequence = AtomicLong()
    private val pcmSequence = AtomicLong()
    private val pcmOmitted = AtomicLong()
    private val pcmDeliveryGaps = AtomicLong()
    private val pcmOverruns = AtomicLong()
    private val pcmStale = AtomicLong()
    private val lastImageSent = AtomicLong()
    private val lastImageEpoch = AtomicLong()
    private val recording = request.recordingFile != null

    // If the HAL never confirms close, retain the producer surface/codec until process exit.
    // Do not let GC invalidate a Surface which a possibly live device can still reference.
    private companion object {
        val quarantinedRecorders = java.util.concurrent.ConcurrentLinkedQueue<Mp4Capture>()
        val quarantinedMics = java.util.concurrent.ConcurrentLinkedQueue<PcmInput>()
        val lateMicCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    private fun permitted(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    private fun imageEpoch(): Long? = imageFence.observe {
        val auth = authorization.value
        if (active.get() && requestedStop.value == null && !stopping.get() && auth.captureAllowed && request.aiImages &&
            permitted(Manifest.permission.CAMERA)) auth.imageEpoch else null
    }
    private fun pcmEpoch(): Long? = pcmFence.observe {
        val auth = authorization.value
        if (active.get() && requestedStop.value == null && !stopping.get() && auth.captureAllowed && request.aiPcm &&
            permitted(Manifest.permission.RECORD_AUDIO)) auth.pcmEpoch else null
    }
    private val images = MediaFanout(SystemClock::elapsedRealtimeNanos, ::imageEpoch,
        { active.get() && requestedStop.value == null && !stopping.get() }, MediaImage::monotonicNanos, MediaImage::authorizationEpoch,
        { it.copy(jpeg = it.jpeg.copyOf()) }, 1_500_000_000L)
    private val pcm = MediaFanout(SystemClock::elapsedRealtimeNanos, ::pcmEpoch,
        { active.get() && requestedStop.value == null && !stopping.get() }, MediaPcm::monotonicNanos, MediaPcm::authorizationEpoch,
        { it.copy(pcm = it.pcm.copyOf()) }, 250_000_000L, capacity = 12)

    fun imageFrames(): Flow<MediaImage> = untilMediaCompletion(images.frames(), finished).filter(::canSend)
    fun pcmFrames(): Flow<MediaPcm> = flow {
        val gaps = PcmSequenceGaps()
        untilMediaCompletion(pcm.frames(), finished).filter(::canSend).collect { frame ->
            pcmDeliveryGaps.addAndGet(gaps.accept(frame))
            emit(frame)
        }
    }
    /** Call again immediately before actual network submission. */
    fun canSend(frame: MediaImage): Boolean = frame.generation == generation && images.valid(frame) &&
        imageFence.permits(frame.authorizationEpoch, frame.monotonicNanos)
    fun canSend(frame: MediaPcm): Boolean = frame.generation == generation && pcm.valid(frame) &&
        pcmFence.permits(frame.authorizationEpoch, frame.monotonicNanos)
    /** First explicit stop wins; policy termination is not a user gesture. */
    fun stop() = stop(MediaEnd.USER_STOP)
    fun stop(reason: MediaEnd) { requestedStop.request(reason); stopping.set(true) }
    suspend fun stopAndJoin(): MediaState { stop(); return finished.await() }

    internal fun start(scope: CoroutineScope) {
        val job = scope.launch(Dispatchers.IO) { runCapture() }
        job.invokeOnCompletion {
            if (!finished.isCompleted) {
                // Covers a parent already cancelled before dispatch.
                active.set(false)
                mutableState.update { it.copy(phase = MediaPhase.FAILED, end = requestedStop.value ?: MediaEnd.CANCELLED) }
                finished.complete(mutableState.value)
            }
        }
    }

    private fun gateReason(): MediaEnd? {
        requestedStop.value?.let { return it }
        if (stopping.get()) return MediaEnd.CANCELLED
        val auth = authorization.value
        if (!auth.captureAllowed || (recording && !auth.localRecordingAllowed))
            return MediaEnd.AUTHORIZATION_REVOKED
        if (request.needsCamera && !permitted(Manifest.permission.CAMERA))
            return MediaEnd.PERMISSION_REQUIRED
        if ((request.recordAudio || (!recording && request.aiPcm)) && !permitted(Manifest.permission.RECORD_AUDIO))
            return MediaEnd.PERMISSION_REQUIRED
        // Without local consent no background camera/mic can remain open when AI consent goes away.
        if (!recording && ((request.aiImages && imageEpoch() == null) ||
                (request.aiPcm && pcmEpoch() == null))) return MediaEnd.AUTHORIZATION_REVOKED
        return null
    }
    private fun checkGate() { gateReason()?.let { throw MediaFailure(it) } }
    private fun bootTime(nanos: Long) =
        elapsedTimestamp(nanos, System.nanoTime(), SystemClock.elapsedRealtimeNanos())

    private fun onImage(image: Image) {
        val epoch = imageEpoch() ?: return
        if (!images.hasSubscribers) return
        val ts = bootTime(image.timestamp)
        if (!imageFence.permits(epoch, ts)) return
        val age = SystemClock.elapsedRealtimeNanos() - ts
        if (age !in 0..1_500_000_000L) return
        if (lastImageEpoch.getAndSet(epoch) != epoch) lastImageSent.set(0)
        if (ts - lastImageSent.get() < 500_000_000L) return // <=2 Hz, no queued conversion
        lastImageSent.set(ts)
        val crop = image.cropRect
        val data = encodeJpeg(image)
        val frame = MediaImage(generation, epoch, imageSequence.incrementAndGet(),
            ts, crop.width(), crop.height(), data)
        if (canSend(frame)) images.publish(frame)
    }

    private suspend fun runCapture() {
        var cameraLease: AutoCloseable? = null
        var micLease: MicrophoneLease? = null
        var pipeline: CameraPipeline? = null
        var recorder: Mp4Capture? = null
        var input: PcmInput? = null
        var cameraConfirmed = true
        var micConfirmed = true
        var codecConfirmed = true
        var captureStarted = false
        var completedFile: File? = null
        var finalizationIssue: MediaEnd? = null
        var reason = MediaEnd.CANCELLED
        var attemptedPcmEpoch: Long? = null
        var pcmTotal = 0L
        var pendingAudio: CapturedPcm? = null
        var pendingSince = 0L
        val encoderIngress = RecordingPcmQueue()
        var micWorker: Job? = null
        val micFailure = java.util.concurrent.atomic.AtomicReference<MediaEnd?>()
        val captureScope = CoroutineScope(currentCoroutineContext())
        var clockDiscontinuities = 0L
        var clockReanchors = 0L
        var maxObservedBacklog = 0L
        val origin = System.nanoTime()
        var lastVideoCount = 0L
        var lastVideoNanos = origin
        var lastStatsNanos = 0L
        var lastSafetyNanos = 0L
        val power = context.getSystemService(PowerManager::class.java)
        var stage = MediaEnd.CAMERA_ERROR

        suspend fun closeMic() {
            val worker = micWorker
            val mic = input
            if (mic != null) {
                // The only thread that may still be in AudioRecord.read is worker.
                // Keep the mic lease poisoned even if deferred close later succeeds.
                val confirmed = stopPcmWorker(worker, close = mic::closeAndConfirm,
                    quarantine = { quarantinedMics.add(mic) },
                    scheduleLate = { action -> lateMicCleanupScope.launch { action() } },
                    lateResult = { released ->
                        if (released) quarantinedMics.remove(mic)
                        mutableState.update { it.copy(microphoneLateCloseConfirmed = released) }
                        android.util.Log.i("AuraHUDMedia", "Late microphone close confirmed=$released; lease remains quarantined")
                    })
                pcmTotal += mic.totalSamples
                clockDiscontinuities += mic.timeline.discontinuities
                clockReanchors += mic.timeline.reanchors
                maxObservedBacklog = maxOf(maxObservedBacklog, mic.maxObservedBacklogSamples)
                micConfirmed = confirmed && micConfirmed
            } else worker?.cancel()
            micWorker = null
            input = null
            if (micConfirmed) runCatching { micLease?.close() }.onFailure { micConfirmed = false }
            micLease = null
            mutableState.update { it.copy(microphoneActive = false, pcmSamples = pcmTotal,
                microphoneReleaseConfirmed = micConfirmed, audioClockDiscontinuities = clockDiscontinuities,
                audioClockReanchors = clockReanchors, audioMaxObservedBacklogSamples = maxObservedBacklog) }
        }
        suspend fun startMic(required: Boolean) {
            if (!micConfirmed) {
                if (required) throw MediaFailure(MediaEnd.CLEANUP_UNCONFIRMED)
                return
            }
            if (!permitted(Manifest.permission.RECORD_AUDIO)) {
                if (required) throw MediaFailure(MediaEnd.PERMISSION_REQUIRED)
                mutableState.update { it.copy(microphoneIssue = MediaEnd.PERMISSION_REQUIRED) }
                return
            }
            val lease = micLease ?: microphone.tryAcquire(MicrophoneUse.PCM)
            if (lease == null) {
                if (required) throw MediaFailure(MediaEnd.MIC_BUSY)
                mutableState.update { it.copy(microphoneIssue = MediaEnd.MIC_BUSY) }
                return
            }
            micLease = lease
            val mic = PcmInput(request.aiPcm)
            input = mic
            try {
                mic.start {
                    gateReason() == null && permitted(Manifest.permission.RECORD_AUDIO) &&
                        (request.recordAudio || pcmEpoch() != null)
                }
                micFailure.set(null)
                // Independent nonblocking read loop: an AAC/muxer stall cannot stall AudioRecord.
                micWorker = captureScope.launch(Dispatchers.IO) {
                    try {
                        pumpPcm(
                            allowed = { gateReason() == null && permitted(Manifest.permission.RECORD_AUDIO) },
                            epoch = ::pcmEpoch, localRecording = request.recordAudio,
                            read = mic::read, lastReadNanos = { mic.lastReadNanos }
                        ) { chunk, epochBeforeRead ->
                            if (request.recordAudio && !encoderIngress.offer(chunk)) {
                                pcmOverruns.incrementAndGet()
                                throw MediaFailure(MediaEnd.ENCODER_ERROR)
                            }
                            if (epochBeforeRead != null && chunk.authorizationEpoch == epochBeforeRead && pcm.hasSubscribers) {
                                val ts = bootTime(chunk.acquisitionNanos)
                                // Sequence counts eligible emissions, not pre-consent/no-subscriber
                                // omissions. Never retag a read taken before a new approval.
                                if (!mic.timeline.recoveryPending && pcmEpoch() == epochBeforeRead &&
                                    pcmFence.permits(epochBeforeRead, ts) &&
                                    SystemClock.elapsedRealtimeNanos() - ts in 0..250_000_000L) {
                                    val frame = MediaPcm(generation, epochBeforeRead, pcmSequence.incrementAndGet(),
                                        ts, SAMPLE_RATE, 1, chunk.data)
                                    if (!pcm.publish(frame)) pcmStale.incrementAndGet()
                                } else if (pcmEpoch() == epochBeforeRead) pcmStale.incrementAndGet()
                                else pcmOmitted.incrementAndGet()
                            } else if (request.aiPcm) pcmOmitted.incrementAndGet()
                        }
                        if (isActive && !permitted(Manifest.permission.RECORD_AUDIO))
                            micFailure.set(MediaEnd.PERMISSION_REQUIRED)
                    } catch (e: CancellationException) { throw e }
                    catch (e: SecurityException) { micFailure.set(MediaEnd.PERMISSION_REQUIRED) }
                    catch (e: MediaFailure) { micFailure.set(e.reason) }
                    catch (_: Exception) { micFailure.set(MediaEnd.AUDIO_ERROR) }
                }
                mutableState.update { it.copy(microphoneIssue = null) }
            } catch (e: Exception) {
                withContext(NonCancellable) { closeMic() }
                if (required || e is CancellationException) throw e
                mutableState.update { it.copy(microphoneIssue =
                    if (!micConfirmed) MediaEnd.CLEANUP_UNCONFIRMED
                    else if (e is SecurityException) MediaEnd.PERMISSION_REQUIRED
                    else (e as? MediaFailure)?.reason ?: MediaEnd.AUDIO_ERROR) }
            }
        }
        fun stats() {
            val c = pipeline
            val r = recorder
            val mic = input
            mutableState.update { s -> s.copy(
                cameraActive = c != null && c.captureCount.get() > 0,
                microphoneActive = mic != null && mic.totalSamples > 0,
                recordingActive = r?.recording == true,
                cameraFrames = c?.captureCount?.get() ?: s.cameraFrames,
                cameraCaptureFailures = c?.captureFailures?.get() ?: s.cameraCaptureFailures,
                cameraCallbackDrops = c?.callbackDrops ?: s.cameraCallbackDrops,
                imageFrames = imageSequence.get(),
                imageFailures = c?.imageFailures?.get() ?: s.imageFailures,
                pcmSamples = pcmTotal + (mic?.totalSamples ?: 0),
                audioClock = mic?.timeline?.quality ?: s.audioClock,
                audioClockMaxErrorUs = mic?.timeline?.maxErrorUs ?: s.audioClockMaxErrorUs,
                audioClockDiscontinuities = clockDiscontinuities + (mic?.timeline?.discontinuities ?: 0),
                audioClockReanchors = clockReanchors + (mic?.timeline?.reanchors ?: 0),
                audioClockRecoveryPending = mic?.timeline?.recoveryPending ?: s.audioClockRecoveryPending,
                pcmOmittedFrames = pcmOmitted.get(),
                pcmDeliveryGapFrames = pcmDeliveryGaps.get(),
                pcmEncoderOverruns = pcmOverruns.get(),
                pcmStaleFrames = pcmStale.get(),
                audioMaxObservedBacklogSamples = maxOf(maxObservedBacklog, mic?.maxObservedBacklogSamples ?: 0),
                fileSizeLimitReached = r?.sizeLimitReached ?: s.fileSizeLimitReached,
                microphoneRouteType = if (active.get()) mic?.routeType ?: s.microphoneRouteType else s.microphoneRouteType,
                aecEnabled = active.get() && mic?.aecEnabled == true,
                nsEnabled = active.get() && mic?.nsEnabled == true,
                videoFrames = r?.videoPts?.count ?: s.videoFrames,
                audioPackets = r?.audioPts?.count ?: s.audioPackets,
                firstVideoUs = r?.videoPts?.first ?: s.firstVideoUs,
                lastVideoUs = r?.videoPts?.last ?: s.lastVideoUs,
                firstAudioUs = r?.audioPts?.first ?: s.firstAudioUs,
                lastAudioUs = r?.audioPts?.last ?: s.lastAudioUs) }
        }
        try {
            active.set(true)
            checkGate()
            if (power?.currentThermalStatus?.let { it >= PowerManager.THERMAL_STATUS_SEVERE } == true)
                throw MediaFailure(MediaEnd.THERMAL_LIMIT)
            val destination = request.recordingFile?.let { file ->
                val canonical = file.canonicalFile
                val dir = canonical.parentFile
                if (dir == null || privateDirectory(context, dir) == null ||
                    !canonical.name.endsWith(".mp4", ignoreCase = true) || canonical.exists())
                    throw MediaFailure(MediaEnd.STORAGE_ERROR)
                canonical
            }
            // Recovery has its own camera-gated writer. If extractor stalls, fail
            // capture without opening the camera/mic or releasing its live gate.
            destination?.parentFile?.let { dir ->
                val recoveryGate = CameraOwnership.acquire() ?: throw MediaFailure(MediaEnd.CAMERA_BUSY)
                val recovery = recoverWithDeadline(recoveryGate) { cancelled ->
                    recoverPartials(dir, System.currentTimeMillis(), cancelled)
                }
                mutableState.update { it.copy(orphanRecovery = recovery) }
                if (recovery.timedOut) throw MediaFailure(MediaEnd.STORAGE_ERROR)
                currentCoroutineContext().ensureActive()
                checkGate()
            }
            // Fail fast on required microphone contention before starting camera/recording.
            if (request.recordAudio || (!recording && request.aiPcm)) {
                stage = MediaEnd.AUDIO_ERROR
                attemptedPcmEpoch = pcmEpoch()
                micLease = microphone.tryAcquire(MicrophoneUse.PCM)
                    ?: throw MediaFailure(MediaEnd.MIC_BUSY)
            }
            if (request.needsCamera) {
                stage = MediaEnd.CAMERA_ERROR
                cameraLease = CameraOwnership.acquire() ?: throw MediaFailure(MediaEnd.CAMERA_BUSY)
                val manager = context.getSystemService(CameraManager::class.java)
                    ?: throw MediaFailure(MediaEnd.UNSUPPORTED)
                // S3 verified ID0 only. Other back cameras require an explicit request and S7 validation.
                val info = cameraInventory(manager).firstOrNull { it.cameraId == request.cameraId }
                    ?: throw MediaFailure(MediaEnd.UNSUPPORTED)
                val plans = cameraPlans(info, recording, request.aiImages)
                if (plans.isEmpty()) throw MediaFailure(MediaEnd.UNSUPPORTED)
                var accepted = false
                for (plan in plans) {
                    checkGate()
                    var retry = false
                    try {
                        if (destination != null) {
                            stage = MediaEnd.ENCODER_ERROR
                            val r = Mp4Capture(destination, checkNotNull(plan.profile),
                                request.recordAudio, origin, info.sensorOrientation)
                            recorder = r
                            r.start()
                        }
                        stage = MediaEnd.CAMERA_ERROR
                        val c = CameraPipeline(context, manager, plan, recorder?.inputSurface,
                            { active.get() && gateReason() == null }, ::onImage) { crop ->
                            mutableState.update { it.copy(cameraCrop = crop) }
                        }
                        pipeline = c
                        c.start()
                        mutableState.update { it.copy(profile = plan.profile, imageSize = plan.imageSize) }
                        accepted = true
                        break
                    } catch (e: MediaFailure) {
                        if (e.reason != MediaEnd.UNSUPPORTED) throw e
                        retry = true
                    } catch (e: MediaCodec.CodecException) {
                        if (stage != MediaEnd.ENCODER_ERROR) throw e
                        retry = true
                    } catch (e: IllegalArgumentException) {
                        // Codec configuration or advertised stream combination may be rejected.
                        retry = true
                    } finally {
                        if (retry) {
                            cameraConfirmed = pipeline?.closeAndConfirm() ?: true
                            if (cameraConfirmed) {
                                codecConfirmed = recorder?.closeAndConfirm() ?: true
                                if (!codecConfirmed) recorder?.let { quarantinedRecorders.add(it) }
                            } else {
                                recorder?.let { quarantinedRecorders.add(it) }
                                codecConfirmed = false
                            }
                            pipeline = null; recorder = null
                            if (!cameraConfirmed || !codecConfirmed)
                                throw MediaFailure(MediaEnd.CLEANUP_UNCONFIRMED)
                        }
                    }
                }
                if (!accepted) throw MediaFailure(MediaEnd.UNSUPPORTED)
            }
            checkGate()
            if (request.recordAudio || (!recording && request.aiPcm)) {
                stage = MediaEnd.AUDIO_ERROR
                startMic(true)
            }
            captureStarted = true
            mutableState.update { it.copy(phase = MediaPhase.ACTIVE) }
            lastVideoNanos = System.nanoTime()
            while (currentCoroutineContext().isActive) {
                val stopped = gateReason()
                if (stopped != null) { reason = stopped; break }
                val now = System.nanoTime()
                if (now - origin >= request.effectiveDurationMillis * 1_000_000L) {
                    reason = MediaEnd.DURATION_LIMIT; break
                }
                pipeline?.failure?.get()?.let { throw MediaFailure(it) }
                // Refresh both epoch fences even with zero subscribers.
                imageEpoch()
                val epoch = pcmEpoch()
                micFailure.getAndSet(null)?.let { problem ->
                    if (request.recordAudio || !recording) throw MediaFailure(problem)
                    closeMic()
                    mutableState.update { it.copy(microphoneIssue = problem) }
                }
                if (recording && request.aiPcm && !request.recordAudio) {
                    if (input != null && (epoch == null || micWorker?.isCompleted == true)) closeMic()
                    if (input == null && epoch != null && epoch != attemptedPcmEpoch) {
                        attemptedPcmEpoch = epoch
                        stage = MediaEnd.AUDIO_ERROR
                        startMic(false)
                    }
                }
                if (now - lastSafetyNanos > 1_000_000_000L) {
                    lastSafetyNanos = now
                    if (power?.currentThermalStatus?.let { it >= PowerManager.THERMAL_STATUS_SEVERE } == true) {
                        reason = MediaEnd.THERMAL_LIMIT; break
                    }
                    if (recorder?.freeBytes?.let { it < 64L * 1024 * 1024 } == true) {
                        reason = MediaEnd.LOW_STORAGE; break
                    }
                }
                stage = MediaEnd.ENCODER_ERROR
                recorder?.drain()
                recorder?.let { r ->
                    if (r.videoPts.count != lastVideoCount) {
                        lastVideoCount = r.videoPts.count
                        lastVideoNanos = now
                    }
                    if (now - lastVideoNanos > 5_000_000_000L) throw MediaFailure(MediaEnd.ENCODER_ERROR)
                }
                pipeline?.let { c ->
                    if (now - c.lastCaptureNanos.get() > 5_000_000_000L ||
                        (request.aiImages && (!recording || imageEpoch() != null) &&
                            now - c.lastImageNanos.get() > 5_000_000_000L))
                        throw MediaFailure(MediaEnd.CAMERA_ERROR)
                }
                if (pendingAudio == null) {
                    pendingAudio = encoderIngress.poll()
                    pendingSince = now
                }
                // Bounded drain per iteration; catch up with a short codec stall.
                for (attempt in 0 until 32) {
                    val chunk = pendingAudio ?: break
                    stage = MediaEnd.ENCODER_ERROR
                    if (checkNotNull(recorder).queueAudio(chunk)) {
                        pendingAudio = encoderIngress.poll()
                        pendingSince = now
                    } else {
                        if (now - pendingSince > 2_000_000_000L) throw MediaFailure(MediaEnd.ENCODER_ERROR)
                        break
                    }
                }
                if (now - lastStatsNanos > 250_000_000L) { stats(); lastStatsNanos = now }
                delay(5)
            }
            if (!currentCoroutineContext().isActive) reason = MediaEnd.CANCELLED
        } catch (e: CancellationException) { reason = requestedStop.value ?: MediaEnd.CANCELLED }
        catch (e: MediaFailure) {
            reason = if (e.reason in setOf(MediaEnd.CAMERA_ERROR, MediaEnd.CAMERA_BUSY,
                MediaEnd.AUDIO_ERROR, MediaEnd.ENCODER_ERROR, MediaEnd.STORAGE_ERROR, MediaEnd.CLEANUP_UNCONFIRMED))
                e.reason else gateReason() ?: e.reason
        }
        catch (_: SecurityException) { reason = MediaEnd.PERMISSION_REQUIRED }
        catch (_: CameraAccessException) { reason = MediaEnd.CAMERA_ERROR }
        catch (_: IOException) { reason = MediaEnd.STORAGE_ERROR }
        catch (_: Exception) { reason = stage }
        finally {
            active.set(false)
            stopping.set(true)
            imageFence.observe { null }; pcmFence.observe { null }
            mutableState.update { it.copy(phase = MediaPhase.STOPPING) }
            withContext(NonCancellable + Dispatchers.IO) {
                // Keep permission/foreground gates shut while finishing already captured media.
                stats()
                closeMic()
                pipeline?.let { cameraConfirmed = it.closeAndConfirm() && cameraConfirmed }
                val r = recorder
                if (r != null && captureStarted) {
                    val finalized = finishCaptureRecording(cameraConfirmed, micConfirmed,
                        flushPcm = {
                            if (r.sizeLimitReached) null
                            else {
                                val drained = withTimeoutOrNull(1000) {
                                    var chunk = pendingAudio ?: encoderIngress.poll()
                                    while (chunk != null) {
                                        if (r.queueAudio(chunk)) chunk = encoderIngress.poll()
                                        else { r.drain(); delay(5) }
                                    }
                                    true
                                } == true
                                if (drained) null else MediaEnd.ENCODER_ERROR
                            }
                        }, finish = { mode ->
                            val file = r.finish(mode)
                            CaptureFinalization(file, r.finalizationIssue)
                        })
                    completedFile = finalized.completedFile
                    finalizationIssue = finalized.issue
                }
                stats()
                r?.let {
                    if (cameraConfirmed) {
                        codecConfirmed = it.closeAndConfirm() && codecConfirmed
                        if (!codecConfirmed) quarantinedRecorders.add(it)
                    } else { quarantinedRecorders.add(it); codecConfirmed = false }
                }
                if (cameraConfirmed && codecConfirmed) cameraLease?.close()
                val terminal = captureTermination(reason, finalizationIssue, completedFile,
                    captureStarted, recording, cameraConfirmed, micConfirmed, codecConfirmed)
                mutableState.update { it.copy(phase = terminal.phase,
                    cameraActive = false, microphoneActive = false, recordingActive = false,
                    aecEnabled = false, nsEnabled = false, completedFile = completedFile, end = terminal.end,
                    finalizationIssue = finalizationIssue, captureIssue = terminal.captureIssue,
                    cameraReleaseConfirmed = cameraConfirmed && codecConfirmed, microphoneReleaseConfirmed = micConfirmed) }
                finished.complete(mutableState.value)
            }
        }
    }
}

private fun encodeJpeg(image: Image): ByteArray {
    require(image.format == ImageFormat.YUV_420_888 && image.planes.size == 3)
    val c = image.cropRect
    val w = c.width(); val h = c.height()
    require(w > 0 && h > 0 && w % 2 == 0 && h % 2 == 0 && c.left % 2 == 0 && c.top % 2 == 0 &&
        w.toLong() * h <= 640L * 480)
    val planes = image.planes.map { YuvPlane(it.buffer, it.rowStride, it.pixelStride) }
    val data = ByteArray(w * h * 3 / 2)
    var index = 0
    for (y in 0 until h) for (x in 0 until w)
        data[index++] = planes[0].at(c.left + x, c.top + y).toByte()
    for (y in 0 until h / 2) for (x in 0 until w / 2) {
        data[index++] = planes[2].at(c.left / 2 + x, c.top / 2 + y).toByte()
        data[index++] = planes[1].at(c.left / 2 + x, c.top / 2 + y).toByte()
    }
    return ByteArrayOutputStream().use { out ->
        check(YuvImage(data, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 75, out))
        out.toByteArray()
    }
}
