package com.pocketlink.host.ui

import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.pocketlink.host.BuildConfig
import com.pocketlink.host.activation.ActivationManager
import com.pocketlink.host.activation.HyperOsChecklistState
import com.pocketlink.host.controller.AppRoleMode
import com.pocketlink.host.controller.DeviceOrderManager
import com.pocketlink.host.controller.PairedRemoteDevice
import com.pocketlink.host.controller.PairedRemoteStore
import com.pocketlink.host.controller.PairingParseResult
import com.pocketlink.host.controller.PairingUriParser
import com.pocketlink.host.controller.RemoteHudStyle
import com.pocketlink.host.controller.RemotePresenceMonitor
import com.pocketlink.host.controller.RemoteVideoPreset
import com.pocketlink.host.crypto.AutoUnlockPinValidator
import com.pocketlink.host.crypto.AutoUnlockVault
import com.pocketlink.host.crypto.HostConfigStore
import com.pocketlink.host.crypto.HostIdentity
import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.rtc.SignalingHealthChecker
import com.pocketlink.host.service.HostServiceController
import com.pocketlink.host.service.HostServiceState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private val CardBg: Color @Composable get() = MaterialTheme.colorScheme.surface
private val TextPrimary: Color @Composable get() = MaterialTheme.colorScheme.onSurface
private val TextSecondary: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val AccentGreen: Color @Composable get() = MaterialTheme.colorScheme.secondary
private val AccentRed: Color @Composable get() = MaterialTheme.colorScheme.error
private val AccentAmber: Color @Composable get() = MaterialTheme.colorScheme.tertiary
private val BorderColor: Color @Composable get() = MaterialTheme.colorScheme.outlineVariant

private enum class RootRoute {
    ONBOARDING,
    HOME,
    SETTINGS
}

private data class QualityPresetOption(
    val label: String,
    val summary: String,
    val maxSize: Int,
    val bitrate: Int,
    val maxFps: Int
)

private val QUALITY_PRESETS = listOf(
    QualityPresetOption("省流", "720p · 2M · 30fps", 720, 2_000_000, 30),
    QualityPresetOption("均衡", "1080p · 4M · 60fps", 1080, 4_000_000, 60),
    QualityPresetOption("高清", "1080p · 6M · 60fps", 1080, 6_000_000, 60),
    QualityPresetOption("超清", "1440p · 8M · 60fps", 1440, 8_000_000, 60)
)

