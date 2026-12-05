package io.github.superl3.aurahud.hardware

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*

// M3 authoritative grant contract; keep source-compatible P imports.
typealias MediaAuthorization = io.github.superl3.aurahud.contract.MediaAuthorization

/** Explicit start only; no automatic recording or external transmission.
 * Recording track layout and camera surfaces are fixed for this session.
 * A recording-only session can preconfigure an AI image surface without permitting export.
 */
data class MediaCaptureRequest(
    val recordingFile: File? = null,
    val recordAudio: Boolean = false,
    val aiImages: Boolean = false,
    val aiPcm: Boolean = false,
    val cameraId: String = "0",
    val maxDurationMillis: Long = 2 * 60 * 60 * 1000L
) {
    init {
        require(recordingFile != null || aiImages || aiPcm)
        require(!recordAudio || recordingFile != null)
        require(cameraId.isNotBlank())
        require(maxDurationMillis in 1000L..4 * 60 * 60 * 1000L)
    }
    // Conservative single-file profile until >4 GiB writer behavior is verified on Puck.
    val effectiveDurationMillis get() = if (recordingFile != null)
        minOf(maxDurationMillis, RecordingBudget.MAX_DURATION_MS) else maxDurationMillis
    internal val needsCamera get() = recordingFile != null || aiImages
    internal val needsMic get() = recordAudio || aiPcm
}

enum class MediaPhase { STARTING, ACTIVE, STOPPING, FINISHED, FAILED }
enum class MediaEnd {
    USER_STOP, CANCELLED, DURATION_LIMIT, LOW_STORAGE, THERMAL_LIMIT, AUTHORIZATION_REVOKED,
    PERMISSION_REQUIRED, CAMERA_BUSY, MIC_BUSY, UNSUPPORTED, CAMERA_ERROR, AUDIO_ERROR,
    ENCODER_ERROR, STORAGE_ERROR, NO_FRAMES, CLEANUP_UNCONFIRMED, POLICY_STOP
}
internal class MediaStopReason {
    private val reason = java.util.concurrent.atomic.AtomicReference<MediaEnd?>()
    val value: MediaEnd? get() = reason.get()
    fun request(value: MediaEnd) {
        require(value in setOf(MediaEnd.USER_STOP, MediaEnd.CANCELLED,
            MediaEnd.PERMISSION_REQUIRED, MediaEnd.AUTHORIZATION_REVOKED, MediaEnd.POLICY_STOP))
        reason.compareAndSet(null, value)
    }
}

enum class MediaClockQuality { UNKNOWN, MONOTONIC, AUDIO_ESTIMATED }

data class MediaSize(val width: Int, val height: Int) {
    val pixels get() = width.toLong() * height
    init { require(width > 0 && height > 0) }
}
data class MediaRect(val left: Int, val top: Int, val right: Int, val bottom: Int)
data class VideoProfile(val size: MediaSize, val fps: Int, val encoder: String, val bitRate: Int)
data class MediaState(
    val generation: Long,
    val phase: MediaPhase = MediaPhase.STARTING,
    val cameraActive: Boolean = false,
    val microphoneActive: Boolean = false,
    val recordingActive: Boolean = false,
    val profile: VideoProfile? = null,
    val imageSize: MediaSize? = null,
    val cameraCrop: MediaRect? = null,
    val videoFrames: Long = 0,
    val cameraFrames: Long = 0,
    val cameraCaptureFailures: Long = 0,
    val imageFrames: Long = 0,
    val imageFailures: Long = 0,
    val pcmSamples: Long = 0,
    val audioPackets: Long = 0,
    val firstVideoUs: Long? = null,
    val lastVideoUs: Long? = null,
    val firstAudioUs: Long? = null,
    val lastAudioUs: Long? = null,
    val audioClock: MediaClockQuality = MediaClockQuality.UNKNOWN,
    val audioClockMaxErrorUs: Long? = null,
    val microphoneRouteType: Int? = null,
    val microphoneIssue: MediaEnd? = null,
    val cameraReleaseConfirmed: Boolean = true,
    val microphoneReleaseConfirmed: Boolean = true,
    val aecEnabled: Boolean = false,
    val nsEnabled: Boolean = false,
    val end: MediaEnd? = null,
    val completedFile: File? = null,
    val finalizationIssue: MediaEnd? = null,
    val captureIssue: MediaEnd? = null,
    val pcmOmittedFrames: Long = 0,
    val pcmDeliveryGapFrames: Long = 0,
    val pcmEncoderOverruns: Long = 0,
    val pcmStaleFrames: Long = 0,
    val audioMaxObservedBacklogSamples: Long = 0,
    val audioClockDiscontinuities: Long = 0,
    val audioClockReanchors: Long = 0,
    val audioClockRecoveryPending: Boolean = false,
    val microphoneLateCloseConfirmed: Boolean? = null,
    val fileSizeLimitReached: Boolean = false,
    val cameraCallbackDrops: Long = 0,
    val orphanRecovery: RecoveryResult? = null
)

