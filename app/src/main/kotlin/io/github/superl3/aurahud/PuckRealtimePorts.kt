package io.github.superl3.aurahud

import android.graphics.BitmapFactory
import android.os.SystemClock
import io.github.superl3.aurahud.assistant.realtime.*
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.hardware.*
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

/** Direct P JPEG/PCM consumer. No second camera or microphone, no re-encoding JPEG.
 * Reject missing PCM sequence numbers instead of hiding dropped speech. */
internal class PuckRealtimeMedia(
    private val session: MediaCaptureSession,
    private val grant: ExternalMediaGrant,
    private val valid: ()->Boolean
):RealtimeMedia {
    override val epoch get()=if(valid() && !session.completion.isCompleted) session.generation else -1L
    override fun audio():Flow<RealtimeAudioSample> = flow {
        var previous:Long?=null
        session.pcmFrames().collect { sample ->
            if(!valid() || sample.authorizationEpoch!=grant.epoch || !session.canSend(sample))
                return@collect
            if(previous?.let { sample.sequence!=it+1 }==true)
                throw RealtimeFailure(RealtimeIssue.MEDIA)
            previous=sample.sequence
            emit(RealtimeAudioSample(sample.generation,AudioFrame(sample.pcm,sample.sampleRate,
                sample.channels,sample.monotonicNanos,DataOrigin.DEVICE)))
        }
    }
    override fun visuals(source:VisualSource):Flow<VisualSample> {
        if(source!=VisualSource.REAL_CAMERA || !grant.images) return emptyFlow()
        return session.imageFrames().conflate().mapNotNull { frame ->
            if(!valid() || frame.authorizationEpoch!=grant.epoch || !session.canSend(frame) ||
                frame.jpeg.size !in 4..196608 || frame.width !in 1..768 || frame.height !in 1..768)
                return@mapNotNull null
            val luma=withContext(Dispatchers.Default) {
                val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                BitmapFactory.decodeByteArray(frame.jpeg,0,frame.jpeg.size,opts)
                if(opts.outWidth!=frame.width || opts.outHeight!=frame.height) return@withContext null
                val b=BitmapFactory.decodeByteArray(frame.jpeg,0,frame.jpeg.size,
                    BitmapFactory.Options().apply { inSampleSize=4 }) ?: return@withContext null
                try { ByteArray(64) { i ->
                    val p=b.getPixel((i%8*b.width/8).coerceAtMost(b.width-1),
                        (i/8*b.height/8).coerceAtMost(b.height-1))
                    (((p shr 16 and 255)*77+(p shr 8 and 255)*150+(p and 255)*29) shr 8).toByte()
                } } finally { b.recycle() }
            } ?: return@mapNotNull null
            if(!valid() || !session.canSend(frame)) null else
                VisualSample(source,frame.generation,frame.monotonicNanos,frame.width,frame.height,
                    frame.jpeg,luma,DataOrigin.DEVICE)
        }
    }
}

/** P speaker owns focus/AudioTrack. Main-confined queue; each response has
 * a fresh generation. Await real cleanup before returning the presented count.
 * An unavailable playback head is a media error, never a fabricated duration. */
internal class PuckRealtimePlayback(
    private val scope:CoroutineScope,
    private val speaker:PcmSpeaker,
    private val allowed:()->Boolean
):RealtimePlayback {
    private class Item(val id:String,val generation:Long) {
        val queue=Channel<PlaybackPcm>(8)
        var job:Job?=null
        var result:PlaybackEnd?=null
    }
    private var current:Item?=null
    companion object { private val serial=AtomicLong() }
    override fun offer(itemId:String,pcm24Mono:ByteArray):Boolean {
        if(!allowed() || pcm24Mono.isEmpty() || pcm24Mono.size%2!=0 ||
            pcm24Mono.size>76800) return false
        var item=current
        if(item!=null && item.id!=itemId) {
            if(item.job?.isCompleted!=true || item.result!=PlaybackEnd.COMPLETED) return false
            current=null; item=null
        }
        if(item==null) {
            val next=Item(itemId,serial.incrementAndGet())
            current=next
            next.job=scope.launch {
                next.result=speaker.play(next.generation,24000,next.queue.receiveAsFlow()) {
                    allowed()
                }
            }
            item=next
        }
        if(item.job?.isCompleted==true) return false
        for(at in pcm24Mono.indices step 9600) {
            val bytes=pcm24Mono.copyOfRange(at,minOf(at+9600,pcm24Mono.size))
            if(!item.queue.trySend(PlaybackPcm(item.generation,bytes)).isSuccess) return false
        }
        return true
    }
    override fun complete(itemId:String) { current?.takeIf { it.id==itemId }?.queue?.close() }
    override fun hasPending(itemId:String):Boolean {
        val item=current?.takeIf { it.id==itemId } ?: return false
        if(item.job?.isCompleted!=true) return true
        if(item.result!=PlaybackEnd.COMPLETED) throw RealtimeFailure(RealtimeIssue.MEDIA)
        return false
    }
    override suspend fun stopAndPlayedMs(itemId:String):Int {
        val item=current?.takeIf { it.id==itemId } ?: return 0
        item.queue.cancel()
        withContext(NonCancellable) { item.job?.cancelAndJoin() }
        current=null
        val s=speaker.state.value
        val presented=s.presentedSamples
        if(s.generation!=item.generation || presented==null || !s.releaseConfirmed)
            throw RealtimeFailure(RealtimeIssue.MEDIA)
        return (presented/24).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
    override suspend fun finish() {
        current?.let { stopAndPlayedMs(it.id) }
    }
}
