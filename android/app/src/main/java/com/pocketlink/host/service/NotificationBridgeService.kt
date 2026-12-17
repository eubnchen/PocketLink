package com.pocketlink.host.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArrayList

data class SyncedNotificationItem(
    val id: String,
    val pkg: String,
    val app: String,
    val title: String,
    val text: String,
    val ts: Long
)

object NotificationRingBuffer {
    private const val MAX_ITEMS = 20
    private val lock = Any()
    private val items = ArrayDeque<SyncedNotificationItem>(MAX_ITEMS)
    private val listeners = CopyOnWriteArrayList<(SyncedNotificationItem) -> Unit>()

    fun push(item: SyncedNotificationItem) {
        synchronized(lock) {
            if (items.size >= MAX_ITEMS) items.removeFirst()
            items.addLast(item)
        }
        listeners.forEach { listener -> runCatching { listener(item) } }
    }

    fun snapshot(): List<SyncedNotificationItem> = synchronized(lock) { items.toList() }

    fun addListener(listener: (SyncedNotificationItem) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (SyncedNotificationItem) -> Unit) {
        listeners.remove(listener)
    }
}

class NotificationBridgeService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString()?.trim().orEmpty()

        if (title.isEmpty() && text.isEmpty()) return

        val appLabel = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg)

        NotificationRingBuffer.push(
            SyncedNotificationItem(
                id = "${sbn.key}:${sbn.postTime}",
                pkg = pkg,
                app = appLabel,
                title = title.take(120),
                text = text.take(400),
                ts = sbn.postTime
            )
        )
    }
}
