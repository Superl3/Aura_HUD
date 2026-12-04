package io.github.superl3.aurahud.renderer

import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity

/** UI-thread-only control; all OpenXR/EGL access is confined to one native worker. */
internal class NativeHudRenderer(
    private val activity: ComponentActivity,
    private val onFailure: () -> Unit,
    private val onEnded: () -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var token = 0L
    private var lease: XrSessionOwnership.Lease? = null
    private var stopping = false
    private var wanted = false
    private var closed = false
    private var page: HudPage? = null
    private var placement = HudPlacement()
    private val cache = PageCache()

    private fun unmanagedDeclared(): Boolean {
        val pm = activity.packageManager
        val name = "android.window.PROPERTY_XR_ACTIVITY_START_MODE"
        val property = try { pm.getProperty(name, activity.componentName) }
        catch (_: PackageManager.NameNotFoundException) {
            try { pm.getProperty(name, activity.packageName) }
            catch (_: PackageManager.NameNotFoundException) { null }
        }
        return property?.string == "XR_ACTIVITY_START_MODE_FULL_SPACE_UNMANAGED"
    }
    fun start() {
        if (closed) return
        wanted = true
        if (token != 0L) return
        if (!unmanagedDeclared()) {
            wanted = false
            Log.w("AuraHudNative", "UNMANAGED_MANIFEST_REQUIRED")
            onFailure()
            return
        }
        val acquired = XrSessionOwnership.acquire(XrBackend.NATIVE)
        if (acquired == null) {
            wanted = false
            Log.w("AuraHudNative", "XR_OWNER_BUSY")
            onFailure()
            return
        }
        lease = acquired
        var next = 0L
        try {
            next = NativeBridge.begin()
            check(next != 0L)
            token = next
            stopping = false
            cache.reset()
            val runToken = next
            val worker = Thread({
                val result = try { NativeBridge.run(activity, runToken) }
                catch (_: Throwable) { -1 }
                main.post {
                    // Native returns only after resource destruction and reservation release.
                    acquired.close()
                    if (token == runToken) {
                        val wasStopping = stopping
                        token = 0L
                        lease = null
                        stopping = false
                        cache.reset()
                        if (!closed) {
                            if (wasStopping && wanted) start()
                            else if (!wasStopping) {
                                wanted = false
                                page = null
                                if (result != 0) onFailure() else onEnded()
                            }
                        }
                    }
                }
            }, "AuraHUD-OpenXR")
            worker.start()
        } catch (_: Throwable) {
            if (next != 0L) NativeBridge.abandon(next)
            acquired.close()
            token = 0L
            lease = null
            wanted = false
            Log.w("AuraHudNative", "START_FAILED")
            onFailure()
            return
        }
        updatePlacement(placement)
        publishPage()
    }
    fun render(next: HudPage?) {
        page = next
        publishPage()
    }
    private fun publishPage() {
        if (token == 0L || stopping || !cache.changed(page)) return
        try {
            if (!NativeBridge.publish(token, page?.let(HudRaster::rgba))) {
                throw IllegalStateException("publish")
            }
        } catch (_: Throwable) {
            Log.w("AuraHudNative", "PUBLISH_FAILED")
            stop()
            onFailure()
        }
    }
    fun updatePlacement(next: HudPlacement) {
        placement = next
        if (token != 0L && !stopping) NativeBridge.place(token,next.position.yMeters,next.scale)
    }
    fun stop() {
        wanted = false
        page = null
        cache.reset()
        if (token != 0L && !stopping) {
            stopping = true
            NativeBridge.cancel(token)
        }
    }
    fun close() {
        closed = true
        stop() // Never join/block the UI thread; lease retained until worker exits.
    }
}
