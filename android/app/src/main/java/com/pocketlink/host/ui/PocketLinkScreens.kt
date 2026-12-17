package com.pocketlink.host.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pocketlink.host.BuildConfig
import com.pocketlink.host.activation.ActivationManager
import com.pocketlink.host.crypto.HostConfigStore
import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.service.HostServiceController
import kotlinx.coroutines.launch

private val PocketLinkColors = darkColorScheme(
    primary = Color(0xFF38BDF8),
    secondary = Color(0xFF818CF8),
    background = Color(0xFF0B1120),
    surface = Color(0xFF131C31),
    surfaceVariant = Color(0xFF1E293B),
    onPrimary = Color(0xFF082F49),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PocketLinkRootScreen(
    configStore: HostConfigStore,
    activationManager: ActivationManager,
    onRequestNotificationPermission: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var identity by remember { mutableStateOf(configStore.loadOrCreateIdentity()) }
    val serviceState by HostServiceController.state.collectAsState()
    val rootContext = LocalContext.current

    MaterialTheme(colorScheme = PocketLinkColors) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("PocketLink 被控端", fontWeight = FontWeight.Bold)
                            Text(
                                "scrcpy v${BuildConfig.SCRCPY_VERSION} · 免同意零转码远控",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Default.Home, contentDescription = "主控台") },
                        label = { Text("主控台") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.Default.Build, contentDescription = "激活与澎湃体检") },
                        label = { Text("激活/体检") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Default.Settings, contentDescription = "设置") },
                        label = { Text("设置") }
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (selectedTab) {
                    0 -> HomeTab(
                        identity = identity,
                        serviceState = serviceState,
                        activationManager = activationManager,
                        onResetPairing = {
                            identity = configStore.resetPairingSecret()
                            HostServiceController.reload(rootContext)
                        },
                        onGoActivation = { selectedTab = 1 },
                        onGoSettings = { selectedTab = 2 }
                    )
                    1 -> ActivationAndHyperOsTab(
                        configStore = configStore,
                        activationManager = activationManager,
                        onRequestNotificationPermission = onRequestNotificationPermission
                    )
                    2 -> SettingsTab(
                        configStore = configStore,
                        identity = identity,
                        onSaved = { updated ->
                            identity = updated
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeTab(
    identity: com.pocketlink.host.crypto.HostIdentity,
    serviceState: com.pocketlink.host.service.HostServiceState,
    activationManager: ActivationManager,
    onResetPairing: () -> Unit,
    onGoActivation: () -> Unit,
    onGoSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activationReady by remember { mutableStateOf<Boolean?>(null) }
    var activeBackendName by remember { mutableStateOf("检查中…") }
    var showResetConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val backend = activationManager.resolveReadyBackend()
        activationReady = backend != null
        activeBackendName = backend?.displayName ?: "未激活"
    }

    val pairingUri = remember(identity) {
        if (identity.signalingUrl.isBlank()) "" else PairCrypto.buildPairingUri(identity)
    }
    val qrBitmap = remember(pairingUri) { QrCodeBitmap.generate(pairingUri, 640) }
    val derivedRoomId = remember(identity) {
        PairCrypto.derivePairKeys(identity.pairSecretB64Url, identity.deviceId).roomId
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Status & Service Toggle Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val dotColor = when {
                        serviceState.streamingActive -> Color(0xFF22C55E)
                        serviceState.signalingConnected -> Color(0xFF38BDF8)
                        else -> Color(0xFF64748B)
                    }
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = when {
                            serviceState.streamingActive -> "iPhone 正在远控中"
                            serviceState.signalingConnected -> "在线待机（随时响应唤醒）"
                            else -> "待机服务未运行"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Text(
                    text = "信令状态：${serviceState.signalingStatus}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8)
                )
                Text(
                    text = "激活引擎：$activeBackendName · 房间 ${derivedRoomId.take(8)}…",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8)
                )

                if (serviceState.streamingActive) {
                    val st = serviceState.liveStats
                    Text(
                        text = "实时流：${st.width}×${st.height} · ${st.fps} fps · ${st.kbps} kbps · 丢帧 ${st.droppedFrames} · ${if (st.turnEnabled) "TURN就绪" else "仅STUN"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF38BDF8)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            if (serviceState.serviceRunning) {
                                HostServiceController.stop(context)
                            } else if (identity.signalingUrl.isBlank()) {
                                onGoSettings()
                            } else {
                                HostServiceController.start(context)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (serviceState.serviceRunning) Color(0xFFEF4444) else MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Text(
                            if (serviceState.serviceRunning) "停止常驻服务"
                            else if (identity.signalingUrl.isBlank()) "先填信令地址"
                            else "启动待机服务"
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val backend = activationManager.resolveReadyBackend()
                                activationReady = backend != null
                                activeBackendName = backend?.displayName ?: "未激活"
                            }
                        }
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新", modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重检")
                    }
                }

                if (activationReady == false) {
                    OutlinedButton(
                        onClick = onGoActivation,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFF59E0B))
                        Spacer(Modifier.width(8.dp))
                        Text("尚未激活免弹窗抓屏，点此完成无线调试或 Shizuku 激活")
                    }
                }
            }
        }

        // QR Code Pairing Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("iPhone 面对面扫码配对", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (qrBitmap != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White)
                            .padding(12.dp)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "PocketLink Pairing QR Code",
                            modifier = Modifier.size(220.dp)
                        )
                    }
                    Text(
                        text = "设备名：${identity.deviceName} · 端到端密钥仅存于本机与扫码后的 iPhone",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8)
                    )
                    TextButton(onClick = { showResetConfirm = true }) {
                        Text("重置配对密钥（立即吊销旧 iPhone）", color = Color(0xFFF87171))
                    }
                } else {
                    Text(
                        text = "请先在「设置」中填写你的 Cloudflare Workers 信令服地址（如 https://pocketlink.xxx.workers.dev），随后此处会自动生成配对二维码。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFF59E0B)
                    )
                    Button(onClick = onGoSettings) {
                        Text("前往填写信令地址")
                    }
                }
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("重置端到端配对密钥？") },
            text = { Text("重置后已配对的 iPhone 将立刻无法连接，需要重新扫码配对。") },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    onResetPairing()
                }) {
                    Text("确认重置", color = Color(0xFFEF4444))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ActivationAndHyperOsTab(
    configStore: HostConfigStore,
    activationManager: ActivationManager,
    onRequestNotificationPermission: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val discoveredPort by activationManager.wirelessAdb.discoveredPairingPort.collectAsState()
    val pairingStatus by activationManager.wirelessAdb.lastPairingResult.collectAsState()
    val preferredMode by activationManager.preferredMode.collectAsState()

    var checklist by remember { mutableStateOf(activationManager.inspectChecklist()) }
    var manualPort by remember { mutableStateOf("") }
    var pairingCode by remember { mutableStateOf("") }
    var adbTestMessage by remember { mutableStateOf("") }

    LaunchedEffect(discoveredPort) {
        if (discoveredPort != null) {
            manualPort = discoveredPort.toString()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Backend preference selector
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("激活模式偏好", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("auto" to "自动优先", "shizuku" to "Shizuku", "wireless_adb" to "内置无线调试").forEach { (id, label) ->
                        FilterChip(
                            selected = preferredMode == id,
                            onClick = {
                                activationManager.setPreferredMode(id)
                                configStore.setPreferredBackend(id)
                            },
                            label = { Text(label) }
                        )
                    }
                }
                Text(
                    "提示：Shizuku 激活后在 Wi-Fi 与 5G 间切换不断权；内置无线调试免装第三方 App，适合日常 Wi-Fi 环境。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8)
                )
            }
        }

        // Card 1: Shizuku One-Tap Activation
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("方式 A：Shizuku 一键激活（推荐跨 5G/Wi-Fi）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    text = when {
                        checklist.shizukuRunning && checklist.shizukuGranted -> "状态：Shizuku 已运行且已授权，随时可免弹窗启动 scrcpy v5.1"
                        checklist.shizukuRunning -> "状态：检测到 Shizuku 正在运行，点击下方一键授权"
                        else -> "状态：未检测到运行中的 Shizuku 服务（可先在 Shizuku App 内通过无线调试启动）"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (checklist.shizukuGranted) Color(0xFF22C55E) else Color(0xFF94A3B8)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            activationManager.shizuku.requestPermission()
                            checklist = activationManager.inspectChecklist()
                        },
                        enabled = checklist.shizukuRunning && !checklist.shizukuGranted
                    ) {
                        Text(if (checklist.shizukuGranted) "已授权" else "一键授权 Shizuku")
                    }
                    OutlinedButton(onClick = { checklist = activationManager.inspectChecklist() }) {
                        Text("刷新状态")
                    }
                }
            }
        }

        // Card 2: Built-in Android 11+ Wireless Debugging 6-Digit Pairing
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("方式 B：内置 Android 11+ 无线调试自配对（6 位配对码）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "1. 点「开始监听配对端口」→ 2. 点「打开开发者选项」开启无线调试并点击「使用配对码配对设备」→ 3. 直接在顶部通知栏输入 6 位配对码，或回到此处填写。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { activationManager.wirelessAdb.startPairingDiscovery() }) {
                        Text("开始监听配对端口")
                    }
                    OutlinedButton(onClick = { activationManager.openDeveloperOptions() }) {
                        Text("打开开发者选项")
                    }
                }
                if (pairingStatus.isNotEmpty()) {
                    Text(pairingStatus, style = MaterialTheme.typography.bodySmall, color = Color(0xFF38BDF8))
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
                        value = pairingCode,
                        onValueChange = { pairingCode = it.filter(Char::isDigit).take(6) },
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
                                adbTestMessage = "请输入有效端口号"
                            } else {
                                scope.launch {
                                    val res = activationManager.wirelessAdb.pairWithCode(port, pairingCode)
                                    adbTestMessage = if (res.isSuccess) "配对成功！" else "失败：${res.exceptionOrNull()?.message}"
                                }
                            }
                        },
                        enabled = manualPort.isNotBlank() && pairingCode.length == 6
                    ) {
                        Text("执行 SPAKE2 配对")
                    }
                    OutlinedButton(onClick = {
                        scope.launch {
                            val ok = activationManager.wirelessAdb.connectTls()
                            adbTestMessage = if (ok) "无线调试 TLS 连接测试通过！" else "连接失败：请确认已开启无线调试"
                        }
                    }) {
                        Text("测试连接")
                    }
                }
                if (adbTestMessage.isNotEmpty()) {
                    Text(adbTestMessage, style = MaterialTheme.typography.bodySmall, color = Color(0xFF38BDF8))
                }
            }
        }

        // Card 3: Xiaomi HyperOS 4-Step Checklist
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("小米澎湃 OS / Android 权限与保活体检", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                ChecklistItem(
                    ok = checklist.developerOptionsEnabled,
                    title = "1. 开发者选项 + 无线调试 + USB 调试（安全设置）",
                    desc = "小米澎湃 OS 必须开启「USB 调试（安全设置）」，否则能看画面但无法注入触控与按键！",
                    actionLabel = "去设置",
                    onAction = { activationManager.openDeveloperOptions() }
                )
                ChecklistItem(
                    ok = checklist.batteryOptimizationIgnored,
                    title = "2. 电池省电策略设为「无限制」+ 允许后台自启动",
                    desc = "防止息屏后澎湃 OS 冻住待机 WebSocket，保证 iPhone 随时唤醒 K90。",
                    actionLabel = "省电无限制",
                    onAction = { activationManager.openBatteryOptimizationSettings() }
                )
                OutlinedButton(
                    onClick = { activationManager.openHyperOsAutoStartSettings() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("直达小米「自启动管理」开启 PocketLink")
                }
                ChecklistItem(
                    ok = checklist.notificationPermissionGranted,
                    title = "3. 通知权限（用于前台保活与 6 位码通知栏直填）",
                    desc = "允许前台服务常驻通知与无线调试配对快捷回复。",
                    actionLabel = "授权",
                    onAction = onRequestNotificationPermission
                )
                ChecklistItem(
                    ok = checklist.notificationListenerEnabled,
                    title = "4. 通知使用权（可选：轻量通知同步）",
                    desc = "仅在你想把微信/短信通知同步到 iPhone 抽屉时开启，关闭不影响远控。",
                    actionLabel = "去开启",
                    onAction = { activationManager.openNotificationListenerSettings() }
                )
                TextButton(
                    onClick = { checklist = activationManager.inspectChecklist() },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("重新体检")
                }
            }
        }
    }
}

