package io.github.superl3.aurahud

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.os.IBinder
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.lang.ref.WeakReference
import io.github.superl3.aurahud.contract.CaptureGrant
import io.github.superl3.aurahud.contract.ExternalMediaGrant
import io.github.superl3.aurahud.contract.MediaGrantLedger
import io.github.superl3.aurahud.hardware.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Main-confined process capture owner, independent of HUD Activity replacement.
 * P owns the actual camera and mic; the service owns foreground eligibility. */
internal object ProcessMedia {
    internal class Run(val token: String, val grant: CaptureGrant, val request: MediaCaptureRequest,
                       val expires: Long, activity:Activity) {
        val launcher=WeakReference(activity)
        val app=activity.applicationContext
        var connection:ServiceConnection?=null
        var dispatched=false
        fun releaseBinding() {
            val c=connection ?: return
            connection=null
            runCatching { app.unbindService(c) }
        }
        var session: MediaCaptureSession? = null
        var external: ExternalMediaGrant? = null
        var stopping = false
        val ready = CompletableDeferred<MediaCaptureSession?>()
    }
    val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val ledger=MediaGrantLedger()
    private var engine: PuckMediaEngine?=null
    private var current: Run?=null
    private var recoveryComplete=false
    private var recoveryRunning=false
    private val recoveryMutable=MutableStateFlow("NOT_RUN")
    val recoveryStatus=recoveryMutable.asStateFlow()

    /** One idle startup scan, main-confined reservation and off-main disk work.
     * The engine also gates recovery with CameraOwnership and checks each orphan.
     * Recovery never adds a file to the exportable recording list. */
    suspend fun recoverIdle(context:Context, retry:Boolean=false) {
        if(current!=null || (!retry && recoveryComplete) || recoveryRunning) return
        recoveryComplete=false
        recoveryRunning=true
        recoveryMutable.value="SCANNING"
        try {
            val media=engine(context)
            val dir=recordingDirectory(context)
            val result=withContext(Dispatchers.IO) { media.recoverAbandonedPartials(dir) }
            recoveryComplete=result!=null && !result.timedOut && !result.scanLimited && !result.failed
            recoveryMutable.value=result?.let {
                "RECOVERED="+it.recovered+" REMOVED="+it.removed+" RETAINED="+it.retained+
                    " TIMEOUT="+it.timedOut+" LIMITED="+it.scanLimited+" FAILED="+it.failed
            } ?: "UNAVAILABLE"
        } catch(e:CancellationException) { recoveryMutable.value="CANCELLED"; throw e }
        catch(_:Exception) { recoveryMutable.value="FAILED" }
        finally { recoveryRunning=false }
    }
    var lastWasRecording=false
        private set
    private val mutable=MutableStateFlow<MediaState?>(null)
    val state=mutable.asStateFlow()
    private val lastFileMutable=MutableStateFlow<File?>(null)
    val lastFile=lastFileMutable.asStateFlow()
    private val issueMutable=MutableStateFlow<String?>(null)
    val issue=issueMutable.asStateFlow()
    fun engine(context: Context): PuckMediaEngine = engine ?: PuckMediaEngine(
        context.applicationContext, ProcessResources.microphone).also { engine=it }
    fun busy()=current!=null || recoveryRunning
    fun recordingRequested()=current?.request?.recordingFile!=null
    fun recordingDirectory(context: Context)=File(context.filesDir,"recordings")

    fun requiredPermissions(camera: Boolean, mic: Boolean): Array<String> =
        listOfNotNull(Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.CAMERA.takeIf { camera },
            Manifest.permission.RECORD_AUDIO.takeIf { mic }).toTypedArray()
    fun hasPermissions(context: Context,camera:Boolean,mic:Boolean)=
        requiredPermissions(camera,mic).all { context.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }

    private fun resumed(activity:Activity?)=activity!=null && !activity.isFinishing && !activity.isDestroyed &&
        (activity as? LifecycleOwner)?.lifecycle?.currentState==Lifecycle.State.RESUMED
    fun capturePolicyEnd(context:Context,request:MediaCaptureRequest):MediaEnd? =
        runCatching {
            when {
                !hasPermissions(context,request.recordingFile!=null || request.aiImages,request.recordAudio || request.aiPcm) ->
                    MediaEnd.PERMISSION_REQUIRED
                !MediaCaptureService.notificationsAllowed(context) -> MediaEnd.POLICY_STOP
                else -> null
            }
        }.getOrDefault(MediaEnd.POLICY_STOP)
    fun captureAllowed(context:Context,request:MediaCaptureRequest)=capturePolicyEnd(context,request)==null
    fun externalApproved(run:Run)=run.external?.let { permitted(run,it) }==true
    fun externalApproved()=current?.let(::externalApproved)==true

