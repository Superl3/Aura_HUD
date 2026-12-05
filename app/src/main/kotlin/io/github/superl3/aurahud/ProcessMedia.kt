package io.github.superl3.aurahud

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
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
                       val expires: Long) {
        var session: MediaCaptureSession? = null
        var external: ExternalMediaGrant? = null
        var stopping = false
        val ready = CompletableDeferred<MediaCaptureSession?>()
    }
    val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val ledger=MediaGrantLedger()
    private var engine: PuckMediaEngine?=null
    private var current: Run?=null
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
    fun busy()=current!=null
    fun recordingRequested()=current?.request?.recordingFile!=null
    fun recordingDirectory(context: Context)=File(context.filesDir,"recordings")

    fun requiredPermissions(camera: Boolean, mic: Boolean): Array<String> =
        listOfNotNull(Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.CAMERA.takeIf { camera },
            Manifest.permission.RECORD_AUDIO.takeIf { mic }).toTypedArray()
    fun hasPermissions(context: Context,camera:Boolean,mic:Boolean)=
        requiredPermissions(camera,mic).all { context.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }

    /** Only invoked by explicitly consenting resumed Activity. */
    fun startRecording(activity: Activity, audio: Boolean): Boolean {
        if (current!=null) return fail("MEDIA_BUSY")
        val file=File(recordingDirectory(activity),"Aura-"+UUID.randomUUID()+".mp4")
        return reserve(activity,MediaCaptureRequest(recordingFile=file,recordAudio=audio,
            aiImages=audio,aiPcm=audio),false,false)!=null
    }

    /** Existing recording surfaces are fixed. A silent recording cannot be
     * silently converted to mic capture. External consent is always separate. */
    fun startExternal(activity: Activity, images: Boolean): Pair<Run,ExternalMediaGrant>? {
        val existing=current
        if(existing!=null) {
            if(existing.stopping || existing.session==null || existing.session?.completion?.isCompleted==true || existing.request.recordingFile==null ||
                !existing.request.aiPcm || (images && !existing.request.aiImages)) {
                fail("MEDIA_BUSY_OR_MODALITY_NOT_CONFIGURED"); return null
            }
            if(!hasPermissions(activity,images,true)) { fail("PERMISSION_REQUIRED"); return null }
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
        if(activity.isFinishing || activity.isDestroyed || !hasPermissions(activity,cam,mic)) {
            fail("PERMISSION_REQUIRED"); return null
        }
        val grant=ledger.reserve(request.recordingFile!=null) ?: return null
        val run=Run(UUID.randomUUID().toString(),grant,request,SystemClock.elapsedRealtime()+8000)
        if(external) run.external=checkNotNull(ledger.approveExternal(grant,images,true))
        current=run; lastWasRecording=grant.recording; mutable.value=null; issueMutable.value=null
        try {
            activity.startForegroundService(Intent(activity,MediaCaptureService::class.java)
                .setAction(MediaCaptureService.START).putExtra(MediaCaptureService.TOKEN,run.token))
            scope.launch {
                delay(8000)
                if(current===run && run.session==null) {
                    stop(run); finish(run,null); issueMutable.value="FOREGROUND_START_TIMEOUT"
                }
            }
            return run
        } catch(_:RuntimeException) {
            ledger.stop(grant); finish(run,null); fail("FOREGROUND_START_DENIED"); return null
        }
    }
    fun pending(token:String?):Run?=current?.takeIf {
        it.token==token && !it.stopping && it.session==null && SystemClock.elapsedRealtime()<=it.expires
    }
    fun activate(context:Context,run:Run,beforeFinish:()->Unit):Boolean {
        if(current!==run || run.stopping || !ledger.activate(run.grant)) return false
        return try {
            val session=engine(context).start(scope,run.request,ledger.state)
            run.session=session
            run.ready.complete(session)
            scope.launch {
                val monitor=launch { session.state.collect { if(current===run) mutable.value=it } }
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
        if(!run.grant.recording) stop(run)
    }
    fun stopCurrent() { current?.let(::stop) }
    fun stopToken(token:String?) { current?.takeIf { it.token==token }?.let(::stop) }
    fun stop(run:Run) {
        if(current!==run) return
        run.stopping=true; ledger.stop(run.grant)
        run.session?.stop()
        if(run.session==null) run.ready.complete(null)
    }
    fun reject(run:Run,reason:String) { if(current===run) { stop(run); if(run.session==null) finish(run,null); fail(reason) } }
    private fun finish(run:Run,final:MediaState?) {
        if(current!==run) return
        ledger.stop(run.grant)
        ledger.finish(run.grant)
        run.ready.complete(null)
        current=null
        if(final!=null) {
            mutable.value=final
            final.completedFile?.let { lastFileMutable.value=it }
            if(final.phase==MediaPhase.FAILED) issueMutable.value=final.end?.name ?: "CAPTURE_FAILED"
        }
    }
    private fun fail(reason:String):Boolean { issueMutable.value=reason; return false }
}
