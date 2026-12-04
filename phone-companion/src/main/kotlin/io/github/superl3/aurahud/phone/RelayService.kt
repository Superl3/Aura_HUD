package io.github.superl3.aurahud.phone

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.transport.wire.*

class RelayService : Service() {
    companion object {
        private const val CHANNEL = "companion_link"
        private const val ID = 701
        private var pending: PairCode? = null
        @Synchronized internal fun begin(context: Context, code: PairCode?): Boolean {
            pending?.secret?.fill(0)
            pending = code
            return try {
                context.startForegroundService(Intent(context, RelayService::class.java))
                true
            } catch (_: Exception) { pending?.secret?.fill(0); pending = null; false }
        }
        @Synchronized private fun consume(): PairCode? = pending.also { pending = null }
        @Synchronized internal fun cancelPending() { pending?.secret?.fill(0); pending = null }
    }
    private val handler = Handler(Looper.getMainLooper())
    private var last = ConnectionState.DISCONNECTED
    private val tick = object : Runnable {
        private var batteryTick = 0
        override fun run() {
            val current = PhoneLink.state
            if (current != last) {
                last = current
                updateNotification()
                batteryTick = 0
            }
            if (current == ConnectionState.CONNECTED && batteryTick++ % 30 == 0) {
                val filter = RelayPolicy.read(this@RelayService)
                val battery = if (filter.battery) getSystemService(BatteryManager::class.java)
                    ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } else null
                val count = RelayListener.instance?.eligibleCount()
                if (filter.battery || count != null) {
                    PhoneLink.send(Payload.Core(CompanionMessage.Dashboard(
                        DashboardData(System.currentTimeMillis(), battery, count, DataOrigin.DEVICE))))
                }
            }
            if (current == ConnectionState.FAILED) { stopSelf(); return }
            handler.postDelayed(this, 2000)
        }
    }
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.link_channel), NotificationManager.IMPORTANCE_LOW))
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        val code = consume()
        if (code == null && !PhoneLink.saved(this)) { stopSelf(); return START_NOT_STICKY }
        try {
            startForeground(ID, notification())
            PhoneLink.start(this, code)
            handler.removeCallbacks(tick)
            handler.post(tick)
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
        handler.removeCallbacks(tick)
        PhoneLink.stop(keepFailure = true)
        cancelPending()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
