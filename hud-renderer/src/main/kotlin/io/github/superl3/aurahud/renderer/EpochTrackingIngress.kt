package io.github.superl3.aurahud.renderer

import io.github.superl3.aurahud.contract.NativeTrackingSink

/** Worker-confined ingress. The selected B sink belongs to the epoch supplied by
 * native, even if Main replaces the foreground between lookup and callback.
 * B's own foreground token rejects the old sink after stop. */
internal class EpochTrackingIngress(
    private val sinkAt: (Long) -> NativeTrackingSink?,
    private val currentEpoch: () -> Long
) {
    private data class Bound(val epoch: Long, val ingress: NativeTrackingIngress)
    private var current: Bound? = null
    fun start(expected: Long, head: Boolean, hand: Boolean) {
        end()
        if (currentEpoch() != expected) return
        val sink = sinkAt(expected) ?: return
        if (currentEpoch() != expected) return
        val bound = Bound(expected, NativeTrackingIngress(sink))
        current = bound
        bound.ingress.start(head, hand)
    }
    fun wantsFullJoints(expected: Long): Boolean {
        val bound = current ?: return false
        return bound.epoch == expected && currentEpoch() == expected && bound.ingress.wantsFullJoints
    }

    fun frame(expected: Long, received: Long, xrTime: Long, present: Int,
              flags: IntArray, values: FloatArray,
              jointFlags: IntArray? = null, jointValues: FloatArray? = null): Boolean {
        val bound = current ?: return false
        if (bound.epoch != expected || currentEpoch() != expected) return false
        bound.ingress.frame(received, xrTime, present, flags, values, jointFlags, jointValues)
        return true
    }
    fun end() {
        val bound = current ?: return
        current = null
        bound.ingress.end()
    }
}
