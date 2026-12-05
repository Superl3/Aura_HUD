package io.github.superl3.aurahud.hardware

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*

/** P-local adapter until M3 freezes the public shared contract. All grants default to denied. */
data class MediaAuthorization(
    val captureAllowed: Boolean = false,
    val localRecordingAllowed: Boolean = false,
    // M3 issues a strictly increasing positive epoch for each new external authorization/
    // connection. Null immediately invalidates queued images or PCM. Never reuse an epoch.
    val imageEpoch: Long? = null,
    val pcmEpoch: Long? = null
) {
    init { require(imageEpoch == null || imageEpoch > 0); require(pcmEpoch == null || pcmEpoch > 0) }
}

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
    internal val needsCamera get() = recordingFile != null || aiImages
    internal val needsMic get() = recordAudio || aiPcm
}

enum class MediaPhase { STARTING, ACTIVE, STOPPING, FINISHED, FAILED }
enum class MediaEnd {
    USER_STOP, CANCELLED, DURATION_LIMIT, LOW_STORAGE, THERMAL_LIMIT, AUTHORIZATION_REVOKED,
    PERMISSION_REQUIRED, CAMERA_BUSY, MIC_BUSY, UNSUPPORTED, CAMERA_ERROR, AUDIO_ERROR,
    ENCODER_ERROR, STORAGE_ERROR, NO_FRAMES, CLEANUP_UNCONFIRMED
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
    val completedFile: File? = null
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
    private val maxAgeNanos: Long
) {
    private val bus = MutableSharedFlow<T>(
        replay = 0, extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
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
 * After anchor, report drift rather than silently jump the audio track clock.
 */
internal class AudioTimeline(private val rate: Int) {
    init { require(rate > 0) }
    private var anchor: Long? = null
    var quality = MediaClockQuality.UNKNOWN
        private set
    var maxErrorUs: Long? = null
        private set
    private fun duration(frames: Long): Long = frames / rate * 1_000_000_000L +
        frames % rate * 1_000_000_000L / rate
    fun firstSample(position: Long, count: Int, receipt: Long,
        hardwarePosition: Long?, hardwareNanos: Long?): Long {
        require(position >= 0 && count > 0)
        val measured = if (hardwarePosition != null && hardwarePosition >= 0 && hardwareNanos != null &&
            hardwareNanos > 0 && kotlin.math.abs(receipt - hardwareNanos) <= 5_000_000_000L)
            hardwareNanos - duration(hardwarePosition) else null
        if (anchor == null) {
            anchor = measured ?: (receipt - duration(position + count))
            quality = if (measured != null) MediaClockQuality.MONOTONIC else MediaClockQuality.AUDIO_ESTIMATED
        }
        if (measured != null) {
            val error = kotlin.math.abs(measured - checkNotNull(anchor)) / 1000
            maxErrorUs = maxOf(maxErrorUs ?: 0, error)
        }
        return checkNotNull(anchor) + duration(position)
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
