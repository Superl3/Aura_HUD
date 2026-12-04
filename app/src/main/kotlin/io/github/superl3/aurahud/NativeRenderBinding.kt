package io.github.superl3.aurahud

import androidx.activity.ComponentActivity
import io.github.superl3.aurahud.contract.HudAction
import io.github.superl3.aurahud.contract.HudState
import io.github.superl3.aurahud.contract.NativeTrackingSink
import io.github.superl3.aurahud.renderer.HudHost
import io.github.superl3.aurahud.renderer.HudPlacement
import io.github.superl3.aurahud.renderer.HudTimeouts

/** M0/A1 source-compatible bridge, not a final presentation-only backend.
 * Replace this single file at M2 with A2 NativeHudHost; never call the MOCK overload.
 * A1 still schedules a legacy timer, so set its deadline well beyond C/M's 90s cap.
 * Do not send input to A. The native tracking API is not present in the M0 tree. */
internal class NativeRenderBinding(
    activity: ComponentActivity,
    trackingSink: NativeTrackingSink?,
    onHide: () -> Unit,
    onFailure: (String) -> Unit
) : AutoCloseable {
    init { require(trackingSink == null) { "A2_TRACKING_BRIDGE_REQUIRED" } }
    private val dormantMs = 86_400_000L
    private val host = HudHost(activity, onAction = { action ->
        if (action == HudAction.Hide) onHide()
    }, backend = HudHost.Backend.NATIVE,
        timeouts = HudTimeouts(dormantMs, dormantMs, dormantMs),
        onRendererFailure = { onFailure("NATIVE_RUNTIME_FAILED") })
    fun render(state: HudState) = host.render(state)
    fun setPlacement(placement: HudPlacement) = host.setPlacement(placement)
    override fun close() = host.close()
}