@Composable
fun PocketLinkRootScreen(
    configStore: HostConfigStore,
    activationManager: ActivationManager,
    autoUnlockVault: AutoUnlockVault,
    remoteStore: PairedRemoteStore,
    onRequestNotificationPermission: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var identity by remember { mutableStateOf(configStore.loadOrCreateIdentity()) }
    val roleMode by remoteStore.roleMode.collectAsStateWithLifecycle()
    val remoteDevices by remoteStore.devices.collectAsStateWithLifecycle()
    val presenceMonitor = remember { RemotePresenceMonitor(scope) }
    val presenceStates by presenceMonitor.states.collectAsStateWithLifecycle()
    var activeRemoteTarget by remember { mutableStateOf<PairedRemoteDevice?>(null) }

    var route by remember {
        mutableStateOf(
            if (configStore.isOnboardingCompleted() &&
                (identity.signalingUrl.isNotBlank() ||
                    remoteStore.roleMode.value == AppRoleMode.CONTROLLER ||
                    remoteStore.devices.value.isNotEmpty())
            ) {
                RootRoute.HOME
            } else {
                RootRoute.ONBOARDING
            }
        )
    }
    var wizardStartStep by remember { mutableIntStateOf(0) }
    var checklist by remember { mutableStateOf(activationManager.inspectChecklist()) }
    var activationReady by remember { mutableStateOf(false) }
    var activeBackendName by remember { mutableStateOf("未激活") }
    var notifSyncEnabled by remember { mutableStateOf(configStore.isNotificationSyncEnabled()) }
    var themeMode by remember { mutableStateOf(AppThemeMode.fromKey(configStore.getThemeMode())) }
    var languageMode by remember { mutableStateOf(AppLanguageMode.fromKey(configStore.getLanguageMode())) }
    val serviceState by HostServiceController.state.collectAsState()

    fun refreshDeviceStatus() {
        checklist = activationManager.inspectChecklist()
        scope.launch {
            val backend = activationManager.resolveReadyBackend()
            activationReady = backend != null
            activeBackendName = backend?.displayName ?: "未激活"
        }
    }

    fun importRemotePairingUri(raw: String) {
        val isEn = languageMode.resolvesToEnglish()
        when (val res = PairingUriParser.parse(raw)) {
            is PairingParseResult.Error -> {
                Toast.makeText(context, if (isEn) res.messageEn else res.messageZh, Toast.LENGTH_LONG).show()
            }
            is PairingParseResult.Success -> {
                if (res.device.id.equals(identity.deviceId, ignoreCase = true)) {
                    Toast.makeText(
                        context,
                        if (isEn) "Cannot pair this device with itself. Scan another Android host."
                        else "不能添加本机自身，请扫描另一台安卓被控端的配对码。",
                        Toast.LENGTH_LONG
                    ).show()
                    return
                }
                remoteStore.upsert(res.device)
                remoteStore.setRoleMode(AppRoleMode.CONTROLLER)
                Toast.makeText(
                    context,
                    if (isEn) "Added ${res.device.name}" else "已添加设备：${res.device.name}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    val remoteQrScanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val isEn = languageMode.resolvesToEnglish()
        if (result.originalIntent?.getBooleanExtra(Intents.Scan.MISSING_CAMERA_PERMISSION, false) == true) {
            Toast.makeText(
                context,
                if (isEn) "Grant Camera permission in system settings, or paste the pairing link."
                else "请在系统设置中允许相机权限，或直接从剪贴板粘贴配对码。",
                Toast.LENGTH_LONG
            ).show()
        } else {
            result.contents?.let { importRemotePairingUri(it) }
        }
    }

    fun launchRemoteQrScan() {
        val isEn = languageMode.resolvesToEnglish()
        remoteQrScanner.launch(
            ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(if (isEn) "Scan PocketLink host pairing QR" else "请对准被控端手机的 PocketLink 配对码")
                .setBeepEnabled(false)
                .setBarcodeImageEnabled(false)
                .addExtra(Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, false)
        )
    }

    fun pasteRemotePairing() {
        val isEn = languageMode.resolvesToEnglish()
        val cm = context.getSystemService(ClipboardManager::class.java)
        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
        if (text.isBlank()) {
            Toast.makeText(
                context,
                if (isEn) "Copy a pocketlink://pair link first." else "请先复制被控端的配对链接，再点粘贴。",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            importRemotePairingUri(text)
        }
    }

    LaunchedEffect(Unit) {
        refreshDeviceStatus()
    }

    LaunchedEffect(remoteDevices, roleMode, activeRemoteTarget) {
        if (activeRemoteTarget != null) {
            presenceMonitor.suspendAll()
        } else if (roleMode == AppRoleMode.CONTROLLER && remoteDevices.isNotEmpty()) {
            presenceMonitor.resumeAndSync(remoteDevices)
        } else {
            presenceMonitor.suspendAll()
        }
    }

    DisposableEffect(Unit) {
        onDispose { presenceMonitor.suspendAll() }
    }

    // Auto-recheck permissions & activation whenever returning from Android System Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshDeviceStatus()
                if (activeRemoteTarget == null && roleMode == AppRoleMode.CONTROLLER && remoteDevices.isNotEmpty()) {
                    presenceMonitor.resumeAndSync(remoteDevices)
                }
            } else if (event == Lifecycle.Event.ON_STOP) {
                presenceMonitor.suspendAll()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    PocketTheme(themeMode = themeMode) {
        CompositionLocalProvider(LocalAppEnglish provides languageMode.resolvesToEnglish()) {
        val target = activeRemoteTarget
        if (target != null) {
            RemoteControlScreen(
                device = target,
                remoteStore = remoteStore,
                onExit = {
                    presenceMonitor.markOnline(target.id)
                    activeRemoteTarget = null
                }
            )
        } else when (route) {
            RootRoute.ONBOARDING -> OnboardingWizardScreen(
                startStep = wizardStartStep,
                configStore = configStore,
                activationManager = activationManager,
                identity = identity,
                checklist = checklist,
                activationReady = activationReady,
                activeBackendName = activeBackendName,
                onIdentityUpdated = { updated ->
                    if (identity != updated) {
                        identity = updated
                        HostServiceController.reload(context)
                    }
                },
                onRequestNotificationPermission = onRequestNotificationPermission,
                onRefreshStatus = { refreshDeviceStatus() },
                onUseAsControllerOnly = {
                    configStore.setOnboardingCompleted(true)
                    remoteStore.setRoleMode(AppRoleMode.CONTROLLER)
                    route = RootRoute.HOME
                },
                onFinish = {
                    configStore.setOnboardingCompleted(true)
                    remoteStore.setRoleMode(AppRoleMode.HOST)
                    if (identity.signalingUrl.isNotBlank() && !serviceState.serviceRunning) {
                        HostServiceController.start(context)
                    }
                    route = RootRoute.HOME
                }
            )

            RootRoute.HOME -> HostDashboardScreen(
                identity = identity,
                serviceState = serviceState,
                checklist = checklist,
                activationReady = activationReady,
                activeBackendName = activeBackendName,
                notifSyncEnabled = notifSyncEnabled,
                roleMode = roleMode,
                onRoleModeChange = { next -> remoteStore.setRoleMode(next) },
                remoteStore = remoteStore,
                presenceStates = presenceStates,
                onConnectRemote = { dev ->
                    presenceMonitor.suspendAll()
                    activeRemoteTarget = dev
                },
                onScanAddRemote = { launchRemoteQrScan() },
                onPasteAddRemote = { pasteRemotePairing() },
                onToggleService = {
                    if (serviceState.serviceRunning) {
                        HostServiceController.stop(context)
                    } else if (identity.signalingUrl.isBlank()) {
                        wizardStartStep = 0
                        route = RootRoute.ONBOARDING
                    } else {
                        HostServiceController.start(context)
                    }
                },
                onOpenWizard = {
                    // The home shortcut is for permissions, so keep an existing connection untouched.
                    wizardStartStep = if (identity.signalingUrl.isBlank()) 0 else 1
                    route = RootRoute.ONBOARDING
                },
                onGrantListener = activationManager::openNotificationListenerSettings,
                onToggleNotifSync = { enabled ->
                    if (enabled && !checklist.notificationListenerEnabled) {
                        activationManager.openNotificationListenerSettings()
                    }
                    configStore.setNotificationSyncEnabled(enabled)
                    notifSyncEnabled = enabled
                    HostServiceController.reload(context)
                },
                onResetPairing = {
                    identity = configStore.resetPairingSecret()
                    HostServiceController.reload(context)
                },
                settingsContent = {
                    SettingsPageScreen(
                        configStore = configStore,
                        activationManager = activationManager,
                        autoUnlockVault = autoUnlockVault,
                        remoteStore = remoteStore,
                        identity = identity,
                        notifSyncEnabled = notifSyncEnabled,
                        themeMode = themeMode,
                        languageMode = languageMode,
                        onThemeModeChange = { next ->
                            themeMode = next
                            configStore.setThemeMode(next.key)
                        },
                        onLanguageModeChange = { next ->
                            languageMode = next
                            configStore.setLanguageMode(next.key)
                        },
                        embedded = true,
                        onBack = { route = RootRoute.HOME },
                        onSaved = { updated, newNotif ->
                            val reconnect = identity.signalingUrl != updated.signalingUrl ||
                                identity.accessPasscode != updated.accessPasscode || notifSyncEnabled != newNotif
                            identity = updated
                            notifSyncEnabled = newNotif
                            if (reconnect) HostServiceController.reload(context)
                            refreshDeviceStatus()
                        },
                        onResetPairing = {
                            identity = configStore.resetPairingSecret()
                            HostServiceController.reload(context)
                        },
                        onReopenWizard = {
                            wizardStartStep = 0
                            route = RootRoute.ONBOARDING
                        }
                    )
                }
            )

            RootRoute.SETTINGS -> SettingsPageScreen(
                configStore = configStore,
                activationManager = activationManager,
                autoUnlockVault = autoUnlockVault,
                remoteStore = remoteStore,
                identity = identity,
                notifSyncEnabled = notifSyncEnabled,
                themeMode = themeMode,
                languageMode = languageMode,
                onThemeModeChange = { next ->
                    themeMode = next
                    configStore.setThemeMode(next.key)
                },
                onLanguageModeChange = { next ->
                    languageMode = next
                    configStore.setLanguageMode(next.key)
                },
                onBack = { route = RootRoute.HOME },
                onSaved = { updated, newNotif ->
                    val reconnect = identity.signalingUrl != updated.signalingUrl ||
                        identity.accessPasscode != updated.accessPasscode || notifSyncEnabled != newNotif
                    identity = updated
                    notifSyncEnabled = newNotif
                    if (reconnect) HostServiceController.reload(context)
                    refreshDeviceStatus()
                },
                onResetPairing = {
                    identity = configStore.resetPairingSecret()
                    HostServiceController.reload(context)
                },
                onReopenWizard = {
                    wizardStartStep = 0
                    route = RootRoute.ONBOARDING
                }
            )
        }
        }
    }
}

// ============================================================================
// Device pairing sheet
// ============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PairingQrBottomSheet(
    identity: HostIdentity,
    serviceState: HostServiceState,
    activationReady: Boolean,
    onDismiss: () -> Unit,
    onResetPairing: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var showResetConfirm by remember { mutableStateOf(false) }
    var copiedHint by remember { mutableStateOf(false) }

    val pairingUri = remember(identity) {
        if (identity.signalingUrl.isBlank()) "" else PairCrypto.buildPairingUri(identity)
    }
    val qrBitmap = remember(pairingUri) { QrCodeBitmap.generate(pairingUri, 680) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = CardBg
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(tr("面对面扫码配对", "Pair via QR Code"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Text(
                text = tr("请用主控端（iPhone 或另一台安卓）的 PocketLink 扫码。修改网址或口令后，已配对的主控端也要重新扫。",
                    "Scan this code with PocketLink on your controller (iPhone or Android). Rescan if you change the Worker URL or passcode."),
                fontSize = 13.sp,
                color = TextSecondary,
                textAlign = TextAlign.Center
            )

            if (qrBitmap != null) {
                PairingStatus(serviceState, activationReady)
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, Color(0xFFE5E7EB))
                ) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "PocketLink Pairing QR",
                        modifier = Modifier
                            .padding(16.dp)
                            .size(230.dp)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(pairingUri))
                            copiedHint = true
                        },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (copiedHint) tr("已复制链接", "Copied URI") else tr("复制配对链接", "Copy Pairing URI"))
                    }
                    TextButton(onClick = { showResetConfirm = true }) {
                        Text(tr("重置密钥", "Reset Key"), color = AccentRed)
                    }
                }
            } else {
                Text(tr("尚未填写信令服务地址，请先在设置中完成配置。", "Signaling Worker URL not set yet. Configure it in Settings first."), color = AccentAmber, fontSize = 13.sp)
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text(tr("重置配对密钥？", "Reset Pairing Key?")) },
            text = { Text(tr("重置后已配对的主控端会立刻断开，需要重新扫码才能连接。", "Paired controllers will disconnect immediately and must rescan the QR code.")) },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    onResetPairing()
                }) {
                    Text(tr("确认重置", "Reset"), color = AccentRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text(tr("取消", "Cancel")) }
            }
        )
    }
}