    /** Fixed surfaces; AI-ready config is not permission to upload. */
    fun startRecording(activity: Activity, audio: Boolean, aiReady:Boolean=false): Boolean {
        if (busy()) return fail(if(recoveryRunning) "MEDIA_RECOVERY_BUSY" else "MEDIA_BUSY")
        if(aiReady && !audio) return fail("MEDIA_MODALITY_REQUIRED")
        val file=File(recordingDirectory(activity),"Aura-"+UUID.randomUUID()+".mp4")
        return reserve(activity,recordingRequest(file,audio,aiReady),false,false)!=null
    }

    /** Existing recording surfaces are fixed. A silent recording cannot be
     * silently converted to mic capture. External consent is always separate. */
    fun startExternal(activity: Activity, images: Boolean): Pair<Run,ExternalMediaGrant>? {
        if(recoveryRunning) { fail("MEDIA_RECOVERY_BUSY"); return null }
        val existing=current
        if(existing!=null) {
            if(existing.stopping || existing.session==null || existing.session?.completion?.isCompleted==true || existing.request.recordingFile==null ||
                !existing.request.aiPcm || (images && !existing.request.aiImages)) {
                fail("MEDIA_BUSY_OR_MODALITY_NOT_CONFIGURED"); return null
            }
            if(!resumed(activity) || !captureAllowed(activity,existing.request)) { fail("PERMISSION_REQUIRED"); return null }
            val ext=ledger.approveExternal(existing.grant,images,true) ?: return null
            existing.external=ext
            return existing to ext
        }
        val run=reserve(activity,MediaCaptureRequest(aiImages=images,aiPcm=true),true,images) ?: return null
        return run to checkNotNull(run.external)
    }
    private fun reserve(activity: Activity, request:MediaCaptureRequest, external:Boolean, images:Boolean):Run? {
        val cam=request.recordingFile!=null || request.aiImages
        val mic=request.recordAudio || request.aiPcm
        if(!resumed(activity) || !hasPermissions(activity,cam,mic)) {
            fail("PERMISSION_REQUIRED"); return null
        }
        try {
            MediaCaptureService.ensureCaptureChannel(activity)
            if(!MediaCaptureService.notificationsAllowed(activity)) {
                fail("FOREGROUND_CAPTURE_FAILED"); return null
            }
        } catch(_:RuntimeException) { fail("FOREGROUND_CAPTURE_FAILED"); return null }
        val grant=ledger.reserve(request.recordingFile!=null) ?: return null
        val run=Run(UUID.randomUUID().toString(),grant,request,SystemClock.elapsedRealtime()+8000,activity)
        if(external) run.external=checkNotNull(ledger.approveExternal(grant,images,true))
        current=run; lastWasRecording=grant.recording; mutable.value=null; issueMutable.value=null
        // Bind while the approving Activity is resumed to establish API34
        // while-in-use eligibility. Then start an ordinary service while still
        // visible. No startForegroundService deadline is ever created here.
        // Capture remains unactivated until the typed foreground promotion.
        val connection=object:ServiceConnection {
            override fun onServiceConnected(name:ComponentName,binder:IBinder) {
                if(current!==run || run.connection!==this || run.dispatched) return
                val owner=run.launcher.get()
                if(binder !is MediaCaptureService.CaptureBinder || !resumed(owner) ||
                    SystemClock.elapsedRealtime()>run.expires) {
                    reject(run,"FOREGROUND_START_DENIED"); return
                }
                try {
                    val visible=checkNotNull(owner)
                    if(!captureAllowed(visible,request)) {
                        reject(run,"FOREGROUND_CAPTURE_FAILED"); return
                    }
                    run.dispatched=true
                    val started=visible.startService(Intent(visible,MediaCaptureService::class.java)
                        .setAction(MediaCaptureService.START).putExtra(MediaCaptureService.TOKEN,run.token))
                    if(started==null) reject(run,"FOREGROUND_START_DENIED")
                } catch(_:RuntimeException) { reject(run,"FOREGROUND_START_DENIED") }
            }
            override fun onServiceDisconnected(name:ComponentName) { reject(run,"FOREGROUND_SERVICE_LOST") }
            override fun onBindingDied(name:ComponentName) { reject(run,"FOREGROUND_SERVICE_LOST") }
            override fun onNullBinding(name:ComponentName) { reject(run,"FOREGROUND_START_DENIED") }
        }
        run.connection=connection
        try {
            if(!run.app.bindService(Intent(run.app,MediaCaptureService::class.java),connection,Context.BIND_AUTO_CREATE)) {
                reject(run,"FOREGROUND_START_DENIED"); return null
            }
            scope.launch {
                delay(8000)
                if(current===run && run.session==null) reject(run,"FOREGROUND_START_TIMEOUT")
            }
            return run.takeIf { current===it }
        } catch(_:RuntimeException) {
            reject(run,"FOREGROUND_START_DENIED"); return null
        }
    }
    fun pending(token:String?):Run?=current?.takeIf {
        it.token==token && it.dispatched && !it.stopping && it.session==null &&
            SystemClock.elapsedRealtime()<=it.expires && resumed(it.launcher.get())
    }
    fun rejectPending(token:String?) {
        current?.takeIf { it.token==token && it.session==null }?.let { reject(it,"FOREGROUND_START_DENIED") }
    }
    fun activate(context:Context,run:Run,beforeFinish:()->Unit):Boolean {
        if(pending(run.token)!==run || !ledger.activate(run.grant)) return false
        return try {
            val session=engine(context).start(scope,run.request,ledger.state)
            run.session=session
            run.launcher.clear()
            run.ready.complete(session)
            scope.launch {
                val monitor=launch {
                    session.state.collect {
                        // Terminal publication is centralized in finish(), after exact file validation.
                        if(current===run && it.phase !in setOf(MediaPhase.FINISHED,MediaPhase.FAILED))
                            mutable.value=it.copy(completedFile=null)
                    }
                }
                try {
                    val final=session.completion.await()
                    try { beforeFinish() } finally { finish(run,final) }
                } finally { monitor.cancel() }
            }
            true
        } catch(_:RuntimeException) { finish(run,null); fail("CAPTURE_START_FAILED"); false }
    }
    fun permitted(run:Run,approval:ExternalMediaGrant):Boolean=ledger.permits(run.grant,approval)
    fun revoke(run:Run,approval:ExternalMediaGrant) {
        if(!ledger.revokeExternal(run.grant,approval)) return
        run.external=null
        if(!run.grant.recording) stop(run,MediaEnd.AUTHORIZATION_REVOKED)
    }
    fun stopCurrent() { current?.let { stop(it) } }
    fun stopToken(token:String?) { current?.takeIf { it.token==token }?.let { stop(it) } }
    fun stop(run:Run,reason:MediaEnd=MediaEnd.USER_STOP) {
        if(current!==run) return
        run.stopping=true
        run.session?.stop(reason)
        ledger.stop(run.grant)
        run.external=null
        if(run.session==null) finish(run,null)
    }
    fun reject(run:Run,reason:String) { if(current===run) { stop(run,MediaEnd.POLICY_STOP); fail(reason) } }
    private fun finish(run:Run,final:MediaState?) {
        if(current!==run) return
        ledger.stop(run.grant)
        ledger.finish(run.grant)
        run.ready.complete(null)
        run.releaseBinding()
        run.launcher.clear()
        current=null
        if(final!=null) {
            val valid=completedRecording(run.request,final)
            mutable.value=final.copy(completedFile=valid)
            valid?.let { lastFileMutable.value=it }
            if(final.phase==MediaPhase.FAILED) issueMutable.value=final.end?.name ?: "CAPTURE_FAILED"
            else if(run.grant.recording && valid==null) issueMutable.value="RECORDING_NOT_FINALIZED"
        }
    }
    private fun fail(reason:String):Boolean { issueMutable.value=reason; return false }
}

/** The engine validates MP4 before publication; composition accepts only the
 * finalized file for this exact recording, never a prior or AI-only run. */
internal fun completedRecording(request:MediaCaptureRequest, final:MediaState):File? {
    val expected=request.recordingFile ?: return null
    return final.completedFile?.takeIf {
        final.phase in setOf(MediaPhase.FINISHED,MediaPhase.FAILED) &&
            it.absoluteFile==expected.absoluteFile && it.extension=="mp4" && it.isFile && it.length()>0
    }
}
internal fun recordingRequest(file:File,audio:Boolean,aiReady:Boolean):MediaCaptureRequest {
    require(!aiReady || audio)
    return MediaCaptureRequest(recordingFile=file,recordAudio=audio,aiImages=aiReady,aiPcm=aiReady)
}
