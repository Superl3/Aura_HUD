package io.github.superl3.aurahud

import android.graphics.BitmapFactory
import io.github.superl3.aurahud.assistant.realtime.*
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.hardware.*
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

/** Direct P JPEG/PCM consumer. No second camera or microphone, no re-encoding JPEG.
 * Report forward sequence gaps without synthesizing missing samples. */
internal class PuckRealtimeMedia(
    private val generation:()->Long,
    private val authorizationEpoch:Long,
    private val imagesAllowed:Boolean,
    private val pcmFrames:()->Flow<MediaPcm>,
    private val imageFrames:()->Flow<MediaImage>,
    private val canSendPcm:(MediaPcm)->Boolean,
    private val canSendImage:(MediaImage)->Boolean,
    private val valid:()->Boolean,
    private val mediaDispatcher:CoroutineDispatcher
):RealtimeMedia {
    constructor(session:MediaCaptureSession,grant:ExternalMediaGrant,valid:()->Boolean):this(
        { if(session.completion.isCompleted) -1L else session.generation },grant.epoch,grant.images,
        session::pcmFrames,session::imageFrames,session::canSend,session::canSend,valid,Dispatchers.Default)
    override val epoch get()=if(valid()) generation() else -1L
    override fun audio():Flow<RealtimeAudioSample> = flow {
        var previous:Long?=null
        pcmFrames().collect { sample ->
            if(!valid() || sample.authorizationEpoch!=authorizationEpoch ||
                sample.generation!=epoch || !canSendPcm(sample)) return@collect
            if(sample.sequence<=0 || previous?.let { sample.sequence<=it }==true)
                throw RealtimeFailure(RealtimeIssue.MEDIA)
            val gap=previous?.let { sample.sequence-it-1 } ?: 0
            previous=sample.sequence
            emit(RealtimeAudioSample(sample.generation,AudioFrame(sample.pcm,sample.sampleRate,
                sample.channels,sample.monotonicNanos,DataOrigin.DEVICE),gap))
        }
    }.flowOn(mediaDispatcher).buffer(0)
    override fun visuals(source:VisualSource):Flow<VisualSample> {
        if(source!=VisualSource.REAL_CAMERA || !imagesAllowed) return emptyFlow()
        return imageFrames().conflate().mapNotNull { frame ->
            if(!valid() || frame.authorizationEpoch!=authorizationEpoch ||
                frame.generation!=epoch || !canSendImage(frame) ||
                frame.jpeg.size !in 4..196608 || frame.width !in 1..768 || frame.height !in 1..768)
                return@mapNotNull null
            val luma=withContext(mediaDispatcher) {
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
            if(!valid() || frame.generation!=epoch || !canSendImage(frame)) null else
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
    private val play:suspend (Long, Flow<PlaybackPcm>, ()->Boolean)->PlaybackEnd,
    private val playbackState:()->PlaybackState,
    private val allowed:()->Boolean,
    private val maxBytes:Int=RealtimeLimits().maxOutputBytes.toInt()
):RealtimePlayback {
    constructor(scope:CoroutineScope,speaker:PcmSpeaker,allowed:()->Boolean):this(
        scope,{ gen,frames,gate -> speaker.play(gen,24000,frames,gate) },
        { speaker.state.value },allowed)
    private class Item(val id:String,val generation:Long,maxBytes:Int) {
        val queue=PlaybackBuffer(maxBytes)
        var job:Job?=null
        var result:PlaybackEnd?=null
        var started=false
    }
    private var current:Item?=null
    companion object { private val serial=AtomicLong() }
    override fun offer(itemId:String,pcm24Mono:ByteArray):Boolean {
        if(!allowed() || pcm24Mono.isEmpty() || pcm24Mono.size%2!=0 ||
            pcm24Mono.size>96000) return false
        var item=current
        if(item!=null && item.id!=itemId) {
            if(item.job?.isCompleted!=true || item.result!=PlaybackEnd.COMPLETED) return false
            confirmedHead(item)
            item.queue.cancel()
            current=null; item=null
        }
        if(item==null) {
            val next=Item(itemId,serial.incrementAndGet(),maxBytes)
            current=next
            next.job=scope.launch {
                next.started=true
                next.result=play(next.generation,next.queue.frames(next.generation),allowed)
            }
            item=next
        }
        if(item.job?.isCompleted==true) return false
        return item.queue.offer(pcm24Mono)
    }
    override fun complete(itemId:String) { current?.takeIf { it.id==itemId }?.queue?.close() }
    private fun confirmedHead(item:Item):Long {
        val s=playbackState()
        val presented=s.presentedSamples
        if(s.generation!=item.generation || presented==null || presented<0 || !s.releaseConfirmed)
            throw RealtimeFailure(RealtimeIssue.MEDIA)
        return presented
    }
    override fun interruption(itemId:String):RealtimeIssue? {
        val item=current?.takeIf { it.id==itemId } ?: return null
        if(item.job?.isCompleted!=true) return null
        val end=item.result ?: if(item.job?.isCancelled==true) PlaybackEnd.CANCELLED else null
        // A revoked grant is never a recoverable focus event. Do not send even
        // a truncate once the sink reports revocation.
        if(end==PlaybackEnd.REVOKED) throw RealtimeFailure(RealtimeIssue.CONSENT)
        if(item.started) confirmedHead(item)
        return when(end) {
            PlaybackEnd.COMPLETED -> null
            PlaybackEnd.FOCUS_LOST -> RealtimeIssue.AUDIO_FOCUS_LOST
            PlaybackEnd.FOCUS_DENIED -> RealtimeIssue.AUDIO_FOCUS_DENIED
            PlaybackEnd.CANCELLED -> RealtimeIssue.CANCELLED
            else -> throw RealtimeFailure(RealtimeIssue.MEDIA)
        }
    }
    override fun hasPending(itemId:String):Boolean {
        val item=current?.takeIf { it.id==itemId } ?: return false
        if(item.job?.isCompleted!=true) return true
        // The controller must explicitly reconcile a local interruption before
        // discarding an item or allowing another tool/response to start.
        interruption(itemId)?.let { throw RealtimeFailure(it) }
        return false
    }
    override suspend fun stopAndPlayedMs(itemId:String):Int {
        val item=current?.takeIf { it.id==itemId } ?: return 0
        item.queue.cancel()
        withContext(NonCancellable) { item.job?.cancelAndJoin() }
        current=null
        // A terminal sink result can race an explicit interrupt. Never
        // reinterpret revoked consent (or a hard device failure) as a normal
        // local stop and then send a cancellation/truncate.
        when(item.result) {
            PlaybackEnd.REVOKED -> throw RealtimeFailure(RealtimeIssue.CONSENT)
            PlaybackEnd.BUSY,PlaybackEnd.OUTPUT_ERROR -> throw RealtimeFailure(RealtimeIssue.MEDIA)
            else -> Unit
        }
        if(!item.started) return 0 // sink never entered; no sample could be presented
        return (confirmedHead(item)/24).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
    override suspend fun finish() {
        current?.let { stopAndPlayedMs(it.id) }
    }
}

/** One fixed byte ring per response. Small deltas do not allocate queue nodes.
 * Producer and speaker may be on different dispatchers. Offer is all-or-nothing.
 * One in-flight <=200ms chunk belongs to the speaker, not the ring. */
internal class PlaybackBuffer(capacity:Int) {
    private val bytes=ByteArray(capacity.also { require(it in 2..RealtimeLimits().maxOutputBytes.toInt() && it%2==0) })
    private val changed=Channel<Unit>(Channel.CONFLATED)
    private var head=0
    private var size=0
    private var ended=false
    @Synchronized fun offer(data:ByteArray):Boolean {
        if(ended || data.isEmpty() || data.size%2!=0 || data.size>bytes.size-size) return false
        val tail=(head+size)%bytes.size
        val first=minOf(data.size,bytes.size-tail)
        data.copyInto(bytes,tail,0,first)
        data.copyInto(bytes,0,first)
        size+=data.size
        changed.trySend(Unit)
        return true
    }
    @Synchronized private fun take():ByteArray? {
        if(size==0) return null
        val count=minOf(size,9600)
        val out=ByteArray(count)
        val first=minOf(count,bytes.size-head)
        bytes.copyInto(out,0,head,head+first)
        bytes.copyInto(out,first,0,count-first)
        bytes.fill(0,head,head+first)
        bytes.fill(0,0,count-first)
        head=(head+count)%bytes.size
        size-=count
        return out
    }
    @Synchronized private fun finished()=ended && size==0
    @Synchronized fun close() { ended=true; changed.trySend(Unit) }
    @Synchronized fun cancel() { ended=true; size=0; bytes.fill(0); changed.trySend(Unit) }
    fun frames(generation:Long):Flow<PlaybackPcm> = flow {
        while(currentCoroutineContext().isActive) {
            val next=take()
            if(next!=null) emit(PlaybackPcm(generation,next))
            else if(finished()) break
            else changed.receive()
        }
    }
}
