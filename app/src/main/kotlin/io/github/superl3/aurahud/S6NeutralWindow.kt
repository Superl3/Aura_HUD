package io.github.superl3.aurahud

import io.github.superl3.aurahud.contract.HeadPose
import io.github.superl3.aurahud.contract.TrackingGeneration
import kotlin.math.abs
import kotlin.math.asin

/** S6-only stationary neutral calibration. No pose is logged or persisted. */
internal class S6NeutralWindow {
    private var generation: TrackingGeneration? = null
    private var first = 0L
    private var last = 0L
    private var low = 0f
    private var high = 0f
    private var count = 0

    fun reset() { generation = null; count = 0; first = 0; last = 0 }

    fun sample(g: TrackingGeneration?, pose: HeadPose?, now: Long): Boolean {
        val p = pose ?: run { reset(); return false }
        if (g == null || now-p.monotonicNanos !in 0..250_000_000L) {
            reset(); return false
        }
        val pitch = Math.toDegrees(asin((2f*(p.qw*p.qx-p.qy*p.qz))
            .coerceIn(-1f,1f).toDouble())).toFloat()
        if (!pitch.isFinite() || abs(pitch) > 20f) { reset(); return false }
        val t = p.monotonicNanos
        if (generation === g && count > 0 && t == last) return false
        if (generation !== g || count == 0 || t < last || t-last > 300_000_000L ||
            maxOf(high,pitch)-minOf(low,pitch) > 4f) {
            generation=g; first=t; last=t; low=pitch; high=pitch; count=1
            return false
        }
        last=t; low=minOf(low,pitch); high=maxOf(high,pitch); count++
        return count >= 6 && t-first >= 1_200_000_000L
    }
}