/** Copied JPEG/PCM; one mutable byte-array owner per consumer. No replay, no persistence. */
data class MediaImage(
    val generation: Long, val authorizationEpoch: Long, val sequence: Long,
    val monotonicNanos: Long, val width: Int, val height: Int, val jpeg: ByteArray
)
data class MediaPcm(
    val generation: Long, val authorizationEpoch: Long, val sequence: Long,
    val monotonicNanos: Long, val sampleRate: Int, val channels: Int, val pcm: ByteArray
)

/** Same process gate for the legacy CameraSource and P capture engine.
 * A missing CameraDevice.onClosed or uncertain release intentionally retains ownership.
 */
internal object CameraOwnership {
    private val busy = AtomicBoolean()
    fun acquire(): AutoCloseable? =
        if (busy.compareAndSet(false, true)) {
            val released = AtomicBoolean()
            AutoCloseable { if (released.compareAndSet(false, true)) busy.set(false) }
        } else null
}

internal object MediaGeneration {
    private val value = AtomicLong()
    fun next(): Long = value.incrementAndGet()
}

/** Bounded fan-out; producer never waits for network or consumer.
 * No replay, epoch and freshness rechecked at delivery. Sequence gaps expose overflow.
 * Each consumer receives its own array; downstream must also validate epoch before send.
 */
