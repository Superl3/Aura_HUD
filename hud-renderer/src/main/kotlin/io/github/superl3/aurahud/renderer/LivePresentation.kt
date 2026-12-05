package io.github.superl3.aurahud.renderer
import io.github.superl3.aurahud.contract.HudState

/** Main-thread notification to M. No renderer-generated HudAction. */
enum class HudRendererInterruption {
    LIFECYCLE_PAUSED, CLOSED, SESSION_ENDED, OWNER_BUSY_TIMEOUT, MANIFEST_MISMATCH, RUNTIME_FAILURE, TEARDOWN_UNCONFIRMED
}

/** No clock, semantic input, selection index, cached HudState or idle policy.
 * On resume the consumer must submit fresh state. */
internal class LivePresentation(private val projection: HudPresentation) {
    var foreground=false
        private set
    var terminal=false
        private set
    fun resume() { if (!terminal) foreground=true }
    fun interrupt(): Boolean {
        val was=foreground
        foreground=false
        return was
    }
    fun fail(): Boolean {
        if (terminal) return false
        terminal=true
        foreground=false
        return true
    }
    fun page(state: HudState, feedback: HudGestureFeedback? = null): HudPage? =
        if (foreground && !terminal) projection.page(state)?.let { projection.withFeedback(it,feedback) } else null
}
