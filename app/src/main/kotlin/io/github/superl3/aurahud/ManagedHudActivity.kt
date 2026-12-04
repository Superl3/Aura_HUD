package io.github.superl3.aurahud

import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.xr.arcore.ArDevice
import androidx.xr.arcore.TrackingState
import androidx.xr.runtime.Config
import androidx.xr.runtime.DeviceTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.SessionConfigureSuccess
import androidx.xr.runtime.SessionCreateSuccess
import androidx.xr.scenecore.scene
import io.github.superl3.aurahud.contract.HudState
import io.github.superl3.aurahud.renderer.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect

/** An explicitly selected fallback; M is the only managed Session creator.
 * A dedicated lifecycle mirrors this Activity but delays DESTROYED until an in-flight
 * Session.create has returned. This avoids releasing the process gate while creation is pending.
 * No vendor/private API and no second session for hardware. */
class ManagedHudActivity : HudActivity() {
    override val managed = true
    private class SessionOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun move(state: Lifecycle.State) { registry.currentState = state }
    }
    private val owner = SessionOwner()
    private val lifetime = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private var session: Session? = null
    private var lease: XrSessionOwnership.Lease? = null
    private var renderer: ManagedHudRenderer? = null
    private var creation: Job? = null
    private var tracking: Job? = null
    private var destroyed = false
    private var destroying = false
    private var cleanupFault = false
    private val headPermission = "android.permission.HEAD_TRACKING"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        owner.move(Lifecycle.State.CREATED)
        setContentView(View(this).apply { setBackgroundColor(Color.TRANSPARENT) })
    }
    override fun activateBackend() {
        if (checkSelfPermission(headPermission) != PackageManager.PERMISSION_GRANTED) {
            openControls("MANAGED_HEAD_PERMISSION_REQUIRED")
            return
        }
        if (session != null) { startTracking(); return }
        if (creation?.isActive == true || lease != null || destroyed) return
        creation = lifetime.launch {
            val deadline = SystemClock.elapsedRealtime() + 5_000
            while (foreground && !destroyed && SystemClock.elapsedRealtime() < deadline) {
                val acquired = XrSessionOwnership.acquire(XrBackend.MANAGED)
                if (acquired != null) { lease = acquired; break }
                delay(100)
            }
            if (lease == null) {
                if (foreground && !destroyed) rendererFailure("XR_OWNER_BUSY")
                return@launch
            }
            try {
                // Do not cancel creation and then prematurely release the lease.
                val result = withContext(Dispatchers.IO) {
                    Session.create(context = this@ManagedHudActivity, lifecycleOwner = owner)
                }
                if (result is SessionCreateSuccess) {
                    session = result.session
                    if (!destroyed && foreground) startTracking()
                } else if (!destroyed) rendererFailure("MANAGED_SESSION_UNAVAILABLE")
            } catch (_: Exception) {
                if (!destroyed) rendererFailure("MANAGED_SESSION_FAILED")
            } finally {
                creation = null
                if (destroyed) releaseAfterDestroy()
            }
        }
    }
    private fun startTracking() {
        val s = session ?: return
        val token = lease ?: return
        if (!foreground || destroyed || tracking?.isActive == true) return
        if (checkSelfPermission(headPermission) != PackageManager.PERMISSION_GRANTED) {
            openControls("MANAGED_HEAD_PERMISSION_REQUIRED"); return
        }
        try {
            owner.move(Lifecycle.State.RESUMED)
            val result = s.configure(Config.Builder(s.config).setDeviceTracking(DeviceTrackingMode.SPATIAL).build())
            check(result is SessionConfigureSuccess)
            hardware?.attachManaged(s, headEnabled = true, handEnabled = false)
            if (renderer == null) renderer = ManagedHudRenderer(this, s, token) { reason ->
                when (reason) {
                    HudRendererInterruption.LIFECYCLE_PAUSED, HudRendererInterruption.CLOSED -> rendererHide()
                    else -> rendererFailure(reason.name)
                }
            }
            s.scene.mainPanelEntity.setEnabled(false)
            backendReady()
            tracking = uiScope.launch {
                try {
                    ArDevice.getInstance(s).state.collect { sample ->
                        if (!foreground || checkSelfPermission(headPermission) != PackageManager.PERMISSION_GRANTED) {
                            renderer?.updateHeadPose(null)
                            trackingLost()
                            if (foreground) rendererFailure("HEAD_PERMISSION_REVOKED")
                            return@collect
                        }
                        if (sample.trackingState == TrackingState.TRACKING)
                            renderer?.updateHeadPose(sample.devicePose)
                        else { renderer?.updateHeadPose(null); trackingLost() }
                    }
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { rendererFailure("MANAGED_TRACKING_FAILED") }
            }
        } catch (_: Exception) { rendererFailure("MANAGED_CONFIGURATION_FAILED") }
    }
    override fun drawBackend(state: HudState) { renderer?.render(state) }
    override fun applyPlacement(value: HudPlacement) { renderer?.updatePlacement(value) }
    override fun pauseBackend() {
        tracking?.cancel(); tracking = null
        renderer?.render(HudState())
        renderer?.updateHeadPose(null)
        if (session != null && !destroyed) {
            // All configure calls are synchronous on main; no configure job survives destroy.
            runCatching {
                session?.let { s -> s.configure(Config.Builder(s.config)
                    .setDeviceTracking(DeviceTrackingMode.DISABLED).build()) }
            }
        }
        if (!destroyed) owner.move(Lifecycle.State.CREATED)
    }
    override fun destroyBackend() {
        destroyed = true
        tracking?.cancel(); tracking = null
        // If cleanup throws, retain the lease (fail closed) rather than start a second runtime.
        try { renderer?.close(); renderer = null }
        catch (_: Exception) { Log.w("AuraHud", "MANAGED_RENDERER_CLEANUP_FAILED"); cleanupFault = true }
        main.post { if (creation?.isActive != true) releaseAfterDestroy() }
    }
    private fun releaseAfterDestroy() {
        if (!destroyed || destroying) return
        destroying = true
        val held = lease
        val old = session
        // No force release on a timeout; wait for lifecycle destruction and session coroutine cleanup.
        lifetime.launch {
            try {
                owner.move(Lifecycle.State.DESTROYED)
                old?.coroutineScope?.coroutineContext?.get(Job)?.join()
                session = null
                if (!cleanupFault) { lease = null; held?.close() }
                else Log.w("AuraHud", "MANAGED_LEASE_RETAINED")
                lifetime.cancel()
            } catch (_: Exception) { Log.w("AuraHud", "MANAGED_TEARDOWN_UNCONFIRMED") }
        }
    }
}
