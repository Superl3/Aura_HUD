package io.github.superl3.aurahud

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import io.github.superl3.aurahud.contract.HudState
import io.github.superl3.aurahud.renderer.*
import kotlinx.coroutines.*

/** Native Full Space is the default entry. No fake dashboard, no A input dispatch. */
class MainActivity : HudActivity() {
    override val managed = false
    private var host: NativeRenderBinding? = null
    private var retry: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(View(this).apply { setBackgroundColor(Color.TRANSPARENT) })
    }

    override fun activateBackend() {
        if (host != null) { backendReady(); return }
        if (retry?.isActive == true) return
        retry = uiScope.launch {
            if (!foreground || isFinishing) return@launch
            try {
                host = NativeRenderBinding(this@MainActivity, ::nativeTrackingSink,
                    onHide = ::rendererHide, onFailure = ::rendererFailure)
                backendReady()
            } catch (_: Exception) { rendererFailure("NATIVE_START_FAILED") }
            catch (_: LinkageError) { rendererFailure("NATIVE_LIBRARY_UNAVAILABLE") }
        }
    }
    private suspend fun awaitFree(backend: XrBackend): Boolean {
        val deadline = SystemClock.elapsedRealtime() + 5_000
        while (foreground && !isFinishing && SystemClock.elapsedRealtime() < deadline) {
            XrSessionOwnership.acquire(backend)?.let {
                it.close() // preflight only; the actual renderer/session owns its real lease
                return true
            }
            delay(100)
        }
        return false
    }
    override fun requestManaged() {
        retry?.cancel()
        host?.close()
        host = null
        retry = uiScope.launch {
            if (!awaitFree(XrBackend.MANAGED)) {
                if (foreground) switchFailed()
                return@launch
            }
            if (!foreground || isFinishing) return@launch
            // Only explicit user selection can reach here; native worker has returned.
            try {
                startActivity(Intent(this@MainActivity, ManagedHudActivity::class.java))
                finish()
            } catch (_: RuntimeException) { switchFailed() }
        }
    }
    override fun drawBackend(state: HudState) { host?.render(state, s6GestureFeedback, activeApprovalPreview()) }
    override fun presentedApproval(preview:HudApprovalPreview):HudApprovalReceipt?=host?.approvalReceipt(preview)
    override fun applyPlacement(value: HudPlacement) { host?.setPlacement(value) }
    override fun pauseBackend() { retry?.cancel(); retry = null; host?.render(HudState()) }
    override fun failBackend() = destroyBackend()
    override fun destroyBackend() { retry?.cancel(); retry = null; host?.close(); host = null }
}
