package io.github.superl3.aurahud.phone

import android.app.Notification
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
        if (instance !== this || PhoneLink.state != ConnectionState.CONNECTED) return
        val list = runCatching { activeNotifications?.toList().orEmpty() }.getOrDefault(emptyList())
        val filter = RelayPolicy.read(this)
        val activeKeys = list.filter { eligible(it, filter) }.map { it.key }.toSet()
        ids.keys.toList().filter { it !in activeKeys }.forEach { key ->
            ids.remove(key)?.let { PhoneLink.send(Payload.Core(CompanionMessage.DismissNotification(it))) }
        }
        list.sortedByDescending { it.postTime }.take(24).forEach { onNotificationPosted(it) }
    }
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (instance !== this || PhoneLink.state != ConnectionState.CONNECTED) return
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
        ids.remove(sbn.key)?.let { PhoneLink.send(Payload.Core(CompanionMessage.DismissNotification(it))) }
    }
    internal fun dismiss(id: String) {
        if (instance !== this || !RelayPolicy.read(this).dismiss) return
        val key = ids.entries.firstOrNull { it.value == id }?.key ?: return
        val sbn = runCatching { activeNotifications?.firstOrNull { it.key == key } }.getOrNull() ?: return
        if (sbn.isClearable && eligible(sbn, RelayPolicy.read(this))) runCatching { cancelNotification(key) }
    }
}
