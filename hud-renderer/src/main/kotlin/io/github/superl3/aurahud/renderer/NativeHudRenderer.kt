package io.github.superl3.aurahud.renderer
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import io.github.superl3.aurahud.contract.NativeTrackingSink
import java.util.concurrent.Executors

/** Main controls presentation; one worker owns XR/EGL and ordered tracking.
 * Lease outlives actual native resource teardown. */
internal class NativeHudRenderer(
    private val activity: ComponentActivity,
    private val sinkProvider: () -> NativeTrackingSink?,
    private val onInterruption: (HudRendererInterruption) -> Unit
) {
    private val main=Handler(Looper.getMainLooper())
    private val ownership=NativeOwnerRetry()
    @Volatile private var foreground=false
    @Volatile private var resumeSerial=0L
    private data class EpochSink(val epoch: Long, val sink: NativeTrackingSink?)
    @Volatile private var epochSink: EpochSink? = null
    private fun sinkAt(epoch: Long): NativeTrackingSink? =
        epochSink?.takeIf { it.epoch == epoch }?.sink
    private var token=0L
    private val runControl=NativeRunControl()
    private var currentRun: NativeRunControl.Run?=null
    private var stopping=false
    private var terminal=false
    private var closed=false
    private var page: HudPage?=null
    private var preview: HudApprovalPreview?=null
    private var placement=HudPlacement()
    private val cache=PageCache()
    private data class RasterPage(val page: HudPage,val previewId: Long)
    private val raster=LatestRaster<RasterPage>()
    private val rasterWorker=Executors.newSingleThreadExecutor { task ->
        Thread(task,"AuraHUD-Raster")
    }
    // Worker-confined diagnostic count. No page contents or pixels are logged.
    private var rasterCount=0L
    private val retry=Runnable { attemptStart() }

    private fun unmanagedDeclared(): Boolean {
        val pm=activity.packageManager
        val name="android.window.PROPERTY_XR_ACTIVITY_START_MODE"
        val property=try { pm.getProperty(name,activity.componentName) }
        catch (_: PackageManager.NameNotFoundException) {
            try { pm.getProperty(name,activity.packageName) }
            catch (_: PackageManager.NameNotFoundException) { null }
        }
        return property?.string=="XR_ACTIVITY_START_MODE_FULL_SPACE_UNMANAGED"
    }
    fun resume() {
        if (closed || terminal) return
        if (!foreground) {
            ++resumeSerial
            // Called on Main before the new foreground epoch becomes visible to JNI.
            val sink = try { sinkProvider() } catch (_: Exception) {
                fail(HudRendererInterruption.RUNTIME_FAILURE)
                return
            }
            epochSink = EpochSink(resumeSerial, sink)
        }
        foreground=true
        ownership.resume()
        attemptStart()
    }
    private fun attemptStart() {
        main.removeCallbacks(retry)
        if (closed || terminal || !foreground || token!=0L) return
        val declared=try { unmanagedDeclared() } catch (_: Exception) { false }
        if (!declared) { fail(HudRendererInterruption.MANIFEST_MISMATCH); return }
        when (val attempt=ownership.attempt(SystemClock.elapsedRealtime())) {
            OwnerAttempt.Disabled -> return
            OwnerAttempt.TimedOut -> fail(HudRendererInterruption.OWNER_BUSY_TIMEOUT)
            OwnerAttempt.Retry -> main.postDelayed(retry,100)
            is OwnerAttempt.Acquired -> launch(attempt.lease)
        }
    }
    private fun launch(lease: XrSessionOwnership.Lease) {
        var next=0L
        try {
            next=NativeBridge.begin()
            check(next!=0L)
            token=next
            stopping=false
            cache.reset()
            raster.invalidate()
            val runToken=next
            val serial=resumeSerial
            val run=runControl.begin(runToken)
            currentRun=run
            val callbacks=NativeTrackingCallbacks(activity,::sinkAt) {
                if (foreground && runControl.current(run)) resumeSerial else -1L
            }
            val worker=Thread({
                var result=try { NativeBridge.run(activity,runToken,callbacks) }
                    catch (_: Throwable) {
                        // If JNI did not enter, abandon releases the reservation;
                        // if ownership is still reserved, never guess teardown succeeded.
                        try { NativeBridge.abandon(runToken) } catch (_: Throwable) { }
                        if (runCatching { NativeBridge.owns(runToken) }.getOrDefault(true))
                            NATIVE_TEARDOWN_UNCONFIRMED else -1
                    }
                runControl.invalidate(run)
                try { callbacks.finish() }
                catch (_: Throwable) {
                    if (result!=NATIVE_TEARDOWN_UNCONFIRMED) result=-1
                } finally {
                    // Do not release on a runtime that failed to confirm destruction.
                    // Recovery then requires process exit, not a second XR Session.
                    if (result!=NATIVE_TEARDOWN_UNCONFIRMED) lease.close()
                }
                val completed=result
                main.post { finished(runToken,serial,completed) }
            },"AuraHUD-OpenXR")
            worker.start()
        } catch (_: Throwable) {
            currentRun?.let(runControl::invalidate)
            currentRun=null
            if (next!=0L) NativeBridge.abandon(next)
            lease.close()
            token=0L
            fail(HudRendererInterruption.RUNTIME_FAILURE)
            return
        }
        updatePlacement(placement)
        publishPage()
    }
    private fun finished(runToken: Long,serial: Long,result: Int) {
        if (token!=runToken) return
        val expectedStop=stopping || !foreground || serial!=resumeSerial
        token=0L
        currentRun=null
        stopping=false
        cache.reset()
        raster.invalidate()
        if (closed || terminal) return
        if (result!=0) {
            fail(if (result==NATIVE_TEARDOWN_UNCONFIRMED)
                HudRendererInterruption.TEARDOWN_UNCONFIRMED else HudRendererInterruption.RUNTIME_FAILURE)
            return
        }
        if (expectedStop) {
            if (foreground) attemptStart()
        } else fail(HudRendererInterruption.SESSION_ENDED)
    }
    fun render(next: HudPage?, approvalPreview: HudApprovalPreview? = null) {
        page=if (foreground && !terminal && !closed) next else null
        val requested=approvalPreview.takeIf { page!=null }
        if (preview!==requested) {
            preview=requested
            // Sensitive preview replacement is a visibility barrier, even
            // when the two tickets' text is identical.
            raster.invalidate()
            cache.reset()
        }
        publishPage()
    }
    fun approvalReceipt(expected: HudApprovalPreview): HudApprovalReceipt? {
        if (!foreground || stopping || terminal || closed || token==0L ||
            page==null || preview!==expected) return null
        return runCatching {
            val serial=NativeBridge.presentationReceipt(token,expected.id)
            if (serial>0) HudApprovalReceipt(expected.id,token,serial) else null
        }.getOrNull() // JNI/runtime failure must never grant approval.
    }
    private fun publishPage() {
        if (token==0L || stopping || terminal || !cache.changed(page)) return
        try {
            if (!NativeBridge.active(token)) { raster.invalidate(); return }
            val previewId=preview?.id ?: 0L
            if (!NativeBridge.requestPreview(token,previewId)) {
                if (NativeBridge.active(token)) fail(HudRendererInterruption.RUNTIME_FAILURE)
                return
            }
            val next=page
            if (next==null) {
                // Hide is synchronous on Main. Old raster results cannot
                // re-show a hidden page or cross a replacement native token.
                raster.invalidate()
                publishPixels(token,null,previewId)
            } else {
                val snapshot=next.copy(rows=next.rows.toList(),statusChips=next.statusChips.toList())
                raster.offer(token,RasterPage(snapshot,previewId))?.let(::rasterize)
            }
        } catch (_: Throwable) { fail(HudRendererInterruption.RUNTIME_FAILURE) }
    }
    private fun publishPixels(runToken: Long,pixels: ByteArray?,previewId: Long) {
        if (runToken!=token || stopping || terminal || !NativeBridge.active(runToken) ||
            previewId!=(preview?.id ?: 0L)) return
        if (!NativeBridge.publishPreview(runToken,pixels,previewId) && NativeBridge.active(runToken))
            fail(HudRendererInterruption.RUNTIME_FAILURE)
    }
    private fun rasterize(work: LatestRaster.Work<RasterPage>) {
        rasterWorker.execute {
            val start=SystemClock.elapsedRealtimeNanos()
            val result=runCatching {
                HudRaster.rgba(work.page.page,requireCompleteBody=work.page.previewId!=0L)
            }
            val micros=(SystemClock.elapsedRealtimeNanos()-start)/1000
            if (++rasterCount==1L || rasterCount%30==0L)
                Log.i("AuraHudNative","RASTER count=$rasterCount us=$micros")
            main.post {
                val completed=raster.complete(work)
                if (completed.publish && work.token==token && foreground && !stopping && !terminal && !closed) {
                    try {
                        // Ignore failure/results of a token already torn down.
                        if (NativeBridge.active(work.token))
                            publishPixels(work.token,result.getOrThrow(),work.page.previewId)
                    } catch (_: Throwable) { fail(HudRendererInterruption.RUNTIME_FAILURE) }
                }
                if (!closed) completed.next?.let(::rasterize)
            }
        }
    }
    fun updatePlacement(next: HudPlacement) {
        placement=next
        if (token!=0L && !stopping && !terminal) {
            try {
                if (NativeBridge.active(token) &&
                    !NativeBridge.place(token,next.position.yMeters,next.scale) && NativeBridge.active(token))
                    fail(HudRendererInterruption.RUNTIME_FAILURE)
            }
            catch (_: Throwable) { fail(HudRendererInterruption.RUNTIME_FAILURE) }
        }
    }
    fun pause() {
        foreground=false
        epochSink=null
        ownership.pause()
        main.removeCallbacks(retry)
        render(null) // S5.2 transient pause must not prematurely requestExit.
    }
    fun stop() {
        pause()
        cache.reset()
        cancelWorker()
    }
    private fun cancelWorker() {
        currentRun?.let(runControl::invalidate)
        if (token!=0L && !stopping) {
            stopping=true
            NativeBridge.cancel(token)
        }
    }
    private fun fail(reason: HudRendererInterruption) {
        if (terminal || closed) return
        terminal=true
        foreground=false
        ownership.fail()
        main.removeCallbacks(retry)
        page=null
        preview=null
        cache.reset()
        raster.invalidate()
        cancelWorker()
        Log.w("AuraHudNative",reason.name)
        onInterruption(reason)
    }
    fun close() {
        if (closed) return
        closed=true
        stop() // Never join or force-release on Main.
        raster.invalidate()
        rasterWorker.shutdown()
    }
}
