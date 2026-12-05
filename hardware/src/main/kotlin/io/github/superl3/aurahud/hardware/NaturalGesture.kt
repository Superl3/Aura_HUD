package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import kotlin.math.*

/** Natural mode is a deliberately gated experiment, not the S6 two-tip classifier.
 * No media or HUD ownership is granted here. M must validate the receipt and consent. */
enum class NaturalGesturePhase { UNAVAILABLE, ALIGN, OPEN_DWELL, READY, PINCH, DRAG, CANCELLED }
data class NaturalGestureReceipt(val side: HandSide, val kind: InputKind, val monotonicNanos: Long)
data class NaturalGestureSnapshot(
    val left: NaturalGesturePhase, val right: NaturalGesturePhase,
    val owner: HandSide?, val receipt: NaturalGestureReceipt?
) {
    /** InputEvent has no side field; match the exact fresh detector receipt, not kind->hand. */
    fun matches(event: InputEvent, nowNanos: Long, validHands: Set<HandSide>): Boolean =
        receipt?.let {
            event.source == InputSource.HAND_TRACKING && event.kind == it.kind &&
                event.monotonicNanos == it.monotonicNanos && it.side in validHands &&
                nowNanos - it.monotonicNanos in 0..MAX_SAMPLE_GAP
        } == true
}

internal data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x+o.x,y+o.y,z+o.z)
    operator fun minus(o: Vec3) = Vec3(x-o.x,y-o.y,z-o.z)
    operator fun times(s: Float) = Vec3(x*s,y*s,z*s)
    fun dot(o: Vec3) = x*o.x+y*o.y+z*o.z
    fun cross(o: Vec3) = Vec3(y*o.z-z*o.y,z*o.x-x*o.z,x*o.y-y*o.x)
    fun length() = sqrt(dot(this))
    fun unit(): Vec3? = length().takeIf { it.isFinite() && it > .001f }?.let { this*(1f/it) }
    fun finite() = x.isFinite() && y.isFinite() && z.isFinite()
}

internal data class GestureGeometry(val strictIntent: Boolean, val relaxedIntent: Boolean,
    val pinchMeters: Float, val anchor: Vec3,
    val headOrigin: Vec3 = Vec3(0f,0f,0f),
    val headForward: Vec3 = Vec3(0f,0f,-1f),
    val headRight: Vec3 = Vec3(1f,0f,0f),
    val wrist: WristGeometry? = null)

/** All input poses are real same-frame tracked positions in LOCAL. Head direction is
 * a geometric proxy, never eye gaze. Palm normal is derived from anatomical joints,
 * not an assumed vendor quaternion axis. No extrapolation from two tips. */