internal class MediaFanout<T>(
    private val now: () -> Long,
    private val currentEpoch: () -> Long?,
    private val active: () -> Boolean,
    private val timestamp: (T) -> Long,
    private val epoch: (T) -> Long,
    private val copy: (T) -> T,
    private val maxAgeNanos: Long,
    capacity: Int = 1
) {
    private val bus = MutableSharedFlow<T>(
        replay = 0, extraBufferCapacity = capacity, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val hasSubscribers get() = bus.subscriptionCount.value > 0
    fun valid(value: T): Boolean {
        val age = now() - timestamp(value)
        return active() && currentEpoch() == epoch(value) && age in 0..maxAgeNanos
    }
    fun publish(value: T): Boolean = valid(value) && hasSubscribers && bus.tryEmit(value)
    fun frames(): Flow<T> = bus.filter(::valid).map(copy)
}

/** BOOTTIME conversion is only for outbound frames; MP4 tracks share System.nanoTime domain. */
internal fun elapsedTimestamp(monotonicNanos: Long, monotonicNow: Long, elapsedNow: Long): Long =
    monotonicNanos + (elapsedNow - monotonicNow)

/** Audio sample position, not read-completion timestamps, drives AAC input PTS.
 * Hardware timestamp is preferred; initial receipt fallback is explicitly labeled.
 * Follow measured oscillator drift with bounded slew; report large discontinuities.
 */
internal class AudioTimeline(private val rate: Int) {
    init { require(rate > 0) }
    private var anchor: Long? = null
    private var acquisitionAnchor: Long? = null
    private var lastPts: Long? = null
    private var lastHardwarePosition: Long? = null
    private var lastHardwareNanos: Long? = null
    private var candidateAnchor: Long? = null
    private var candidateCount = 0
    private var recovering = false
    @Volatile var quality = MediaClockQuality.UNKNOWN
        private set
    @Volatile var maxErrorUs: Long? = null
        private set
    @Volatile var discontinuities = 0L
        private set
    @Volatile var reanchors = 0L
        private set
    @Volatile var recoveryPending = false
        private set
    var acquisitionNanos = 0L
        private set
    private fun duration(frames: Long): Long = frames / rate * 1_000_000_000L +
        frames % rate * 1_000_000_000L / rate
    private fun beginRecovery() {
        if (!recovering) discontinuities++
        recovering = true
        recoveryPending = true
        quality = MediaClockQuality.AUDIO_ESTIMATED
    }
    private fun clearCandidate() { candidateAnchor = null; candidateCount = 0 }
    fun firstSample(position: Long, count: Int, receipt: Long,
        hardwarePosition: Long?, hardwareNanos: Long?): Long {
        require(position >= 0 && count > 0)
        val reset = hardwarePosition != null && lastHardwarePosition?.let { hardwarePosition < it } == true ||
            hardwareNanos != null && lastHardwareNanos?.let { hardwareNanos < it } == true
        val measured = if (!reset && hardwarePosition != null && hardwarePosition >= 0 && hardwareNanos != null &&
            hardwareNanos > 0 && kotlin.math.abs(receipt - hardwareNanos) <= 5_000_000_000L)
            hardwareNanos - duration(hardwarePosition) else null
        val advanced = measured != null &&
            (lastHardwarePosition == null || hardwarePosition!! > lastHardwarePosition!!) &&
            (lastHardwareNanos == null || hardwareNanos!! > lastHardwareNanos!!)
        if (measured != null && advanced) {
            lastHardwarePosition = hardwarePosition
            lastHardwareNanos = hardwareNanos
        }
        val estimated = receipt - duration(position + count)
        val bound = (duration(count.toLong()) / 1000).coerceAtLeast(1)
        if (anchor == null) {
            anchor = measured ?: estimated
            acquisitionAnchor = anchor
            quality = if (measured != null) MediaClockQuality.MONOTONIC else MediaClockQuality.AUDIO_ESTIMATED
        } else {
            if (reset) { beginRecovery(); clearCandidate() }
            if (measured != null) {
                val ptsError = measured - checkNotNull(anchor)
                maxErrorUs = maxOf(maxErrorUs ?: 0, kotlin.math.abs(ptsError) / 1000)
                val acquisitionError = measured - checkNotNull(acquisitionAnchor)
                if (kotlin.math.abs(acquisitionError) > 100_000_000L) beginRecovery()
                if (recovering) {
                    // Require independent, advancing timestamps, a plausible sample
                    // position and small observed HAL backlog. Never retag a delayed
                    // buffered read based solely on its receipt or a repeated timestamp.
                    val backlog = hardwarePosition!! - position - count
                    val measuredStart = measured + duration(position)
                    val plausible = advanced && backlog in 0..(rate / 10).toLong() &&
                        receipt - measuredStart in duration(count.toLong())..200_000_000L
                    if (plausible) {
                        if (candidateAnchor?.let { kotlin.math.abs(measured - it) <= 2_000_000L } == true)
                            candidateCount++
                        else candidateCount = 1
                        candidateAnchor = measured
                        if (candidateCount >= 5) {
                            acquisitionAnchor = measured
                            // Positive confirmed time gap is real; a backwards jump
                            // cannot rewrite already accepted encoder PTS. Slew down.
                            if (measured > checkNotNull(anchor)) anchor = measured
                            reanchors++
                            recovering = false
                            recoveryPending = false
                            clearCandidate()
                            quality = MediaClockQuality.MONOTONIC
                        }
                    } else if (advanced) clearCandidate()
                } else {
                    acquisitionAnchor = checkNotNull(acquisitionAnchor) + acquisitionError.coerceIn(-bound, bound)
                    quality = MediaClockQuality.MONOTONIC
                }
                if (!recovering) {
                    val error = measured - checkNotNull(anchor)
                    anchor = checkNotNull(anchor) + error.coerceIn(-bound, bound)
                }
            } else if (recovering) clearCandidate()
        }
        val pts = (checkNotNull(anchor) + duration(position)).coerceAtLeast((lastPts ?: Long.MIN_VALUE) + 1)
        lastPts = pts
        // Freshness follows only a trusted acquisition anchor, not encoder PTS
        // or read receipt alone. A large change remains stale until corroborated.
        val acquired = checkNotNull(acquisitionAnchor) + duration(position)
        acquisitionNanos = minOf(receipt - duration(count.toLong()), acquired,
            measured?.plus(duration(position)) ?: acquired)
        return pts
    }
}

internal object RecordingBudget {
    const val MAX_DURATION_MS = 30 * 60 * 1000L
    const val MAX_SAMPLE_BYTES = 3L * 1024 * 1024 * 1024
    fun allows(written: Long, next: Long): Boolean =
        written in 0..MAX_SAMPLE_BYTES && next in 0..(MAX_SAMPLE_BYTES - written)
}

/** Bounded local AAC ingress; overflow is explicit, never silently drops recorded speech. */
internal class RecordingPcmQueue(capacity: Int = CAPACITY) {
    companion object {
        // 2.56s at 20ms/frame, above the 2s encoder no-progress watchdog.
        // ~80 KiB payload, plus one pending frame; not an unbounded media queue.
        const val CAPACITY = 128
    }
    private val queue = java.util.concurrent.ArrayBlockingQueue<CapturedPcm>(capacity)
    fun offer(value: CapturedPcm) = queue.offer(value)
    fun poll(): CapturedPcm? = queue.poll()
}

internal class PcmSequenceGaps {
    private var previous: MediaPcm? = null
    fun accept(frame: MediaPcm): Long {
        val old = previous
        previous = frame
        return if (old != null && old.generation == frame.generation &&
            old.authorizationEpoch == frame.authorizationEpoch)
            (frame.sequence - old.sequence - 1).coerceAtLeast(0) else 0
    }
}

/** PTS from two explicitly MONOTONIC sources, relative to one session origin.
 * Refuse bogus/future clock values rather than inventing synchronization.
 */
internal fun relativePtsUs(nanos: Long, origin: Long, now: Long): Long {
    require(nanos > 0 && nanos <= now + 100_000_000L) { "MEDIA_CLOCK_INVALID" }
    require(nanos >= origin - 1_000_000_000L) { "MEDIA_CLOCK_UNRELATED" }
    return (nanos - origin).coerceAtLeast(0) / 1000L
}

internal class TrackPts {
    var first: Long? = null
        private set
    var last: Long? = null
        private set
    var count = 0L
        private set
    fun accept(pts: Long) {
        require(pts >= 0 && (last == null || pts > last!!)) { "NON_MONOTONIC_TRACK" }
        if (first == null) first = pts
        last = pts
        count++
    }
}

/** Close streams when the capture owner finishes, even without any frame or subscriber traffic. */
internal fun <T> untilMediaCompletion(source: Flow<T>, completion: Deferred<*>): Flow<T> = channelFlow {
    if (completion.isCompleted) return@channelFlow
    val pump = launch { source.collect { send(it) } }
    try { completion.await() }
    finally { pump.cancelAndJoin() }
}.buffer(0)
