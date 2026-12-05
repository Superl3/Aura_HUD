package io.github.superl3.aurahud

import android.app.*
import android.content.Intent
import android.content.Context
import android.os.Binder
import android.content.pm.ServiceInfo
import android.os.IBinder
import io.github.superl3.aurahud.hardware.MediaPhase
import io.github.superl3.aurahud.hardware.MediaEnd
import kotlinx.coroutines.*

/** Non-exported typed FGS; only a fresh approved in-process request starts capture.
 * Notification stop revokes grants before teardown. Never sticky. */
open class MediaCaptureService:Service() {
    internal class CaptureBinder:Binder()
    private val binder=CaptureBinder()
    private var promoted=false
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var run:ProcessMedia.Run?=null
    private val manager get()=getSystemService(NotificationManager::class.java)
    override fun onBind(intent:Intent?):IBinder=binder
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action==STOP) {
            ProcessMedia.stopToken(intent.getStringExtra(TOKEN))
            if(run==null) stopSelf(startId)
            return START_NOT_STICKY
        }
        val token=intent?.getStringExtra(TOKEN)
        val next=ProcessMedia.pending(token)
        if(intent?.action!=START || next==null || run!=null) {
            if(run==null) {
                if(intent?.action==START) ProcessMedia.rejectPending(token)
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        run=next
        val camera=next.request.recordingFile!=null || next.request.aiImages
        val mic=next.request.recordAudio || next.request.aiPcm
        try {
            if(!ProcessMedia.captureAllowed(this,next.request)) throw SecurityException()
            val types=(if(camera) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0) or
                (if(mic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            promoteCapture(notice(next,"Capture preparing"),types)
            promoted=true
            if(!ProcessMedia.activate(this,next) { teardown(next) }) throw IllegalStateException()
            val session=checkNotNull(next.session)
            scope.launch {
                var last=""
                try {
                    while(isActive && !session.completion.isCompleted) {
                        val policy=ProcessMedia.capturePolicyEnd(this@MediaCaptureService,next.request)
                        if(policy!=null && !next.stopping) ProcessMedia.stop(next,policy)
                        val s=session.state.value
                        val text=when {
                            s.phase==MediaPhase.STOPPING -> "Capture stopping"
                            s.recordingActive -> "Recording locally"
                            s.cameraActive || s.microphoneActive -> "Capture active"
                            else -> "Capture preparing"
                        }+(if(s.cameraActive) " | Camera active" else "")+
                            (if(s.microphoneActive) " | Mic active" else "")+
                            (if(ProcessMedia.externalApproved(next)) " | External AI approved" else "")
                        if(last!=text) { last=text; manager.notify(ID,notice(next,text)) }
                        delay(250)
                    }
                } catch(e:CancellationException) { throw e }
                catch(_:RuntimeException) { ProcessMedia.stop(next,MediaEnd.POLICY_STOP) }
            }
        } catch(_:RuntimeException) {
            ProcessMedia.reject(next,"FOREGROUND_CAPTURE_FAILED")
            teardown(next)
        }
        return START_NOT_STICKY
    }
    /** The real Android promotion boundary; overridable for fault injection. */
    internal open fun promoteCapture(notification:Notification,types:Int) { startForeground(ID,notification,types) }
    private fun teardown(owner:ProcessMedia.Run) {
        if(run!==owner) return
        run=null
        try {
            if(promoted) { promoted=false; stopForeground(STOP_FOREGROUND_REMOVE) }
        } finally { stopSelf() }
    }
    private fun notice(r:ProcessMedia.Run,text:String):Notification {
        val stop=PendingIntent.getService(this,r.token.hashCode(),
            Intent(this,MediaCaptureService::class.java).setAction(STOP)
                .setData(android.net.Uri.parse("aurahud://capture/"+r.token)).putExtra(TOKEN,r.token),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("AuraHUD media").setContentText(text).setOngoing(true)
            .addAction(Notification.Action.Builder(null,"Stop capture",stop).build()).build()
    }
    override fun onDestroy() {
        run?.let { ProcessMedia.stop(it,MediaEnd.POLICY_STOP) }
        run=null
        if(promoted) { promoted=false; stopForeground(STOP_FOREGROUND_REMOVE) }
        scope.cancel()
        super.onDestroy()
    }
    companion object {
        const val START="io.github.superl3.aurahud.MEDIA_START"
        const val STOP="io.github.superl3.aurahud.MEDIA_STOP"
        const val TOKEN="capture_token"
        internal const val CHANNEL="aurahud_media"
        private const val ID=3301
        /** Only at a new explicit capture reservation; runtime reads never
         * recreate a missing/revoked channel. */
        internal fun ensureCaptureChannel(context:Context) {
            val manager=context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"AuraHUD capture",NotificationManager.IMPORTANCE_LOW))
        }
        internal fun notificationsAllowed(context:Context):Boolean {
            val manager=context.getSystemService(NotificationManager::class.java)
            val channel=manager.getNotificationChannel(CHANNEL) ?: return false
            return manager.areNotificationsEnabled() && channel.importance!=NotificationManager.IMPORTANCE_NONE
        }
    }
}
