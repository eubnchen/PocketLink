package com.pocketlink.host.controller

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.pocketlink.host.crypto.DerivedPairKeys
import com.pocketlink.host.crypto.PairCrypto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.time.ZoneId

enum class AppRoleMode(val key: String) {
    HOST("host"),
    CONTROLLER("controller");

    companion object {
        fun fromKey(raw: String?): AppRoleMode =
            entries.firstOrNull { it.key == raw } ?: HOST
    }
}

enum class RemoteHudStyle(val key: String) {
    FULL_TOUCH("full_touch"),
    FLOATING_BALL("floating_ball"),
    BOTTOM_BAR("bottom_bar");

    companion object {
        fun fromKey(raw: String?): RemoteHudStyle =
            entries.firstOrNull { it.key == raw } ?: FULL_TOUCH
    }
}

enum class RemoteVideoPreset(
    val key: String,
    val labelZh: String,
    val labelEn: String,
    val compactLabel: String,
    val maxSize: Int,
    val bitrate: Int,
    val maxFps: Int
) {
    SAVER("saver", "省流 720p · 2M", "Saver 720p · 2M", "720p · 2M", 720, 2_000_000, 30),
    BALANCED("balanced", "均衡 1080p · 4M", "Balanced 1080p · 4M", "1080p · 4M", 1080, 4_000_000, 60),
    HD("hd", "高清 1080p · 6M", "HD 1080p · 6M", "1080p · 6M", 1080, 6_000_000, 60),
    ULTRA("ultra", "超清 1440p · 8M", "Ultra 1440p · 8M", "1440p · 8M", 1440, 8_000_000, 60);

    companion object {
        fun fromKey(raw: String?): RemoteVideoPreset =
            entries.firstOrNull { it.key == raw } ?: BALANCED
    }
}

data class PairedRemoteDevice(
    val id: String,
    val name: String,
    val signalingUrl: String,
    val pairSecretB64Url: String,
    val accessPasscode: String = "",
    val addedAtMs: Long = System.currentTimeMillis()
) {
    fun deriveKeys(): DerivedPairKeys =
        PairCrypto.derivePairKeys(pairSecretB64Url = pairSecretB64Url, deviceIdHex = id)
}

data class RemoteDashboardSnapshot(
    val durationSec: List<Long> = List(4) { 0L },
    val weekSec: List<Long> = List(7) { 0L },
    val notifications: List<Pair<String, Int>> = emptyList(),
    val notificationAccess: Boolean = false,
    val battery: Int? = null,
    val clockImage: Bitmap? = null,
    val capturedAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val timeZoneId: String = ZoneId.systemDefault().id,
    val captureEnabled: Boolean = false
) {
    fun zoneId(): ZoneId = runCatching { ZoneId.of(timeZoneId) }.getOrDefault(ZoneId.systemDefault())
}

sealed class PairingParseResult {
    data class Success(val device: PairedRemoteDevice) : PairingParseResult()
    data class Error(val messageZh: String, val messageEn: String) : PairingParseResult()
}

object PairingUriParser {
    private val hexRegex = Regex("^[0-9a-fA-F]{32}$")

    fun parse(rawUri: String): PairingParseResult {
        val trimmed = rawUri.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return PairingParseResult.Error("二维码格式无效，请扫描被控端的设备配对码。", "Invalid QR format. Scan a host pairing QR code.")

        if (!"pocketlink".equals(uri.scheme, ignoreCase = true) || !"pair".equals(uri.host, ignoreCase = true)) {
            return if ("pocketlink".equals(uri.scheme, ignoreCase = true) && "config".equals(uri.host, ignoreCase = true)) {
                PairingParseResult.Error(
                    "这是 Worker 配置码，不是设备配对码。请扫描另一台被控端首页的设备配对二维码。",
                    "This is a Worker config QR, not a device pairing QR."
                )
            } else {
                PairingParseResult.Error(
                    "未识别到 PocketLink 设备配对码。",
                    "Not a PocketLink device pairing QR code."
                )
            }
        }

        val query = uri.rawQuery.orEmpty()
        val params = LinkedHashMap<String, String>()
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            val key = if (eq >= 0) part.substring(0, eq) else part
            val rawVal = if (eq >= 0) part.substring(eq + 1) else ""
            val decoded = runCatching {
                URLDecoder.decode(rawVal.replace("+", "%2B"), StandardCharsets.UTF_8.name())
            }.getOrDefault(rawVal)
            params[key] = decoded
        }

