package io.github.superl3.aurahud

import androidx.activity.ComponentActivity
import io.github.superl3.aurahud.contract.HudState
import io.github.superl3.aurahud.contract.NativeTrackingSink
import io.github.superl3.aurahud.renderer.HudRendererInterruption
import io.github.superl3.aurahud.renderer.NativeHudHost
import io.github.superl3.aurahud.renderer.HudPlacement
import io.github.superl3.aurahud.renderer.HudGestureFeedback

/** A2 presentation-only entry. M/C own all input and idle policy. */
internal class NativeRenderBinding(
    activity: ComponentActivity,
    trackingSink: () -> NativeTrackingSink?,
    onHide: () -> Unit,
    onFailure: (String) -> Unit
) : AutoCloseable {
    private val host = NativeHudHost(activity, trackingSink) { reason ->
        when (reason) {
            HudRendererInterruption.LIFECYCLE_PAUSED, HudRendererInterruption.CLOSED -> onHide()
            else -> onFailure(reason.name)
        }
    }
    fun render(state: HudState, feedback: HudGestureFeedback? = null) = host.render(state, feedback)
    fun setPlacement(placement: HudPlacement) = host.setPlacement(placement)
    override fun close() = host.close()
}
