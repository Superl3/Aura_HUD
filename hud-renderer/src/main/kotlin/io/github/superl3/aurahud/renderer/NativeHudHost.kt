package io.github.superl3.aurahud.renderer
import android.graphics.Color
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.github.superl3.aurahud.contract.HudState
import io.github.superl3.aurahud.contract.NativeTrackingSink

/** M1's live Native entry point. All public calls on Main. No input/idle policy.
 * Requires UNMANAGED Full Space. Sink callbacks are on the single XR worker.
 * Interruption callback is on Main, possibly during already-resumed construction. */
class NativeHudHost(
    private val activity: ComponentActivity,
    trackingSinkProvider: () -> NativeTrackingSink?,
    private val onInterruption: (HudRendererInterruption) -> Unit
) : AutoCloseable, DefaultLifecycleObserver {
    constructor(activity: ComponentActivity, trackingSink: NativeTrackingSink?,
                onInterruption: (HudRendererInterruption) -> Unit) :
        this(activity, { trackingSink }, onInterruption)
    private val presentation=LivePresentation(HudPresentation(activity.resources.configuration.locales[0]))
    private var closed=false
    private val native=NativeHudRenderer(activity,trackingSinkProvider) { reason ->
        if (!closed && presentation.fail()) onInterruption(reason)
    }
    init {
        check(Looper.myLooper()==Looper.getMainLooper())
        activity.setContentView(View(activity).apply { setBackgroundColor(Color.TRANSPARENT) })
        activity.lifecycle.addObserver(this)
    }
    fun render(state: HudState, feedback: HudGestureFeedback? = null,
               approvalPreview: HudApprovalPreview? = null) {
        check(Looper.myLooper()==Looper.getMainLooper())
        if (closed) return
        val page=presentation.page(state, feedback)
        native.render(page,approvalPreview?.takeIf { it.matches(state,page) })
    }

    /** Main only; synchronously queries the native submission boundary, not
     * the CPU publish queue. No receipt for Managed/Mock or hidden/idle XR. */
    fun approvalReceipt(preview: HudApprovalPreview): HudApprovalReceipt? {
        check(Looper.myLooper()==Looper.getMainLooper())
        return if (closed || !presentation.foreground || presentation.terminal) null
            else native.approvalReceipt(preview)
    }
    fun setPlacement(placement: HudPlacement) {
        if (!closed && !presentation.terminal) native.updatePlacement(placement)
    }
    override fun onResume(owner: LifecycleOwner) {
        if (closed || presentation.terminal) return
        presentation.resume()
        native.resume()
    }
    override fun onPause(owner: LifecycleOwner) {
        if (closed) return
        val notify=presentation.interrupt()
        native.pause()
        if (notify && !presentation.terminal) onInterruption(HudRendererInterruption.LIFECYCLE_PAUSED)
    }
    override fun onStop(owner: LifecycleOwner) {
        if (closed) return
        val notify=presentation.interrupt()
        native.stop()
        if (notify && !presentation.terminal) onInterruption(HudRendererInterruption.LIFECYCLE_PAUSED)
    }
    override fun onDestroy(owner: LifecycleOwner)=close()
    override fun close() {
        if (closed) return
        closed=true
        val notify=presentation.interrupt()
        activity.lifecycle.removeObserver(this)
        native.close()
        if (notify) onInterruption(HudRendererInterruption.CLOSED)
    }
}
