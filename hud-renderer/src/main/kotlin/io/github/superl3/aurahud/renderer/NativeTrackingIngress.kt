package io.github.superl3.aurahud.renderer
import io.github.superl3.aurahud.contract.*

/** Single-worker ordered bridge. Sink must be nonblocking per M0. */
internal class NativeTrackingIngress(private val sink: NativeTrackingSink?) {
    private var current: NativeTrackingSession?=null
    fun start(headSupported: Boolean,handSupported: Boolean) {
        end()
        val session=NativeTrackingSession(TrackingGeneration(),headSupported,handSupported)
        current=session
        sink?.onTrackingStarted(session)
    }
    fun end() {
        val previous=current ?: return
        current=null
        sink?.onTrackingEnded(previous.generation)
    }
    // Scratch arrays are decoded into immutable DTOs before callback.
    // HEAD, LEFT_THUMB, LEFT_INDEX, RIGHT_THUMB, RIGHT_INDEX; x/y/z/qx/qy/qz/qw.
    fun frame(received: Long,xrTime: Long,present: Int,flags: IntArray,values: FloatArray) {
        val session=current ?: return
        if (sink==null) return
        require(flags.size==5 && values.size==35)
        fun pose(index: Int): NativePoseSample {
            val i=index*7
            val bits=flags[index]
            return NativePoseSample(values[i],values[i+1],values[i+2],values[i+3],
                values[i+4],values[i+5],values[i+6],
                positionValid=bits and 2!=0,orientationValid=bits and 1!=0,
                positionTracked=bits and 8!=0,orientationTracked=bits and 4!=0)
        }
        fun hand(presentBit: Int,activeBit: Int,index: Int): NativeHandSample? {
            if (present and presentBit==0 || !session.handSupported) return null
            val active=present and activeBit!=0
            return NativeHandSample(active,if (active) pose(index) else null,
                if (active) pose(index+1) else null)
        }
        sink.onTrackingFrame(NativeTrackingFrame(session.generation,received,xrTime,
            if (session.headSupported && present and 1!=0) pose(0) else null,
            hand(2,8,1),hand(4,16,3)))
    }
}