internal object NaturalHandGeometry {
    fun measure(head: HeadPose, side: HandSide, sample: NativeHandSample,
                joints: Map<String, NativePoseSample>): GestureGeometry? {
        if (!sample.usablePinch) return null
        fun pos(p: NativePoseSample?): Vec3? = p?.takeIf { it.usablePosition }?.let { Vec3(it.x,it.y,it.z) }
        fun joint(name: String) = pos(joints[name])
        val palm = joint("PALM") ?: return null
        val wrist = joint("WRIST") ?: return null
        val index = joint("INDEX_METACARPAL") ?: return null
        val little = joint("LITTLE_METACARPAL") ?: return null
        val fingers = listOf("MIDDLE_TIP","RING_TIP","LITTLE_TIP").map { joint(it) ?: return null }
        val thumb = pos(sample.thumbTip) ?: return null
        val tip = pos(sample.indexTip) ?: return null
        val handUp = (palm-wrist).unit() ?: return null
        val lateral = (index-little).unit() ?: return null
        val normal = (lateral.cross(handUp)*(if (side==HandSide.LEFT) 1f else -1f)).unit() ?: return null
        val origin = Vec3(head.x,head.y,head.z)
        val q = Vec3(head.qx,head.qy,head.qz)
        val norm = sqrt(q.dot(q)+head.qw*head.qw)
        if (!origin.finite() || !norm.isFinite() || norm < .001f) return null
        val u=q*(1f/norm); val w=head.qw/norm
        fun rotate(v: Vec3): Vec3 = v+u.cross(v)*(2f*w)+u.cross(u.cross(v))*2f
        val forward=rotate(Vec3(0f,0f,-1f))
        val right=rotate(Vec3(1f,0f,0f))
        val up=rotate(Vec3(0f,1f,0f))
        val ray=palm-origin
        val distance=ray.length()
        val direction=ray.unit() ?: return null
        val alignment=forward.dot(direction)
        val facing=normal.dot(direction*(-1f))
        val extension=fingers.minOf { (it-palm).dot(handUp) }
        // Palm displacement is less sensitive to opening the thumb and index.
        val anchor=Vec3(ray.dot(right),ray.dot(up),ray.dot(forward))
        val pinch=(thumb-tip).length()
        if (!anchor.finite() || !pinch.isFinite()) return null
        val wristRay=wrist-origin
        val wristDirection=wristRay.unit() ?: return null
        val wristDistance=wristRay.length()
        val wristAlignment=forward.dot(wristDirection)
        // Dorsal/watch side faces the head, not the palm-launcher posture.
        val dorsalFacing=normal.dot(wristDirection)
        val wristAnchor=Vec3(wristRay.dot(right),wristRay.dot(up),wristRay.dot(forward))
        val transverse=abs(handUp.dot(right))
        val wristPalmDistance=(palm-wrist).length()
        val wristPose=WristGeometry(
            strict=wristDistance in .23f.. .60f && wristAlignment>=.97f &&
                dorsalFacing>=.72f && wristAlignment-alignment>=.008f && pinch>=.045f &&
                transverse>=.65f && wristPalmDistance in .025f.. .16f,
            relaxed=wristDistance in .20f.. .70f && wristAlignment>=.94f &&
                dorsalFacing>=.55f && wristAlignment-alignment>=.002f && pinch>=.035f &&
                transverse>=.45f && wristPalmDistance in .020f.. .18f,
            anchor=wristAnchor,headOrigin=origin,headForward=forward,headRight=right)
        return GestureGeometry(
            // Intentionally exclude a frontal palm: Android XR reserves palm-up
            // pinch gestures. This oblique-palm profile is a mitigation to test
            // on-device, not a guarantee about the system recognizer.
            distance in .25f.. .65f && alignment >= .87f && facing in .25f.. .70f && extension >= .035f,
            distance in .20f.. .75f && alignment >= .78f && facing in .10f.. .82f && extension >= .020f,
            pinch,anchor,origin,forward,right,wristPose)
    }
}

/** One owner, symmetric hands, explicit open dwell, closed dwell and release.
 * Movement is relative to head, with a dead band and orthogonal drift rejection.
 * All thresholds are initial test parameters, not measured device calibration. */
internal class NaturalGestureDetector(private val config: PinchConfig) {
    private data class Hand(var phase: NaturalGesturePhase = NaturalGesturePhase.UNAVAILABLE,
        var since: Long? = null, var armed: Boolean = false)
    private data class Press(val side: HandSide, val start: GestureGeometry, val since: Long,
        var maxDrift: Float = 0f, var orthogonal: Float = 0f,
        var closedDwell: Boolean = false)
    private val hands=HandSide.entries.associateWith { Hand() }
    private var press: Press?=null
    private var last: Long?=null
    private var receipt: NaturalGestureReceipt?=null
    private var cancelled=false
    private val openDwell=300_000_000L
    private val closeDwell=config.dwellMs.coerceAtLeast(120)*1_000_000L
    private val maxPress=1_500_000_000L

