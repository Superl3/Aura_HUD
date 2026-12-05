package io.github.superl3.aurahud.hardware

import android.annotation.SuppressLint
import android.content.Context
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal const val PCM_FRAME_SAMPLES = 320
internal data class CapturedPcm(val data: ByteArray, val nanos: Long, val sampleCount: Int)

/** AudioRecord owner, used only with the composition's PCM lease already acquired.
 * The encoder and AI publisher use the same read, not separate AudioRecords.
 */
internal class PcmInput(private val voice: Boolean) {
    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var unconfirmed = false
    private val samples = ShortArray(PCM_FRAME_SAMPLES)
    private var count = 0
    private val timestamp = AudioTimestamp()
    val timeline = AudioTimeline(SAMPLE_RATE)
    var totalSamples = 0L
        private set
    var lastReadNanos = System.nanoTime()
        private set
    val routeType get() = record?.routedDevice?.type
    val aecEnabled get() = runCatching { aec?.enabled == true }.getOrDefault(false)
    val nsEnabled get() = runCatching { ns?.enabled == true }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    fun start(allowed: () -> Boolean) {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw MediaFailure(MediaEnd.UNSUPPORTED)
        val sources = if (voice) listOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.MIC)
            else listOf(MediaRecorder.AudioSource.MIC)
        for (source in sources) {
            if (!allowed()) throw MediaFailure(MediaEnd.AUTHORIZATION_REVOKED)
            val r = AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(maxOf(min, PCM_FRAME_SAMPLES * 2 * 16)).build()
            record = r
            if (r.state != AudioRecord.STATE_INITIALIZED || r.sampleRate != SAMPLE_RATE || r.channelCount != 1) {
                if (!closeAndConfirm()) throw MediaFailure(MediaEnd.CLEANUP_UNCONFIRMED)
                continue
            }
            if (voice) {
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = runCatching { AcousticEchoCanceler.create(r.audioSessionId) }.getOrNull()
                    runCatching { aec?.enabled = true }
                }
                if (NoiseSuppressor.isAvailable()) {
                    ns = runCatching { NoiseSuppressor.create(r.audioSessionId) }.getOrNull()
                    runCatching { ns?.enabled = true }
                }
            }
            if (!allowed()) throw MediaFailure(MediaEnd.AUTHORIZATION_REVOKED)
            r.startRecording()
            if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MediaFailure(MediaEnd.AUDIO_ERROR)
            lastReadNanos = System.nanoTime()
            return
        }
        throw MediaFailure(MediaEnd.UNSUPPORTED)
    }

    fun read(): CapturedPcm? {
        val r = checkNotNull(record)
        val n = r.read(samples, count, samples.size - count, AudioRecord.READ_NON_BLOCKING)
        if (n < 0) throw MediaFailure(MediaEnd.AUDIO_ERROR)
        if (n == 0) return null
        lastReadNanos = System.nanoTime()
        count += n
        if (count != samples.size) return null
        val haveTimestamp = r.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
        val start = timeline.firstSample(totalSamples, count, lastReadNanos,
            timestamp.framePosition.takeIf { haveTimestamp }, timestamp.nanoTime.takeIf { haveTimestamp })
        val chunk = CapturedPcm(pcm16le(samples, count), start, count)
        totalSamples += count
        count = 0
        return chunk
    }

    fun closeAndConfirm(): Boolean {
        val r = record
        if (r != null) {
            runCatching { if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) r.stop() }
            runCatching { aec?.release() }.onFailure { unconfirmed = true }; aec = null
            runCatching { ns?.release() }.onFailure { unconfirmed = true }; ns = null
            runCatching { r.release() }.onFailure { unconfirmed = true }
        }
        record = null
        return !unconfirmed
    }
}

data class PlaybackPcm(val generation: Long, val bytes: ByteArray)
enum class PlaybackEnd { COMPLETED, BUSY, FOCUS_DENIED, FOCUS_LOST, REVOKED, OUTPUT_ERROR, CANCELLED }
data class PlaybackState(
    val generation: Long? = null, val playing: Boolean = false,
    val routeType: Int? = null, val writtenSamples: Long = 0,
    val end: PlaybackEnd? = null,
    val presentedSamples: Long? = null,
    val releaseConfirmed: Boolean = true
)

/** AI response playback. No forced system route/mode, no microphone acquisition.
 * A fresh generation is required per response. Cancel and join for barge-in.
 * Caller must keep its producer bounded; this sink never queues full responses.
 */
class PcmSpeaker(context: Context) {
    private val context = context.applicationContext
    private val manager get() = context.getSystemService(AudioManager::class.java)
    private val mutableState = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = mutableState.asStateFlow()
    private companion object { val busy = AtomicBoolean() }

