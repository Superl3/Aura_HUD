package io.github.superl3.aurahud.phone

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.transport.wire.Wire
import java.util.UUID

/** Listener callbacks are invalidation hints only. No old event body is replayed. */
class RelayListener : NotificationListenerService() {
    companion object {
        @Volatile internal var instance: RelayListener? = null
    }
    private class NotificationRef(val id: String, val postTime: Long)
    private val ids = LinkedHashMap<String, NotificationRef>()
    private var idsGeneration: CompanionGeneration? = null
    private val handler = Handler(Looper.getMainLooper())
    private var refreshPending: Runnable? = null
    internal fun hasAccess(): Boolean = runCatching {
        getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(ComponentName(this, RelayListener::class.java)) == true
    }.getOrDefault(false)

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        PhoneLink.policyChanged() // authorization changed; next socket starts with a fresh full view
    }
    override fun onListenerDisconnected() {
        invalidate()
        super.onListenerDisconnected()
    }
    override fun onDestroy() {
        invalidate()
        super.onDestroy()
    }
    private fun invalidate() {
        refreshPending?.let { handler.removeCallbacks(it) }
        refreshPending = null
        if (instance === this) {
            instance = null
            PhoneLink.policyChanged()
        }
        ids.clear()
        idsGeneration = null
    }

    private fun eligible(sbn: StatusBarNotification, filter: Filter): Boolean {
        val n = sbn.notification
        return sbn.packageName != packageName && filter.permits(sbn.packageName,
            n.visibility == Notification.VISIBILITY_SECRET, sbn.isOngoing,
            n.flags and Notification.FLAG_GROUP_SUMMARY != 0)
    }

    /** A single authoritative query under the CURRENT main-thread policy; null = inaccessible. */
    internal fun snapshot(generation: CompanionGeneration, filter: Filter): List<NotificationData>? {
        if (instance !== this || !hasAccess() || !PhoneLink.isCurrent(generation)) return null
        if (idsGeneration !== generation) {
            ids.clear()
            idsGeneration = generation
        }
        val active = runCatching { activeNotifications?.toList() }.getOrNull() ?: return null
        val selected = active.asSequence().filter { eligible(it, filter) }
            .sortedWith(compareByDescending<StatusBarNotification> { it.postTime }.thenBy { it.key })
            .distinctBy { it.key }.take(Wire.MAX_NOTIFICATIONS).toList()
        ids.keys.retainAll(selected.map { it.key }.toSet())
        return selected.map { sbn ->
            val ref = ids[sbn.key]?.takeIf { it.postTime == sbn.postTime }
                ?: NotificationRef(UUID.randomUUID().toString(), sbn.postTime).also { ids[sbn.key] = it }
            val id = ref.id
            val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }
                .getOrDefault(sbn.packageName).take(256)
            val extras = sbn.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.take(512) ?: label
            val body = if (filter.body) extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.take(2048) else null
            NotificationData(id, label, title, body, sbn.postTime, DataOrigin.DEVICE)
        }
    }
    private fun refresh() {
        if (instance !== this) return
        val generation = PhoneLink.currentGeneration() ?: return
        refreshPending?.let { handler.removeCallbacks(it) }
        // Coalesce a burst of callbacks. The captured socket must still be current;
        // never retain or replay the callback's StatusBarNotification body.
        val task = Runnable {
            refreshPending = null
            if (instance === this && PhoneLink.isCurrent(generation))
                PhoneLink.refreshSnapshot(this, generation)
        }
        refreshPending = task
        handler.postDelayed(task, 100)
    }
    override fun onNotificationPosted(sbn: StatusBarNotification) = refresh()
    override fun onNotificationRemoved(sbn: StatusBarNotification) = refresh()
    internal fun dismiss(generation: CompanionGeneration, id: String) {
        if (instance !== this || !hasAccess() || !PhoneLink.isCurrent(generation) ||
            idsGeneration !== generation || !RelayPolicy.read(this).dismiss) return
        val ref = ids.entries.firstOrNull { it.value.id == id } ?: return
        val key = ref.key
        val sbn = runCatching { activeNotifications?.firstOrNull {
            it.key == key && it.postTime == ref.value.postTime
        } }.getOrNull() ?: return
        if (sbn.isClearable && eligible(sbn, RelayPolicy.read(this)) && PhoneLink.isCurrent(generation))
            runCatching { cancelNotification(key) }
    }
}
