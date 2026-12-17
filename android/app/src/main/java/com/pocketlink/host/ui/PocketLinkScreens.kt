package com.pocketlink.host.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pocketlink.host.BuildConfig
import com.pocketlink.host.activation.ActivationManager
import com.pocketlink.host.activation.HyperOsChecklistState
import com.pocketlink.host.crypto.HostConfigStore
import com.pocketlink.host.crypto.HostIdentity
import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.rtc.SignalingHealthChecker
import com.pocketlink.host.service.HostServiceController
import com.pocketlink.host.service.HostServiceState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val CanvasBg = Color(0xFFF6F7FB)
private val HeroCardBg = Color(0xFF141824)
private val CardBg = Color(0xFFFFFFFF)
private val SubtleRowBg = Color(0xFFEDF0F5)
private val TextPrimary = Color(0xFF111827)
private val TextSecondary = Color(0xFF6B7280)
private val AccentBlue = Color(0xFF0EA5E9)
private val AccentGreen = Color(0xFF16A34A)
private val AccentRed = Color(0xFFEF4444)
private val AccentAmber = Color(0xFFD97706)

private val PocketLinkLightScheme = lightColorScheme(
    primary = HeroCardBg,
    onPrimary = Color.White,
    secondary = AccentBlue,
    background = CanvasBg,
    surface = CardBg,
    surfaceVariant = SubtleRowBg,
    onBackground = TextPrimary,
    onSurface = TextPrimary
)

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
    onRequestNotificationPermission: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var identity by remember { mutableStateOf(configStore.loadOrCreateIdentity()) }
    var route by remember {
        mutableStateOf(
            if (configStore.isOnboardingCompleted() && identity.signalingUrl.isNotBlank()) {
                RootRoute.HOME
            } else {
                RootRoute.ONBOARDING
            }
        )
    }
    var checklist by remember { mutableStateOf(activationManager.inspectChecklist()) }
    var activationReady by remember { mutableStateOf(false) }
    var activeBackendName by remember { mutableStateOf("未激活") }
    var notifSyncEnabled by remember { mutableStateOf(configStore.isNotificationSyncEnabled()) }
    val serviceState by HostServiceController.state.collectAsState()

    fun refreshDeviceStatus() {
        checklist = activationManager.inspectChecklist()
        scope.launch {
            val backend = activationManager.resolveReadyBackend()
            activationReady = backend != null
            activeBackendName = backend?.displayName ?: "未激活"
        }
    }

    LaunchedEffect(Unit) {
        refreshDeviceStatus()
    }

    // Auto-recheck permissions & activation whenever returning from Android System Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshDeviceStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    MaterialTheme(colorScheme = PocketLinkLightScheme) {
        when (route) {
            RootRoute.ONBOARDING -> OnboardingWizardScreen(
                configStore = configStore,
                activationManager = activationManager,
                identity = identity,
                checklist = checklist,
                activationReady = activationReady,
                activeBackendName = activeBackendName,
                onIdentityUpdated = { updated ->
                    identity = updated
                },
                onRequestNotificationPermission = onRequestNotificationPermission,
                onRefreshStatus = { refreshDeviceStatus() },
                onFinish = {
                    configStore.setOnboardingCompleted(true)
                    if (identity.signalingUrl.isNotBlank() && !serviceState.serviceRunning) {
                        HostServiceController.start(context)
                    }
                    route = RootRoute.HOME
                }
            )

            RootRoute.HOME -> MinimalHomeScreen(
                identity = identity,
                serviceState = serviceState,
                checklist = checklist,
                activationReady = activationReady,
                activeBackendName = activeBackendName,
                notifSyncEnabled = notifSyncEnabled,
                onToggleService = {
                    if (serviceState.serviceRunning) {
                        HostServiceController.stop(context)
                    } else if (identity.signalingUrl.isBlank()) {
                        route = RootRoute.ONBOARDING
                    } else {
                        HostServiceController.start(context)
                    }
                },
                onOpenSettings = { route = RootRoute.SETTINGS },
                onOpenWizard = { route = RootRoute.ONBOARDING },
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
                }
            )

            RootRoute.SETTINGS -> SettingsPageScreen(
                configStore = configStore,
                activationManager = activationManager,
                identity = identity,
                notifSyncEnabled = notifSyncEnabled,
                onBack = { route = RootRoute.HOME },
                onSaved = { updated, newNotif ->
                    identity = updated
                    notifSyncEnabled = newNotif
                    HostServiceController.reload(context)
                },
                onResetPairing = {
                    identity = configStore.resetPairingSecret()
                    HostServiceController.reload(context)
                },
                onReopenWizard = { route = RootRoute.ONBOARDING }
            )
        }
    }
}

