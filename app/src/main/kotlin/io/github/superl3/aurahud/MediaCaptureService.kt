package io.github.superl3.aurahud

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import io.github.superl3.aurahud.hardware.MediaPhase
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect

/** Non-exported typed FGS; only a fresh approved in-process request starts capture.
 * Notification stop revokes grants before teardown. Never sticky. */
class MediaCaptureService:Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var run:ProcessMedia.Run?=null
    private val manager get()=getSystemService(NotificationManager::class.java)
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action==STOP) {
            ProcessMedia.stopToken(intent.getStringExtra(TOKEN))
            if(run==null) stopSelf(startId)
            return START_NOT_STICKY
        }
        val next=ProcessMedia.pending(intent?.getStringExtra(TOKEN))
        if(intent?.action!=START || next==null || run!=null) {
            if(run==null) stopSelf(startId)
            return START_NOT_STICKY
        }
        run=next
        val camera=next.request.recordingFile!=null || next.request.aiImages
        val mic=next.request.recordAudio || next.request.aiPcm
        try {
            if(!ProcessMedia.hasPermissions(this,camera,mic)) throw SecurityException()
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"AuraHUD capture",NotificationManager.IMPORTANCE_LOW))
            if(!manager.areNotificationsEnabled() ||
                manager.getNotificationChannel(CHANNEL)?.importance==NotificationManager.IMPORTANCE_NONE)
                throw SecurityException()
            val types=(if(camera) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0) or
                (if(mic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            startForeground(ID,notice(next,"Capture preparing"),types)
            if(!ProcessMedia.activate(this,next) {
                if(run===next) { run=null; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
            }) throw IllegalStateException()
            val session=checkNotNull(next.session)
            scope.launch {
                val monitor=launch {
                    var last=""
                    session.state.collect { s ->
                        val text=when {
                            s.phase==MediaPhase.STOPPING -> "Capture stopping"
                            s.recordingActive -> "Recording locally"+if(s.microphoneActive) " | Mic active" else ""
                            s.cameraActive || s.microphoneActive -> "Capture active"
                            else -> "Capture preparing"
                        }
                        if(last!=text) { last=text; manager.notify(ID,notice(next,text)) }
                    }
                }
                val permissions=launch {
                    while(isActive) {
                        if(!ProcessMedia.hasPermissions(this@MediaCaptureService,camera,mic) ||
                            !manager.areNotificationsEnabled() ||
                            manager.getNotificationChannel(CHANNEL)?.importance==NotificationManager.IMPORTANCE_NONE) {
                            ProcessMedia.stop(next); break
                        }
                        delay(1000)
                    }
                }
                try { session.completion.await() }
                finally { monitor.cancel(); permissions.cancel() }
            }
        } catch(_:RuntimeException) {
            ProcessMedia.reject(next,"FOREGROUND_CAPTURE_FAILED")
            run=null; stopSelf(startId)
        }
        return START_NOT_STICKY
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
        run?.let(ProcessMedia::stop)
        run=null; scope.cancel()
        super.onDestroy()
    }
    companion object {
        const val START="io.github.superl3.aurahud.MEDIA_START"
        const val STOP="io.github.superl3.aurahud.MEDIA_STOP"
        const val TOKEN="capture_token"
        private const val CHANNEL="aurahud_media"
        private const val ID=3301
    }
}