    suspend fun play(generation: Long, sampleRate: Int, frames: Flow<PlaybackPcm>,
        allowed: () -> Boolean): PlaybackEnd = coroutineScope {
        require(generation > 0 && sampleRate in setOf(16000, 24000, 44100, 48000))
        if (!allowed()) return@coroutineScope PlaybackEnd.REVOKED
        if (!busy.compareAndSet(false, true)) return@coroutineScope PlaybackEnd.BUSY
        mutableState.value=PlaybackState(generation=generation,presentedSamples=0L)
        val focused = AtomicBoolean()
        var result = PlaybackEnd.CANCELLED
        var safe = true
        try {
            val audioManager = manager ?: return@coroutineScope PlaybackEnd.OUTPUT_ERROR.also { result = it }
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attributes).setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener({ change ->
                    // Do not replay after focus interruptions; even duck cancels this response.
                    if (change != AudioManager.AUDIOFOCUS_GAIN) focused.set(false)
                }, Handler(context.mainLooper)).build()
            val worker = async(Dispatchers.IO) {
                var track: AudioTrack? = null
                var requestedFocus = false
                try {
                    if (!allowed()) return@async PlaybackEnd.REVOKED
                    focused.set(true)
                    requestedFocus = audioManager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                    if (!requestedFocus) return@async PlaybackEnd.FOCUS_DENIED
                    val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT)
                    if (min <= 0) return@async PlaybackEnd.OUTPUT_ERROR
                    val t = AudioTrack.Builder().setAudioAttributes(attributes)
                        .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setBufferSizeInBytes(maxOf(min, sampleRate * 2 / 10)).build()
                    track = t
                    if (t.state != AudioTrack.STATE_INITIALIZED) return@async PlaybackEnd.OUTPUT_ERROR
                    if (!focused.get()) return@async PlaybackEnd.FOCUS_LOST
                    if (!allowed()) return@async PlaybackEnd.REVOKED
                    t.play()
                    if (t.playState != AudioTrack.PLAYSTATE_PLAYING) return@async PlaybackEnd.OUTPUT_ERROR
                    var samples = 0L
                    mutableState.value = PlaybackState(generation, true, t.routedDevice?.type)
                    frames.collect { frame ->
                        if (frame.generation != generation) return@collect
                        require(frame.bytes.size % 2 == 0 && frame.bytes.size <= sampleRate * 2 / 5)
                        val data = frame.bytes.copyOf()
                        var offset = 0
                        var lastWrite = System.nanoTime()
                        while (offset < data.size) {
                            ensureActive()
                            if (!allowed() || !focused.get()) throw CancellationException("PLAYBACK_GATE")
                            val n = t.write(data, offset, data.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                            if (n < 0 || n % 2 != 0) throw MediaFailure(MediaEnd.AUDIO_ERROR)
                            if (n == 0) {
                                if (System.nanoTime() - lastWrite > 2_000_000_000L)
                                    throw MediaFailure(MediaEnd.AUDIO_ERROR)
                                delay(5)
                            } else {
                                offset += n; samples += n / 2
                                lastWrite = System.nanoTime()
                            }
                        }
                        mutableState.value = PlaybackState(generation, true, t.routedDevice?.type, samples)
                    }
                    // EOF is not barge-in: let the hardware play queued tail, bounded.
                    val drained = withTimeoutOrNull(2000) {
                        while ((t.playbackHeadPosition.toLong() and 0xffffffffL) < samples) {
                            if (!allowed() || !focused.get()) throw CancellationException("PLAYBACK_GATE")
                            delay(10)
                        }
                        true
                    } == true
                    if (drained) PlaybackEnd.COMPLETED else PlaybackEnd.OUTPUT_ERROR
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { PlaybackEnd.OUTPUT_ERROR }
                finally {
                    track?.let {
                        // Pause first; read played head before flush resets it. This is the
                        // AudioTrack presented frame count, not physical acoustic measurement.
                        runCatching { it.pause() }.onFailure { safe=false }
                        val presented=runCatching { it.playbackHeadPosition.toLong() and 0xffffffffL }.getOrNull()
                        mutableState.value=mutableState.value.copy(generation=generation, presentedSamples=presented)
                        runCatching { it.flush() }.onFailure { safe=false }
                        runCatching { it.stop() }
                        runCatching { it.release() }.onFailure { safe = false }
                    }
                    if (requestedFocus) runCatching { audioManager.abandonAudioFocusRequest(focus) }
                        .onFailure { safe = false }
                }
            }
            val watchdog = launch {
                while (worker.isActive) {
                    if (!allowed() || (mutableState.value.playing && !focused.get())) {
                        worker.cancel(); break
                    }
                    delay(20)
                }
            }
            try {
                result = worker.await()
            } catch (e: CancellationException) {
                if (!currentCoroutineContext().isActive) throw e
                result = if (!allowed()) PlaybackEnd.REVOKED
                    else if (!focused.get()) PlaybackEnd.FOCUS_LOST else PlaybackEnd.CANCELLED
            } finally {
                withContext(NonCancellable) { worker.cancelAndJoin(); watchdog.cancelAndJoin() }
            }
            result
        } finally {
            mutableState.value = mutableState.value.copy(generation = generation, playing = false, end = result, releaseConfirmed = safe)
            if (safe) busy.set(false) // uncertain teardown is fail-closed
        }
    }
}