    fun snapshot() = NaturalGestureSnapshot(hands.getValue(HandSide.LEFT).phase,
        hands.getValue(HandSide.RIGHT).phase,press?.side,receipt)
    fun legacyPhase(side: HandSide): PinchPhase = when(hands.getValue(side).phase) {
        NaturalGesturePhase.UNAVAILABLE -> PinchPhase.UNAVAILABLE
        NaturalGesturePhase.READY -> PinchPhase.READY
        NaturalGesturePhase.PINCH, NaturalGesturePhase.DRAG -> PinchPhase.CLOSING
        else -> PinchPhase.OPEN_HAND
    }
    fun expireReceipt(now: Long) {
        if (receipt?.let { now-it.monotonicNanos !in 0..MAX_SAMPLE_GAP } == true) receipt=null
    }
    fun reset() {
        press=null; last=null; receipt=null; cancelled=false
        hands.values.forEach { it.phase=NaturalGesturePhase.UNAVAILABLE; it.since=null; it.armed=false }
    }
    private fun cancel() {
        press=null; receipt=null; cancelled=true
        hands.values.forEach { it.phase=NaturalGesturePhase.CANCELLED; it.since=null; it.armed=false }
    }
    fun loss(side: HandSide) {
        if (receipt?.side==side) receipt=null
        if (press?.side==side) cancel()
        hands.getValue(side).apply { phase=NaturalGesturePhase.UNAVAILABLE; since=null; armed=false }
    }
    fun sample(time: Long, left: GestureGeometry?, right: GestureGeometry?): NaturalGestureReceipt? {
        if (time<0 || last?.let { time<=it }==true) return null
        if (last?.let { time-it>MAX_SAMPLE_GAP }==true) reset()
        last=time
        expireReceipt(time)
        fun valid(g: GestureGeometry?)=g?.takeIf {
            it.pinchMeters.isFinite() && it.pinchMeters>=0f && it.anchor.finite()
        }
        val geometry=mapOf(HandSide.LEFT to valid(left),HandSide.RIGHT to valid(right))
        if (press?.let { p ->
                val current=geometry[p.side]
                current?.relaxedIntent!=true || !stableHead(p.start.headOrigin,p.start.headForward,
                    p.start.headRight,current.headOrigin,current.headForward,current.headRight)
            }==true) {
            cancel()
            return null
        }
        // Following an ambiguity, all currently visible intentional hands must
        // release before the open-dwell gate is allowed to run again.
        if (cancelled) {
            if (geometry.values.any { it?.relaxedIntent==true && it.pinchMeters<config.openMeters }) return null
            cancelled=false
        }
        for ((side,g) in geometry) {
            val h=hands.getValue(side)
            if (g==null) { loss(side); continue }
            if (press?.side==side) continue
            if (!g.relaxedIntent || (!h.armed && !g.strictIntent)) {
                h.phase=NaturalGesturePhase.ALIGN; h.since=null; h.armed=false
            } else if (!h.armed) {
                if (g.pinchMeters>=config.openMeters) {
                    val start=h.since ?: time.also { h.since=it }
                    h.armed=time-start>=openDwell
                    h.phase=if(h.armed) NaturalGesturePhase.READY else NaturalGesturePhase.OPEN_DWELL
                } else {
                    h.since=null; h.phase=NaturalGesturePhase.OPEN_DWELL
                }
            }
        }
        val candidates=geometry.filter { (side,g) ->
            press?.side!=side && hands.getValue(side).armed &&
                g?.relaxedIntent==true && g.pinchMeters<=config.closeMeters
        }.keys
        val competing = press?.let { p -> geometry.any { (side,g) ->
            side!=p.side && g?.relaxedIntent==true && g.pinchMeters<=config.closeMeters
        } } == true
        if (candidates.size>1 || competing) {
            cancel(); return null
        }
        if (press==null) {
            val side=candidates.singleOrNull() ?: return null
            val g=geometry.getValue(side)!!
            // An unarmed but already closing second intentional hand is still ambiguous.
            if (geometry.any { (other,value) -> other!=side && value?.relaxedIntent==true &&
                    value.pinchMeters<=config.closeMeters }) { cancel(); return null }
            press=Press(side,g,time)
            hands.getValue(side).phase=NaturalGesturePhase.PINCH
            return null
        }
        val p=press!!
        val g=geometry.getValue(p.side)!!
        if (time-p.since>maxPress) { cancel(); return null }
        val delta=g.anchor-p.start.anchor
        p.maxDrift=max(p.maxDrift,delta.length())
        p.orthogonal=max(p.orthogonal,hypot(delta.y,delta.z))
        // Dwell is established by a genuinely closed sample, not a later release.
        if (g.pinchMeters<=config.closeMeters && time-p.since>=closeDwell) p.closedDwell=true
        if (g.pinchMeters<config.openMeters) {
            hands.getValue(p.side).phase=if(abs(delta.x)>=.065f) NaturalGesturePhase.DRAG else NaturalGesturePhase.PINCH
            return null
        }
        val kind=when {
            !p.closedDwell -> null
            p.maxDrift<=.025f -> InputKind.SELECT
            abs(delta.x)>=.065f && p.orthogonal<=.035f -> if(delta.x>0) InputKind.NEXT else InputKind.PREVIOUS
            else -> null
        }
        press=null
        // Every interaction, including an ambiguous release, requires a fresh dwell.
        hands.values.forEach { it.armed=false; it.since=null; it.phase=NaturalGesturePhase.OPEN_DWELL }
        receipt=kind?.let { NaturalGestureReceipt(p.side,it,time) }
        return receipt
    }
}
