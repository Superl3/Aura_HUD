package io.github.superl3.aurahud.renderer

import io.github.superl3.aurahud.contract.NativePoseSample
import io.github.superl3.aurahud.contract.NativeTrackingFrame
import io.github.superl3.aurahud.contract.NativeTrackingSink

/** Renderer-local opt-in bridge pending M3's shared contract decision.
 * Every joint is from the same locate call, LOCAL, generation and XrTime
 * as the legacy frame. Flags are independent. No extrapolation or replay.
 * Worker callback must be nonblocking; do not dispatch a second gesture action.
 */
interface FullHandTrackingSink : NativeTrackingSink {
    /** Replaces, rather than duplicates, the legacy frame callback. */
    fun onTrackingFrameWithJoints(frame: NativeTrackingFrame,
                                  left: NativeHandJoints?, right: NativeHandJoints?) {
        onTrackingFrame(frame)
    }
}

/** Exact pinned XR_HAND_JOINT_SET_DEFAULT_EXT order (26). */
enum class NativeHandJoint {
    PALM, WRIST,
    THUMB_METACARPAL, THUMB_PROXIMAL, THUMB_DISTAL, THUMB_TIP,
    INDEX_METACARPAL, INDEX_PROXIMAL, INDEX_INTERMEDIATE, INDEX_DISTAL, INDEX_TIP,
    MIDDLE_METACARPAL, MIDDLE_PROXIMAL, MIDDLE_INTERMEDIATE, MIDDLE_DISTAL, MIDDLE_TIP,
    RING_METACARPAL, RING_PROXIMAL, RING_INTERMEDIATE, RING_DISTAL, RING_TIP,
    LITTLE_METACARPAL, LITTLE_PROXIMAL, LITTLE_INTERMEDIATE, LITTLE_DISTAL, LITTLE_TIP
}

/** Active hand only. Invalid components remain invalid/NaN; absent/inactive is null.
 * Array is private, newly allocated by ingress, and never exposed or mutated. */
class NativeHandJoints internal constructor(private val samples: Array<NativePoseSample>) {
    init { require(samples.size == NativeHandJoint.entries.size) }
    operator fun get(joint: NativeHandJoint): NativePoseSample = samples[joint.ordinal]
}