        if (params["v"] != "1") {
            return PairingParseResult.Error("不支持的配对协议版本。", "Unsupported pairing protocol version.")
        }
        val rawUrl = params["u"]?.trim()?.trimEnd('/').orEmpty()
        val parsedBase = runCatching { URI(rawUrl) }.getOrNull()
        val baseScheme = parsedBase?.scheme?.lowercase()
        if (rawUrl.isEmpty() || parsedBase == null || (baseScheme != "https" && baseScheme != "http") || parsedBase.host.isNullOrBlank()) {
            return PairingParseResult.Error("配对码中的信令网址无效。", "Invalid signaling URL in pairing QR.")
        }

        val deviceId = params["d"].orEmpty()
        if (!hexRegex.matches(deviceId)) {
            return PairingParseResult.Error("配对码中的设备标识无效。", "Invalid device ID in pairing QR.")
        }

        val secret = params["k"].orEmpty()
        val decodedSecret = runCatching { PairCrypto.base64UrlDecode(secret) }.getOrNull()
        if (decodedSecret == null || decodedSecret.size != 32) {
            return PairingParseResult.Error("配对码中的加密密钥无效。", "Invalid pairing secret in QR.")
        }

        val name = params["n"]?.trim().takeUnless { it.isNullOrEmpty() } ?: "Android Device"
        val passcode = params["p"].orEmpty()

        return PairingParseResult.Success(
            PairedRemoteDevice(
                id = deviceId.lowercase(),
                name = name.take(40),
                signalingUrl = rawUrl,
                pairSecretB64Url = secret,
                accessPasscode = passcode
            )
        )
    }
}

class PairedRemoteStore(context: Context) {
    private val prefs = context.getSharedPreferences("pocketlink_remote_controller_v1", Context.MODE_PRIVATE)

    private val _devices = MutableStateFlow(loadDevices())
    val devices: StateFlow<List<PairedRemoteDevice>> = _devices.asStateFlow()

    private val _defaultDeviceId = MutableStateFlow(
        DeviceOrderManager.sanitizeDefaultDeviceId(
            ids = _devices.value.map { it.id },
            defaultDeviceId = prefs.getString("default_device_id", null)
        )
    )
    val defaultDeviceId: StateFlow<String?> = _defaultDeviceId.asStateFlow()

    private val _snapshots = MutableStateFlow(loadSnapshots())
    val snapshots: StateFlow<Map<String, RemoteDashboardSnapshot>> = _snapshots.asStateFlow()

    private val _roleMode = MutableStateFlow(AppRoleMode.fromKey(prefs.getString("role_mode", null)))
    val roleMode: StateFlow<AppRoleMode> = _roleMode.asStateFlow()

    private val _hudStyle = MutableStateFlow(RemoteHudStyle.fromKey(prefs.getString("hud_style", null)))
    val hudStyle: StateFlow<RemoteHudStyle> = _hudStyle.asStateFlow()

    private val _defaultQuality = MutableStateFlow(RemoteVideoPreset.fromKey(prefs.getString("default_quality", null)))
    val defaultQuality: StateFlow<RemoteVideoPreset> = _defaultQuality.asStateFlow()

    private val _autoBiometricUnlock = MutableStateFlow(prefs.getBoolean("auto_biometric_unlock", true))
    val autoBiometricUnlock: StateFlow<Boolean> = _autoBiometricUnlock.asStateFlow()

