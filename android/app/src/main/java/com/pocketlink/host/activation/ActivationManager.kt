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
        val backend = resolveReadyBackend()
            ?: throw IllegalStateException("未激活：请先在首页通过 Shizuku 或无线调试 6 位配对码完成激活")
        onBackend(backend.backendId)
        return backend.startScrcpy(config)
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

    fun openAutoStartSettings() {
        val candidates = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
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
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        val fallback = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallback) }
    }

    fun openHyperOsAutoStartSettings() = openAutoStartSettings()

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
