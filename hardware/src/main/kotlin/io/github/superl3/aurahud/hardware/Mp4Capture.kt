package io.github.superl3.aurahud.hardware

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.*

/** One IO owner for codecs + muxer. Camera writes directly into AVC's input Surface.
 * Audio is queued from the shared PCM read. No raw video buffer or XR compositing.
 * Only this recorder's exclusive writer calls muxer methods. A verified prefix can
 * be saved without EOS when a producer's closure is unconfirmed.
 */
internal class Mp4Capture(
    private val destination: File,
    private val profile: VideoProfile,
    private val withAudio: Boolean,
    private val originNanos: Long,
    private val orientationHint: Int?,
    private val beforeEos: () -> Unit = {}
) {
    private val writer = RecordingWriterFence()
    private var temporary: File? = null
    private var muxer: MediaMuxer? = null
    private var muxStarted = false
    private var muxStopped = false
    private var video: MediaCodec? = null
    private var audio: MediaCodec? = null
    private var surface: Surface? = null
    private var videoStarted = false
    private var audioStarted = false
    private var videoEos = false
    private var audioEos = !withAudio
    private var audioEosQueued = !withAudio
    private var lastAudioInputUs = -1L
    private var nextAudioUs = 0L
    private var videoIndex = -1
    private var audioIndex = -1
    private var firstVideoKey = false
    private var sampleBytes = 0L
    var sizeLimitReached = false
        private set
    var finalizationIssue: MediaEnd? = null
        private set
    private data class Pending(val video: Boolean, val bytes: ByteArray, val pts: Long, val flags: Int)
    private val pending = ArrayDeque<Pending>()
    private var pendingBytes = 0L
    private val maxPending = 8L * 1024 * 1024
    val videoPts = TrackPts()
    val audioPts = TrackPts()
    val inputSurface get() = checkNotNull(surface)
    val recording get() = muxStarted && !muxStopped && videoPts.count > 0
    val freeBytes get() = destination.parentFile?.usableSpace ?: 0L

    fun start(): Unit = writer.write<Unit> {
        if (destination.exists()) throw MediaFailure(MediaEnd.STORAGE_ERROR)
        val dir = destination.parentFile ?: throw MediaFailure(MediaEnd.STORAGE_ERROR)
        if ((!dir.exists() && !dir.mkdirs()) || !dir.isDirectory || freeBytes < 128L * 1024 * 1024)
            throw MediaFailure(MediaEnd.LOW_STORAGE)
        val partial = File.createTempFile(".aurahud-", ".mp4.partial", dir)
        temporary = partial
        muxer = MediaMuxer(partial.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also {
            orientationHint?.takeIf { angle -> angle in setOf(0, 90, 180, 270) }?.let(it::setOrientationHint)
        }
        val v = MediaCodec.createByCodecName(profile.encoder)
        video = v
        val vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,
            profile.size.width, profile.size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, profile.bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, profile.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        }
        v.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        surface = v.createInputSurface()
        v.start()
        videoStarted = true
        if (withAudio) {
            val a = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            audio = a
            val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, PCM_FRAME_SAMPLES * 2)
            }
            a.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            a.start()
            audioStarted = true
        }
    }

    /** Caller retains at most one not-yet-queued PCM chunk and checks stall timeout. */
    fun queueAudio(chunk: CapturedPcm): Boolean = writer.write {
        val codec = checkNotNull(audio)
        check(!audioEosQueued)
        val index = codec.dequeueInputBuffer(0)
        if (index < 0) return@write false
        val pts = relativePtsUs(chunk.nanos, originNanos, System.nanoTime())
        require(pts > lastAudioInputUs)
        val buffer = checkNotNull(codec.getInputBuffer(index))
        buffer.clear()
        require(buffer.remaining() >= chunk.data.size)
        buffer.put(chunk.data)
        codec.queueInputBuffer(index, 0, chunk.data.size, pts, 0)
        lastAudioInputUs = pts
        nextAudioUs = pts + chunk.sampleCount * 1_000_000L / SAMPLE_RATE
        true
    }

    fun drain() = writer.write { drainOwned() }

    private fun drainOwned() {
        video?.let { if (!videoEos) drainTrack(it, true) }
        audio?.let { if (!audioEos) drainTrack(it, false) }
    }

    private fun drainTrack(codec: MediaCodec, isVideo: Boolean) {
        val info = MediaCodec.BufferInfo()
        // Bound each pass; neither audio nor video can starve the other.
        repeat(32) {
            when (val index = codec.dequeueOutputBuffer(info, 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> return
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(!muxStarted)
                    if (isVideo) {
                        check(videoIndex < 0)
                        videoIndex = checkNotNull(muxer).addTrack(codec.outputFormat)
                    } else {
                        check(audioIndex < 0)
                        audioIndex = checkNotNull(muxer).addTrack(codec.outputFormat)
                    }
                    maybeStartMux()
                }
                else -> if (index >= 0) {
                    try {
                        if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val data = checkNotNull(codec.getOutputBuffer(index)).duplicate().apply {
                                position(info.offset); limit(info.offset + info.size)
                            }.slice()
                            val pts = if (isVideo) relativePtsUs(
                                Math.multiplyExact(info.presentationTimeUs, 1000L), originNanos, System.nanoTime())
                                else info.presentationTimeUs
                            val flags = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME
                            if (muxStarted) write(isVideo, data, pts, flags)
                            else {
                                if (pendingBytes + info.size > maxPending)
                                    throw MediaFailure(MediaEnd.ENCODER_ERROR)
                                val bytes = ByteArray(info.size)
                                data.get(bytes)
                                pending.addLast(Pending(isVideo, bytes, pts, flags))
                                pendingBytes += bytes.size
                            }
                        }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            if (isVideo) videoEos = true else audioEos = true
                            return
                        }
                    } finally { codec.releaseOutputBuffer(index, false) }
                }
            }
        }
    }

    private fun maybeStartMux() {
        if (muxStarted || videoIndex < 0 || (withAudio && audioIndex < 0)) return
        checkNotNull(muxer).start()
        muxStarted = true
        // Preserve chronology across staged tracks; per-track monotonicity enforced by write().
        pending.sortedBy { it.pts }.forEach { write(it.video, ByteBuffer.wrap(it.bytes), it.pts, it.flags) }
        pending.clear()
        pendingBytes = 0
    }

    private fun write(isVideo: Boolean, buffer: ByteBuffer, pts: Long, flags: Int) {
        val track = if (isVideo) videoPts else audioPts
        if (isVideo && track.count == 0L) {
            firstVideoKey = (flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
            check(firstVideoKey) { "FIRST_AVC_SAMPLE_NOT_KEY" }
        }
        require(pts >= 0 && (track.last == null || pts > track.last!!)) { "NON_MONOTONIC_TRACK" }
        if (!RecordingBudget.allows(sampleBytes, buffer.remaining().toLong())) {
            sizeLimitReached = true
            throw MediaFailure(MediaEnd.DURATION_LIMIT)
        }
        val info = MediaCodec.BufferInfo().apply { set(0, buffer.remaining(), pts, flags) }
        checkNotNull(muxer).writeSampleData(if (isVideo) videoIndex else audioIndex, buffer, info)
        track.accept(pts)
        sampleBytes += info.size
    }

    /** Full EOS only after both producers have confirmed closure. Otherwise one
     * nonblocking output-drain pass, no input/EOS, then stop only our muxer. Camera
     * surfaces/codecs are NOT released here; engine retains uncertain leases. */
    suspend fun finish(mode: RecordingFinishMode = RecordingFinishMode.CLOSED_INPUTS): File =
        writer.finish {
        val part = checkNotNull(temporary)
        finalizationIssue = finalizeRecordingPrefix(part, destination, drain = {
            if (sizeLimitReached) null
            else if (mode == RecordingFinishMode.PREFIX_ONLY) {
                // Fixed number of dequeueOutputBuffer(..., 0) operations. No waiting
                // for a still-live producer to end or signalling EOS to its surface.
                drainOwned()
                null
            } else {
                beforeEos()
                checkNotNull(video).signalEndOfInputStream()
                val ended = withTimeoutOrNull(5000) {
                    while (!videoEos || !audioEos) {
                        if (!audioEosQueued) {
                            val codec = checkNotNull(audio)
                            val index = codec.dequeueInputBuffer(0)
                            if (index >= 0) {
                                codec.queueInputBuffer(index, 0, 0, nextAudioUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                audioEosQueued = true
                            }
                        }
                        drainOwned()
                        if (!videoEos || !audioEos) delay(5)
                    }
                    true
                } == true
                if (ended) null else MediaEnd.ENCODER_ERROR
            }
        }, stop = {
            if (!muxStarted || videoPts.count == 0L || !firstVideoKey || (withAudio && audioPts.count == 0L))
                throw MediaFailure(MediaEnd.NO_FRAMES)
            val m = checkNotNull(muxer)
            m.stop()
            muxStopped = true
            m.release()
            muxer = null
        }, validate = {
            // Stop success alone does not establish a usable file. Verify the
            // container and readable first/tail samples; full decode remains S7.
            inspectMp4(it, withAudio, videoPts.last!! - videoPts.first!!,
                if (withAudio) audioPts.last!! - audioPts.first!! else null)
        })
        if (sizeLimitReached && finalizationIssue == MediaEnd.DURATION_LIMIT) finalizationIssue = null
        temporary = null
        destination
    }

    /** Only when the camera is confirmed closed. A failed release retains its
     * handle and the engine's camera lease. Never delete potentially recorded data. */
    fun closeAndConfirm(): Boolean = writer.cleanup {
        var safe = true
        fun cleanup(block: () -> Unit): Boolean = runCatching(block).isSuccess.also {
            if (!it) safe = false
        }
        video?.let { v ->
            if (videoStarted) runCatching { v.stop() }
            if (cleanup { v.release() }) video = null
        }
        audio?.let { a ->
            if (audioStarted) runCatching { a.stop() }
            if (cleanup { a.release() }) audio = null
        }
        // A codec whose release failed may still own its input surface.
        if (video == null) surface?.let { if (cleanup { it.release() }) surface = null }
        else safe = false
        muxer?.let { m ->
            if (muxStarted && !muxStopped && cleanup { m.stop() }) muxStopped = true
            if (cleanup { m.release() }) muxer = null
        }
        // Only empty, never-started codec attempts can be removed automatically.
        temporary?.let {
            if (safe && muxer == null && !muxStarted && it.exists() &&
                it.length() == 0L && !it.delete()) safe = false
        }
        pending.clear()
        pendingBytes = 0
        safe
    }
}