    private val _autoCopyRemoteClipboard = MutableStateFlow(prefs.getBoolean("auto_copy_remote_clipboard", false))
    val autoCopyRemoteClipboard: StateFlow<Boolean> = _autoCopyRemoteClipboard.asStateFlow()

    fun setRoleMode(mode: AppRoleMode) {
        _roleMode.value = mode
        prefs.edit().putString("role_mode", mode.key).apply()
    }

    fun setHudStyle(style: RemoteHudStyle) {
        _hudStyle.value = style
        prefs.edit().putString("hud_style", style.key).apply()
    }

    fun setDefaultQuality(preset: RemoteVideoPreset) {
        _defaultQuality.value = preset
        prefs.edit().putString("default_quality", preset.key).apply()
    }

    fun setAutoBiometricUnlock(enabled: Boolean) {
        _autoBiometricUnlock.value = enabled
        prefs.edit().putBoolean("auto_biometric_unlock", enabled).apply()
    }

    fun setAutoCopyRemoteClipboard(enabled: Boolean) {
        _autoCopyRemoteClipboard.value = enabled
        prefs.edit().putBoolean("auto_copy_remote_clipboard", enabled).apply()
    }

    fun upsert(device: PairedRemoteDevice) {
        val current = _devices.value.toMutableList()
        val idx = current.indexOfFirst { it.id == device.id }
        if (idx >= 0) {
            current[idx] = device.copy(addedAtMs = current[idx].addedAtMs)
        } else {
            current.add(0, device)
        }
        _devices.value = current
        saveDevices(current)
    }

    fun rename(deviceId: String, newName: String) {
        val clean = newName.trim().take(40)
        if (clean.isEmpty()) return
        val updated = _devices.value.map { if (it.id == deviceId) it.copy(name = clean) else it }
        _devices.value = updated
        saveDevices(updated)
    }

    fun defaultDeviceIndex(): Int =
        DeviceOrderManager.resolveInitialIndex(
            ids = _devices.value.map { it.id },
            defaultDeviceId = _defaultDeviceId.value
        )

    fun setDefaultDevice(deviceId: String?) {
        val clean = DeviceOrderManager.sanitizeDefaultDeviceId(
            ids = _devices.value.map { it.id },
            defaultDeviceId = deviceId
        )
        _defaultDeviceId.value = clean
        if (clean == null) {
            prefs.edit().remove("default_device_id").apply()
        } else {
            prefs.edit().putString("default_device_id", clean).apply()
        }
    }

    fun toggleDefaultDevice(deviceId: String) {
        if (_defaultDeviceId.value == deviceId) {
            setDefaultDevice(null)
        } else {
            setDefaultDevice(deviceId)
        }
    }

    fun moveUp(deviceId: String) {
        moveByDelta(deviceId, -1)
    }

    fun moveDown(deviceId: String) {
        moveByDelta(deviceId, 1)
    }

    fun moveByDelta(deviceId: String, delta: Int) {
        val current = _devices.value
        val nextIds = DeviceOrderManager.moveByDelta(current.map { it.id }, deviceId, delta)
        applyOrder(nextIds)
    }

    fun moveToCenter(deviceId: String) {
        val current = _devices.value
        val nextIds = DeviceOrderManager.moveToCenter(current.map { it.id }, deviceId)
        applyOrder(nextIds)
    }

    private fun applyOrder(orderedIds: List<String>) {
        val current = _devices.value
        if (orderedIds == current.map { it.id }) return
        val byId = current.associateBy { it.id }
        val next = orderedIds.mapNotNull { byId[it] }
        if (next.size != current.size) return
        _devices.value = next
        saveDevices(next)
    }

