package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import kotlin.math.*

enum class HandSide { LEFT, RIGHT }
data class JointPose(val x: Float, val y: Float, val z: Float,
    val qx: Float, val qy: Float, val qz: Float, val qw: Float)
data class HandSample(val joints: Map<String, JointPose>, val monotonicNanos: Long)

data class GestureConfig(
    val lookUp: Boolean = false, val nod: Boolean = false,
    val neutralDegrees: Float = 10f, val lookUpDegrees: Float = 25f,
    val nodDownDegrees: Float = 22f, val dwellMs: Long = 250,
    val nodWindowMs: Long = 1000,
    val requireCalibration: Boolean = false,
    val nodAction: InputKind = InputKind.SELECT
) {
    init {
        require(neutralDegrees in 1f..20f && lookUpDegrees > neutralDegrees && lookUpDegrees < 85f)
        require(nodDownDegrees > neutralDegrees && nodDownDegrees < 85f)
        require(dwellMs in 50..1000 && nodWindowMs in dwellMs..3000)
    }
}
data class PinchConfig(val closeMeters: Float = 0.025f, val openMeters: Float = 0.045f,
    val dwellMs: Long = 80, val enabled: Boolean = false,
    val leftAction: InputKind = InputKind.SELECT, val rightAction: InputKind = InputKind.SELECT,
    // Legacy S6 remains explicitly selectable; natural mode requires the X joint adapter.
    val naturalInteraction: Boolean = false,
    val wristInvocation: Boolean = false) {
    init { require(closeMeters > 0f && openMeters > closeMeters && openMeters <= 0.15f && dwellMs in 20..500) }
}

/** Read-only phases of the actual detectors, not a second gesture classifier. */
enum class HeadGesturePhase { OFF, UNAVAILABLE, CALIBRATING, REARM, READY, LOOK_UP, NOD_DOWN, NOD_RETURN }
enum class PinchPhase { OFF, UNAVAILABLE, OPEN_HAND, READY, CLOSING }

internal const val MAX_SAMPLE_GAP = 300_000_000L
internal class PinchDetector(private val config: PinchConfig) {
    private var armed = false
    private var openSince: Long? = null
    private var closeSince: Long? = null
    private var last: Long? = null
    fun phase(usable: Boolean): PinchPhase = when {
        !config.enabled -> PinchPhase.OFF
        !usable -> PinchPhase.UNAVAILABLE
        closeSince != null && armed -> PinchPhase.CLOSING
        armed -> PinchPhase.READY
        else -> PinchPhase.OPEN_HAND
    }
    fun reset() { armed = false; openSince = null; closeSince = null; last = null }
    fun sample(distance: Float?, time: Long): Boolean {
        val previous = last
        if (time < 0 || previous?.let { time <= it } == true) return false
        if (distance == null || !distance.isFinite() || distance < 0f) {
            reset(); last = time; return false
        }
        if (previous?.let { time - it > MAX_SAMPLE_GAP } == true) reset()
        last = time
        val dwell = config.dwellMs * 1_000_000
        if (!armed) {
            closeSince = null
            if (distance >= config.openMeters) {
                val since = openSince ?: time.also { openSince = it }
                if (time - since >= dwell) armed = true
            } else openSince = null
            return false
        }
        if (distance <= config.closeMeters) {
            val since = closeSince ?: time.also { closeSince = it }
            if (time - since >= dwell) { armed = false; openSince = null; closeSince = null; return config.enabled }
        } else closeSince = null
        return false
    }
}

