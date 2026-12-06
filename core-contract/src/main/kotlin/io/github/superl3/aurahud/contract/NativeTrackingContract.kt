package io.github.superl3.aurahud.contract

/** Identity of one native XR run. Not an XrSession handle or a transferable credential. */
class TrackingGeneration

/** Support is extension/reference-space negotiation, independent of granted permission or current tracking. */
data class NativeTrackingSession(
    val generation: TrackingGeneration,
    val headSupported: Boolean,
    val handSupported: Boolean
)

/**
 * Pose in the current session's LOCAL reference space: right-handed, meters, +Y up, +X right, -Z forward.
 * Quaternion x/y/z/w, local-to-reference orientation. Raw validity and tracked flags are independent.
 * Never synthesize a valid component from a missing one. A gesture requires tracked AND valid components.
 */
data class NativePoseSample(
    val x: Float, val y: Float, val z: Float,
    val qx: Float, val qy: Float, val qz: Float, val qw: Float,
    val positionValid: Boolean, val orientationValid: Boolean,
    val positionTracked: Boolean, val orientationTracked: Boolean
) {
    val usablePosition: Boolean get() = positionValid && positionTracked &&
        x.isFinite() && y.isFinite() && z.isFinite()
    val usableOrientation: Boolean get() = orientationValid && orientationTracked &&
        qx.isFinite() && qy.isFinite() && qz.isFinite() && qw.isFinite() &&
        (qx*qx + qy*qy + qz*qz + qw*qw).let { it.isFinite() && it > 1e-8f }
    val usablePose: Boolean get() = usablePosition && usableOrientation
}

/** Only the two joints B's existing pinch heuristic consumes. Null/inactive means loss, never last-known data. */
data class NativeHandSample(val active: Boolean, val thumbTip: NativePoseSample?, val indexTip: NativePoseSample?) {
    val usablePinch: Boolean get() = active && thumbTip?.usablePosition == true && indexTip?.usablePosition == true
}

/**
 * All poses are located for the same frame in LOCAL. Head is VIEW located relative to LOCAL, NOT
 * the head-locked layer pose. Stamp receivedElapsedRealtimeNanos from Android SystemClock at JNI ingress;
 * this is receipt time, not sensor capture time. predictedDisplayTimeXr is opaque OpenXR time, diagnostic only.
 * Null head or hand is loss; never retain the preceding usable pose when missing/invalid.
 */
data class NativeTrackingFrame(
    val generation: TrackingGeneration,
    val receivedElapsedRealtimeNanos: Long,
    val predictedDisplayTimeXr: Long?,
    val head: NativePoseSample?,
    val leftHand: NativeHandSample?,
    val rightHand: NativeHandSample?
) {
    init { require(receivedElapsedRealtimeNanos >= 0) }
}

/**
 * A invokes these in order for its single native session; B implements the sink. Callbacks may run on
 * the XR worker: do not block, throw or create a second Session. Old generations must be discarded at
 * B's consumption boundary. On end/permission loss/inactive/invalid sample, clear tracking and gesture
 * state; B also expires samples after its existing 300 ms gap. End before releasing XR ownership.
 */
interface NativeTrackingSink {
    fun onTrackingStarted(session: NativeTrackingSession)
    fun onTrackingFrame(frame: NativeTrackingFrame)
    fun onTrackingEnded(generation: TrackingGeneration)
}