@Composable
private fun ChecklistItem(
    ok: Boolean,
    title: String,
    desc: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (ok) Color(0xFF22C55E) else Color(0xFFF59E0B),
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = Color(0xFF94A3B8))
        }
        TextButton(onClick = onAction) {
            Text(actionLabel)
        }
    }
}

@Composable
private fun SettingsTab(
    configStore: HostConfigStore,
    identity: com.pocketlink.host.crypto.HostIdentity,
    onSaved: (com.pocketlink.host.crypto.HostIdentity) -> Unit
) {
    val context = LocalContext.current
    var signalingUrl by remember(identity) { mutableStateOf(identity.signalingUrl) }
    var accessPasscode by remember(identity) { mutableStateOf(identity.accessPasscode) }
    var deviceName by remember(identity) { mutableStateOf(identity.deviceName) }
    var maxSize by remember { mutableIntStateOf(configStore.getVideoMaxSize()) }
    var bitrateMbps by remember { mutableIntStateOf(configStore.getVideoBitrate() / 1_000_000) }
    var maxFps by remember { mutableIntStateOf(configStore.getVideoMaxFps()) }
    var notifSync by remember { mutableStateOf(configStore.isNotificationSyncEnabled()) }
    var savedBanner by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Cloudflare Workers 信令配置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = signalingUrl,
                    onValueChange = { signalingUrl = it },
                    label = { Text("Worker 信令基址 (HTTPS)") },
                    placeholder = { Text("https://pocketlink.yourname.workers.dev") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = accessPasscode,
                    onValueChange = { accessPasscode = it },
                    label = { Text("ACCESS_PASSCODE（可选，与 Worker 环境变量一致）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = { Text("设备名称（展示在 iPhone 端）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Device ID: ${identity.deviceId}",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF94A3B8)
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("默认视频流预设（零转码 H.264）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                Text("最大长边分辨率", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(720, 1080, 1440).forEach { v ->
                        FilterChip(selected = maxSize == v, onClick = { maxSize = v }, label = { Text("${v}p") })
                    }
                }

                Text("目标码率", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(2, 4, 6, 8).forEach { mbps ->
                        FilterChip(selected = bitrateMbps == mbps, onClick = { bitrateMbps = mbps }, label = { Text("${mbps} Mbps") })
                    }
                }

                Text("帧率上限", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30, 60).forEach { fps ->
                        FilterChip(selected = maxFps == fps, onClick = { maxFps = fps }, label = { Text("${fps} fps") })
                    }
                }

                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("启用轻量通知同步（可选）", style = MaterialTheme.typography.bodyMedium)
                        Text("连接时推送新通知并同步最近 20 条记录", style = MaterialTheme.typography.bodySmall, color = Color(0xFF94A3B8))
                    }
                    Switch(checked = notifSync, onCheckedChange = { notifSync = it })
                }
            }
        }

        Button(
            onClick = {
                configStore.updateSettings(
                    signalingUrl = signalingUrl,
                    accessPasscode = accessPasscode,
                    deviceName = deviceName,
                    maxSize = maxSize,
                    bitrate = bitrateMbps * 1_000_000,
                    maxFps = maxFps,
                    notificationSyncEnabled = notifSync
                )
                val updated = configStore.loadOrCreateIdentity()
                onSaved(updated)
                HostServiceController.reload(context)
                savedBanner = "配置已保存，二维码与信令连接已刷新！"
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("保存配置并刷新二维码")
        }

        if (savedBanner.isNotEmpty()) {
            Text(savedBanner, color = Color(0xFF22C55E), style = MaterialTheme.typography.bodySmall)
        }
    }
}
