package io.github.superl3.aurahud.assistant.realtime

import android.graphics.Bitmap
import io.github.superl3.aurahud.contract.CameraFrame
import io.github.superl3.aurahud.contract.DataOrigin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** Adapter for an already shared P/M3 stream. The upstream must be the process
 * media owner, not a second cold Camera2/AudioRecord source. Screen input is
 * separate and only M3 can supply it after MediaProjection/other approval.
 * RGBA must be orientation-correct, tightly packed, with a transferred copy. */
data class SharedVisualFrame(val mediaEpoch: Long, val source: VisualSource, val frame: CameraFrame)

class SharedMediaAdapter(
    private val currentEpoch: () -> Long,
    private val sharedAudio: () -> Flow<RealtimeAudioSample>,
    private val realCamera: () -> Flow<SharedVisualFrame>,
    private val approvedScreen: () -> Flow<SharedVisualFrame> = { emptyFlow() },
    private val nowNanos: () -> Long
) : RealtimeMedia {
    override val epoch get() = currentEpoch()
    override fun audio(): Flow<RealtimeAudioSample> = sharedAudio()

    override fun visuals(source: VisualSource): Flow<VisualSample> {
        val sessionEpoch = epoch
        val upstream = when (source) {
            VisualSource.REAL_CAMERA -> realCamera()
            VisualSource.APPROVED_SCREEN -> approvedScreen()
            VisualSource.NONE -> return emptyFlow()
        }
        var last = 0L
        return upstream.conflate().mapNotNull { sample ->
            val frame = sample.frame
            val now = nowNanos()
            if (sample.mediaEpoch != sessionEpoch || sample.source != source || currentEpoch() != sessionEpoch || frame.origin != DataOrigin.DEVICE ||
                frame.monotonicNanos !in 1..now || now-frame.monotonicNanos > FramePolicy.FRESH_NS ||
                (last != 0L && now-last < 150_000_000L)) null
            else {
                last = now
                withContext(Dispatchers.Default) {
                    val result = encode(frame, source, sessionEpoch)
                    ensureActive()
                    result?.takeIf { currentEpoch() == sessionEpoch &&
                        nowNanos() - it.timestampNanos <= FramePolicy.FRESH_NS }
                }
            }
        }
    }

    private fun encode(frame: CameraFrame, source: VisualSource, epoch: Long): VisualSample? {
        val w = frame.width
        val h = frame.height
        if (w !in 1..4096 || h !in 1..4096 || frame.rgba.size.toLong() != w.toLong()*h*4) return null
        val scale = minOf(1.0, 768.0 / maxOf(w,h))
        val ow = (w*scale).roundToInt().coerceAtLeast(1)
        val oh = (h*scale).roundToInt().coerceAtLeast(1)
        val pixels = IntArray(ow*oh)
        for (y in 0 until oh) for (x in 0 until ow) {
            val offset = ((y*h/oh)*w + x*w/ow)*4
            val r = frame.rgba[offset].toInt() and 255
            val g = frame.rgba[offset+1].toInt() and 255
            val b = frame.rgba[offset+2].toInt() and 255
            pixels[y*ow+x] = (255 shl 24) or (r shl 16) or (g shl 8) or b
        }
        val luma = ByteArray(64) { i ->
            val v = pixels[(i/8*oh/8)*ow + i%8*ow/8]
            (((v shr 16 and 255)*77 + (v shr 8 and 255)*150 + (v and 255)*29) shr 8).toByte()
        }
        val bitmap = Bitmap.createBitmap(pixels, ow, oh, Bitmap.Config.ARGB_8888)
        try {
            for (quality in intArrayOf(75,55,40)) {
                val stream = ByteArrayOutputStream()
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)) return null
                if (stream.size() <= 196_608) return VisualSample(source, epoch,
                    frame.monotonicNanos, ow, oh, stream.toByteArray(), luma, frame.origin)
            }
        } finally { bitmap.recycle() }
        return null
    }
}