@Composable
private fun PairingStatus(service: HostServiceState, activationReady: Boolean) {
    val message = when {
        !service.serviceRunning -> "待机未开启。请从主页开启远控待机。"
        !service.signalingConnected -> service.signalingStatus
        !activationReady -> "信令已在线。可先扫码，再回第 2 步激活远控权限。"
        else -> "已在线，可用主控端（iPhone / 安卓）扫码连接"
    }
    Text(
        message,
        fontSize = 13.sp,
        color = if (service.signalingConnected && activationReady) AccentGreen else AccentAmber,
        textAlign = TextAlign.Center
    )
}

// Keep a draft separate from the running service. Importing a code never starts a connection.
private class WorkerDraft(private val identity: HostIdentity) {
    var url by mutableStateOf(identity.signalingUrl)
        private set
    var passcode by mutableStateOf(identity.accessPasscode)
        private set
    var checking by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var hint by mutableStateOf("")

    fun update(address: String, pass: String) {
        if (checking) return
        url = address
        passcode = pass
        error = null
        hint = ""
    }

    suspend fun verify(): Boolean {
        if (checking) return false
        checking = true
        error = null
        hint = ""
        try {
            url = url.trim().trimEnd('/')
            passcode = passcode.trim()
            if (url.isBlank()) {
                error = "请扫码或填写自己的 Worker 网址。"
                return false
            }
            val result = SignalingHealthChecker.check(url, passcode, identity)
            currentCoroutineContext().ensureActive()
            val info = result.getOrNull()
            if (info == null) {
                error = result.exceptionOrNull()?.message ?: "验证失败，请检查网址和访问口令。"
                return false
            }
            hint = if (info.turnConfigured) "验证通过，服务器已配置跨网中继" else "验证通过，当前仅支持直连"
            return true
        } finally {
            checking = false
        }
    }
}

private const val DEPLOYMENT_PROMPT =
    "请按 https://github.com/eubnchen/PocketLink 的 signaling-worker 说明，帮我在自己的 Cloudflare 账号部署 PocketLink 信令服务。" +
    "由我在官网登录授权。先检查是否已有服务，保留现有配置，不覆盖已有口令。新服务请添加随机访问口令，使用 Worker Secret 保存。" +
    "验证 /health 和信令连接。需要绑定付款方式或按量计费时，请先问我。" +
    "在我的电脑本地生成仅供我扫描的二维码，内容格式 pocketlink://config?v=1&u=<百分号编码的 HTTPS 根地址>&p=<百分号编码的访问口令>。" +
    "用实际值替换尖括号及其内容，网址不要包含 /health。不要向外部制码网站上传，不在聊天、日志和仓库中记录口令或二维码。"