// ============================================================================
// 1. Minimal Modern Home Dashboard (Hero Status Card + 3 Clean Rows)
// ============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MinimalHomeScreen(
    identity: HostIdentity,
    serviceState: HostServiceState,
    checklist: HyperOsChecklistState,
    activationReady: Boolean,
    activeBackendName: String,
    notifSyncEnabled: Boolean,
    onToggleService: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWizard: () -> Unit,
    onToggleNotifSync: (Boolean) -> Unit,
    onResetPairing: () -> Unit
) {
    var showQrSheet by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableLongStateOf(0L) }

    LaunchedEffect(serviceState.streamingActive, serviceState.streamingStartedAtMs) {
        if (!serviceState.streamingActive || serviceState.streamingStartedAtMs <= 0L) {
            elapsedSec = 0L
            return@LaunchedEffect
        }
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - serviceState.streamingStartedAtMs) / 1000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    Scaffold(
        containerColor = CanvasBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CanvasBg),
                title = {
                    Text(
                        text = "PocketLink",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                },
                actions = {
                    Surface(
                        onClick = onOpenSettings,
                        shape = CircleShape,
                        color = SubtleRowBg,
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "设置",
                                tint = TextPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Hero Dark Status Card
            Surface(
                color = HeroCardBg,
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Status Pill
                    val (dotColor, pillBg, pillText) = when {
                        serviceState.streamingActive -> Triple(
                            AccentRed,
                            Color(0x33EF4444),
                            "Live · ${formatDuration(elapsedSec)}"
                        )
                        serviceState.signalingConnected -> Triple(
                            Color(0xFF22C55E),
                            Color(0x2E22C55E),
                            "已在线 · 低功耗待机"
                        )
                        serviceState.serviceRunning -> Triple(
                            Color(0xFFF59E0B),
                            Color(0x2EF59E0B),
                            serviceState.signalingStatus
                        )
                        else -> Triple(
                            Color(0xFF94A3B8),
                            Color(0x2694A3B8),
                            "待机未开启"
                        )
                    }

                    Surface(
                        color = pillBg,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Text(
                                text = pillText,
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    val heroTitle = when {
                        serviceState.streamingActive -> "iPhone 正在控制中"
                        serviceState.signalingConnected -> "已就绪，等待连接"
                        serviceState.serviceRunning -> "正在连接信令服务"
                        else -> "一键开启远程待命"
                    }
                    Text(
                        text = heroTitle,
                        color = Color.White,
                        fontSize = 28.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.Bold
                    )

                    if (serviceState.streamingActive) {
                        val st = serviceState.liveStats
                        val streamSummary = if (st.width > 0) {
                            "${st.width}×${st.height} · ${st.fps} fps · ${st.kbps} kbps"
                        } else {
                            "端到端加密画面传输中"
                        }
                        Text(
                            text = streamSummary,
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp
                        )
                    } else if (!activationReady) {
                        Text(
                            text = "还未完成免弹窗权限激活，请先点下方「权限与引导」",
                            color = Color(0xFFFBBF24),
                            fontSize = 13.sp
                        )
                    }

                    Button(
                        onClick = onToggleService,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = HeroCardBg
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        Text(
                            text = when {
                                serviceState.streamingActive -> "停止控制"
                                serviceState.serviceRunning -> "停止待机"
                                else -> "开启远控待机"
                            },
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Row 1: iPhone Pairing & QR Code
            MinimalMenuRow(
                icon = Icons.Default.QrCode2,
                overline = "IPHONE 配对",
                title = identity.deviceName,
                subtitle = when {
                    serviceState.streamingActive -> "iPhone 正在远控中"
                    serviceState.clientOnline -> "iPhone 已在线 · 点此查看二维码"
                    else -> "点此展示面对面扫码二维码"
                },
                statusDotColor = when {
                    serviceState.streamingActive -> AccentRed
                    serviceState.clientOnline -> AccentGreen
                    else -> null
                },
                onClick = { showQrSheet = true }
            )

            // Row 2: Activation & Guided Setup
            MinimalMenuRow(
                icon = Icons.Default.VerifiedUser,
                overline = "免弹窗权限与保活",
                title = if (activationReady) "$activeBackendName 已就绪" else "需要完成初始权限引导",
                subtitle = if (checklist.batteryOptimizationIgnored) {
                    "已开启省电无限制 · 点此随时复查"
                } else {
                    "建议完成 4 步向导，确保息屏随时可唤醒"
                },
                statusDotColor = if (activationReady) AccentGreen else AccentAmber,
                onClick = onOpenWizard
            )

            // Row 3: Lightweight Optional Notification Sync
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0xFFE9ECF2)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(SubtleRowBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Notifications,
                            contentDescription = null,
                            tint = TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("轻量通知同步", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                        Text(
                            text = if (notifSyncEnabled && checklist.notificationListenerEnabled) {
                                "已开启 · 连接时同步最近 20 条通知"
                            } else if (notifSyncEnabled) {
                                "需在系统授予通知使用权"
                            } else {
                                "可选开关 · 关闭不影响远控"
                            },
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                    Switch(
                        checked = notifSyncEnabled,
                        onCheckedChange = onToggleNotifSync
                    )
                }
            }

            // Subtle Battery Care Tip Row
            Surface(
                color = SubtleRowBg,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.BatteryChargingFull,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "长期插电放在桌面？",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextPrimary
                        )
                        Text(
                            text = "建议在手机「电池保护」中开启 80% 充电上限以延长电池寿命",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                }
            }
        }
    }

    if (showQrSheet) {
        PairingQrBottomSheet(
            identity = identity,
            onDismiss = { showQrSheet = false },
            onResetPairing = onResetPairing
        )
    }
}

@Composable
private fun MinimalMenuRow(
    icon: ImageVector,
    overline: String,
    title: String,
    subtitle: String,
    statusDotColor: Color?,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = CardBg,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, Color(0xFFE9ECF2)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(SubtleRowBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = TextPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = overline,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextSecondary,
                    letterSpacing = 0.6.sp
                )
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (statusDotColor != null) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(statusDotColor)
                        )
                    }
                    Text(
                        text = subtitle,
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = TextSecondary
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PairingQrBottomSheet(
    identity: HostIdentity,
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
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("iPhone 面对面扫码配对", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Text(
                text = "打开 iPhone 端 PocketLink，点击右上角扫码图标对准下方二维码即可直连。",
                fontSize = 13.sp,
                color = TextSecondary,
                textAlign = TextAlign.Center
            )

            if (qrBitmap != null) {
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
                        Text(if (copiedHint) "已复制链接" else "复制配对链接")
                    }
                    TextButton(onClick = { showResetConfirm = true }) {
                        Text("重置密钥", color = AccentRed)
                    }
                }
            } else {
                Text("尚未填写信令服地址，请先在设置中完成配置。", color = AccentAmber, fontSize = 13.sp)
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("重置配对密钥？") },
            text = { Text("重置后已配对的 iPhone 会立刻断开，需要重新扫码才能连接。") },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    onResetPairing()
                }) {
                    Text("确认重置", color = AccentRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("取消") }
            }
        )
    }
}

