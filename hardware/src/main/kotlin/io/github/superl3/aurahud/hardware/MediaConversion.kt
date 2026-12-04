package io.github.superl3.aurahud.hardware

import java.nio.ByteBuffer

internal fun pcm16le(samples: ShortArray, count: Int): ByteArray {
    require(count in 0..samples.size)
    return ByteArray(count*2).also { out ->
        for(i in 0 until count) { val v=samples[i].toInt(); out[2*i]=v.toByte(); out[2*i+1]=(v shr 8).toByte() }
    }
}
internal data class YuvPlane(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int) {
    fun at(x: Int,y: Int): Int {
        require(x>=0 && y>=0 && rowStride>0 && pixelStride>0)
        val index=buffer.position().toLong()+y.toLong()*rowStride+x.toLong()*pixelStride
        require(index<buffer.limit())
        return buffer.get(index.toInt()).toInt() and 255
    }
}
// BT.601 limited-range conversion; color accuracy requires actual camera metadata/visual test.
internal fun yuvToRgba(width: Int,height: Int,left: Int,top: Int,
    y: YuvPlane,u: YuvPlane,v: YuvPlane): ByteArray {
    require(width>0 && height>0 && width.toLong()*height<=4_194_304L && left>=0 && top>=0)
    val out=ByteArray(width*height*4)
    var i=0
    for(row in 0 until height) for(col in 0 until width) {
        val px=left+col; val py=top+row
        val c=(y.at(px,py)-16).coerceAtLeast(0); val d=u.at(px/2,py/2)-128; val e=v.at(px/2,py/2)-128
        fun clip(n:Int)=((n+128) shr 8).coerceIn(0,255).toByte()
        out[i++]=clip(298*c+409*e); out[i++]=clip(298*c-100*d-208*e); out[i++]=clip(298*c+516*d); out[i++]=(-1).toByte()
    }
    return out
}