@Composable
private fun WorkerSetupHelp() {
    val browser = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    var expanded by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var openFailed by remember { mutableStateOf(false) }
    ExpandRow("没有配置码？查看网址获取方法", expanded) { expanded = !expanded }
    if (!expanded) return
    Text(
        "已部署：登录 Cloudflare，进入「Workers 和 Pages」，选择 pocketlink-signaling，复制 https:// 开头的网址，不加 /health。",
        fontSize = 13.sp, color = TextSecondary
    )
    OutlinedButton(
        onClick = {
            openFailed = runCatching { browser.openUri("https://dash.cloudflare.com/?to=/:account/workers-and-pages") }.isFailure
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text("打开 Cloudflare 控制台") }
    if (openFailed) Text("请用浏览器打开 dash.cloudflare.com", fontSize = 13.sp, color = AccentAmber)
    Text(
        "还没部署：复制下面的提示词，发给电脑上能协助部署的 AI。完成后，用这台手机扫描电脑上的配置码。",
        fontSize = 13.sp, color = TextSecondary
    )
    OutlinedButton(
        onClick = {
            clipboard.setText(AnnotatedString(DEPLOYMENT_PROMPT))
            copied = true
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text(if (copied) "已复制，去粘贴给 AI" else "复制 AI 部署提示词") }
}

@Composable
private fun ExpandRow(title: String, expanded: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Icon(
            if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = if (expanded) "收起" else "展开"
        )
    }
}

@Composable
private fun WorkerFields(draft: WorkerDraft) {
    var showPass by remember { mutableStateOf(false) }
    if (!draft.checking) {
        WorkerConfigImport { url, pass ->
            showPass = false
            draft.update(url, pass)
        }
    } else {
        Text("正在验证网址和访问口令…", fontSize = 13.sp, color = TextSecondary)
    }
    OutlinedTextField(
        value = draft.url,
        onValueChange = { newUrl ->
            // Never send an existing secret to a newly typed server.
            val unchanged = newUrl.trim().trimEnd('/') == draft.url.trim().trimEnd('/')
            draft.update(newUrl, if (unchanged) draft.passcode else "")
        },
        label = { Text("Worker 网址") },
        placeholder = { Text("https://名称.子域.workers.dev") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        enabled = !draft.checking,
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = draft.passcode,
        onValueChange = { draft.update(draft.url, it) },
        label = { Text("访问口令") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            TextButton(onClick = { showPass = !showPass }) {
                Text(if (showPass) "隐藏" else "显示")
            }
        },
        enabled = !draft.checking,
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Text(
        "访问口令由部署者设置，未启用可留空。请核对网址，测试时会将口令发给该服务。",
        fontSize = 12.sp, color = TextSecondary
    )
    WorkerSetupHelp()
}

// ============================================================================
// 2. Step-by-Step Guided Onboarding Wizard (Beginner-Friendly 4 Steps)
// ============================================================================

@Composable
private fun OnboardingWizardScreen(
    startStep: Int,
    configStore: HostConfigStore,
    activationManager: ActivationManager,
    identity: HostIdentity,
    checklist: HyperOsChecklistState,
    activationReady: Boolean,
    activeBackendName: String,
    onIdentityUpdated: (HostIdentity) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRefreshStatus: () -> Unit,
    onUseAsControllerOnly: () -> Unit,
    onFinish: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var step by rememberSaveable { mutableIntStateOf(startStep) }
    val stepScroll = rememberScrollState()
    LaunchedEffect(step) { stepScroll.scrollTo(0) }
    val worker = remember(identity) { WorkerDraft(identity) }
    val serviceState by HostServiceController.state.collectAsState()

    // Step 2 state (Wireless ADB manual fallback)
    val pairingStatus by activationManager.wirelessAdb.lastPairingResult.collectAsState()
    var showShizuku by remember { mutableStateOf(false) }
    var showManualAdb by rememberSaveable(step) { mutableStateOf(false) }
    // Keep manual entries independent of discovery. Never save the code across recreation.
    var manualPort by remember(step) { mutableStateOf("") }
    var manualCode by remember(step) { mutableStateOf("") }
    var adbStatusMsg by remember(step) { mutableStateOf("") }

    LaunchedEffect(pairingStatus) {
        if (pairingStatus == "无线调试已就绪") onRefreshStatus()
    }

    // System settings must be able to stay in the foreground while we wait for the code.
    LaunchedEffect(activationReady) {
        if (activationReady) activationManager.wirelessAdb.cancelPairingIfActive()
    }

    Scaffold(
        containerColor = Color.Transparent
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .padding(horizontal = 22.dp, vertical = 14.dp)
        ) {
            // Top wizard progress header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "新手引导 · 第 ${step + 1} / 4 步",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextSecondary
                )
                TextButton(
                    onClick = {
                        if (step == 1) activationManager.wirelessAdb.cancelPairingIfActive()
                        onFinish()
                    },
                    enabled = !worker.checking
                ) {
                    Text("直接进主页", color = TextSecondary)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(4) { index ->
                    val shade = when {
                        index < step -> AccentGreen
                        index == step -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }
                    Spacer(Modifier.weight(1f).height(6.dp).background(shade, CircleShape))
                }
            }

            Spacer(Modifier.height(22.dp))

            // Scrollable Step Content
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(stepScroll),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (step) {
                    // STEP 1: Verify endpoint and passcode before storing them
                    0 -> {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                            shape = RoundedCornerShape(22.dp),
                            border = BorderStroke(1.dp, AccentGreen.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    tr("只想用这台手机控制别的安卓设备？", "Only controlling another Android phone?"),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary
                                )
                                Text(
                                    tr("作为主控端使用时，无需配置信令服、无需开启无线调试，直接扫码即可远程控制其他设备。",
                                        "Controller mode needs zero server or ADB setup — just scan another host's QR code to connect."),
                                    fontSize = 12.5.sp,
                                    color = TextSecondary,
                                    lineHeight = 18.sp
                                )
                                Button(
                                    onClick = onUseAsControllerOnly,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(tr("免配置 · 直接进入「远控他机」模式", "Skip Setup · Open Controller Mode"))
                                }
                            }
                        }

                        Text("或者：将本机配置为被控端", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "主控端（iPhone 或另一台安卓）通过信令服务找到这台手机。扫描部署时生成的配置码，或手动填写 Cloudflare Worker 网址。",
                            fontSize = 14.sp, color = TextSecondary, lineHeight = 20.sp
                        )
                        Surface(
                            color = CardBg,
                            shape = RoundedCornerShape(24.dp),
                            border = BorderStroke(1.dp, BorderColor)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                WorkerFields(worker)
                            }
                        }
                    }

                    // STEP 2: One-Tap Permission Activation (Wireless Debugging or Shizuku)
                    1 -> {
                        Text(
                            text = if (activationReady) "远控权限已激活" else "激活远控 · 二选一",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = if (activationReady) "已完成一种方式，无需再操作另一种。"
                                else "只选一种，让主控端能看屏幕并操作本机。推荐用系统无线调试，无需安装 Shizuku。",
                            fontSize = 14.sp,
                            color = TextSecondary,
                            lineHeight = 20.sp
                        )

                        if (activationReady) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = AccentGreen)
                                    Text(
                                        text = "已激活完成（$activeBackendName），可直接进入下一步！",
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        } else {
                            // Option A: Built-in Wireless Debugging (No extra app needed)
                            Surface(
                                color = CardBg,
                                shape = RoundedCornerShape(24.dp),
                                border = BorderStroke(1.dp, BorderColor)
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text("方式一 · 无线调试（推荐）", fontWeight = FontWeight.Bold, fontSize = 15.sp)

                                    if (!checklist.developerOptionsEnabled) {
                                        Text(
                                            text = "先开启开发者选项：点下方按钮进入「关于手机」，连续点击「OS 版本」7 次后返回这里。",
                                            fontSize = 13.sp,
                                            color = TextSecondary
                                        )
                                        Button(
                                            onClick = { activationManager.openAboutPhoneSettings() },
                                            shape = RoundedCornerShape(999.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("前往「关于手机」开启开发者选项")
                                        }
                                    } else if (!checklist.notificationPermissionGranted || !checklist.pairingChannelEnabled) {
                                        Text(
                                            text = "在通知栏输入配对码需要允许通知。也可以直接展开下方的手动配对。",
                                            fontSize = 13.sp, color = TextSecondary
                                        )
                                        Button(
                                            onClick = {
                                                if (!activationManager.openNotificationSettings(forPairing = true)) {
                                                    onRequestNotificationPermission()
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                if (!checklist.notificationPermissionGranted) "去允许应用通知"
                                                else "去开启「无线调试自配对」通知"
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = "1. 连上 Wi-Fi，点下方「开始配对」。应用会先发通知，再打开开发者选项。\n" +
                                                "2. 开启「无线调试」，点这一行，再点「输入配对码配对设备」或「使用配对码配对设备」。保持弹窗打开。\n" +
                                                "3. 从左上角下拉，展开 PocketLink 通知，点输入按钮。已识别端口就填 6 位码，否则输入「端口 空格 6位码」。点箭头发送，成功后返回。\n" +
                                                "端口取弹窗里 IP 地址冒号后的数字，别用无线调试主页的端口。",
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 13.sp,
                                            color = TextSecondary,
                                            lineHeight = 19.sp
                                        )
                                        Surface(
                                            color = AccentAmber.copy(alpha = .10f),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "部分机型如能看到画面却无法触控，请检查开发者选项里的「USB 调试（安全设置）」「模拟点击」或 OPPO / 一加 / 真我机型的「禁止权限监控」开关。",
                                                fontSize = 12.sp,
                                                color = AccentAmber,
                                                modifier = Modifier.padding(10.dp)
                                            )
                                        }
                                        Button(
                                            onClick = {
                                                adbStatusMsg = ""
                                                if (activationManager.wirelessAdb.startPairingDiscovery()) {
                                                    activationManager.openDeveloperOptions()
                                                } else {
                                                    showManualAdb = true
                                                    onRefreshStatus()
                                                }
                                            },
                                            shape = RoundedCornerShape(999.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("开始配对，前往开发者选项")
                                        }
                                    }

                                    if (pairingStatus.isNotEmpty()) {
                                        Text(pairingStatus, fontSize = 13.sp, color = AccentGreen)
                                    }

                                    ExpandRow("找不到配对通知？展开手动配对", showManualAdb) {
                                        showManualAdb = !showManualAdb
                                    }

                                    AnimatedVisibility(visible = showManualAdb) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                "无需通知。把 PocketLink 放进小窗或分屏，在「无线调试」中点「输入配对码配对设备」，保持弹窗打开。\n" +
                                                    "填弹窗里 IP 地址冒号后的端口和 6 位码，别用无线调试主页的端口。重开弹窗后两项都要更新。",
                                                fontSize = 13.sp, color = TextSecondary
                                            )
                                            if (checklist.developerOptionsEnabled) {
                                                TextButton(onClick = { activationManager.openDeveloperOptions() }) {
                                                    Text("打开开发者选项（手动配对）")
                                                }
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedTextField(
                                                    value = manualPort,
                                                    onValueChange = { manualPort = it.filter(Char::isDigit) },
                                                    label = { Text("配对端口") },
                                                    singleLine = true,
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                    modifier = Modifier.weight(1f)
                                                )
                                                OutlinedTextField(
                                                    value = manualCode,
                                                    onValueChange = { manualCode = it.filter(Char::isDigit).take(6) },
                                                    label = { Text("6 位配对码") },
                                                    singleLine = true,
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(
                                                    onClick = {
                                                        val port = manualPort.toIntOrNull()
                                                        if (port == null || port !in 1..65535) {
                                                            adbStatusMsg = "请输入有效端口号"
                                                        } else {
                                                            val code = manualCode
                                                            manualPort = ""
                                                            manualCode = ""
                                                            adbStatusMsg = ""
                                                            scope.launch {
                                                                activationManager.wirelessAdb.pairWithCode(port, code)
                                                                onRefreshStatus()
                                                            }
                                                        }
                                                    },
                                                    enabled = manualPort.isNotBlank() && manualCode.length == 6
                                                ) {
                                                    Text("提交配对")
                                                }
                                                OutlinedButton(onClick = {
                                                    scope.launch {
                                                        val ok = activationManager.wirelessAdb.connectTls()
                                                        adbStatusMsg = if (ok) "无线调试已连接就绪！" else "未检测到无线调试，请确认开关已开"
                                                        onRefreshStatus()
                                                    }
                                                }) {
                                                    Text("检测状态")
                                                }
                                            }
                                            if (adbStatusMsg.isNotEmpty()) {
                                                Text(adbStatusMsg, fontSize = 12.sp, color = AccentGreen)
                                            }
                                        }
                                    }
                                }
                            }

                            Surface(
                                color = CardBg,
                                shape = RoundedCornerShape(24.dp),
                                border = BorderStroke(1.dp, BorderColor)
                            ) {
                                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                                    ExpandRow("方式二 · 已有 Shizuku？（可选）", showShizuku) {
                                        showShizuku = !showShizuku
                                    }
                                    if (showShizuku) {
                                        Text(
                                            "Shizuku 是给应用授予系统操作权限的工具。已用方式一的用户可以跳过。要用本方式，请先在 Shizuku 里启动服务，再回这里授权 PocketLink。",
                                            fontSize = 13.sp, color = TextSecondary
                                        )
                                        OutlinedButton(
                                            onClick = {
                                                activationManager.shizuku.requestPermission()
                                                onRefreshStatus()
                                            },
                                            enabled = checklist.shizukuRunning && !checklist.shizukuGranted,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(when {
                                                checklist.shizukuGranted -> "Shizuku 已授权"
                                                checklist.shizukuRunning -> "授权 PocketLink"
                                                else -> "请先启动 Shizuku"
                                            })
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // STEP 3: Keep-Alive Permissions (One-Tap System Jumps)
                    2 -> {
                        Text(
                            text = "设置息屏防断连",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "防止锁屏后系统清理 PocketLink 后台，确保你在外面随时用主控端（iPhone / 安卓）一键唤醒这台手机。",
                            fontSize = 14.sp,
                            color = TextSecondary,
                            lineHeight = 20.sp
                        )

                        WizardActionCard(
                            done = checklist.batteryOptimizationIgnored,
                            title = "1. 电池策略设为「无限制」",
                            subtitle = "点击允许忽略电池优化，允许后自动变绿",
                            buttonText = if (checklist.batteryOptimizationIgnored) "已完成" else "去允许",
                            onClick = { activationManager.openBatteryOptimizationSettings() }
                        )

                        WizardActionCard(
                            done = false,
                            title = "2. 开启应用自启动（强烈建议）",
                            subtitle = activationManager.brandAutoStartHint(isEn = false),
                            buttonText = "去开启",
                            onClick = {
                                if (!activationManager.openAutoStartSettings()) {
                                    Toast.makeText(
                                        context,
                                        activationManager.brandAutoStartFallbackToast(isEn = false),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        )

                        WizardActionCard(
                            done = checklist.notificationPermissionGranted,
                            title = "3. 允许常驻通知",
                            subtitle = "安卓系统要求后台保活服务显示一条常驻状态栏通知",
                            buttonText = if (checklist.notificationPermissionGranted) "已允许" else "去授权",
                            onClick = {
                                if (!activationManager.openNotificationSettings()) {
                                    onRequestNotificationPermission()
                                }
                            }
                        )
                    }

                    // STEP 4: Scan QR Code on iPhone
                    3 -> {
                        LaunchedEffect(Unit) {
                            if (!serviceState.serviceRunning && identity.signalingUrl.isNotBlank()) {
                                HostServiceController.start(context)
                            }
                        }
                        val pairingUri = remember(identity) {
                            if (identity.signalingUrl.isBlank()) "" else PairCrypto.buildPairingUri(identity)
                        }
                        val qrBitmap = remember(pairingUri) { QrCodeBitmap.generate(pairingUri, 680) }

                        Text(
                            text = "最后一步：主控端扫码配对",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "打开主控端（iPhone 或另一台安卓）的 PocketLink，点「扫码配对」。更改网址或口令后，已配对的主控端也需要重新扫。",
                            fontSize = 14.sp,
                            color = TextSecondary,
                            lineHeight = 20.sp
                        )

                        Surface(
                            color = CardBg,
                            shape = RoundedCornerShape(24.dp),
                            border = BorderStroke(1.dp, BorderColor),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (qrBitmap != null) {
                                    PairingStatus(serviceState, activationReady)
                                    Image(
                                        bitmap = qrBitmap.asImageBitmap(),
                                        contentDescription = "PocketLink Pairing QR",
                                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White).padding(10.dp).size(220.dp)
                                    )
                                } else {
                                    Text("请先返回第 1 步填写信令地址", color = AccentAmber)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            if (step == 0) {
                worker.error?.let {
                    Text(it, fontSize = 13.sp, color = AccentRed, modifier = Modifier.padding(bottom = 8.dp))
                }
            }

            // Wizard Bottom Navigation Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (step > 0) {
                    OutlinedButton(
                        onClick = {
                            if (step == 1) activationManager.wirelessAdb.cancelPairingIfActive()
                            step--
                        },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.height(50.dp)
                    ) {
                        Text("上一步")
                    }
                }

                Button(
                    onClick = {
                        when (step) {
                            0 -> {
                                scope.launch {
                                    if (!worker.verify()) return@launch
                                    configStore.updateSettings(
                                        signalingUrl = worker.url,
                                        accessPasscode = worker.passcode,
                                        deviceName = identity.deviceName,
                                        maxSize = configStore.getVideoMaxSize(),
                                        bitrate = configStore.getVideoBitrate(),
                                        maxFps = configStore.getVideoMaxFps(),
                                        notificationSyncEnabled = configStore.isNotificationSyncEnabled()
                                    )
                                    if (identity.signalingUrl.isNotBlank() &&
                                        (worker.url != identity.signalingUrl || worker.passcode != identity.accessPasscode)
                                    ) {
                                        Toast.makeText(context, "连接配置已更新，请在第 4 步用主控端重新扫码。", Toast.LENGTH_LONG).show()
                                    }
                                    onIdentityUpdated(configStore.loadOrCreateIdentity())
                                    step = 1
                                }
                            }
                            1 -> {
                                activationManager.wirelessAdb.cancelPairingIfActive()
                                step = 2
                            }
                            2 -> step = 3
                            3 -> onFinish()
                        }
                    },
                    enabled = !worker.checking,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                ) {
                    if (worker.checking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(
                            text = when (step) {
                                0 -> "验证并保存，继续"
                                1 -> if (activationReady) "下一步：设置后台保活" else "先跳过，稍后激活"
                                2 -> "下一步：扫码配对"
                                else -> "完成，进入主页"
                            },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WizardActionCard(
    done: Boolean,
    title: String,
    subtitle: String,
    buttonText: String,
    onClick: () -> Unit
) {
    Surface(
        color = CardBg,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, if (done) AccentGreen.copy(alpha = .54f) else BorderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (done) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = AccentGreen)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                Text(subtitle, fontSize = 12.sp, color = TextSecondary)
            }
            OutlinedButton(
                onClick = onClick,
                shape = RoundedCornerShape(999.dp)
            ) {
                Text(buttonText, fontSize = 13.sp)
            }
        }
    }
}

// ============================================================================
// 3. Device settings
// ============================================================================

@Composable
private fun SettingHeading(index: String, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(28.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(index, color = MaterialTheme.colorScheme.onSecondaryContainer, fontWeight = FontWeight.Bold,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 12.sp)
        }
        Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPageScreen(
    configStore: HostConfigStore,
    activationManager: ActivationManager,
    autoUnlockVault: AutoUnlockVault,
    remoteStore: PairedRemoteStore,
    identity: HostIdentity,
    notifSyncEnabled: Boolean,
    themeMode: AppThemeMode,
    languageMode: AppLanguageMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onLanguageModeChange: (AppLanguageMode) -> Unit,
    embedded: Boolean = false,
    onBack: () -> Unit,
    onSaved: (HostIdentity, Boolean) -> Unit,
    onResetPairing: () -> Unit,
    onReopenWizard: () -> Unit
) {
    val isEn = LocalAppEnglish.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val worker = remember(identity.deviceId) { WorkerDraft(identity) }
    var deviceName by remember(identity) { mutableStateOf(identity.deviceName) }
    var selectedPresetIdx by remember {
        val currentSize = configStore.getVideoMaxSize()
        val currentBitrate = configStore.getVideoBitrate()
        val idx = QUALITY_PRESETS.indexOfFirst { it.maxSize == currentSize && it.bitrate == currentBitrate }
        mutableIntStateOf(if (idx >= 0) idx else 1)
    }
    var preferredBackend by remember { mutableStateOf(configStore.getPreferredBackend()) }
    var notifSync by remember { mutableStateOf(notifSyncEnabled) }
    var saving by remember { mutableStateOf(false) }
    val statusTip = worker.error ?: worker.hint
    var showResetConfirm by remember { mutableStateOf(false) }
    var showAutoUnlockSheet by remember { mutableStateOf(false) }
    val autoUnlockStatus by autoUnlockVault.status.collectAsState()
    val controllerHudStyle by remoteStore.hudStyle.collectAsStateWithLifecycle()
    val controllerQuality by remoteStore.defaultQuality.collectAsStateWithLifecycle()
    val autoBiometric by remoteStore.autoBiometricUnlock.collectAsStateWithLifecycle()
    val autoCopyClip by remoteStore.autoCopyRemoteClipboard.collectAsStateWithLifecycle()
    val pairedRemotes by remoteStore.devices.collectAsStateWithLifecycle()
    val defaultRemoteId by remoteStore.defaultDeviceId.collectAsStateWithLifecycle()
    if (!embedded) {
        BackHandler(onBack = onBack)
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            if (!embedded) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text(tr("设置", "Settings"), fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.Close, contentDescription = tr("返回", "Back"))
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = if (embedded) 8.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (embedded) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = tr("设置", "Settings"),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.6).sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextSecondary
                    )
                }
            }
            // Section A: Appearance & Language (Instant live switching)
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.dp, BorderColor),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingHeading("00", tr("外观与语言", "Appearance & Language"))
                    Text(tr("深浅色主题", "Theme"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextSecondary)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = themeMode == mode,
                                onClick = { onThemeModeChange(mode) },
                                label = { Text(mode.label(isEn)) }
                            )
                        }
                    }
                    Text(tr("界面语言", "Language"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextSecondary)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppLanguageMode.entries.forEach { lang ->
                            FilterChip(
                                selected = languageMode == lang,
                                onClick = { onLanguageModeChange(lang) },
                                label = { Text(lang.label(isEn)) }
                            )
                        }
                    }
                }
            }

            // Section 0: Auto-Unlock (Local Encrypted Credential for iPhone Face ID Unlock)
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.dp, if (autoUnlockStatus.ready) AccentGreen.copy(alpha = .45f) else BorderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAutoUnlockSheet = true }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .background(
                                if (autoUnlockStatus.ready) AccentGreen.copy(alpha = .14f)
                                else MaterialTheme.colorScheme.secondaryContainer,
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = null,
                            tint = if (autoUnlockStatus.ready) AccentGreen else MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr("自动解锁", "Auto-Unlock"), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = TextPrimary)
                        Text(
                            text = when {
                                autoUnlockStatus.ready -> tr("锁屏时可通过主控端生物识别远程解锁", "Unlock remotely via controller biometrics when locked")
                                autoUnlockStatus.hasPin -> tr("已保存本机密码，当前处于关闭状态", "PIN stored locally, currently disabled")
                                else -> tr("存入本机锁屏密码，支持主控端面容/指纹异地解锁", "Store lock PIN locally for remote biometric unlock")
                            },
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                    Text(
                        text = when {
                            autoUnlockStatus.ready -> tr("就绪", "Ready")
                            autoUnlockStatus.hasPin -> tr("已关闭", "Off")
                            else -> tr("未设置", "Not Set")
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (autoUnlockStatus.ready) AccentGreen else TextSecondary
                    )
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = TextSecondary)
                }
            }

            // Section 1: Connection
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.dp, BorderColor),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingHeading("01", tr("连接与设备", "Connection & Device"))
                    WorkerFields(worker)
                    OutlinedTextField(
                        value = deviceName,
                        onValueChange = { deviceName = it },
                        label = { Text(tr("在主控端显示的设备名", "Device name shown on controller")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            saving = false
                            scope.launch { worker.verify() }
                        },
                        enabled = !worker.checking,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(if (worker.checking && !saving) tr("验证中…", "Testing…") else tr("测试网址和口令", "Test URL & Passcode"))
                    }
                    if (!saving && statusTip.isNotEmpty()) {
                        Text(statusTip, fontSize = 13.sp, color = if (worker.error == null) AccentGreen else AccentRed)
                    }
                }
            }

            // Section 2: Simple One-Tap Quality Preset
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.dp, BorderColor),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingHeading("02", tr("默认远控画质", "Default Video Quality"))
                    val enLabels = listOf("Saver", "Balanced", "HD", "Ultra")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QUALITY_PRESETS.forEachIndexed { idx, preset ->
                            FilterChip(
                                selected = selectedPresetIdx == idx,
                                onClick = { selectedPresetIdx = idx },
                                label = { Text(if (isEn) enLabels.getOrElse(idx) { preset.label } else preset.label) }
                            )
                        }
                    }
                    Text(
                        text = if (isEn) {
                            "Profile: ${QUALITY_PRESETS[selectedPresetIdx].summary} (adjustable from controller anytime)"
                        } else {
                            "当前参数：${QUALITY_PRESETS[selectedPresetIdx].summary}（主控端远控时也可随时切换）"
                        },
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                }
            }

            // Section 3: Activation & Maintenance
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.dp, BorderColor),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingHeading("03", tr("激活方式与维护", "Activation & Maintenance"))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "auto" to tr("自动", "Auto"),
                            "shizuku" to "Shizuku",
                            "wireless_adb" to tr("无线调试", "Wireless ADB")
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = preferredBackend == id,
                                onClick = { preferredBackend = id },
                                label = { Text(label) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tr("轻量通知同步", "Notification Sync"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(tr("连接时向主控端同步通知历史", "Sync active notifications to controller"), fontSize = 12.sp, color = TextSecondary)
                        }
                        Switch(checked = notifSync, onCheckedChange = { notifSync = it })
                    }

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(BorderColor.copy(alpha = 0.6f))
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            tr("后台保活与自启动（防杀后台）", "Background Keep-Alive & Auto-Start"),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        Text(
                            text = activationManager.brandAutoStartHint(isEn),
                            fontSize = 12.sp,
                            color = TextSecondary,
                            lineHeight = 17.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { activationManager.openBatteryOptimizationSettings() },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(tr("电池无限制", "Unrestricted Battery"), fontSize = 12.5.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    if (!activationManager.openAutoStartSettings()) {
                                        Toast.makeText(
                                            context,
                                            activationManager.brandAutoStartFallbackToast(isEn),
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(tr("应用自启动", "App Auto-Start"), fontSize = 12.5.sp)
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = onReopenWizard,
                            enabled = !worker.checking,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(tr("重新运行引导", "Setup Wizard"))
                        }
                        OutlinedButton(
                            onClick = { showResetConfirm = true },
                            enabled = !worker.checking,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(tr("重置配对密钥", "Reset Key"), color = AccentRed)
                        }
                    }
                }
            }

            // Section 04: Controller Preferences (when controlling other Android devices)
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.dp, BorderColor),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingHeading("04", tr("远控他机偏好（主控端）", "Controller Preferences"))
                    Text(tr("远控交互方式", "Remote HUD Style"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextSecondary)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            RemoteHudStyle.FULL_TOUCH to tr("全触屏手势", "Full-Touch"),
                            RemoteHudStyle.FLOATING_BALL to tr("悬浮球", "Floating Orb"),
                            RemoteHudStyle.BOTTOM_BAR to tr("底部工具栏", "Bottom Bar")
                        ).forEach { (style, label) ->
                            FilterChip(
                                selected = controllerHudStyle == style,
                                onClick = { remoteStore.setHudStyle(style) },
                                label = { Text(label) }
                            )
                        }
                    }
                    Text(tr("远控默认画质", "Controller Stream Quality"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextSecondary)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RemoteVideoPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = controllerQuality == preset,
                                onClick = { remoteStore.setDefaultQuality(preset) },
                                label = { Text(preset.compactLabel) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tr("锁屏时自动指纹 / 面容解锁", "Auto Biometric Unlock"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(tr("连接已配置密码的锁屏安卓时自动拉起本机验证", "Prompt biometrics automatically when target is locked"), fontSize = 12.sp, color = TextSecondary)
                        }
                        Switch(checked = autoBiometric, onCheckedChange = { remoteStore.setAutoBiometricUnlock(it) })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tr("自动复制远端剪贴板", "Auto-Copy Remote Clipboard"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(tr("收到远端复制的文本时自动写入本机剪贴板", "Automatically copy received text to local clipboard"), fontSize = 12.sp, color = TextSecondary)
                        }
                        Switch(checked = autoCopyClip, onCheckedChange = { remoteStore.setAutoCopyRemoteClipboard(it) })
                    }
                    if (pairedRemotes.isNotEmpty()) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(BorderColor.copy(alpha = 0.6f))
                        )
                        Text(tr("主界面已添加设备排序", "Home Device Order"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextSecondary)
                        Text(
                            tr(
                                "从上到下即主界面从左到右的顺序；点亮 ★ 可指定任意位置（如正中）为打开时的默认首屏。",
                                "Top-to-bottom matches left-to-right on Home. Tap ★ to open directly on any slot (e.g. the center card)."
                            ),
                            fontSize = 11.5.sp,
                            color = TextSecondary
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            pairedRemotes.forEachIndexed { idx, dev ->
                                val isDefault = dev.id == defaultRemoteId
                                val isCenter = pairedRemotes.size >= 3 && pairedRemotes.size % 2 == 1 && idx == DeviceOrderManager.centerIndex(pairedRemotes.size)
                                val posLabel = DeviceOrderManager.positionLabel(idx, pairedRemotes.size, isEn)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f))
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "${idx + 1}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            dev.name,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = TextPrimary
                                        )
                                        if (posLabel != null) {
                                            Text(
                                                posLabel,
                                                fontSize = 10.5.sp,
                                                color = if (isCenter) MaterialTheme.colorScheme.primary else TextSecondary
                                            )
                                        }
                                    }
                                    if (pairedRemotes.size > 1) {
                                        IconButton(
                                            onClick = { remoteStore.toggleDefaultDevice(dev.id) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                if (isDefault) Icons.Default.Star else Icons.Default.StarBorder,
                                                contentDescription = if (isDefault) tr("取消默认首屏", "Clear default") else tr("设为默认首屏", "Pin as default"),
                                                tint = if (isDefault) Color(0xFFF5B400) else TextSecondary
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { remoteStore.moveUp(dev.id) },
                                        enabled = idx > 0,
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.KeyboardArrowUp,
                                            contentDescription = tr("上移", "Move up"),
                                            tint = if (idx > 0) TextPrimary else TextSecondary.copy(alpha = 0.35f)
                                        )
                                    }
                                    IconButton(
                                        onClick = { remoteStore.moveDown(dev.id) },
                                        enabled = idx < pairedRemotes.lastIndex,
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.KeyboardArrowDown,
                                            contentDescription = tr("下移", "Move down"),
                                            tint = if (idx < pairedRemotes.lastIndex) TextPrimary else TextSecondary.copy(alpha = 0.35f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Button(
                onClick = {
                    saving = true
                    scope.launch {
                        if (!worker.verify()) return@launch
                        val changed = identity.signalingUrl != worker.url || identity.accessPasscode != worker.passcode
                        val preset = QUALITY_PRESETS[selectedPresetIdx]
                        configStore.updateSettings(
                            signalingUrl = worker.url,
                            accessPasscode = worker.passcode,
                            deviceName = deviceName,
                            maxSize = preset.maxSize,
                            bitrate = preset.bitrate,
                            maxFps = preset.maxFps,
                            notificationSyncEnabled = notifSync
                        )
                        activationManager.setPreferredMode(preferredBackend)
                        configStore.setPreferredBackend(preferredBackend)
                        onSaved(configStore.loadOrCreateIdentity(), notifSync)
                        worker.hint = if (changed) {
                            if (isEn) "Saved. Open the pairing QR on Home and rescan from controller."
                            else "已保存。请回主页打开配对码，用主控端重新扫码。"
                        } else {
                            if (isEn) "Settings saved" else "设置已保存"
                        }
                        Toast.makeText(context, worker.hint, Toast.LENGTH_LONG).show()
                    }
                },
                enabled = !worker.checking,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text(
                    if (saving && worker.checking) tr("验证中…", "Verifying…") else tr("验证并保存设置", "Verify & Save"),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (saving && statusTip.isNotEmpty()) {
                Text(statusTip, fontSize = 13.sp, color = if (worker.error == null) AccentGreen else AccentRed)
            }

            if (embedded) {
                Spacer(Modifier.height(92.dp))
            }

            Text(
                text = "PocketLink v${BuildConfig.VERSION_NAME} · scrcpy v${BuildConfig.SCRCPY_VERSION}",
                fontSize = 11.sp,
                color = TextSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                textAlign = TextAlign.Center
            )
        }
    }

    if (showAutoUnlockSheet) {
        AutoUnlockSettingsSheet(
            vault = autoUnlockVault,
            onDismiss = { showAutoUnlockSheet = false }
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text(tr("重置配对密钥？", "Reset Pairing Key?")) },
            text = { Text(tr("重置后已配对的主控端将立刻无法连接，需重新扫码。", "Existing paired controllers will disconnect immediately and need to rescan.")) },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    onResetPairing()
                    Toast.makeText(
                        context,
                        if (isEn) "Pairing key reset. Rescan from controller." else "配对密钥已重置，请让主控端重新扫码",
                        Toast.LENGTH_LONG
                    ).show()
                }) {
                    Text(tr("确认重置", "Reset"), color = AccentRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text(tr("取消", "Cancel")) }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutoUnlockSettingsSheet(
    vault: AutoUnlockVault,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val status by vault.status.collectAsState()
    var showPinDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(tr("自动解锁", "Auto-Unlock"), fontSize = 22.sp, fontWeight = FontWeight.Bold)

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tr("自动解锁", "Auto-Unlock"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (status.ready) tr("已就绪 · 锁屏时由主控端生物识别触发", "Ready · Triggered by controller biometrics when locked")
                                else tr("开启后可远程解锁锁屏手机", "Enable to unlock remotely when locked"),
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = status.enabled,
                            onCheckedChange = { wantEnable ->
                                if (wantEnable && !status.hasPin) {
                                    showPinDialog = true
                                } else {
                                    vault.setEnabled(wantEnable)
                                }
                            }
                        )
                    }

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(1.dp)
                            .background(BorderColor.copy(alpha = 0.6f))
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(tr("解锁时熄灭本机屏幕", "Stealth Screen-Off Unlock"), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = tr("熄灭物理背光后再自动输入，旁人看不到按键痕迹；若部分系统不支持可关闭恢复常规亮屏解锁",
                                    "Turns off physical display during unlock so PIN taps aren't visible; turn off if unsupported by your ROM."),
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = status.stealthScreenOff,
                            onCheckedChange = { vault.setStealthScreenOff(it) }
                        )
                    }

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(1.dp)
                            .background(BorderColor.copy(alpha = 0.6f))
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showPinDialog = true }
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (status.hasPin) tr("更新锁屏密码", "Update Lock PIN") else tr("设置锁屏密码", "Set Lock PIN"),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = TextSecondary)
                    }
                }
            }

            Text(
                text = tr("锁屏密码仅通过 Android Keystore 加密保存在这台安卓手机本地，永远不会上传服务器，也不会发给任何主控端。",
                    "Your lock PIN is encrypted locally in Android Keystore—never uploaded to servers or sent to any controller."),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = TextSecondary
            )

            Surface(
                color = AccentGreen.copy(alpha = 0.10f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = AccentGreen, modifier = Modifier.size(16.dp))
                    Text(
                        text = "安全约束：仅在本机处于锁屏且主控端通过生物识别（面容 / 指纹）验证后触发；解锁前校验系统锁屏窗口（避开 SIM 锁、防误触及支付页），每次连接最多尝试一次，失败自动停止避免锁机。",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = TextPrimary
                    )
                }
            }

            if (status.hasPin) {
                OutlinedButton(
                    onClick = { showClearConfirm = true },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("清除已保存的锁屏密码", color = AccentRed)
                }
            }
        }
    }

    if (showPinDialog) {
        var pinInput by remember { mutableStateOf("") }
        var confirmInput by remember { mutableStateOf("") }
        var alphanumericMode by remember { mutableStateOf(false) }
        var errorText by remember { mutableStateOf<String?>(null) }
        val kbType = if (alphanumericMode) KeyboardType.Password else KeyboardType.NumberPassword

        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text(if (status.hasPin) "更新锁屏密码" else "设置锁屏密码") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "输入你在这台安卓手机上设置的数字 PIN 或锁屏密码（4 至 16 位）。",
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = {
                            pinInput = it.take(AutoUnlockPinValidator.MAX_LENGTH)
                            errorText = null
                        },
                        label = { Text("锁屏密码") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = kbType),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirmInput,
                        onValueChange = {
                            confirmInput = it.take(AutoUnlockPinValidator.MAX_LENGTH)
                            errorText = null
                        },
                        label = { Text("再次输入确认") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = kbType),
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = { alphanumericMode = !alphanumericMode },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(if (alphanumericMode) "切换纯数字键盘" else "密码含字母？切换混合键盘", fontSize = 12.sp)
                    }
                    if (errorText != null) {
                        Text(errorText.orEmpty(), fontSize = 12.sp, color = AccentRed)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val invalid = AutoUnlockPinValidator.validate(pinInput)
                    when {
                        invalid != null -> errorText = invalid
                        pinInput != confirmInput -> errorText = "两次输入的密码不一致"
                        else -> {
                            val ok = vault.savePin(pinInput.toCharArray())
                            pinInput = ""
                            confirmInput = ""
                            if (ok) {
                                showPinDialog = false
                                Toast.makeText(context, "锁屏密码已加密保存，自动解锁已就绪", Toast.LENGTH_SHORT).show()
                            } else {
                                errorText = "本机密钥库加密保存失败，请重试"
                            }
                        }
                    }
                }) {
                    Text("加密保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPinDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清除锁屏密码？") },
            text = { Text("清除后将关闭自动解锁，主控端连接锁屏设备时不再自动解锁。") },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    vault.clearPin()
                    Toast.makeText(context, "已清除锁屏密码", Toast.LENGTH_SHORT).show()
                }) {
                    Text("确认清除", color = AccentRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            }
        )
    }
}
