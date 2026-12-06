package io.github.superl3.aurahud.phone

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.IBinder
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.transport.wire.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect

class RelayService : Service() {
    companion object {
        private const val CHANNEL = "companion_link"
        private const val ID = 701
        private class Start(val code: PairCode?, val endpoint: LanEndpoint?)
        private var pending: Start? = null
        @Synchronized internal fun begin(context: Context, code: PairCode?, endpoint: LanEndpoint? = null): Boolean {
            pending?.code?.secret?.fill(0)
            pending = Start(code, endpoint)
            return try {
                context.startForegroundService(Intent(context, RelayService::class.java))
                true
            } catch (_: Exception) { pending?.code?.secret?.fill(0); pending = null; false }
        }
        @Synchronized private fun consume(): Start? = pending.also { pending = null }
        @Synchronized internal fun cancelPending() { pending?.code?.secret?.fill(0); pending = null }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watch: Job? = null
    private var refresh: Job? = null

    private fun watchConnection() {
        watch?.cancel()
        refresh?.cancel()
        watch = scope.launch {
            PhoneLink.connection.collect { observed ->
                val current = observed.connection
                updateNotification()
                refresh?.cancel()
                refresh = null
                if (current == ConnectionState.FAILED) { stopSelf() }
                else if (current == ConnectionState.CONNECTED) {
                    val generation = observed.generation ?: return@collect
                    refresh = scope.launch {
                        // Notification callbacks are event-driven. Reconcile permissions/system
                        // snapshots at a bounded cadence only while this socket is active.
                        while (isActive && PhoneLink.isCurrent(generation)) {
                            PhoneLink.refreshSnapshot(this@RelayService, generation)
                            delay(5000)
                        }
                    }
                }
            }
        }
    }
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.link_channel), NotificationManager.IMPORTANCE_LOW))
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        val request = consume()
        val code = request?.code
        try {
            // Always satisfy the foreground start contract before an early stop.
            startForeground(ID, notification())
            if (code == null && !PhoneLink.saved(this)) { stopSelf(); return START_NOT_STICKY }
            PhoneLink.start(this, code, request?.endpoint)
            watchConnection()
        } catch (_: Exception) {
            code?.secret?.fill(0)
            PhoneLink.stop()
            stopSelf()
        }
        return START_NOT_STICKY // no silent reboot/start after user stops
    }
    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, RelayService::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(if (PhoneLink.state == ConnectionState.CONNECTED) R.string.connected else R.string.connecting))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), stop).build()).build()
    }
    private fun updateNotification() {
        runCatching { getSystemService(NotificationManager::class.java).notify(ID, notification()) }
    }
    override fun onDestroy() {
        scope.cancel()
        PhoneLink.stop(keepFailure = true)
        cancelPending()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