internal class HeadGestureDetector(private val config: GestureConfig) {
    private var last: Long? = null
    private var neutralSince: Long? = null
    private var armed = false
    private var upSince: Long? = null
    private var downSince: Long? = null
    private var nodStart: Long? = null
    private var neutralOffset = 0f
    var calibrated = false
        private set
    fun phase(usable: Boolean): HeadGesturePhase = when {
        !config.lookUp && !config.nod -> HeadGesturePhase.OFF
        !usable -> HeadGesturePhase.UNAVAILABLE
        config.requireCalibration && !calibrated -> HeadGesturePhase.CALIBRATING
        nodStart != null -> HeadGesturePhase.NOD_RETURN
        upSince != null -> HeadGesturePhase.LOOK_UP
        downSince != null -> HeadGesturePhase.NOD_DOWN
        armed -> HeadGesturePhase.READY
        else -> HeadGesturePhase.REARM
    }
    fun reset() { last = null; neutralSince = null; armed = false; upSince = null; downSince = null; nodStart = null }
    // Wrist invocation may involve a downward tilt. Keep the independent look-up
    // detector armed while cancelling only the competing nod sequence.
    fun cancelNod() { downSince = null; nodStart = null }
    fun clearCalibration() { calibrated = false; neutralOffset = 0f; reset() }
    fun calibrate(pitch: Float) { require(pitch.isFinite()); neutralOffset = pitch; calibrated = true; reset() }
    fun sample(rawPitch: Float?, time: Long): InputKind? {
        val prev = last
        if (time < 0 || prev?.let { time <= it } == true) return null
        if (rawPitch == null || !rawPitch.isFinite()) { reset(); last = time; return null }
        if (prev?.let { time - it > MAX_SAMPLE_GAP } == true) reset()
        last = time
        if (config.requireCalibration && !calibrated) return null
        val pitch = rawPitch - neutralOffset
        val dwell = config.dwellMs * 1_000_000
        val neutral = abs(pitch) <= config.neutralDegrees
        if (!armed) {
            if (neutral) {
                val since = neutralSince ?: time.also { neutralSince = it }
                if (time - since >= dwell) armed = true
            } else neutralSince = null
            return null
        }
        nodStart?.let { start ->
            if (time - start > config.nodWindowMs * 1_000_000 || pitch >= config.lookUpDegrees) {
                reset(); return null
            }
            if (neutral) { reset(); last=time; return if (config.nod) config.nodAction else null }
            return null
        }
        if (config.lookUp && pitch >= config.lookUpDegrees) {
            val since = upSince ?: time.also { upSince = it }
            if (time - since >= dwell) { reset(); last=time; return InputKind.TOGGLE }
        } else upSince = null
        if (config.nod && pitch <= -config.nodDownDegrees) {
            val since = downSince ?: time.also { downSince = it }
            if (time - since >= dwell) nodStart = since
        } else downSince = null
        return null
    }
}

internal fun normalizedPose(p: JointPose, time: Long): HeadPose? {
    if (!listOf(p.x,p.y,p.z,p.qx,p.qy,p.qz,p.qw).all { it.isFinite() }) return null
    val n = sqrt(p.qx*p.qx+p.qy*p.qy+p.qz*p.qz+p.qw*p.qw)
    if (!n.isFinite() || n < 0.001f) return null
    return HeadPose(p.x,p.y,p.z,p.qx/n,p.qy/n,p.qz/n,p.qw/n,time,DataOrigin.DEVICE)
}
internal fun pitchDegrees(p: HeadPose): Float = pitchDegrees(p.qx,p.qy,p.qz,p.qw)
internal fun pitchDegrees(qx: Float,qy: Float,qz: Float,qw: Float): Float =
    Math.toDegrees(asin((2f*(qw*qx-qy*qz)).coerceIn(-1f,1f)).toDouble()).toFloat()
internal fun pinchDistance(sample: HandSample?): Float? {
    val a = sample?.joints?.get("THUMB_TIP") ?: return null
    val b = sample.joints["INDEX_TIP"] ?: return null
    return sqrt((a.x-b.x).pow(2)+(a.y-b.y).pow(2)+(a.z-b.z).pow(2))
}

internal class InputGate(private val minimumMs: Long = 180, private val duplicateMs: Long = 450) {
    private var last: InputEvent? = null
    private var lastSeen: Long? = null
    private val perKind = mutableMapOf<InputKind, Long>()
    fun reset() { last = null; lastSeen = null; perKind.clear() }
    fun accept(event: InputEvent): Boolean {
        val t = event.monotonicNanos
        if (t < 0 || lastSeen?.let { t <= it } == true) return false
        lastSeen = t
        if (last?.let { t-it.monotonicNanos < minimumMs*1_000_000 } == true) return false
        if (perKind[event.kind]?.let { t-it < duplicateMs*1_000_000 } == true) return false
        last = event; perKind[event.kind] = t; return true
    }
}

internal class PadGesture(private val slop: Float, private val swipe: Float, private val longMs: Long) {
    private data class Start(val x: Float, val y: Float, val ms: Long, var moved: Boolean = false)
    private var start: Start? = null
    fun reset() { start = null }
    fun down(x: Float, y: Float, ms: Long) { start = Start(x,y,ms) }
    fun move(x: Float, y: Float) { start?.let { if (hypot(x-it.x,y-it.y)>slop) it.moved=true } }
    fun up(x: Float, y: Float, ms: Long): InputKind? {
        val s = start ?: return null
        reset()
        val dx=x-s.x; val dy=y-s.y; val duration=ms-s.ms
        if (duration !in 0..2000) return null
        if (abs(dy)>=swipe && abs(dy)>abs(dx)*1.5f) return if(dy<0) InputKind.SWIPE_UP else InputKind.SWIPE_DOWN
        if (abs(dx)>=swipe && abs(dx)>abs(dy)*1.5f) return if(dx<0) InputKind.NEXT else InputKind.PREVIOUS
        if (s.moved || hypot(dx,dy)>slop) return null
        return if(duration>=longMs) InputKind.LONG_PRESS else InputKind.SELECT
    }
}
