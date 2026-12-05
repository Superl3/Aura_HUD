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
    val wantsFullJoints: Boolean get() = sink is FullHandTrackingSink

    fun frame(received: Long,xrTime: Long,present: Int,flags: IntArray,values: FloatArray,
              jointFlags: IntArray? = null, jointValues: FloatArray? = null) {
        val session=current ?: return
        if (sink==null) return
        require(flags.size==5 && values.size==35)
        val expanded = sink is FullHandTrackingSink && jointFlags != null && jointValues != null
        require((jointFlags == null) == (jointValues == null))
        if (jointFlags != null) require(jointFlags.size == 52 && jointValues!!.size == 364)
        fun pose(index: Int, f: IntArray = flags, v: FloatArray = values): NativePoseSample {
            val i=index*7
            val bits=f[index]
            return NativePoseSample(v[i],v[i+1],v[i+2],v[i+3],
                v[i+4],v[i+5],v[i+6],
                positionValid=bits and 2!=0,orientationValid=bits and 1!=0,
                positionTracked=bits and 8!=0,orientationTracked=bits and 4!=0)
        }
        fun hand(presentBit: Int,activeBit: Int,index: Int): NativeHandSample? {
            if (present and presentBit==0 || !session.handSupported) return null
            val active=present and activeBit!=0
            return NativeHandSample(active,if (active) pose(index) else null,
                if (active) pose(index+1) else null)
        }
        val frame = NativeTrackingFrame(session.generation,received,xrTime,
            if (session.headSupported && present and 1!=0) pose(0) else null,
            hand(2,8,1),hand(4,16,3))
        if (expanded) {
            fun joints(hand: NativeHandSample?, side: Int): NativeHandJoints? {
                if (hand?.active != true) return null
                return NativeHandJoints(Array(26) { j ->
                    // Reuse exact legacy tip DTOs from the same locate.
                    when (j) {
                        NativeHandJoint.THUMB_TIP.ordinal -> checkNotNull(hand.thumbTip)
                        NativeHandJoint.INDEX_TIP.ordinal -> checkNotNull(hand.indexTip)
                        else -> pose(side*26+j, jointFlags!!, jointValues!!)
                    }
                })
            }
            (sink as FullHandTrackingSink).onTrackingFrameWithJoints(frame,
                joints(frame.leftHand,0), joints(frame.rightHand,1))
        } else sink.onTrackingFrame(frame)
    }
}