    fun remove(deviceId: String) {
        val updated = _devices.value.filterNot { it.id == deviceId }
        _devices.value = updated
        saveDevices(updated)
        val cleanDefault = DeviceOrderManager.sanitizeDefaultDeviceId(
            ids = updated.map { it.id },
            defaultDeviceId = _defaultDeviceId.value
        )
        if (cleanDefault != _defaultDeviceId.value) {
            _defaultDeviceId.value = cleanDefault
            if (cleanDefault == null) {
                prefs.edit().remove("default_device_id").apply()
            } else {
                prefs.edit().putString("default_device_id", cleanDefault).apply()
            }
        }
        val snapMap = _snapshots.value.toMutableMap()
        snapMap.remove(deviceId)
        _snapshots.value = snapMap
        prefs.edit().remove("snap_$deviceId").apply()
    }

    fun knownClockMs(deviceId: String): Long {
        val snap = _snapshots.value[deviceId] ?: return 0L
        return if (snap.clockImage != null) snap.capturedAtMs else 0L
    }

    fun receiveDashboardPacket(deviceId: String, obj: JSONObject) {
        if (obj.optString("t") != "dashboard") return
        val durArr = obj.optJSONArray("durationSec") ?: return
        val weekArr = obj.optJSONArray("weekSec") ?: return
        if (durArr.length() != 4 || weekArr.length() != 7) return

        val durations = List(4) { durArr.optLong(it, 0L).coerceAtLeast(0L) }
        val week = List(7) { weekArr.optLong(it, 0L).coerceAtLeast(0L) }
        val notifAccess = obj.optBoolean("notificationAccess", false)
        val notifArr = obj.optJSONArray("notifications")
        val notifs = mutableListOf<Pair<String, Int>>()
        if (notifAccess && notifArr != null) {
            for (i in 0 until minOf(notifArr.length(), 20)) {
                val item = notifArr.optJSONObject(i) ?: continue
                val appName = item.optString("name").trim()
                val count = item.optInt("count", 0)
                if (appName.isNotEmpty() && count > 0) {
                    notifs.add(appName to count)
                }
            }
        }

        val rawBatt = obj.optInt("battery", -1)
        val battery = if (rawBatt in 0..100) rawBatt else null
        val tz = obj.optString("timeZone", ZoneId.systemDefault().id).ifBlank { ZoneId.systemDefault().id }
        val captureEnabled = obj.optBoolean("captureEnabled", false)
        val capturedAtMs = obj.optLong("capturedAtMs", 0L).coerceAtLeast(0L)
        val clockB64 = obj.optString("clock", "")

        val prev = _snapshots.value[deviceId]
        val clockBitmap: Bitmap? = when {
            !captureEnabled -> null
            clockB64.isNotBlank() -> decodeClockThumbnail(clockB64)
            capturedAtMs > 0L && prev?.capturedAtMs == capturedAtMs -> prev.clockImage
            else -> null
        }

        val snap = RemoteDashboardSnapshot(
            durationSec = durations,
            weekSec = week,
            notifications = notifs,
            notificationAccess = notifAccess,
            battery = battery,
            clockImage = clockBitmap,
            capturedAtMs = if (clockBitmap != null) capturedAtMs else 0L,
            updatedAtMs = System.currentTimeMillis(),
            timeZoneId = tz,
            captureEnabled = captureEnabled
        )
        val next = _snapshots.value.toMutableMap()
        next[deviceId] = snap
        _snapshots.value = next
        saveSnapshotMeta(deviceId, snap)
    }

    fun clearRemoteNotifications(deviceId: String) {
        val current = _snapshots.value[deviceId] ?: return
        val updated = current.copy(notifications = emptyList())
        val next = _snapshots.value.toMutableMap()
        next[deviceId] = updated
        _snapshots.value = next
        saveSnapshotMeta(deviceId, updated)
    }

    private fun decodeClockThumbnail(b64: String): Bitmap? = runCatching {
        val raw = Base64.decode(b64, Base64.DEFAULT)
        if (raw.isEmpty() || raw.size > 32 * 1024) return null
        BitmapFactory.decodeByteArray(raw, 0, raw.size)
    }.getOrNull()

