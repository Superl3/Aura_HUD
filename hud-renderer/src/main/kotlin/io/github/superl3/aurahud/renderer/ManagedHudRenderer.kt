package io.github.superl3.aurahud.renderer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.github.superl3.aurahud.contract.HudState
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.FloatSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.scene

/**
 * Explicit fallback, never creates a Session. M supplies the managed session
 * and current ownership lease; B supplies tracked head pose in perception space.
 * S4.1's pose-following path, not a claim of compositor VIEW stability.
 */
class ManagedHudRenderer(
    private val activity: ComponentActivity,
    private val session: Session,
    private val lease: XrSessionOwnership.Lease,
    private val onInterruption: (HudRendererInterruption) -> Unit
) : AutoCloseable, DefaultLifecycleObserver {
    init { require(lease.backend == XrBackend.MANAGED && lease.isCurrent()) }
    private class ImageView(activity: ComponentActivity) : View(activity) {
        var bitmap: Bitmap? = null
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        fun update(next: Bitmap?) {
            // Old bitmap is GC-owned; immediate recycle can race the hardware display list.
            bitmap = next
            invalidate()
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            bitmap?.let { canvas.drawBitmap(it,null,Rect(0,0,width,height),paint) }
        }
    }
    private val view = ImageView(activity)
    private val panel = PanelEntity.create(session,view,FloatSize2d(.40f,.20f),
        "AuraHUD fallback",Pose(Vector3(0f,.13f,-1f)),parent=null).apply {
        cornerRadius=0f
        setEnabled(false)
        parent=session.scene.activitySpace
    }
    private val presentation = LivePresentation(HudPresentation(activity.resources.configuration.locales[0]))
    private val cache = PageCache()
    private var page: HudPage? = null
    private var pose: Pose? = null
    private var placement = HudPlacement()
    private var closed = false
    private var disposed=false
    init { activity.lifecycle.addObserver(this) }
    fun render(state: HudState) = guarded {
        page=presentation.page(state)
        if (cache.changed(page)) view.update(page?.let(HudRaster::draw))
        updatePoseAndVisibility()
    }
    fun updatePlacement(next: HudPlacement) = guarded {
        placement=next
        panel.setScale(next.scale)
        updatePoseAndVisibility()
    }
    /** B/M must send null on tracking/permission loss or stale pose. */
    fun updateHeadPose(trackedPerceptionPose: Pose?) = guarded {
        pose=if (presentation.foreground) trackedPerceptionPose else null
        updatePoseAndVisibility()
    }
    private fun updatePoseAndVisibility() {
        val head=pose
        check(lease.isCurrent())
        if (!presentation.foreground || page==null || head==null) {
            panel.setEnabled(false)
            return
        }
        val target=Pose(head.translation+head.rotation*Vector3(0f,placement.position.yMeters,-1f),head.rotation)
        panel.setPose(session.scene.perceptionSpace.transformPoseTo(target,session.scene.activitySpace))
        panel.setEnabled(true)
    }
    private inline fun guarded(block: () -> Unit) {
        if (closed || presentation.terminal) return
        try { block() }
        catch (_: Exception) {
            if (presentation.fail()) {
                disposePanel()
                onInterruption(HudRendererInterruption.RUNTIME_FAILURE)
            }
        }
    }
    private fun clear() {
        page=null; pose=null
        cache.reset()
        view.update(null)
        panel.setEnabled(false)
    }
    private fun disposePanel() {
        if (disposed) return
        disposed=true
        page=null; pose=null
        cache.reset()
        view.update(null)
        runCatching { panel.setEnabled(false) }
        runCatching { panel.parent=null }
        runCatching { panel.dispose() }
    }
    override fun onResume(owner: LifecycleOwner) { if (!closed) presentation.resume() }
    override fun onPause(owner: LifecycleOwner) {
        if (closed || presentation.terminal) return
        val notify=presentation.interrupt()
        guarded { clear() }
        if (notify && !presentation.terminal) onInterruption(HudRendererInterruption.LIFECYCLE_PAUSED)
    }
    override fun onStop(owner: LifecycleOwner)=onPause(owner)
    override fun onDestroy(owner: LifecycleOwner)=close()
    override fun close() {
        if (closed) return
        closed=true
        val notify=presentation.interrupt()
        activity.lifecycle.removeObserver(this)
        disposePanel()
        if (notify) onInterruption(HudRendererInterruption.CLOSED)
        // M retains its lease until actual managed Session destruction.
    }
}
