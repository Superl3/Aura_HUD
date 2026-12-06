package io.github.superl3.aurahud.hardware

/** Experimental watch-like gesture. Requires X's real same-frame wrist + palm
 * joints. This is head-ray geometry, not eye gaze or measured forearm tracking. */
enum class WristHudTarget { DASHBOARD, QUICK_MENU }
enum class WristGesturePhase { UNAVAILABLE, ALIGN, HOLD, LATCHED, REARM, AMBIGUOUS }
data class WristGestureReceipt(val side: HandSide, val target: WristHudTarget, val monotonicNanos: Long)
data class WristGestureSnapshot(
    val phase: WristGesturePhase, val side: HandSide?, val receipt: WristGestureReceipt?
) {
    fun fresh(nowNanos: Long): WristGestureReceipt? =
        receipt?.takeIf { nowNanos-it.monotonicNanos in 0..MAX_SAMPLE_GAP }
}

internal data class WristGeometry(val strict: Boolean, val relaxed: Boolean,
    val anchor: Vec3, val headOrigin: Vec3, val headForward: Vec3, val headRight: Vec3)

internal fun stableHead(origin: Vec3, forward: Vec3, right: Vec3,
    otherOrigin: Vec3, otherForward: Vec3, otherRight: Vec3): Boolean =
    (otherOrigin-origin).length()<=.035f && forward.dot(otherForward)>=.990f &&
        right.dot(otherRight)>=.990f

/** Output is only a short-lived presentation/navigation request. No media or
 * InputKind overloading, no repeat while the pose is held. M consumes each
 * (generation, receipt time) at most once after rechecking current state. */
internal class WristGestureDetector {
    private data class Hold(val side: HandSide,val start: WristGeometry,val since: Long)
    private var hold: Hold?=null
    private var latched: HandSide?=null
    private var neutralSince: Long?=null
    private var blocked=false
    private var last: Long?=null
    private var receipt: WristGestureReceipt?=null
    private var phase=WristGesturePhase.UNAVAILABLE
    fun snapshot()=WristGestureSnapshot(phase,hold?.side ?: latched,receipt)
    fun occupies()=hold!=null || latched!=null || blocked
    fun expireReceipt(now: Long) {
        if(receipt?.let { now-it.monotonicNanos !in 0..MAX_SAMPLE_GAP }==true) receipt=null
    }
    fun reset() {
        hold=null; latched=null; neutralSince=null; last=null; receipt=null
        blocked=false; phase=WristGesturePhase.UNAVAILABLE
    }
    fun loss(side: HandSide) {
        if(receipt?.side==side) receipt=null
        if(hold?.side==side || latched==side) {
            hold=null; latched=null; blocked=true; neutralSince=null
            phase=WristGesturePhase.REARM
        }
    }
    fun sample(time: Long, left: WristGeometry?, right: WristGeometry?) {
        if(time<0 || last?.let { time<=it }==true) return
        if(last?.let { time-it>MAX_SAMPLE_GAP }==true) {
            val wasEngaged=hold!=null || latched!=null || blocked
            reset()
            if(wasEngaged) blocked=true
        }
        last=time; expireReceipt(time)
        if(left==null) loss(HandSide.LEFT)
        if(right==null) loss(HandSide.RIGHT)
        val all=mapOf(HandSide.LEFT to left,HandSide.RIGHT to right)
        val aligned=all.filterValues { it?.relaxed==true }.keys
        if(aligned.size>1) {
            hold=null; latched=null; blocked=true; neutralSince=null; receipt=null
            phase=WristGesturePhase.AMBIGUOUS
            return
        }
        if(blocked || latched!=null) {
            if(aligned.isNotEmpty() || all.values.all { it==null }) neutralSince=null
            else {
                val since=neutralSince ?: time.also { neutralSince=it }
                if(time-since>=250_000_000L) {
                    blocked=false; latched=null; neutralSince=null; receipt=null
                }
            }
            phase=if(latched!=null) WristGesturePhase.LATCHED else WristGesturePhase.REARM
            return
        }
        val side=aligned.singleOrNull()
        val g=all[side]
        if(side==null || g==null) {
            hold=null
            phase=if(all.values.all { it==null }) WristGesturePhase.UNAVAILABLE else WristGesturePhase.ALIGN
            return
        }
        val h=hold
        if(h==null || h.side!=side || (g.anchor-h.start.anchor).length()>.035f ||
            !stableHead(h.start.headOrigin,h.start.headForward,h.start.headRight,
                g.headOrigin,g.headForward,g.headRight)) {
            hold=if(g.strict) Hold(side,g,time) else null
            phase=if(hold!=null) WristGesturePhase.HOLD else WristGesturePhase.ALIGN
            return
        }
        if(time-h.since>=650_000_000L) {
            receipt=WristGestureReceipt(side,if(side==HandSide.LEFT) WristHudTarget.DASHBOARD else WristHudTarget.QUICK_MENU,time)
            hold=null; latched=side; phase=WristGesturePhase.LATCHED
        } else phase=WristGesturePhase.HOLD
    }
}
