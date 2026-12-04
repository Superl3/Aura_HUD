package io.github.superl3.aurahud.renderer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import androidx.activity.ComponentActivity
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
    activity: ComponentActivity,
    private val session: Session,
    private val lease: XrSessionOwnership.Lease
) : AutoCloseable {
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
    private val presentation = HudPresentation(activity.resources.configuration.locales[0])
    private val cache = PageCache()
    private var page: HudPage? = null
    private var pose: Pose? = null
    private var placement = HudPlacement()
    private var closed = false
    fun render(state: io.github.superl3.aurahud.contract.HudState, selected: Int = 0) {
        if (closed) return
        page = presentation.page(state,selected)
        if (cache.changed(page)) view.update(page?.let(HudRaster::draw))
        updatePoseAndVisibility()
    }
    fun updatePlacement(next: HudPlacement) {
        if (closed) return
        placement = next
        panel.setScale(next.scale)
        updatePoseAndVisibility()
    }
    fun updateHeadPose(trackedPerceptionPose: Pose?) {
        if (closed) return
        pose = trackedPerceptionPose
        updatePoseAndVisibility()
    }
    private fun updatePoseAndVisibility() {
        val head = pose
        if (closed || !lease.isCurrent() || page == null || head == null) {
            panel.setEnabled(false)
            return
        }
        val target = Pose(head.translation + head.rotation * Vector3(0f,placement.position.yMeters,-1f),
                          head.rotation)
        panel.setPose(session.scene.perceptionSpace.transformPoseTo(target,session.scene.activitySpace))
        panel.setEnabled(true)
    }
    override fun close() {
        if (closed) return
        closed=true
        page=null; pose=null
        view.update(null)
        panel.setEnabled(false)
        panel.parent=null
        panel.dispose()
        // M owns session and lease; never release them here.
    }
}
