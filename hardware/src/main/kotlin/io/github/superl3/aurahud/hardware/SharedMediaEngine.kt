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

    /** Explicit cleanup of interrupted recordings in the app-owned recording directory.
     * Never scans general storage, never touches .mp4, never races an open P/legacy camera.
     */
    fun removeAbandonedPartials(directory: File): Int {
        val dir = privateDirectory(context, directory) ?: return 0
        val gate = CameraOwnership.acquire() ?: return 0
        return try {
            dir.listFiles()?.count { file ->
                file.isFile && file.name.startsWith(".aurahud-") &&
                    file.name.endsWith(".mp4.partial") && file.delete()
            } ?: 0
        } finally { gate.close() }
    }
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
    private val active = AtomicBoolean()
    private val imageFence = EpochFence(SystemClock::elapsedRealtimeNanos)
    private val pcmFence = EpochFence(SystemClock::elapsedRealtimeNanos)
    private val imageSequence = AtomicLong()
    private val pcmSequence = AtomicLong()
    private val lastImageSent = AtomicLong()
    private val lastImageEpoch = AtomicLong()
    private val recording = request.recordingFile != null

    // If the HAL never confirms close, retain the producer surface/codec until process exit.
    // Do not let GC invalidate a Surface which a possibly live device can still reference.
    private companion object {
        val quarantinedRecorders = java.util.concurrent.ConcurrentLinkedQueue<Mp4Capture>()
    }

    private fun permitted(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    private fun imageEpoch(): Long? = imageFence.observe {
        val auth = authorization.value
        if (active.get() && !stopping.get() && auth.captureAllowed && request.aiImages &&
            permitted(Manifest.permission.CAMERA)) auth.imageEpoch else null
    }
    private fun pcmEpoch(): Long? = pcmFence.observe {
        val auth = authorization.value
        if (active.get() && !stopping.get() && auth.captureAllowed && request.aiPcm &&
            permitted(Manifest.permission.RECORD_AUDIO)) auth.pcmEpoch else null
    }
    private val images = MediaFanout(SystemClock::elapsedRealtimeNanos, ::imageEpoch,
        { active.get() && !stopping.get() }, MediaImage::monotonicNanos, MediaImage::authorizationEpoch,
        { it.copy(jpeg = it.jpeg.copyOf()) }, 1_500_000_000L)
    private val pcm = MediaFanout(SystemClock::elapsedRealtimeNanos, ::pcmEpoch,
        { active.get() && !stopping.get() }, MediaPcm::monotonicNanos, MediaPcm::authorizationEpoch,
        { it.copy(pcm = it.pcm.copyOf()) }, 250_000_000L)

    fun imageFrames(): Flow<MediaImage> = untilMediaCompletion(images.frames(), finished).filter(::canSend)
    fun pcmFrames(): Flow<MediaPcm> = untilMediaCompletion(pcm.frames(), finished).filter(::canSend)
    /** Call again immediately before actual network submission. */
    fun canSend(frame: MediaImage): Boolean = frame.generation == generation && images.valid(frame) &&
        imageFence.permits(frame.authorizationEpoch, frame.monotonicNanos)
    fun canSend(frame: MediaPcm): Boolean = frame.generation == generation && pcm.valid(frame) &&
        pcmFence.permits(frame.authorizationEpoch, frame.monotonicNanos)
    fun stop() { stopping.set(true) }
    suspend fun stopAndJoin(): MediaState { stop(); return finished.await() }

    internal fun start(scope: CoroutineScope) {
        val job = scope.launch(Dispatchers.IO) { runCapture() }
        job.invokeOnCompletion {
            if (!finished.isCompleted) {
                // Covers a parent already cancelled before dispatch.
                active.set(false)
                mutableState.update { it.copy(phase = MediaPhase.FAILED, end = MediaEnd.CANCELLED) }
                finished.complete(mutableState.value)
            }
        }
    }

    private fun gateReason(): MediaEnd? {
        if (stopping.get()) return MediaEnd.USER_STOP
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
        var reason = MediaEnd.CANCELLED
        var attemptedPcmEpoch: Long? = null
        var pcmTotal = 0L
        var pendingAudio: CapturedPcm? = null
        var pendingSince = 0L
        val origin = System.nanoTime()
        var lastVideoCount = 0L
        var lastVideoNanos = origin
        var lastStatsNanos = 0L
        var lastSafetyNanos = 0L
        val power = context.getSystemService(PowerManager::class.java)
        var stage = MediaEnd.CAMERA_ERROR

        fun closeMic() {
            val mic = input
            if (mic != null) {
                pcmTotal += mic.totalSamples
                micConfirmed = mic.closeAndConfirm() && micConfirmed
            }
            input = null
            if (micConfirmed) micLease?.close()
            micLease = null
            mutableState.update { it.copy(microphoneActive = false, pcmSamples = pcmTotal) }
        }
        fun startMic(required: Boolean) {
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
                mutableState.update { it.copy(microphoneIssue = null) }
            } catch (e: Exception) {
                closeMic()
                if (required) throw e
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
                imageFrames = imageSequence.get(),
                imageFailures = c?.imageFailures?.get() ?: s.imageFailures,
                pcmSamples = pcmTotal + (mic?.totalSamples ?: 0),
                audioClock = mic?.timeline?.quality ?: s.audioClock,
                audioClockMaxErrorUs = mic?.timeline?.maxErrorUs ?: s.audioClockMaxErrorUs,
                microphoneRouteType = mic?.routeType ?: s.microphoneRouteType,
                aecEnabled = mic?.aecEnabled ?: false, nsEnabled = mic?.nsEnabled ?: false,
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
                reason = gateReason() ?: MediaEnd.USER_STOP
                if (gateReason() != null) break
                val now = System.nanoTime()
                if (now - origin >= request.maxDurationMillis * 1_000_000L) {
                    reason = MediaEnd.DURATION_LIMIT; break
                }
                pipeline?.failure?.get()?.let { throw MediaFailure(it) }
                // Refresh both epoch fences even with zero subscribers.
                imageEpoch()
                val epoch = pcmEpoch()
                if (recording && request.aiPcm && !request.recordAudio) {
                    if (input != null && epoch == null) closeMic()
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
                        (request.aiImages && now - c.lastImageNanos.get() > 5_000_000_000L))
                        throw MediaFailure(MediaEnd.CAMERA_ERROR)
                }
                val r = recorder
                if (pendingAudio != null) {
                    stage = MediaEnd.ENCODER_ERROR
                    if (checkNotNull(r).queueAudio(checkNotNull(pendingAudio))) pendingAudio = null
                    else if (now - pendingSince > 2_000_000_000L) throw MediaFailure(MediaEnd.ENCODER_ERROR)
                }
                if (pendingAudio == null) {
                    input?.let { mic ->
                        stage = MediaEnd.AUDIO_ERROR
                        if (!permitted(Manifest.permission.RECORD_AUDIO)) {
                            if (request.recordAudio || !recording) throw MediaFailure(MediaEnd.PERMISSION_REQUIRED)
                            closeMic()
                            mutableState.update { it.copy(microphoneIssue = MediaEnd.PERMISSION_REQUIRED) }
                        } else {
                            val chunk = mic.read()
                            if (chunk != null) {
                                // Local recording is independent of external authorization.
                                if (request.recordAudio) { pendingAudio = chunk; pendingSince = now }
                                epoch?.let { e ->
                                    val ts = bootTime(chunk.nanos)
                                    val frame = MediaPcm(generation, e, pcmSequence.incrementAndGet(),
                                        ts, SAMPLE_RATE, 1, chunk.data)
                                    if (canSend(frame)) pcm.publish(frame)
                                }
                            } else if (now - mic.lastReadNanos > 3_000_000_000L)
                                throw MediaFailure(MediaEnd.AUDIO_ERROR)
                        }
                    }
                }
                if (now - lastStatsNanos > 250_000_000L) { stats(); lastStatsNanos = now }
                delay(5)
            }
            if (!currentCoroutineContext().isActive) reason = MediaEnd.CANCELLED
        } catch (e: CancellationException) { reason = MediaEnd.CANCELLED }
        catch (e: MediaFailure) { reason = gateReason() ?: e.reason }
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
                val graceful = reason in setOf(MediaEnd.USER_STOP, MediaEnd.CANCELLED, MediaEnd.DURATION_LIMIT,
                    MediaEnd.LOW_STORAGE, MediaEnd.THERMAL_LIMIT, MediaEnd.AUTHORIZATION_REVOKED,
                    MediaEnd.PERMISSION_REQUIRED)
                if (r != null && captureStarted && graceful && cameraConfirmed && micConfirmed) {
                    try {
                        pendingAudio?.let { chunk ->
                            val queued = withTimeoutOrNull(1000) {
                                while (!r.queueAudio(chunk)) { r.drain(); delay(5) }
                                true
                            } == true
                            if (!queued) throw MediaFailure(MediaEnd.ENCODER_ERROR)
                        }
                        completedFile = r.finish()
                    }
                    catch (e: MediaFailure) { reason = e.reason }
                    catch (_: IOException) { reason = MediaEnd.STORAGE_ERROR }
                    catch (_: Exception) { reason = MediaEnd.ENCODER_ERROR }
                }
                stats()
                r?.let {
                    if (cameraConfirmed) codecConfirmed = it.closeAndConfirm() && codecConfirmed
                    else { quarantinedRecorders.add(it); codecConfirmed = false }
                }
                if (cameraConfirmed && codecConfirmed) cameraLease?.close()
                if (!cameraConfirmed || !micConfirmed || !codecConfirmed) reason = MediaEnd.CLEANUP_UNCONFIRMED
                val successful = reason in setOf(MediaEnd.USER_STOP, MediaEnd.CANCELLED, MediaEnd.DURATION_LIMIT,
                    MediaEnd.LOW_STORAGE, MediaEnd.THERMAL_LIMIT, MediaEnd.AUTHORIZATION_REVOKED,
                    MediaEnd.PERMISSION_REQUIRED) && captureStarted && (!recording || completedFile != null)
                mutableState.update { it.copy(phase = if (successful) MediaPhase.FINISHED else MediaPhase.FAILED,
                    cameraActive = false, microphoneActive = false, recordingActive = false,
                    aecEnabled = false, nsEnabled = false, completedFile = completedFile, end = reason,
                    cameraReleaseConfirmed = cameraConfirmed, microphoneReleaseConfirmed = micConfirmed) }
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
