package com.pocketlink.host.service

import android.app.Notification
import android.os.Build
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList

internal object NotificationCountParser {
    private val bracketPattern = Regex("\\[(\\d{1,3})\\s*条]")
    private val summaryPattern = Regex("(\\d{1,3})\\s*条(?:未读|新)?消息")

    fun estimateCount(
        number: Int,
        messagesCount: Int,
        textLinesCount: Int,
        title: String?,
        text: String?,
        subText: String?
    ): Int {
        var best = maxOf(1, number.coerceIn(0, 999), messagesCount.coerceIn(0, 999), textLinesCount.coerceIn(0, 999))
        for (sample in listOfNotNull(title, text, subText)) {
            bracketPattern.find(sample)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { n ->
                if (n in 1..999) best = maxOf(best, n)
            }
            summaryPattern.find(sample)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { n ->
                if (n in 1..999) best = maxOf(best, n)
            }
        }
        return best
    }
}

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
    private val mutableFlow = MutableStateFlow<List<SyncedNotificationItem>>(emptyList())
    val itemsFlow: StateFlow<List<SyncedNotificationItem>> = mutableFlow.asStateFlow()

    fun push(item: SyncedNotificationItem) {
        val copy = synchronized(lock) {
            if (items.size >= MAX_ITEMS) items.removeFirst()
            items.addLast(item)
            items.toList().reversed()
        }
        mutableFlow.value = copy
        listeners.forEach { listener -> runCatching { listener(item) } }
    }

    fun clear() {
        synchronized(lock) {
            items.clear()
        }
        mutableFlow.value = emptyList()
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
    companion object {
        @Volatile
        private var activeService: NotificationBridgeService? = null

        fun clearAllClearable() {
            NotificationRingBuffer.clear()
            val svc = activeService ?: return
            runCatching {
                svc.activeNotifications?.asSequence()?.filter { entry ->
                    entry.packageName != svc.packageName &&
                        entry.packageName != "android" &&
                        entry.packageName != "com.android.systemui" &&
                        entry.isClearable &&
                        (entry.notification.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_GROUP_SUMMARY)) == 0
                }?.forEach { entry ->
                    runCatching { svc.cancelNotification(entry.key) }
                }
            }
            HostDashboard.setNotifications(emptyList())
            svc.refreshCounts()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeService = this
        refreshCounts()
    }

    override fun onListenerDisconnected() {
        if (activeService === this) activeService = null
        HostDashboard.setNotifications(null)
        super.onListenerDisconnected()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshCounts()
    }

    private fun appName(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(if (pkg == "com.tencent.mm") "微信" else pkg)

    @Suppress("DEPRECATION")
    private fun extractMessageCount(entry: StatusBarNotification): Int {
        val notification = entry.notification ?: return 1
        val extras = notification.extras
        val messagesCount = if (extras != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)?.size ?: 0
            } else {
                extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.size ?: 0
            }
        } else 0
        val linesCount = extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.size ?: 0
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras?.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        return NotificationCountParser.estimateCount(
            number = notification.number,
            messagesCount = messagesCount,
            textLinesCount = linesCount,
            title = title,
            text = text,
            subText = subText
        )
    }

    private fun refreshCounts() {
        val counts = runCatching {
            val totals = LinkedHashMap<String, Int>()
            activeNotifications?.asSequence()?.filter { entry ->
                entry.packageName != packageName && entry.packageName != "android" &&
                    entry.packageName != "com.android.systemui" && entry.isClearable &&
                    entry.notification.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_GROUP_SUMMARY) == 0
            }?.forEach { entry ->
                val pkg = entry.packageName ?: return@forEach
                totals[pkg] = (totals[pkg] ?: 0) + extractMessageCount(entry)
            }
            totals.map { (pkg, n) -> appName(pkg) to n }
                .sortedByDescending { it.second }
        }.getOrNull()
        HostDashboard.setNotifications(counts)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshCounts()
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

        val appLabel = appName(pkg)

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
