package io.github.superl3.aurahud.phone

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.transport.wire.Payload
import java.util.UUID

/** No historical payload storage, no implicit app allowlist, never forwards secret/ongoing summaries. */
class RelayListener : NotificationListenerService() {
    companion object {
        @Volatile internal var instance: RelayListener? = null
    }
    private val ids = LinkedHashMap<String, String>()
    internal fun hasAccess(): Boolean = runCatching {
        getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(ComponentName(this, RelayListener::class.java)) == true
    }.getOrDefault(false)
    internal fun eligibleCount(): Int? {
        if (instance !== this || !hasAccess()) return null
        val filter = RelayPolicy.read(this)
        if (filter.allowed.isEmpty()) return null
        return runCatching { activeNotifications?.count { eligible(it, filter) } }.getOrNull()
    }
    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        sync()
    }
    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        ids.clear()
        PhoneLink.policyChanged()
        super.onListenerDisconnected()
    }
    override fun onDestroy() {
        if (instance === this) { instance = null; PhoneLink.policyChanged() }
        ids.clear()
        super.onDestroy()
    }
    private fun eligible(sbn: StatusBarNotification, filter: Filter): Boolean {
        val n = sbn.notification
        return sbn.packageName != packageName && filter.permits(sbn.packageName,
            n.visibility == Notification.VISIBILITY_SECRET, sbn.isOngoing,
            n.flags and Notification.FLAG_GROUP_SUMMARY != 0)
    }
    internal fun sync() {
        if (instance !== this || !hasAccess() || PhoneLink.state != ConnectionState.CONNECTED) return
        val list = runCatching { activeNotifications?.toList().orEmpty() }.getOrDefault(emptyList())
        val filter = RelayPolicy.read(this)
        val activeKeys = list.filter { eligible(it, filter) }.map { it.key }.toSet()
        ids.keys.toList().filter { it !in activeKeys }.forEach { key ->
            ids.remove(key)?.let { PhoneLink.send(Payload.Core(CompanionMessage.DismissNotification(it))) }
        }
        list.filter { eligible(it, filter) }.sortedByDescending { it.postTime }.take(24).forEach { onNotificationPosted(it) }
    }
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (instance !== this || !hasAccess() || PhoneLink.state != ConnectionState.CONNECTED) return
        val filter = RelayPolicy.read(this)
        if (!eligible(sbn, filter)) {
            ids.remove(sbn.key)?.let { PhoneLink.send(Payload.Core(CompanionMessage.DismissNotification(it))) }
            return
        }
        if (ids.size >= 256 && sbn.key !in ids) return
        val id = ids.getOrPut(sbn.key) { UUID.randomUUID().toString() }
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }
            .getOrDefault(sbn.packageName).take(256)
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.take(512) ?: label
        val body = if (filter.body) extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.take(2048) else null
        PhoneLink.send(Payload.Core(CompanionMessage.Notification(NotificationData(id, label, title, body,
            sbn.postTime, DataOrigin.DEVICE))))
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val id = ids.remove(sbn.key) ?: return
        if (instance === this && hasAccess()) PhoneLink.send(Payload.Core(CompanionMessage.DismissNotification(id)))
    }
    internal fun dismiss(id: String) {
        if (instance !== this || !hasAccess() || !RelayPolicy.read(this).dismiss) return
        val key = ids.entries.firstOrNull { it.value == id }?.key ?: return
        val sbn = runCatching { activeNotifications?.firstOrNull { it.key == key } }.getOrNull() ?: return
        if (sbn.isClearable && eligible(sbn, RelayPolicy.read(this))) runCatching { cancelNotification(key) }
    }
}
