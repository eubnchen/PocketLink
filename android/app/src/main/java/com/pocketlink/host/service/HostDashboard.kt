package com.pocketlink.host.service

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.BatteryManager
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Base64
import com.pocketlink.host.crypto.HostConfigStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

data class DashboardSnapshot(
    val durationSec: List<Long> = List(4) { 0L },
    val weekSec: List<Long> = List(7) { 0L },
    val notifications: List<Pair<String, Int>> = emptyList(),
    val notificationAccess: Boolean = false,
    val battery: Int? = null,
    val clockImage: Bitmap? = null,
    val capturedAtMs: Long = 0,
    val captureEnabled: Boolean = false
)

object HostDashboard {
    private val mutable = MutableStateFlow(DashboardSnapshot())
    val state: StateFlow<DashboardSnapshot> = mutable.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefs: SharedPreferences
    private lateinit var config: HostConfigStore
    private lateinit var batteryManager: BatteryManager
    private lateinit var usage: ControlUsage
    private lateinit var clockFile: AtomicFile
    private var jpeg: ByteArray? = null
    private var owner: Any? = null
    private var lastTick = 0L
    private var lastSave = 0L
    private var apps: List<Pair<String, Int>>? = null
    private var captureRevision = 0L

    @Synchronized
    fun initialize(context: Context, settings: HostConfigStore) {
        prefs = context.getSharedPreferences("dashboard_v1", Context.MODE_PRIVATE)
        config = settings
        batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        clockFile = AtomicFile(File(context.noBackupFilesDir, "clock-crop.jpg"))
        usage = ControlUsage(totalMs = prefs.getLong("total", 0))
        prefs.all.forEach { (key, value) ->
            if (key.startsWith("d/") && value is Long) {
                runCatching { usage.daily[LocalDate.parse(key.drop(2))] = value }
            }
        }
        val enabled = prefs.getBoolean("capture", false)
        mutable.value = DashboardSnapshot(captureEnabled = enabled)
        update()
        scope.launch {
            if (enabled) loadClock()
            mutable.subscriptionCount.collectLatest { viewers ->
                while (viewers > 0 && isActive) {
                    tick()
                    delay(1000L)
                }
            }
        }
    }

    private var timer: Job? = null

    @Synchronized
    private fun loadClock() {
        val savedAt = prefs.getLong("capturedAt", 0)
        if (!state.value.captureEnabled || savedAt <= 0 || jpeg != null) return
        val bytes = runCatching { clockFile.readFully() }.getOrNull() ?: return
        if (bytes.size !in 1..MAX_CROP_BYTES) return
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
        jpeg = bytes
        mutable.value = state.value.copy(clockImage = image, capturedAtMs = savedAt)
    }

    @Synchronized
    fun setCaptureEnabled(enabled: Boolean) {
        captureRevision++
        prefs.edit().putBoolean("capture", enabled).apply()
        mutable.value = state.value.copy(captureEnabled = enabled)
        if (!enabled) {
            jpeg = null
            mutable.value = state.value.copy(clockImage = null, capturedAtMs = 0)
            prefs.edit().remove("capturedAt").apply()
            clockFile.delete()
        }
    }

    @Synchronized
    internal fun revisionFor(token: Any): Long? =
        captureRevision.takeIf { owner === token && state.value.captureEnabled }

    @Synchronized
    internal fun acceptClock(token: Any, revision: Long, bytes: ByteArray, time: Long) {
        if (revisionFor(token) != revision || bytes.size !in 1..MAX_CROP_BYTES) return
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
        jpeg = bytes
        mutable.value = state.value.copy(clockImage = image, capturedAtMs = time)
        val output = runCatching { clockFile.startWrite() }.getOrNull() ?: return
        try {
            output.write(bytes)
            clockFile.finishWrite(output)
            prefs.edit().putLong("capturedAt", time).apply()
        } catch (_: Exception) {
            clockFile.failWrite(output)
        }
    }

    @Synchronized
    fun setNotifications(counts: List<Pair<String, Int>>?) {
        apps = counts
        update()
    }

    @Synchronized
    fun started(token: Any) {
        if (owner === token) return
        tick(force = true)
        owner = token
        lastTick = SystemClock.elapsedRealtime()
        timer?.cancel()
        timer = scope.launch {
            while (isActive) {
                delay(15_000L)
                tick(force = true)
            }
        }
    }

    @Synchronized
    fun stopped(token: Any) {
        if (owner !== token) return
        tick(force = true)
        owner = null
        timer?.cancel()
        timer = null
    }

    @Synchronized
    private fun tick(force: Boolean = false) {
        if (owner != null) {
            val now = SystemClock.elapsedRealtime()
            usage.record(System.currentTimeMillis(), now - lastTick, ZoneId.systemDefault())
            lastTick = now
            if (force || now - lastSave >= 15_000L) {
                val edit = prefs.edit().putLong("total", usage.totalMs)
                prefs.all.keys.filter { it.startsWith("d/") }.forEach { edit.remove(it) }
                usage.daily.forEach { (d, ms) -> edit.putLong("d/$d", ms) }
                edit.apply()
                lastSave = now
            }
        }
        update()
    }

    private fun update() {
        val (periods, week) = usage.read(LocalDate.now())
        val counts = apps?.takeIf { config.isNotificationSyncEnabled() }
        val battery = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        mutable.value = state.value.copy(
            durationSec = periods, weekSec = week, notifications = counts.orEmpty(),
            notificationAccess = counts != null, battery = battery.takeIf { it in 0..100 }
        )
    }

    @Synchronized
    fun packet(knownClock: Long, includeNotifications: Boolean): JSONObject {
        tick()
        val snapshot = state.value
        val counts = JSONArray()
        if (includeNotifications && snapshot.notificationAccess) {
            snapshot.notifications.take(20).forEach { (name, count) ->
                counts.put(JSONObject().put("name", name.take(50)).put("count", count))
            }
        }
        return JSONObject()
            .put("t", "dashboard")
            .put("durationSec", JSONArray(snapshot.durationSec))
            .put("weekSec", JSONArray(snapshot.weekSec))
            .put("notificationAccess", includeNotifications && snapshot.notificationAccess)
            .put("notifications", counts)
            .put("battery", snapshot.battery ?: -1)
            .put("timeZone", ZoneId.systemDefault().id)
            .put("captureEnabled", snapshot.captureEnabled)
            .put("capturedAtMs", snapshot.capturedAtMs)
            .apply {
                if (snapshot.captureEnabled && knownClock != snapshot.capturedAtMs) {
                    jpeg?.let { put("clock", Base64.encodeToString(it, Base64.NO_WRAP)) }
                }
            }
    }

    internal const val MAX_CROP_BYTES = 24 * 1024
}
