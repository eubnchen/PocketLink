package com.pocketlink.host.activation

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.pocketlink.host.scrcpy.ScrcpyVideoConfig
import com.pocketlink.host.service.NotificationBridgeService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class HyperOsChecklistState(
    val developerOptionsEnabled: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val notificationPermissionGranted: Boolean,
    val pairingChannelEnabled: Boolean,
    val notificationListenerEnabled: Boolean,
    val shizukuRunning: Boolean,
    val shizukuGranted: Boolean,
    val activeBackendLabel: String
)

class ActivationManager(private val context: Context) {
    val shizuku = ShizukuBackend(context)
    val wirelessAdb = WirelessAdbBackend(context)
    private val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val _preferredMode = MutableStateFlow("auto") // auto | shizuku | wireless_adb
    val preferredMode: StateFlow<String> = _preferredMode.asStateFlow()

    fun setPreferredMode(mode: String) {
        _preferredMode.value = mode
    }

    suspend fun resolveReadyBackend(): ActivationBackend? {
        return when (_preferredMode.value) {
            "shizuku" -> if (shizuku.isReady()) shizuku else null
            "wireless_adb" -> if (wirelessAdb.isReady()) wirelessAdb else null
            else -> when {
                shizuku.isReady() -> shizuku
                wirelessAdb.isReady() -> wirelessAdb
                else -> null
            }
        }
    }

    suspend fun startScrcpy(
        config: ScrcpyVideoConfig, onBackend: (String) -> Unit
    ): ScrcpySessionHandle {
        val backend = when (_preferredMode.value) {
            "shizuku" -> {
                onBackend(shizuku.backendId)
                if (shizuku.isReady()) shizuku else throw ScrcpyStartException(
                    ScrcpyDiagnosticCode.ACTIVATION_REQUIRED,
                    "Shizuku 未运行或未授权"
                )
            }
            "wireless_adb" -> {
                onBackend(wirelessAdb.backendId)
                if (wirelessAdb.isReady()) wirelessAdb else throw wirelessUnavailableException()
            }
            else -> if (shizuku.isReady()) {
                onBackend(shizuku.backendId)
                shizuku
            } else {
                onBackend(wirelessAdb.backendId)
                if (wirelessAdb.isReady()) wirelessAdb else throw wirelessUnavailableException()
            }
        }
        return backend.startScrcpy(config)
    }

    private fun wirelessUnavailableException(): ScrcpyStartException {
        return if (wirelessAdb.isWirelessDebuggingExplicitlyOff()) {
            ScrcpyStartException(
                ScrcpyDiagnosticCode.ADB_WIFI_DISABLED,
                "被控端「无线调试」开关已关闭，请在被控端重新开启无线调试"
            )
        } else {
            ScrcpyStartException(
                ScrcpyDiagnosticCode.ADB_NOT_CONNECTED,
                "无线调试未连接，请确认已开启无线调试并完成配对"
            )
        }
    }

    suspend fun runShellCommand(
        preferredBackendId: String,
        command: String,
        timeoutMs: Long = 2_500L
    ): String? {
        val backend = when (preferredBackendId) {
            shizuku.backendId -> if (shizuku.isReady()) shizuku else resolveReadyBackend()
            wirelessAdb.backendId -> if (wirelessAdb.isReady()) wirelessAdb else resolveReadyBackend()
            else -> resolveReadyBackend()
        } ?: return null
        return backend.runShellCommand(command, timeoutMs)
    }

    fun inspectChecklist(): HyperOsChecklistState {
        val devEnabled = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        }.getOrDefault(false)

        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryIgnored = pm.isIgnoringBatteryOptimizations(context.packageName)

        val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val enabledListeners = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val myListener = ComponentName(context, NotificationBridgeService::class.java).flattenToString()
        val notifListener = enabledListeners.contains(myListener)

        val shizukuRunning = shizuku.isShizukuRunning()
        val shizukuGranted = shizuku.hasPermission()

        val label = when {
            shizukuRunning && shizukuGranted -> "Shizuku 已就绪"
            else -> "无线调试待命"
        }