    private fun loadDevices(): List<PairedRemoteDevice> {
        val raw = prefs.getString("paired_devices_json", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = mutableListOf<PairedRemoteDevice>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val url = o.optString("signalingUrl")
                val secret = o.optString("pairSecretB64Url")
                if (id.length == 32 && url.isNotBlank() && secret.isNotBlank()) {
                    list.add(
                        PairedRemoteDevice(
                            id = id,
                            name = o.optString("name", "Android Device"),
                            signalingUrl = url,
                            pairSecretB64Url = secret,
                            accessPasscode = o.optString("accessPasscode", ""),
                            addedAtMs = o.optLong("addedAtMs", 0L)
                        )
                    )
                }
            }
            list
        }.getOrDefault(emptyList())
    }

    private fun saveDevices(list: List<PairedRemoteDevice>) {
        val arr = JSONArray()
        list.forEach { d ->
            arr.put(
                JSONObject()
                    .put("id", d.id)
                    .put("name", d.name)
                    .put("signalingUrl", d.signalingUrl)
                    .put("pairSecretB64Url", d.pairSecretB64Url)
                    .put("accessPasscode", d.accessPasscode)
                    .put("addedAtMs", d.addedAtMs)
            )
        }
        prefs.edit().putString("paired_devices_json", arr.toString()).apply()
    }

    private fun loadSnapshots(): Map<String, RemoteDashboardSnapshot> {
        val map = LinkedHashMap<String, RemoteDashboardSnapshot>()
        for (dev in _devices.value) {
            val raw = prefs.getString("snap_${dev.id}", null) ?: continue
            runCatching {
                val o = JSONObject(raw)
                val durArr = o.optJSONArray("durationSec")
                val weekArr = o.optJSONArray("weekSec")
                val notifArr = o.optJSONArray("notifications")
                val notifs = mutableListOf<Pair<String, Int>>()
                if (notifArr != null) {
                    for (i in 0 until notifArr.length()) {
                        val item = notifArr.optJSONObject(i) ?: continue
                        val name = item.optString("name")
                        val count = item.optInt("count", 0)
                        if (name.isNotBlank() && count > 0) notifs.add(name to count)
                    }
                }
                val batt = o.optInt("battery", -1)
                map[dev.id] = RemoteDashboardSnapshot(
                    durationSec = List(4) { durArr?.optLong(it, 0L) ?: 0L },
                    weekSec = List(7) { weekArr?.optLong(it, 0L) ?: 0L },
                    notifications = notifs,
                    notificationAccess = o.optBoolean("notificationAccess", false),
                    battery = if (batt in 0..100) batt else null,
                    clockImage = null,
                    capturedAtMs = o.optLong("capturedAtMs", 0L),
                    updatedAtMs = o.optLong("updatedAtMs", 0L),
                    timeZoneId = o.optString("timeZoneId", ZoneId.systemDefault().id),
                    captureEnabled = o.optBoolean("captureEnabled", false)
                )
            }
        }
        return map
    }

    private fun saveSnapshotMeta(deviceId: String, snap: RemoteDashboardSnapshot) {
        val durArr = JSONArray().apply { snap.durationSec.forEach { put(it) } }
        val weekArr = JSONArray().apply { snap.weekSec.forEach { put(it) } }
        val notifArr = JSONArray().apply {
            snap.notifications.forEach { (name, count) ->
                put(JSONObject().put("name", name).put("count", count))
            }
        }
        val obj = JSONObject()
            .put("durationSec", durArr)
            .put("weekSec", weekArr)
            .put("notifications", notifArr)
            .put("notificationAccess", snap.notificationAccess)
            .put("battery", snap.battery ?: -1)
            .put("capturedAtMs", snap.capturedAtMs)
            .put("updatedAtMs", snap.updatedAtMs)
            .put("timeZoneId", snap.timeZoneId)
            .put("captureEnabled", snap.captureEnabled)
        prefs.edit().putString("snap_$deviceId", obj.toString()).apply()
    }
}
