package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*

/** U's typed consumer endpoint. M3 adapts X's full-joint callback to this
 * endpoint (or maps the final shared contract). Never send both callbacks for
 * one frame. All joints must be from that exact LOCAL locate, with original
 * validity/tracked flags. No extra XR owner or asynchronous lookup.
 */
interface NaturalTrackingSink : NativeTrackingSink {
    fun onTrackingFrameWithJoints(frame: NativeTrackingFrame,
        left: Map<String,NativePoseSample>, right: Map<String,NativePoseSample>)
}

/** Bounded packet. No pose replay, cross-frame identity lookup or mutable map
 * escapes the generation-bound mailbox. Only geometry-required joints copied.
 */
internal data class TrackingPacket(val frame: NativeTrackingFrame,
    val leftJoints: Map<String,NativePoseSample> = emptyMap(),
    val rightJoints: Map<String,NativePoseSample> = emptyMap())

internal val naturalJointNames = listOf("PALM","WRIST","INDEX_METACARPAL",
    "LITTLE_METACARPAL","MIDDLE_TIP","RING_TIP","LITTLE_TIP")

internal fun copyJoints(hand: NativeHandSample?, joints: Map<String,NativePoseSample>): Map<String,NativePoseSample> {
    if(hand?.active!=true) return emptyMap()
    return naturalJointNames.mapNotNull { name -> joints[name]?.let { name to it } }.toMap()
}