        return HyperOsChecklistState(
            developerOptionsEnabled = devEnabled,
            batteryOptimizationIgnored = batteryIgnored,
            notificationPermissionGranted = runtimeGranted && notifications.areNotificationsEnabled(),
            pairingChannelEnabled = wirelessAdb.pairingChannelEnabled,
            notificationListenerEnabled = notifListener,
            shizukuRunning = shizukuRunning,
            shizukuGranted = shizukuGranted,
            activeBackendLabel = label
        )
    }

    fun openAboutPhoneSettings() {
        val intent = Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            val fallback = Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallback) }
        }
    }

    fun openDeveloperOptions() {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openBatteryOptimizationSettings() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallback) }
        }
    }

    fun openAutoStartSettings(): Boolean {
        val candidates = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.oplus.safe", "com.oplus.startupapp.view.StartupAppListActivity"),
            ComponentName("com.oplus.battery", "com.oplus.startupapp.view.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity")
        )
        for (component in candidates) {
            val intent = Intent().apply {
                this.component = component
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        val fallback = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallback) }
        return false
    }

    fun openHyperOsAutoStartSettings() = openAutoStartSettings()

    fun brandAutoStartHint(isEn: Boolean = false): String =
        brandAutoStartHint(Build.MANUFACTURER.orEmpty(), Build.BRAND.orEmpty(), isEn)

    fun brandAutoStartFallbackToast(isEn: Boolean = false): String =
        brandAutoStartFallbackToast(Build.MANUFACTURER.orEmpty(), Build.BRAND.orEmpty(), isEn)

    companion object {
        fun isOplusBrand(manufacturer: String, brand: String): Boolean {
            val combined = "$manufacturer $brand".lowercase()
            return combined.contains("realme") || combined.contains("oppo") || combined.contains("oneplus")
        }

        fun isXiaomiBrand(manufacturer: String, brand: String): Boolean {
            val combined = "$manufacturer $brand".lowercase()
            return combined.contains("xiaomi") || combined.contains("redmi") || combined.contains("poco")
        }

        fun brandAutoStartHint(manufacturer: String, brand: String, isEn: Boolean): String = when {
            isOplusBrand(manufacturer, brand) -> if (isEn) {
                "realme / OPPO / OnePlus: Turn on PocketLink in Settings → Apps → Auto launch (and allow background activity). This uses slightly more standby battery, but prevents the system from killing PocketLink and losing connection."
            } else {
                "realme / OPPO / 一加：请前往「设置 → 应用 → 自启动」打开 PocketLink（并在耗电管理中允许后台活动）。开启后会增加少量待机耗电，但能防止系统杀后台导致外出连不上。"
            }

            isXiaomiBrand(manufacturer, brand) -> if (isEn) {
                "Xiaomi / Redmi: Enable Auto-start in App Info and set Battery saver to No restrictions. Uses slightly more standby battery in exchange for reliable remote wake."
            } else {
                "小米 / Redmi：请在「应用信息 → 自启动」中打开 PocketLink，并将省电策略设为「无限制」。开启后会增加少量待机耗电，但能大幅减少后台掉线。"
            }

            else -> if (isEn) {
                "Allow PocketLink in system Settings → Apps → Auto-start / Background launch (e.g. realme: Settings → Apps → Auto launch). Uses slightly more standby battery, but prevents background kills."
            } else {
                "请在系统「设置 → 应用 → 自启动 / 后台启动」中打开 PocketLink（如 realme 在「设置 → 应用 → 自启动」开启）。开启后会增加少量待机耗电，但可避免被杀后台连不上。"
            }
        }

        fun brandAutoStartFallbackToast(manufacturer: String, brand: String, isEn: Boolean): String = when {
            isOplusBrand(manufacturer, brand) -> if (isEn) {
                "System blocks direct jump — please open Settings → Apps → Auto launch and enable PocketLink."
            } else {
                "系统限制直接跳转，请手动进入「设置 → 应用 → 自启动」打开 PocketLink"
            }

            else -> if (isEn) {
                "Opened App Info — please enable Auto-start / Allow background activity for PocketLink."
            } else {
                "已打开应用详情，请同时检查「设置 → 应用 → 自启动」并开启 PocketLink"
            }
        }
    }

    fun openNotificationSettings(forPairing: Boolean = false): Boolean {
        fun open(action: String) = runCatching {
            context.startActivity(Intent(action).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                if (action == Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS) {
                    putExtra(Settings.EXTRA_CHANNEL_ID, WirelessAdbBackend.PAIRING_CHANNEL_ID)
                }
            })
        }.isSuccess

        if (forPairing && notifications.areNotificationsEnabled() && !wirelessAdb.pairingChannelEnabled &&
            open(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        ) return true
        if (open(Settings.ACTION_APP_NOTIFICATION_SETTINGS)) return true
        return runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                data = Uri.parse("package:${context.packageName}")
            })
        }.isSuccess
    }

    fun openNotificationListenerSettings() {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun shutdown() {
        shizuku.shutdown()
        wirelessAdb.shutdown()
    }
}
