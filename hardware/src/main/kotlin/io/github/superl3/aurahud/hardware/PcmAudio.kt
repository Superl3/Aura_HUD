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
internal data class CapturedPcm(val data: ByteArray, val nanos: Long, val sampleCount: Int,
    val acquisitionNanos: Long = nanos, val authorizationEpoch: Long? = null)

/** AudioRecord owner, used only with the composition's PCM lease already acquired.
 * The encoder and AI publisher use the same read, not separate AudioRecords.
 */
internal class PcmInput(private val voice: Boolean) {
    @Volatile private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var unconfirmed = false
    private val samples = ShortArray(PCM_FRAME_SAMPLES)
    private var count = 0
    private val chunkEpoch = PcmChunkEpoch()
    @Volatile var maxObservedBacklogSamples = 0L
        private set
    private val timestamp = AudioTimestamp()
    val timeline = AudioTimeline(SAMPLE_RATE)
    @Volatile var totalSamples = 0L
        private set
    @Volatile var lastReadNanos = System.nanoTime()
        private set
    val routeType get() = runCatching { record?.routedDevice?.type }.getOrNull()
    val aecEnabled get() = runCatching { aec?.enabled == true }.getOrDefault(false)
    val nsEnabled get() = runCatching { ns?.enabled == true }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    fun start(allowed: () -> Boolean) {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw MediaFailure(MediaEnd.UNSUPPORTED)
        val sources = if (voice) listOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.MIC)
            else listOf(MediaRecorder.AudioSource.MIC)
        openApprovedMicSource(sources, allowed, build = { source ->
            AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(maxOf(min, PCM_FRAME_SAMPLES * 2 * 32)).build()
        }, prepare = { r ->
            record = r
            if (!allowed()) throw MediaFailure(MediaEnd.AUTHORIZATION_REVOKED)
            if (r.state != AudioRecord.STATE_INITIALIZED || r.sampleRate != SAMPLE_RATE || r.channelCount != 1)
                false
            else {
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
                r.recordingState == AudioRecord.RECORDSTATE_RECORDING
            }
        }, release = { closeAndConfirm() })
        lastReadNanos = System.nanoTime()
    }

    fun read(epoch: Long?): CapturedPcm? {
        val r = checkNotNull(record)
        val n = r.read(samples, count, samples.size - count, AudioRecord.READ_NON_BLOCKING)
        if (n < 0) throw MediaFailure(MediaEnd.AUDIO_ERROR)
        if (n == 0) return null
        lastReadNanos = System.nanoTime()
        chunkEpoch.append(count, epoch)
        count += n
        if (count != samples.size) return null
        val haveTimestamp = r.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
        val start = timeline.firstSample(totalSamples, count, lastReadNanos,
            timestamp.framePosition.takeIf { haveTimestamp }, timestamp.nanoTime.takeIf { haveTimestamp })
        if (haveTimestamp) maxObservedBacklogSamples = maxOf(maxObservedBacklogSamples,
            (timestamp.framePosition - totalSamples - count).coerceAtLeast(0))
        val chunk = CapturedPcm(pcm16le(samples, count), start, count, timeline.acquisitionNanos, chunkEpoch.value)
        totalSamples += count
        count = 0
        chunkEpoch.reset()
        return chunk
    }

    fun closeAndConfirm(): Boolean {
        val r = record
        if (r != null) {
            runCatching { if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) r.stop() }.onFailure { unconfirmed = true }
            aec?.let { effect ->
                if (runCatching { effect.release() }.isSuccess) aec = null else unconfirmed = true
            }
            ns?.let { effect ->
                if (runCatching { effect.release() }.isSuccess) ns = null else unconfirmed = true
            }
            if (runCatching { r.release() }.isSuccess) record = null else unconfirmed = true
        }
        return !unconfirmed
    }
}

/** One chunk may contain multiple nonblocking reads. Never relabel any part of a
 * pre-approval or old-generation chunk with a new external epoch. */
internal class PcmChunkEpoch {
    var value: Long? = null
        private set
    fun append(alreadyRead: Int, epoch: Long?) {
        value = if (alreadyRead == 0) epoch else value?.takeIf { it == epoch }
    }
    fun reset() { value = null }
}

/** The actual AudioRecord construction loop. Only source-specific configuration/
 * initialization failures can try the next already-approved source. Consent,
 * permission and uncertain release are terminal, never fallback triggers. */
internal fun <T : Any> openApprovedMicSource(sources: List<Int>, allowed: () -> Boolean,
    build: (Int) -> T, prepare: (T) -> Boolean, release: (T) -> Boolean): T {
    for (source in sources) {
        if (!allowed()) throw MediaFailure(MediaEnd.AUTHORIZATION_REVOKED)
        val candidate = try { build(source) }
        catch (_: IllegalArgumentException) { continue }
        catch (_: IllegalStateException) { continue }
        catch (_: UnsupportedOperationException) { continue }
        var kept = false
        try {
            if (prepare(candidate)) {
                kept = true
                return candidate
            }
        } catch (_: IllegalArgumentException) {}
        catch (_: IllegalStateException) {}
        catch (_: UnsupportedOperationException) {}
        finally {
            if (!kept && !release(candidate)) throw MediaFailure(MediaEnd.CLEANUP_UNCONFIRMED)
        }
    }
    throw MediaFailure(MediaEnd.UNSUPPORTED)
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
        mutableState.value=PlaybackState(generation=generation,presentedSamples=0L,releaseConfirmed=false)
        val focused = AtomicBoolean()
        var result = PlaybackEnd.CANCELLED
        var safe = true
        try {
            val audioManager = manager ?: return@coroutineScope PlaybackEnd.OUTPUT_ERROR.also { result = it }
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attributes).setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(true)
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
                    mutableState.value = PlaybackState(generation, true, t.routedDevice?.type,releaseConfirmed=false)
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
                        mutableState.value = PlaybackState(generation, true, t.routedDevice?.type, samples,releaseConfirmed=false)
                    }
                    // A short final buffer may be below AudioTrack's streaming
                    // start/restart threshold. Lower it at EOF, not mid-stream.
                    // stop()/flush() reset the playback head; never use either
                    // to infer presented audio. A stalled/unknown head is an error.
                    val drained = drainPresentedTail(samples,
                        { t.playbackHeadPosition.toLong() and 0xffffffffL },
                        {
                            if(android.os.Build.VERSION.SDK_INT>=31)
                                t.setStartThresholdInFrames(1)
                        }, { allowed() && focused.get() })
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

/** Production EOF drain. Only the Android head can certify completion; never
 * inject silence, estimate samples from time, or reset the head to force success. */
internal suspend fun drainPresentedTail(written:Long,head:()->Long,
    lowerStartThreshold:()->Unit,allowed:()->Boolean):Boolean {
    if(!allowed()) throw CancellationException("PLAYBACK_GATE")
    if(head()>=written) return true
    lowerStartThreshold()
    return withTimeoutOrNull(2000) {
        while(true) {
            if(!allowed()) throw CancellationException("PLAYBACK_GATE")
            if(head()>=written) return@withTimeoutOrNull true
            delay(10)
        }
        @Suppress("UNREACHABLE_CODE")
        false
    } == true
}