// ============================================================================
// 2. Step-by-Step Guided Onboarding Wizard (Beginner-Friendly 4 Steps)
// ============================================================================

@Composable
private fun OnboardingWizardScreen(
    configStore: HostConfigStore,
    activationManager: ActivationManager,
    identity: HostIdentity,
    checklist: HyperOsChecklistState,
    activationReady: Boolean,
    activeBackendName: String,
    onIdentityUpdated: (HostIdentity) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRefreshStatus: () -> Unit,
    onFinish: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var step by remember { mutableIntStateOf(if (identity.signalingUrl.isBlank()) 0 else 1) }

    // Step 1 state
    var urlInput by remember(identity) { mutableStateOf(identity.signalingUrl) }
    var passcodeInput by remember(identity) { mutableStateOf(identity.accessPasscode) }
    var showPasscodeField by remember { mutableStateOf(identity.accessPasscode.isNotEmpty()) }
    var testingHealth by remember { mutableStateOf(false) }
    var healthStatus by remember { mutableStateOf("") }
    var healthOk by remember { mutableStateOf(false) }

    // Step 2 state (Wireless ADB manual fallback)
    val discoveredPort by activationManager.wirelessAdb.discoveredPairingPort.collectAsState()
    val pairingStatus by activationManager.wirelessAdb.lastPairingResult.collectAsState()
    var showManualAdb by remember { mutableStateOf(false) }
    var manualPort by remember { mutableStateOf("") }
    var manualCode by remember { mutableStateOf("") }
    var adbStatusMsg by remember { mutableStateOf("") }

    LaunchedEffect(discoveredPort) {
        if (discoveredPort != null) {
            manualPort = discoveredPort.toString()
        }
    }

    Scaffold(
        containerColor = CanvasBg
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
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
                TextButton(onClick = onFinish) {
                    Text("直接进主页", color = TextSecondary)
                }
            }
            LinearProgressIndicator(
                progress = { (step + 1) / 4f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = HeroCardBg,
                trackColor = Color(0xFFE2E8F0)
            )

            Spacer(Modifier.height(22.dp))

            // Scrollable Step Content
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (step) {
                    // STEP 1: Signaling Server URL + Live Health Test
                    0 -> {
                        Text(
                            text = "连接你的免费中转信令",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "填入部署好的 Cloudflare Worker 地址，用来帮 iPhone 找到这台手机。所有视频和控制均走端到端加密，无需注册账号。",
                            fontSize = 14.sp,
                            color = TextSecondary,
                            lineHeight = 20.sp
                        )

                        Surface(
                            color = CardBg,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, Color(0xFFE9ECF2))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OutlinedTextField(
                                    value = urlInput,
                                    onValueChange = {
                                        urlInput = it
                                        healthOk = false
                                    },
                                    label = { Text("Worker 网址") },
                                    placeholder = { Text("https://pocketlink.xxx.workers.dev") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showPasscodeField = !showPasscodeField },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("设置了访问口令（可选）", fontSize = 13.sp, color = TextSecondary)
                                    Icon(
                                        imageVector = if (showPasscodeField) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = TextSecondary
                                    )
                                }

                                AnimatedVisibility(visible = showPasscodeField) {
                                    OutlinedTextField(
                                        value = passcodeInput,
                                        onValueChange = { passcodeInput = it },
                                        label = { Text("ACCESS_PASSCODE 口令") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                if (healthStatus.isNotEmpty()) {
                                    Text(
                                        text = healthStatus,
                                        fontSize = 13.sp,
                                        color = if (healthOk) AccentGreen else AccentRed
                                    )
                                }
                            }
                        }
                    }

                    // STEP 2: One-Tap Permission Activation (Wireless Debugging or Shizuku)
                    1 -> {
                        Text(
                            text = "开启免弹窗远控权限",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "只需激活一次，之后 iPhone 每次连进来都不用点录屏确认弹窗。下面两种方式任选其一：",
                            fontSize = 14.sp,
                            color = TextSecondary,
                            lineHeight = 20.sp
                        )

                        if (activationReady) {
                            Surface(
                                color = Color(0xFFDCFCE7),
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
                                        color = Color(0xFF166534),
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        }

                        // Option A: Built-in Wireless Debugging (No extra app needed)
                        Surface(
                            color = CardBg,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, Color(0xFFE9ECF2))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("方式一：系统无线调试（免装其他 App）", fontWeight = FontWeight.Bold, fontSize = 15.sp)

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
                                } else {
                                    Text(
                                        text = "1. 点下方按钮会自动开启通知栏监听并跳转到开发者选项\n2. 打开「无线调试」→ 点「使用配对码配对设备」\n3. 直接在顶部弹出的通知里输入 6 位配对码即可！",
                                        fontSize = 13.sp,
                                        color = TextSecondary,
                                        lineHeight = 19.sp
                                    )
                                    Surface(
                                        color = Color(0xFFFEF3C7),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "💡 小米澎湃 OS 必开项：在开发者选项里顺手打开「USB 调试（安全设置）」，否则能看画面但点不动屏幕。",
                                            fontSize = 12.sp,
                                            color = Color(0xFF92400E),
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            if (!checklist.notificationPermissionGranted) {
                                                onRequestNotificationPermission()
                                            }
                                            activationManager.wirelessAdb.startPairingDiscovery()
                                            activationManager.openDeveloperOptions()
                                        },
                                        shape = RoundedCornerShape(999.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("前往开启「无线调试」并自动配对")
                                    }
                                }

                                if (pairingStatus.isNotEmpty()) {
                                    Text(pairingStatus, fontSize = 12.sp, color = AccentBlue)
                                }

                                // Collapsible manual port + 6-digit code entry
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showManualAdb = !showManualAdb },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("没看到通知栏弹窗？点此手动输 6 位配对码", fontSize = 12.sp, color = TextSecondary)
                                    Icon(
                                        imageVector = if (showManualAdb) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = TextSecondary
                                    )
                                }

                                AnimatedVisibility(visible = showManualAdb) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(
                                                value = manualPort,
                                                onValueChange = { manualPort = it.filter(Char::isDigit) },
                                                label = { Text("端口") },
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
                                                        scope.launch {
                                                            val res = activationManager.wirelessAdb.pairWithCode(port, manualCode)
                                                            adbStatusMsg = if (res.isSuccess) "配对成功！" else "失败：${res.exceptionOrNull()?.message}"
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
                                            Text(adbStatusMsg, fontSize = 12.sp, color = AccentBlue)
                                        }
                                    }
                                }
                            }
                        }

                        // Option B: Shizuku One-Tap (Recommended for 5G/Wi-Fi switching)
                        Surface(
                            color = CardBg,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, Color(0xFFE9ECF2))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("方式二：Shizuku 一键授权（切 5G 不断权）", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text(
                                    text = when {
                                        checklist.shizukuGranted -> "Shizuku 已授权就绪"
                                        checklist.shizukuRunning -> "检测到 Shizuku 正在运行，点下方一键授权即可"
                                        else -> "如果你手机装了 Shizuku，先在 Shizuku 里启动，回到这里点一下就能授权。"
                                    },
                                    fontSize = 13.sp,
                                    color = if (checklist.shizukuGranted) AccentGreen else TextSecondary
                                )
                                OutlinedButton(
                                    onClick = {
                                        activationManager.shizuku.requestPermission()
                                        onRefreshStatus()
                                    },
                                    enabled = checklist.shizukuRunning && !checklist.shizukuGranted,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (checklist.shizukuGranted) "Shizuku 已授权" else "一键授权 Shizuku")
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
                            text = "防止锁屏后系统杀掉 PocketLink 后台，确保你在外面随时用 iPhone 一键唤醒这台手机。",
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
                            title = "2. 开启后台自启动（小米澎湃 OS）",
                            subtitle = "跳转小米自启动管理，打开 PocketLink 开关即可",
                            buttonText = "去开启",
                            onClick = { activationManager.openHyperOsAutoStartSettings() }
                        )

                        WizardActionCard(
                            done = checklist.notificationPermissionGranted,
                            title = "3. 允许常驻通知",
                            subtitle = "安卓系统要求后台保活服务显示一条常驻状态栏通知",
                            buttonText = if (checklist.notificationPermissionGranted) "已允许" else "去授权",
                            onClick = onRequestNotificationPermission
                        )
                    }

                    // STEP 4: Scan QR Code on iPhone
                    3 -> {
                        LaunchedEffect(Unit) {
                            if (identity.signalingUrl.isNotBlank()) {
                                HostServiceController.start(context)
                            }
                        }
                        val pairingUri = remember(identity) {
                            if (identity.signalingUrl.isBlank()) "" else PairCrypto.buildPairingUri(identity)
                        }
                        val qrBitmap = remember(pairingUri) { QrCodeBitmap.generate(pairingUri, 680) }

                        Text(
                            text = "最后一步：iPhone 扫码配对",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "打开 iPhone 上的 PocketLink，点击「扫码配对」对准下面二维码，配对完成即可直接操控。",
                            fontSize = 14.sp,
                            color = TextSecondary,
                            lineHeight = 20.sp
                        )

                        Surface(
                            color = CardBg,
                            shape = RoundedCornerShape(24.dp),
                            border = BorderStroke(1.dp, Color(0xFFE9ECF2)),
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
                                    Image(
                                        bitmap = qrBitmap.asImageBitmap(),
                                        contentDescription = "PocketLink Pairing QR",
                                        modifier = Modifier.size(220.dp)
                                    )
                                    Text(
                                        text = "已自动启动待机服务 · 扫完马上可连",
                                        fontSize = 12.sp,
                                        color = AccentGreen,
                                        fontWeight = FontWeight.Medium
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

            // Wizard Bottom Navigation Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (step > 0) {
                    OutlinedButton(
                        onClick = { step-- },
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
                                val cleanUrl = urlInput.trim().trimEnd('/')
                                if (cleanUrl.isBlank()) {
                                    healthStatus = "请先填写你的 Cloudflare Worker 网址"
                                    healthOk = false
                                    return@Button
                                }
                                testingHealth = true
                                healthStatus = "正在测试信令服连通性…"
                                scope.launch {
                                    val result = SignalingHealthChecker.check(cleanUrl)
                                    testingHealth = false
                                    result.onSuccess { info ->
                                        healthOk = true
                                        healthStatus = if (info.turnConfigured) {
                                            "✅ 连接成功！TURN 跨网中继已就绪"
                                        } else {
                                            "✅ 连接成功！（当前为直连/STUN 模式）"
                                        }
                                        configStore.updateSettings(
                                            signalingUrl = cleanUrl,
                                            accessPasscode = passcodeInput,
                                            deviceName = identity.deviceName,
                                            maxSize = configStore.getVideoMaxSize(),
                                            bitrate = configStore.getVideoBitrate(),
                                            maxFps = configStore.getVideoMaxFps(),
                                            notificationSyncEnabled = configStore.isNotificationSyncEnabled()
                                        )
                                        onIdentityUpdated(configStore.loadOrCreateIdentity())
                                        step = 1
                                    }.onFailure { err ->
                                        healthOk = false
                                        healthStatus = "连接失败：${err.message}"
                                    }
                                }
                            }
                            1 -> step = 2
                            2 -> step = 3
                            3 -> onFinish()
                        }
                    },
                    enabled = !testingHealth,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                ) {
                    if (testingHealth) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(
                            text = when (step) {
                                0 -> "测试连接并继续"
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
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, if (done) Color(0xFFBBF7D0) else Color(0xFFE9ECF2)),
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
// 3. Clean Settings Screen (Tucked Behind Top-Right Gear Button)
// ============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPageScreen(
    configStore: HostConfigStore,
    activationManager: ActivationManager,
    identity: HostIdentity,
    notifSyncEnabled: Boolean,
    onBack: () -> Unit,
    onSaved: (HostIdentity, Boolean) -> Unit,
    onResetPairing: () -> Unit,
    onReopenWizard: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var signalingUrl by remember(identity) { mutableStateOf(identity.signalingUrl) }
    var accessPasscode by remember(identity) { mutableStateOf(identity.accessPasscode) }
    var deviceName by remember(identity) { mutableStateOf(identity.deviceName) }
    var selectedPresetIdx by remember {
        val currentSize = configStore.getVideoMaxSize()
        val currentBitrate = configStore.getVideoBitrate()
        val idx = QUALITY_PRESETS.indexOfFirst { it.maxSize == currentSize && it.bitrate == currentBitrate }
        mutableIntStateOf(if (idx >= 0) idx else 1)
    }
    var preferredBackend by remember { mutableStateOf(configStore.getPreferredBackend()) }
    var notifSync by remember { mutableStateOf(notifSyncEnabled) }
    var statusTip by remember { mutableStateOf("") }
    var showResetConfirm by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = CanvasBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CanvasBg),
                title = { Text("设置", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.Close, contentDescription = "返回")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Section 1: Connection
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0xFFE9ECF2))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("连接与设备", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    OutlinedTextField(
                        value = signalingUrl,
                        onValueChange = { signalingUrl = it },
                        label = { Text("Cloudflare Worker 信令地址") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = accessPasscode,
                        onValueChange = { accessPasscode = it },
                        label = { Text("访问口令（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = deviceName,
                        onValueChange = { deviceName = it },
                        label = { Text("在 iPhone 上显示的设备名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                statusTip = "正在检测信令服…"
                                val res = SignalingHealthChecker.check(signalingUrl)
                                statusTip = res.fold(
                                    onSuccess = { info ->
                                        if (info.turnConfigured) "✅ 信令服正常 · TURN 已启用"
                                        else "✅ 信令服正常 · 仅 STUN"
                                    },
                                    onFailure = { err -> "检测失败：${err.message}" }
                                )
                            }
                        },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text("测试信令服连通性")
                    }
                }
            }

            // Section 2: Simple One-Tap Quality Preset
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0xFFE9ECF2))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("默认远控画质", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QUALITY_PRESETS.forEachIndexed { idx, preset ->
                            FilterChip(
                                selected = selectedPresetIdx == idx,
                                onClick = { selectedPresetIdx = idx },
                                label = { Text(preset.label) }
                            )
                        }
                    }
                    Text(
                        text = "当前参数：${QUALITY_PRESETS[selectedPresetIdx].summary}（iPhone 远控时也可随时切换）",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                }
            }

            // Section 3: Activation & Maintenance
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0xFFE9ECF2))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("激活方式与维护", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("auto" to "自动", "shizuku" to "Shizuku", "wireless_adb" to "无线调试").forEach { (id, label) ->
                            FilterChip(
                                selected = preferredBackend == id,
                                onClick = {
                                    preferredBackend = id
                                    activationManager.setPreferredMode(id)
                                    configStore.setPreferredBackend(id)
                                },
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
                            Text("轻量通知同步", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("连接时向 iPhone 同步通知历史", fontSize = 12.sp, color = TextSecondary)
                        }
                        Switch(checked = notifSync, onCheckedChange = { notifSync = it })
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = onReopenWizard,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("重新运行引导")
                        }
                        OutlinedButton(
                            onClick = { showResetConfirm = true },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("重置配对密钥", color = AccentRed)
                        }
                    }
                }
            }

            Button(
                onClick = {
                    val preset = QUALITY_PRESETS[selectedPresetIdx]
                    configStore.updateSettings(
                        signalingUrl = signalingUrl,
                        accessPasscode = accessPasscode,
                        deviceName = deviceName,
                        maxSize = preset.maxSize,
                        bitrate = preset.bitrate,
                        maxFps = preset.maxFps,
                        notificationSyncEnabled = notifSync
                    )
                    onSaved(configStore.loadOrCreateIdentity(), notifSync)
                    statusTip = "设置已保存！"
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text("保存设置", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }

            if (statusTip.isNotEmpty()) {
                Text(statusTip, fontSize = 13.sp, color = AccentBlue)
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

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("重置配对密钥？") },
            text = { Text("重置后旧 iPhone 将立刻无法连接，需重新扫码。") },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    onResetPairing()
                    statusTip = "配对密钥已重置，请让 iPhone 重新扫码"
                }) {
                    Text("确认重置", color = AccentRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("取消") }
            }
        )
    }
}

private fun formatDuration(totalSec: Long): String {
    val mins = totalSec / 60
    val secs = totalSec % 60
    return if (mins > 0) "%d:%02d".format(mins, secs) else "${secs} sec"
}
