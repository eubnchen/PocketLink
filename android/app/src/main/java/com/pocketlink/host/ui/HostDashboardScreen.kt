package com.pocketlink.host.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketlink.host.activation.HyperOsChecklistState
import com.pocketlink.host.controller.AppRoleMode
import com.pocketlink.host.controller.DeviceOrderManager
import com.pocketlink.host.controller.PairedRemoteDevice
import com.pocketlink.host.controller.PairedRemoteStore
import com.pocketlink.host.controller.RemotePresenceState
import com.pocketlink.host.crypto.HostIdentity
import com.pocketlink.host.service.DashboardSnapshot
import com.pocketlink.host.service.HostDashboard
import com.pocketlink.host.service.HostServiceState
import com.pocketlink.host.service.NotificationBridgeService
import com.pocketlink.host.service.NotificationRingBuffer
import com.pocketlink.host.service.SyncedNotificationItem
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

private val Leaf = Color(0xFF28E098)
private val Coral = Color(0xFFFF5264)
private val Amber = Color(0xFFFFAF38)
private val Mono = FontFamily.Monospace
private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
private val stampFormat = DateTimeFormatter.ofPattern("MM/dd HH:mm")

private enum class HostMainTab {
    DEVICES,
    NOTIFICATIONS,
    SETTINGS
}

internal enum class HostHeroTheme(
    val base: Color,
    val upper: Color,
    val rightWash: Color,
    val lowerBloom: Color
) {
    OCEAN(
        base = Color(0xE0162130),
        upper = Color(0xC2172436),
        rightWash = Color(0xA0A076AA),
        lowerBloom = Color(0xB846B8CC)
    ),
    AMETHYST(
        base = Color(0xE0211934),
        upper = Color(0xC22A1D46),
        rightWash = Color(0xA0DC6BA8),
        lowerBloom = Color(0xB87580EB)
    ),
    EMERALD(
        base = Color(0xE0142929),
        upper = Color(0xC2173330),
        rightWash = Color(0x9A56ADB8),
        lowerBloom = Color(0xB43DCC9E)
    ),
    AMBER(
        base = Color(0xE0301E20),
        upper = Color(0xC23D2424),
        rightWash = Color(0xA0E68066),
        lowerBloom = Color(0xB4F0AD4D)
    );

    companion object {
        fun forDevice(deviceId: String): HostHeroTheme {
            val all = entries
            val idx = (deviceId.hashCode() and 0x7fffffff) % all.size
            return all[idx]
        }

        fun forIndex(index: Int): HostHeroTheme {
            val all = entries
            val safe = ((index % all.size) + all.size) % all.size
            return all[safe]
        }
    }
}

internal enum class OpticalCardTone {
    HERO,
    BATTERY_HIGH,
    BATTERY_MID,
    BATTERY_LOW,
    BATTERY_SLATE,
    COBALT,
    OBSIDIAN_ICE
}

@Composable
internal fun HostDashboardScreen(
    identity: HostIdentity,
    serviceState: HostServiceState,
    checklist: HyperOsChecklistState,
    activationReady: Boolean,
    activeBackendName: String,
    notifSyncEnabled: Boolean,
    roleMode: AppRoleMode,
    onRoleModeChange: (AppRoleMode) -> Unit,
    remoteStore: PairedRemoteStore,
    presenceStates: Map<String, RemotePresenceState>,
    onConnectRemote: (PairedRemoteDevice) -> Unit,
    onScanAddRemote: () -> Unit,
    onPasteAddRemote: () -> Unit,
    onToggleService: () -> Unit,
    onOpenWizard: () -> Unit,
    onGrantListener: () -> Unit,
    onToggleNotifSync: (Boolean) -> Unit,
    onResetPairing: () -> Unit,
    settingsContent: @Composable () -> Unit
) {
    val isEn = LocalAppEnglish.current
    val night = LocalIsDarkTheme.current
    val snapshot by HostDashboard.state.collectAsStateWithLifecycle()
    val recentItems by NotificationRingBuffer.itemsFlow.collectAsStateWithLifecycle()
    val remoteDevices by remoteStore.devices.collectAsStateWithLifecycle()
    val defaultRemoteId by remoteStore.defaultDeviceId.collectAsStateWithLifecycle()
    val remoteSnapshots by remoteStore.snapshots.collectAsStateWithLifecycle()
    val controllerQuality by remoteStore.defaultQuality.collectAsStateWithLifecycle()
    var activeTab by rememberSaveable { mutableStateOf(HostMainTab.DEVICES) }
    var selectedRemoteIdx by rememberSaveable { mutableIntStateOf(remoteStore.defaultDeviceIndex()) }
    var selectedRemoteId by rememberSaveable { mutableStateOf(remoteDevices.getOrNull(selectedRemoteIdx)?.id) }

    LaunchedEffect(remoteDevices.map { it.id }) {
        val ids = remoteDevices.map { it.id }
        val nextIdx = DeviceOrderManager.resolveActiveIndexAfterOrderChange(
            newIds = ids,
            currentDeviceId = selectedRemoteId,
            fallbackIndex = selectedRemoteIdx
        )
        selectedRemoteIdx = nextIdx
        selectedRemoteId = ids.getOrNull(nextIdx)
    }
    var showClock by rememberSaveable { mutableStateOf(false) }
    var showQrSheet by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    var selectedDay by rememberSaveable { mutableIntStateOf((ZonedDateTime.now().dayOfWeek.value - 1).coerceIn(0, 6)) }
    var periodIndex by rememberSaveable { mutableIntStateOf(0) }
    val heroTheme = remember(identity.deviceId) { HostHeroTheme.forDevice(identity.deviceId) }

    LaunchedEffect(serviceState.streamingActive) {
        while (true) {
            now = ZonedDateTime.now()
            delay(if (serviceState.streamingActive) 1_000L else 60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    val hasHostUnread = (notifSyncEnabled && checklist.notificationListenerEnabled && snapshot.notificationAccess &&
        snapshot.notifications.isNotEmpty()) || recentItems.isNotEmpty()
    val hasRemoteUnread = remoteDevices.any { dev ->
        val snap = remoteSnapshots[dev.id]
        snap?.notificationAccess == true && snap.notifications.isNotEmpty()
    }
    val hasUnreadDot = if (roleMode == AppRoleMode.CONTROLLER) hasRemoteUnread else hasHostUnread

    Box(Modifier.fillMaxSize()) {
        when (activeTab) {
            HostMainTab.DEVICES -> {
                Scaffold(containerColor = Color.Transparent) { insets ->
                    BoxWithConstraints(
                        Modifier.fillMaxSize().padding(insets),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        val fontScale = LocalDensity.current.fontScale
                        val narrowStack = maxWidth < 330.dp
                        val wideHeader = maxWidth >= 380.dp
                        val hostUnconfigured = roleMode == AppRoleMode.HOST && identity.signalingUrl.isBlank()
                        val compactScroll = roleMode == AppRoleMode.CONTROLLER || hostUnconfigured ||
                            narrowStack || maxHeight < 650.dp || fontScale > 1.20f
                        val inset = if (maxWidth < 380.dp) 16.dp else 18.dp

                        val columnModifier = if (compactScroll) {
                            Modifier
                                .widthIn(max = 600.dp)
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = inset)
                                .padding(top = 8.dp, bottom = 92.dp)
                        } else {
                            // Single-screen fit cleanly above the floating Liquid Glass dock with zero scrolling.
                            Modifier
                                .widthIn(max = 600.dp)
                                .fillMaxSize()
                                .padding(horizontal = inset)
                                .padding(top = 8.dp, bottom = 82.dp)
                        }

                        Column(
                            modifier = columnModifier,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Unified Header: PocketLink + Sleek 2-Way Role Switcher + Scan button (Controller mode only)
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "PocketLink",
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.7).sp,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1
                                )
                                RoleSwitchPill(
                                    roleMode = roleMode,
                                    onSelect = onRoleModeChange
                                )
                                Spacer(Modifier.weight(1f))
                                if (roleMode == AppRoleMode.CONTROLLER) {
                                    Row(
                                        modifier = Modifier
                                            .height(34.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.78f else 0.90f))
                                            .border(1.dp, Color.White.copy(alpha = if (night) 0.26f else 0.96f), CircleShape)
                                            .clickable(role = Role.Button, onClick = onScanAddRemote)
                                            .padding(horizontal = if (wideHeader) 11.dp else 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Add,
                                            contentDescription = tr("扫码添加设备", "Scan QR"),
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        if (wideHeader) {
                                            Text(
                                                text = tr("扫码", "Scan"),
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }

                            if (roleMode == AppRoleMode.CONTROLLER) {
                                RemoteControllerHomeSection(
                                    devices = remoteDevices,
                                    defaultDeviceId = defaultRemoteId,
                                    snapshots = remoteSnapshots,
                                    presenceStates = presenceStates,
                                    defaultQuality = controllerQuality,
                                    selectedIndex = selectedRemoteIdx,
                                    onSelectedIndexChange = { idx ->
                                        selectedRemoteIdx = idx
                                        selectedRemoteId = remoteDevices.getOrNull(idx)?.id
                                    },
                                    isEn = isEn,
                                    now = now,
                                    onConnect = onConnectRemote,
                                    onScanAdd = onScanAddRemote,
                                    onPasteAdd = onPasteAddRemote,
                                    onOpenAlertsTab = { activeTab = HostMainTab.NOTIFICATIONS },
                                    onRenameDevice = { id, newName -> remoteStore.rename(id, newName) },
                                    onRemoveDevice = { id -> remoteStore.remove(id) },
                                    onMoveDeviceDelta = { id, delta ->
                                        selectedRemoteId = id
                                        remoteStore.moveByDelta(id, delta)
                                    },
                                    onMoveDeviceToCenter = { id ->
                                        selectedRemoteId = id
                                        remoteStore.moveToCenter(id)
                                    },
                                    onToggleDefaultDevice = { id -> remoteStore.toggleDefaultDevice(id) }
                                )
                            } else if (hostUnconfigured) {
                                OpticalSurface(
                                    modifier = Modifier.fillMaxWidth(),
                                    tone = OpticalCardTone.HERO,
                                    heroTheme = heroTheme,
                                    radius = 36.dp,
                                    padding = 24.dp,
                                    fillMaxHeightContent = false
                                ) {
                                    Column(
                                        Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text(
                                            tr("将本机设为被控端", "Set Up This Phone as Host"),
                                            fontSize = 19.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White
                                        )
                                        Text(
                                            tr("当前手机尚未完成被控端配置。完成 4 步免弹窗向导后，可用 iPhone 或另一台安卓随时远程控制这台手机。",
                                                "Host mode is not configured on this phone yet. Complete the 4-step wizard so iPhone or another Android can control it."),
                                            fontSize = 12.5.sp,
                                            color = Color.White.copy(alpha = 0.76f),
                                            lineHeight = 19.sp
                                        )
                                        Button(
                                            onClick = onOpenWizard,
                                            shape = CircleShape,
                                            modifier = Modifier.fillMaxWidth().height(46.dp)
                                        ) {
                                            Text(tr("开始 4 步被控端向导", "Start 4-Step Host Wizard"), fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            } else {
                            // Hero Sculpted Optical Card (Per-device optical tone)
                            OpticalHeroCard(
                                modifier = if (compactScroll) {
                                    Modifier.fillMaxWidth().height(256.dp)
                                } else {
                                    Modifier.fillMaxWidth().weight(1.48f)
                                },
                                identity = identity,
                                snapshot = snapshot,
                                serviceState = serviceState,
                                heroTheme = heroTheme,
                                now = now,
                                selectedDay = selectedDay,
                                periodIndex = periodIndex,
                                isEn = isEn,
                                onSelectDay = { selectedDay = it },
                                onStepPeriod = { delta -> periodIndex = (periodIndex + delta + 4) % 4 },
                                onShowQr = { showQrSheet = true },
                                onToggleService = onToggleService
                            )

                            // Row 2: Twin Pixel-Aligned Horizontal Capsule Tiles (Battery + Simple Alerts, NO arc)
                            WidgetPair(
                                stacked = compactScroll && narrowStack,
                                stackedCardHeight = 114.dp,
                                modifier = if (compactScroll && narrowStack) {
                                    Modifier.fillMaxWidth()
                                } else {
                                    Modifier.fillMaxWidth().height(114.dp)
                                },
                                left = { mod ->
                                    OpticalBatteryCard(
                                        modifier = mod,
                                        snapshot = snapshot,
                                        isEn = isEn,
                                        onClick = { showClock = true }
                                    )
                                },
                                right = { mod ->
                                    OpticalNotificationCard(
                                        modifier = mod,
                                        snapshot = snapshot,
                                        enabled = notifSyncEnabled,
                                        permission = checklist.notificationListenerEnabled,
                                        isEn = isEn,
                                        onClick = { activeTab = HostMainTab.NOTIFICATIONS }
                                    )
                                }
                            )

                            // Row 3: Standby Control + Permissions & Keep-Alive
                            WidgetPair(
                                stacked = compactScroll && narrowStack,
                                stackedCardHeight = 152.dp,
                                modifier = if (compactScroll) {
                                    if (narrowStack) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().height(154.dp)
                                } else {
                                    Modifier.fillMaxWidth().weight(0.92f)
                                },
                                left = { mod ->
                                    StandbyOpticalCard(
                                        modifier = mod,
                                        state = serviceState,
                                        ready = activationReady,
                                        now = now,
                                        isEn = isEn,
                                        onToggle = onToggleService
                                    )
                                },
                                right = { mod ->
                                    PermissionsOpticalCard(
                                        modifier = mod,
                                        checklist = checklist,
                                        ready = activationReady,
                                        backendName = activeBackendName,
                                        isEn = isEn,
                                        onClick = onOpenWizard
                                    )
                                }
                            )

                            // Ultra-slim 1-line battery care pill
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.56f else 0.72f))
                                    .border(
                                        0.8.dp,
                                        Color.White.copy(alpha = if (night) 0.18f else 0.85f),
                                        CircleShape
                                    )
                                    .padding(horizontal = 13.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "80%",
                                    fontFamily = Mono,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = tr("长期插电建议在「电池保护」开启 80% 充电上限", "Tip: Enable 80% charge limit when always plugged in"),
                                    fontSize = 10.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            }
                        }
                    }
                }
            }

            HostMainTab.NOTIFICATIONS -> {
                if (roleMode == AppRoleMode.CONTROLLER) {
                    RemoteNotificationsTabScreen(
                        devices = remoteDevices,
                        snapshots = remoteSnapshots,
                        presenceStates = presenceStates,
                        selectedIndex = selectedRemoteIdx,
                        onSelectedIndexChange = { idx ->
                            selectedRemoteIdx = idx
                            selectedRemoteId = remoteDevices.getOrNull(idx)?.id
                        },
                        isEn = isEn,
                        onClearCached = { id -> remoteStore.clearRemoteNotifications(id) }
                    )
                } else {
                    HostNotificationsTabScreen(
                        deviceName = identity.deviceName,
                        heroTheme = heroTheme,
                        snapshot = snapshot,
                        recentItems = recentItems,
                        enabled = notifSyncEnabled,
                        permission = checklist.notificationListenerEnabled,
                        isEn = isEn,
                        onToggleSync = onToggleNotifSync,
                        onGrantListener = onGrantListener,
                        onClearAll = { NotificationBridgeService.clearAllClearable() }
                    )
                }
            }

            HostMainTab.SETTINGS -> {
                settingsContent()
            }
        }

        // Floating iOS 27 Liquid Glass Icon-Only 3-Tab Bottom Dock (Devices · Alerts · Settings)
        HostLiquidBottomDock(
            activeTab = activeTab,
            showUnreadDot = hasUnreadDot,
            onSelect = { activeTab = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 10.dp)
        )
    }

    if (showQrSheet) {
        PairingQrBottomSheet(identity, serviceState, activationReady, { showQrSheet = false }, onResetPairing)
    }
    if (showClock) {
        ClockSheet(snapshot) { showClock = false }
    }
}

@Composable
private fun RoleSwitchPill(
    roleMode: AppRoleMode,
    onSelect: (AppRoleMode) -> Unit
) {
    val night = LocalIsDarkTheme.current
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.72f else 0.84f))
            .border(1.dp, Color.White.copy(alpha = if (night) 0.22f else 0.94f), CircleShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RolePillSegment(
            label = tr("本机被控", "Host"),
            selected = roleMode == AppRoleMode.HOST,
            onClick = { onSelect(AppRoleMode.HOST) }
        )
        RolePillSegment(
            label = tr("远控他机", "Control"),
            selected = roleMode == AppRoleMode.CONTROLLER,
            onClick = { onSelect(AppRoleMode.CONTROLLER) }
        )
    }
}

@Composable
private fun RolePillSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val night = LocalIsDarkTheme.current
    val bg = when {
        selected && night -> Color.White.copy(alpha = 0.22f)
        selected -> Color(0xFF131D2E)
        else -> Color.Transparent
    }
    val fg = when {
        selected -> Color.White
        night -> Color.White.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
private fun HostLiquidBottomDock(
    activeTab: HostMainTab,
    showUnreadDot: Boolean,
    onSelect: (HostMainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val night = LocalIsDarkTheme.current
    val dockBg = if (night) {
        Brush.verticalGradient(listOf(Color(0xD81A2233), Color(0xE80E1420)))
    } else {
        Brush.verticalGradient(listOf(Color(0xEBFFFFFF), Color(0xD8EEF4FB)))
    }
    val dockBorder = if (night) Color.White.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.96f)

    Row(
        modifier = modifier
            .shadow(elevation = 16.dp, shape = CircleShape, ambientColor = Color(0x36081020), spotColor = Color(0x36081020))
            .clip(CircleShape)
            .background(dockBg)
            .border(1.dp, dockBorder, CircleShape)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HostDockButton(
            icon = Icons.Default.Smartphone,
            label = tr("设备", "Devices"),
            selected = activeTab == HostMainTab.DEVICES,
            showDot = false,
            onClick = { onSelect(HostMainTab.DEVICES) }
        )
        HostDockButton(
            icon = Icons.Default.Notifications,
            label = tr("通知", "Alerts"),
            selected = activeTab == HostMainTab.NOTIFICATIONS,
            showDot = showUnreadDot,
            onClick = { onSelect(HostMainTab.NOTIFICATIONS) }
        )
        HostDockButton(
            icon = Icons.Default.Settings,
            label = tr("设置", "Settings"),
            selected = activeTab == HostMainTab.SETTINGS,
            showDot = false,
            onClick = { onSelect(HostMainTab.SETTINGS) }
        )
    }
}

@Composable
private fun HostDockButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    showDot: Boolean,
    onClick: () -> Unit
) {
    val night = LocalIsDarkTheme.current
    val selectedBg = if (night) {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.14f)))
    } else {
        Brush.verticalGradient(listOf(Color.White, Color(0xFFEDF3FA)))
    }
    val tint = when {
        selected && night -> Color.White
        selected -> Color(0xFF0E1624)
        night -> Color.White.copy(alpha = 0.62f)
        else -> Color(0xFF44526A)
    }

    Box(
        modifier = Modifier
            .size(width = 58.dp, height = 42.dp)
            .clip(CircleShape)
            .then(
                if (selected) {
                    Modifier
                        .background(selectedBg)
                        .border(0.9.dp, Color.White.copy(alpha = if (night) 0.42f else 0.98f), CircleShape)
                } else {
                    Modifier
                }
            )
            .clickable(role = Role.Tab, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(21.dp))
        if (showDot) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-14).dp, y = 8.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(Coral)
            )
        }
    }
}

@Composable
private fun HostNotificationsTabScreen(
    deviceName: String,
    heroTheme: HostHeroTheme,
    snapshot: DashboardSnapshot,
    recentItems: List<SyncedNotificationItem>,
    enabled: Boolean,
    permission: Boolean,
    isEn: Boolean,
    onToggleSync: (Boolean) -> Unit,
    onGrantListener: () -> Unit,
    onClearAll: () -> Unit
) {
    val night = LocalIsDarkTheme.current
    val authorized = enabled && permission && snapshot.notificationAccess
    val total = if (authorized) snapshot.notifications.sumOf { it.second } else 0
    val canClear = total > 0 || recentItems.isNotEmpty()
    val dotColors = listOf(Color(0xFF47E6A6), Color(0xFF57C7FA), Color(0xFFFAC247), Color(0xFFC299FA))

    Scaffold(containerColor = Color.Transparent) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header + One-tap Clear button
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = tr("通知", "Alerts"),
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.6).sp,
                    color = MaterialTheme.colorScheme.onBackground
                )
                if (canClear) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.78f else 0.90f))
                            .border(1.dp, Color.White.copy(alpha = if (night) 0.24f else 0.94f), CircleShape)
                            .clickable(role = Role.Button, onClick = onClearAll)
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = Coral, modifier = Modifier.size(15.dp))
                        Text(tr("一键清除", "Clear All"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Coral)
                    }
                }
            }

            // Sync Control Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.76f else 0.88f))
                    .border(1.dp, Color.White.copy(alpha = if (night) 0.20f else 0.92f), RoundedCornerShape(24.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        tr("轻量通知同步", "Lightweight Alert Sync"),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        when {
                            !enabled -> tr("已关闭 · 打开后自动同步至主控端", "Off · Enable to sync alerts to controller")
                            !permission -> tr("需要授予系统通知使用权", "Grant Android Notification Access")
                            else -> tr("已开启 · 实时同步最近 20 条通知", "Active · Syncs recent 20 alerts")
                        },
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggleSync,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = Leaf
                    )
                )
            }

            if (enabled && !permission) {
                OutlinedButton(
                    onClick = onGrantListener,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(tr("前往系统授予通知使用权", "Open Notification Access Settings"))
                }
            }

            // Optical Active App Counts Card (Mirrors iOS Tab 2 1:1)
            OpticalSurface(
                modifier = Modifier.fillMaxWidth(),
                tone = OpticalCardTone.HERO,
                heroTheme = heroTheme,
                radius = 34.dp,
                padding = 20.dp,
                fillMaxHeightContent = false
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "$deviceName · ${tr("活动通知", "Active Alerts")}",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Normal,
                        color = Color.White.copy(alpha = 0.88f)
                    )
                    Text(
                        if (isEn) "$total" else "$total 条",
                        fontSize = 14.sp,
                        fontFamily = Mono,
                        fontWeight = FontWeight.Medium,
                        color = Color.White
                    )
                }

                Spacer(Modifier.height(12.dp))

                if (authorized && snapshot.notifications.isNotEmpty()) {
                    snapshot.notifications.forEachIndexed { idx, (name, count) ->
                        if (idx > 0) {
                            Box(Modifier.fillMaxWidth().height(0.75.dp).background(Color.White.copy(alpha = 0.14f)))
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(dotColors[idx % dotColors.size]))
                            Text(name, fontSize = 14.sp, color = Color.White, modifier = Modifier.weight(1f))
                            Text(
                                text = if (isEn) "$count" else "$count 条",
                                fontSize = 12.sp,
                                fontFamily = Mono,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.10f))
                                    .border(0.75.dp, Color.White.copy(alpha = 0.34f), CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }
                } else {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.NotificationsOff, contentDescription = null, tint = Color.White.copy(alpha = 0.56f), modifier = Modifier.size(24.dp))
                        Text(
                            when {
                                !enabled -> tr("轻量通知同步已关闭", "Alert sync is off")
                                !permission -> tr("尚未授予系统通知使用权", "Notification access required")
                                else -> tr("当前暂无活动通知", "No active notifications")
                            },
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.78f)
                        )
                    }
                }
            }

            // Recent Detailed Notification Feed (Synced History)
            if (recentItems.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.78f else 0.90f))
                        .border(1.dp, Color.White.copy(alpha = if (night) 0.18f else 0.92f), RoundedCornerShape(26.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        tr("最近收到的通知", "Recent Notifications"),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    recentItems.forEachIndexed { idx, item ->
                        if (idx > 0) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(0.75.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(item.app, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                Text(
                                    Instant.ofEpochMilli(item.ts).atZone(ZoneId.systemDefault()).format(clockFormat),
                                    fontSize = 11.sp,
                                    fontFamily = Mono,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (item.title.isNotBlank()) {
                                Text(item.title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                            }
                            if (item.text.isNotBlank()) {
                                Text(
                                    item.text,
                                    fontSize = 12.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetPair(
    stacked: Boolean,
    stackedCardHeight: Dp,
    modifier: Modifier,
    left: @Composable (Modifier) -> Unit,
    right: @Composable (Modifier) -> Unit
) {
    if (stacked) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            left(Modifier.fillMaxWidth().height(stackedCardHeight))
            right(Modifier.fillMaxWidth().height(stackedCardHeight))
        }
    } else {
        Row(
            modifier,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            left(Modifier.weight(1f).fillMaxHeight())
            right(Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/**
 * Sculpted frosted optical surface supporting both continuous squircles and true horizontal capsules,
 * with thick milky-white inner edge bloom and zero orbital arc clutter.
 */
@Composable
internal fun OpticalSurface(
    modifier: Modifier,
    tone: OpticalCardTone,
    heroTheme: HostHeroTheme = HostHeroTheme.OCEAN,
    radius: Dp = 34.dp,
    capsule: Boolean = false,
    padding: Dp = 18.dp,
    contentPadding: PaddingValues = PaddingValues(padding),
    fillMaxHeightContent: Boolean = true,
    onClick: (() -> Unit)? = null,
    clickLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = if (capsule) CircleShape else RoundedCornerShape(radius)
    Box(
        modifier
            .shadow(
                elevation = 16.dp,
                shape = shape,
                ambientColor = Color(0x36081020),
                spotColor = Color(0x36081020)
            )
            .clip(shape)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val rPx = if (capsule) minOf(w, h) * 0.5f else radius.toPx()
                val clipRoundPath = Path().apply {
                    addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(rPx, rPx)))
                }
                val sheen = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.16f), Color.Transparent, Color.White.copy(alpha = 0.10f))
                )
                val rimLayers = listOf(
                    28.dp.toPx() to 0.048f,
                    20.dp.toPx() to 0.090f,
                    14.dp.toPx() to 0.145f,
                    9.0.dp.toPx() to 0.225f,
                    4.8.dp.toPx() to 0.36f,
                    2.3.dp.toPx() to 0.58f,
                    1.15.dp.toPx() to 0.94f
                )
                onDrawBehind {
                    when (tone) {
                        OpticalCardTone.HERO -> {
                            drawRect(heroTheme.base)
                            drawRect(
                                Brush.radialGradient(
                                    listOf(heroTheme.upper, Color.Transparent),
                                    center = Offset(w * 0.20f, h * 0.16f),
                                    radius = maxOf(w, h) * 0.72f
                                )
                            )
                            drawRect(
                                Brush.radialGradient(
                                    listOf(heroTheme.rightWash, Color.Transparent),
                                    center = Offset(w * 0.90f, h * 0.54f),
                                    radius = maxOf(w, h) * 0.68f
                                )
                            )
                            drawRect(
                                Brush.radialGradient(
                                    listOf(heroTheme.lowerBloom, Color.Transparent),
                                    center = Offset(w * 0.48f, h * 0.95f),
                                    radius = maxOf(w, h) * 0.72f
                                )
                            )
                        }
                        OpticalCardTone.BATTERY_HIGH -> {
                            drawRect(Color(0xE01A3B42))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xEC38EBA8), Color(0xA438B8AE), Color(0x661C3B44)),
                                    center = Offset(w * 0.50f, h * 0.12f),
                                    radius = maxOf(w, h) * 0.95f
                                )
                            )
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0x5294FAD8), Color.Transparent),
                                    center = Offset(w * 0.22f, h * 0.90f),
                                    radius = maxOf(w, h) * 0.65f
                                )
                            )
                        }
                        OpticalCardTone.BATTERY_MID -> {
                            drawRect(Color(0xE07E4A3E))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xF5FFB33D), Color(0xC8EB7847), Color(0x70885046)),
                                    center = Offset(w * 0.50f, h * 0.88f),
                                    radius = maxOf(w, h) * 0.95f
                                )
                            )
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0x58FFDC8F), Color.Transparent),
                                    center = Offset(w * 0.24f, h * 0.16f),
                                    radius = maxOf(w, h) * 0.62f
                                )
                            )
                        }
                        OpticalCardTone.BATTERY_LOW -> {
                            drawRect(Color(0xE240333C))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xF2FF57B8), Color(0xBAFA5C7A), Color(0x7042333D)),
                                    center = Offset(w * 0.50f, h * 0.12f),
                                    radius = maxOf(w, h) * 0.95f
                                )
                            )
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0x50FF9EC7), Color.Transparent),
                                    center = Offset(w * 0.80f, h * 0.88f),
                                    radius = maxOf(w, h) * 0.62f
                                )
                            )
                        }
                        OpticalCardTone.BATTERY_SLATE -> {
                            drawRect(Color(0xDF2D374A))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xAE6E82A0), Color(0x74323D52)),
                                    center = Offset(w * 0.50f, h * 0.14f),
                                    radius = maxOf(w, h) * 0.92f
                                )
                            )
                        }
                        OpticalCardTone.COBALT -> {
                            // Clean luminous periwinkle-cobalt gradient with zero orbital arc
                            drawRect(Color(0xDF323F66))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xEC4D60AD), Color(0xB07384C2), Color(0x82A6B5DE)),
                                    center = Offset(w * 0.46f, h * 0.18f),
                                    radius = maxOf(w, h) * 0.98f
                                )
                            )
                        }
                        OpticalCardTone.OBSIDIAN_ICE -> {
                            drawRect(Color(0xE2181E2B))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xD811151E), Color.Transparent),
                                    center = Offset(w * 0.18f, h * 0.56f),
                                    radius = maxOf(w, h) * 0.72f
                                )
                            )
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xB299C8E4), Color(0x527EA8CC), Color.Transparent),
                                    center = Offset(w * 0.88f, h * 0.44f),
                                    radius = maxOf(w, h) * 0.78f
                                )
                            )
                        }
                    }
                    drawRect(sheen)
                    clipPath(clipRoundPath) {
                        rimLayers.forEach { (strokeW, alpha) ->
                            drawRoundRect(
                                color = Color.White.copy(alpha = alpha),
                                topLeft = Offset.Zero,
                                size = Size(w, h),
                                cornerRadius = CornerRadius(rPx, rPx),
                                style = Stroke(width = strokeW)
                            )
                        }
                    }
                }
            }
            .then(
                if (onClick == null) Modifier
                else Modifier.clickable(role = Role.Button, onClickLabel = clickLabel, onClick = onClick)
            )
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(
                modifier = (if (fillMaxHeightContent) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                    .padding(contentPadding),
                content = content
            )
        }
    }
}

/** Crisp glowing 5×7 LED dot-matrix numeral view matching the iOS optical capsules 1:1. */
@Composable
internal fun OpticalDotMatrixText(
    text: String,
    dotSize: Dp = 3.2.dp,
    spacing: Dp = 1.2.dp,
    charGap: Dp = 3.6.dp
) {
    val glyphs = remember {
        mapOf(
            '0' to intArrayOf(0b01110, 0b10001, 0b10011, 0b10101, 0b11001, 0b10001, 0b01110),
            '1' to intArrayOf(0b00100, 0b01100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110),
            '2' to intArrayOf(0b01110, 0b10001, 0b00001, 0b00110, 0b01000, 0b10000, 0b11111),
            '3' to intArrayOf(0b01110, 0b10001, 0b00001, 0b00110, 0b00001, 0b10001, 0b01110),
            '4' to intArrayOf(0b00010, 0b00110, 0b01010, 0b10010, 0b11111, 0b00010, 0b00010),
            '5' to intArrayOf(0b11111, 0b10000, 0b11110, 0b00001, 0b00001, 0b10001, 0b01110),
            '6' to intArrayOf(0b00110, 0b01000, 0b10000, 0b11110, 0b10001, 0b10001, 0b01110),
            '7' to intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b01000, 0b01000),
            '8' to intArrayOf(0b01110, 0b10001, 0b10001, 0b01110, 0b10001, 0b10001, 0b01110),
            '9' to intArrayOf(0b01110, 0b10001, 0b10001, 0b01111, 0b00001, 0b00010, 0b01100),
            '-' to intArrayOf(0b00000, 0b00000, 0b00000, 0b11111, 0b00000, 0b00000, 0b00000),
            '—' to intArrayOf(0b00000, 0b00000, 0b00000, 0b11111, 0b00000, 0b00000, 0b00000)
        )
    }
    val fallback = remember { glyphs['—']!! }
    val step = dotSize + spacing
    val charWidth = step * 5 - spacing
    val totalW = if (text.isEmpty()) dotSize else charWidth * text.length + charGap * (text.length - 1).coerceAtLeast(0)
    val totalH = step * 7 - spacing

    Canvas(
        Modifier
            .width(totalW)
            .height(totalH)
            .semantics { contentDescription = text }
    ) {
        val dotPx = dotSize.toPx()
        val stepPx = step.toPx()
        val gapPx = charGap.toPx()
        val charWPx = charWidth.toPx()
        var cursorX = 0f
        text.forEachIndexed { idx, ch ->
            val rows = glyphs[ch] ?: fallback
            for (r in 0 until 7) {
                val mask = rows[r]
                for (c in 0 until 5) {
                    if (((mask shr (4 - c)) and 1) == 1) {
                        val center = Offset(cursorX + c * stepPx + dotPx * 0.5f, r * stepPx + dotPx * 0.5f)
                        drawCircle(Color.White.copy(alpha = 0.24f), radius = dotPx * 1.15f, center = center)
                        drawCircle(Color.White.copy(alpha = 0.96f), radius = dotPx * 0.48f, center = center)
                    }
                }
            }
            cursorX += charWPx
            if (idx + 1 < text.length) cursorX += gapPx
        }
    }
}

@Composable
private fun OpticalHeroCard(
    modifier: Modifier,
    identity: HostIdentity,
    snapshot: DashboardSnapshot,
    serviceState: HostServiceState,
    heroTheme: HostHeroTheme,
    now: ZonedDateTime,
    selectedDay: Int,
    periodIndex: Int,
    isEn: Boolean,
    onSelectDay: (Int) -> Unit,
    onStepPeriod: (Int) -> Unit,
    onShowQr: () -> Unit,
    onToggleService: () -> Unit
) {
    val weekSec = if (snapshot.weekSec.size == 7) snapshot.weekSec else List(7) { 0L }
    val safeDay = selectedDay.coerceIn(0, 6)
    val days = if (isEn) listOf("M", "T", "W", "T", "F", "S", "S") else listOf("一", "二", "三", "四", "五", "六", "日")
    val dayShortNames = if (isEn) listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        else listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    val periods = if (isEn) listOf("Today", "Week", "Month", "Total") else listOf("今日", "本周", "本月", "累计")
    val safePeriod = periodIndex.coerceIn(0, 3)
    val periodSec = snapshot.durationSec.getOrNull(safePeriod) ?: 0L
    val daySec = weekSec[safeDay]

    val statusDot = when {
        serviceState.streamingActive -> Coral
        serviceState.signalingConnected -> Leaf
        serviceState.serviceRunning -> Amber
        else -> Color.White.copy(alpha = 0.45f)
    }
    val statusText = when {
        serviceState.streamingActive -> tr("远控中", "Live")
        serviceState.signalingConnected -> tr("在线", "Online")
        serviceState.serviceRunning -> tr("连接中", "Connecting")
        else -> tr("离线", "Offline")
    }

    OpticalSurface(
        modifier = modifier.heightIn(min = 232.dp),
        tone = OpticalCardTone.HERO,
        heroTheme = heroTheme,
        radius = 36.dp,
        padding = 18.dp
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = identity.deviceName,
                    fontSize = 18.5.sp,
                    fontWeight = FontWeight.Normal,
                    color = Color.White.copy(alpha = 0.95f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(Modifier.size(6.5.dp).clip(CircleShape).background(statusDot))
                    Text(
                        text = statusText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (serviceState.signalingConnected || serviceState.streamingActive) {
                            Color(0xFF90FAD2)
                        } else {
                            Color.White.copy(alpha = 0.68f)
                        }
                    )
                    Text(
                        text = "· ${now.format(clockFormat)}",
                        fontSize = 11.sp,
                        fontFamily = Mono,
                        color = Color.White.copy(alpha = 0.58f)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(0.85.dp, Color.White.copy(alpha = 0.34f), CircleShape)
                        .clickable(role = Role.Button, onClick = onShowQr),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = tr("配对二维码", "Pairing QR"), tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(17.dp))
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            if (serviceState.serviceRunning) Color.White.copy(alpha = 0.11f)
                            else Color.White.copy(alpha = 0.05f)
                        )
                        .border(
                            0.9.dp,
                            if (serviceState.serviceRunning) Leaf.copy(alpha = 0.70f)
                            else Color.White.copy(alpha = 0.34f),
                            CircleShape
                        )
                        .clickable(role = Role.Button, onClick = onToggleService),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.PowerSettingsNew,
                        contentDescription = tr("开关待机", "Toggle Standby"),
                        tint = Color.White.copy(alpha = 0.94f),
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }

        Spacer(Modifier.weight(0.4f))

        OpticalUsageBezierCurve(
            weekSec = weekSec,
            selectedDay = safeDay,
            modifier = Modifier.fillMaxWidth().weight(2.2f).heightIn(min = 60.dp)
        )

        Spacer(Modifier.weight(0.35f))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            days.forEachIndexed { idx, label ->
                val active = idx == safeDay
                Box(
                    modifier = Modifier
                        .size(29.dp)
                        .clip(CircleShape)
                        .background(if (active) Color.White else Color.White.copy(alpha = 0.03f))
                        .border(
                            0.8.dp,
                            if (active) Color.White else Color.White.copy(alpha = 0.24f),
                            CircleShape
                        )
                        .clickable(role = Role.Button) { onSelectDay(idx) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) Color(0xFF101622) else Color.White.copy(alpha = 0.60f)
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onStepPeriod(-1) },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.ChevronLeft, contentDescription = null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(15.dp))
            }
            Text(
                text = "${periods[safePeriod]} ${formatLocalizedDuration(periodSec, isEn)} · ${dayShortNames[safeDay]} ${formatLocalizedDuration(daySec, isEn)}",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Normal,
                color = Color.White.copy(alpha = 0.86f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onStepPeriod(1) },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
internal fun OpticalUsageBezierCurve(
    weekSec: List<Long>,
    selectedDay: Int,
    modifier: Modifier
) {
    Canvas(modifier) {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val insetX = 15.dp.toPx()
        val topPad = 14.dp.toPx()
        val bottomY = h - 8.dp.toPx()
        val peak = (weekSec.maxOrNull() ?: 0L).coerceAtLeast(60L).toFloat()
        val hasAny = weekSec.any { it > 0L }

        val dashGuide = PathEffect.dashPathEffect(floatArrayOf(3.5f, 7f), 0f)
        listOf(bottomY, topPad + (bottomY - topPad) * 0.46f).forEachIndexed { idx, y ->
            drawLine(
                color = Color.White.copy(alpha = if (idx == 0) 0.18f else 0.11f),
                start = Offset(2.dp.toPx(), y),
                end = Offset(w - 2.dp.toPx(), y),
                strokeWidth = 0.85.dp.toPx(),
                pathEffect = dashGuide
            )
        }

        val pts = List(7) { i ->
            val x = insetX + (i / 6f) * (w - insetX * 2f).coerceAtLeast(1f)
            val v = (weekSec.getOrNull(i) ?: 0L).coerceAtLeast(0L).toFloat()
            val norm = if (hasAny) (v / peak) else 0.16f
            val y = bottomY - norm * (bottomY - topPad)
            Offset(x, y)
        }

        val curve = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (i in 0 until 6) {
                val p0 = pts[i]
                val p1 = pts[i + 1]
                val midX = (p0.x + p1.x) * 0.5f
                cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
            }
        }

        val featheredBrush = Brush.horizontalGradient(
            0.0f to Color.White.copy(alpha = 0.18f),
            0.22f to Color.White.copy(alpha = 0.92f),
            0.78f to Color.White.copy(alpha = 0.95f),
            1.0f to Color.White.copy(alpha = 0.18f)
        )

        drawPath(
            path = curve,
            color = Color.White.copy(alpha = 0.16f),
            style = Stroke(width = 3.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = curve,
            brush = featheredBrush,
            style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val focus = pts[selectedDay.coerceIn(0, 6)]
        drawLine(
            color = Color.White.copy(alpha = 0.56f),
            start = Offset(focus.x, focus.y + 4.dp.toPx()),
            end = Offset(focus.x, bottomY),
            strokeWidth = 0.85.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.5f, 4.5f), 0f)
        )
        drawCircle(color = Color.White.copy(alpha = 0.14f), radius = 12.dp.toPx(), center = focus)
        drawCircle(
            color = Color.White.copy(alpha = 0.54f),
            radius = 12.dp.toPx(),
            center = focus,
            style = Stroke(width = 0.85.dp.toPx())
        )
        drawCircle(color = Color.White, radius = 2.5.dp.toPx(), center = focus)
    }
}

/**
 * Horizontal optical capsule Battery tile (pixel-aligned with OpticalNotificationCard).
 */
@Composable
private fun OpticalBatteryCard(
    modifier: Modifier,
    snapshot: DashboardSnapshot,
    isEn: Boolean,
    onClick: () -> Unit
) {
    val percent = snapshot.battery?.coerceIn(0, 100)
    val tone = when {
        percent == null -> OpticalCardTone.BATTERY_SLATE
        percent <= 25 -> OpticalCardTone.BATTERY_LOW
        percent <= 65 -> OpticalCardTone.BATTERY_MID
        else -> OpticalCardTone.BATTERY_HIGH
    }
    val statusTag = when {
        percent == null -> tr("检测中", "Reading")
        percent <= 25 -> tr("电量不足", "Low")
        percent <= 65 -> tr("半格电量", "Medium")
        else -> tr("电量充足", "Healthy")
    }

    OpticalSurface(
        modifier = modifier,
        tone = tone,
        capsule = true,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        onClick = onClick,
        clickLabel = tr("锁屏时钟设置", "Lock clock settings")
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(Modifier.height(15.dp), contentAlignment = Alignment.Center) {
                Text(
                    tr("设备电量", "Battery"),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Normal,
                    color = Color.White.copy(alpha = 0.88f)
                )
            }

            Row(
                Modifier.fillMaxWidth().height(34.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    OpticalDotMatrixText(
                        text = percent?.toString() ?: "—",
                        dotSize = if (percent == 100) 2.7.dp else 3.1.dp,
                        spacing = 1.15.dp,
                        charGap = 3.4.dp
                    )
                    if (percent != null) {
                        Text(
                            text = "%",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Light,
                            fontFamily = Mono,
                            color = Color.White.copy(alpha = 0.80f),
                            modifier = Modifier.padding(bottom = 1.dp)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .height(22.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.46f), CircleShape)
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = statusTag,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Normal,
                        color = Color.White.copy(alpha = 0.94f),
                        maxLines = 1
                    )
                }
            }

            Row(
                Modifier.height(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    Modifier
                        .size(4.5.dp)
                        .clip(CircleShape)
                        .background(if (snapshot.captureEnabled) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.42f))
                )
                Text(
                    text = if (snapshot.captureEnabled) tr("锁屏时钟已开启", "Lock clock on") else tr("锁屏时钟已关闭", "Lock clock off"),
                    fontSize = 9.5.sp,
                    color = Color.White.copy(alpha = 0.76f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Horizontal optical capsule Notifications tile (clean, no arc, simple display only;
 * pixel-aligned with OpticalBatteryCard so `99%` and `1 条` sit on the exact same row).
 */
@Composable
private fun OpticalNotificationCard(
    modifier: Modifier,
    snapshot: DashboardSnapshot,
    enabled: Boolean,
    permission: Boolean,
    isEn: Boolean,
    onClick: () -> Unit
) {
    val authorized = enabled && permission && snapshot.notificationAccess
    val total = if (authorized) snapshot.notifications.sumOf { it.second } else 0
    val statusPill = when {
        !enabled -> tr("未开启", "Off")
        !permission -> tr("待授权", "Grant")
        else -> tr("详情 ↗", "View ↗")
    }
    val summary = when {
        !enabled -> tr("点击前往开启", "Tap to enable")
        !permission -> tr("需授予通知权限", "Grant access")
        !snapshot.notificationAccess -> tr("等待同步通知", "Syncing…")
        snapshot.notifications.isEmpty() -> tr("暂无活动通知", "No active alerts")
        snapshot.notifications.size == 1 -> {
            val first = snapshot.notifications.first()
            "${first.first} ${first.second}"
        }
        else -> {
            val first = snapshot.notifications.first()
            if (isEn) "${first.first} +${snapshot.notifications.size - 1}"
            else "${first.first}等 ${snapshot.notifications.size} 个应用"
        }
    }

    OpticalSurface(
        modifier = modifier,
        tone = OpticalCardTone.COBALT,
        capsule = true,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        onClick = onClick,
        clickLabel = tr("前往通知菜单查看详情", "Open alerts tab")
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(Modifier.height(15.dp), contentAlignment = Alignment.Center) {
                Text(
                    tr("安卓通知", "Alerts"),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Normal,
                    color = Color.White.copy(alpha = 0.88f)
                )
            }

            Row(
                Modifier.fillMaxWidth().height(34.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    OpticalDotMatrixText(
                        text = if (authorized) "$total" else "—",
                        dotSize = if (total >= 100) 2.7.dp else 3.1.dp,
                        spacing = 1.15.dp,
                        charGap = 3.4.dp
                    )
                    if (authorized) {
                        Text(
                            text = if (isEn) (if (total == 1) "item" else "items") else "条",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Normal,
                            color = Color.White.copy(alpha = 0.80f),
                            modifier = Modifier.padding(bottom = 1.dp)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .height(22.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.46f), CircleShape)
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = statusPill,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Normal,
                        color = Color.White.copy(alpha = 0.94f),
                        maxLines = 1
                    )
                }
            }

            Box(Modifier.height(14.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = summary,
                    fontSize = 9.5.sp,
                    color = Color.White.copy(alpha = 0.76f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun StandbyOpticalCard(
    modifier: Modifier,
    state: HostServiceState,
    ready: Boolean,
    now: ZonedDateTime,
    isEn: Boolean,
    onToggle: () -> Unit
) {
    val live = state.streamingActive
    val running = state.serviceRunning
    val online = state.signalingConnected
    val uptime = if (state.streamingStartedAtMs > 0L) {
        (now.toInstant().toEpochMilli() - state.streamingStartedAtMs) / 1_000L
    } else 0L

    val statusText = when {
        live -> "Live · ${formatLocalizedDuration(uptime, isEn)}"
        state.videoStage != null -> tr("主控端 · 连接中", "Controller · Connecting")
        online -> tr("已在线 · 低功耗", "Online · Idle")
        running -> state.signalingStatus
        else -> tr("待机未开启", "Standby Off")
    }
    val title = when {
        live -> tr("正在传送画面", "Streaming Live")
        state.videoStage != null -> state.videoStage.label
        online && !ready -> tr("已在线，待激活", "Needs Setup")
        online -> tr("已就绪，待连接", "Ready")
        running -> tr("正在连接信令", "Connecting…")
        else -> tr("一键开启待命", "Start Standby")
    }
    val dotTint = when {
        live -> Coral
        online -> Leaf
        running -> Amber
        else -> Color.White.copy(alpha = 0.45f)
    }

    OpticalSurface(
        modifier = modifier.heightIn(min = 138.dp),
        tone = OpticalCardTone.OBSIDIAN_ICE,
        radius = 32.dp,
        padding = 15.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dotTint))
            Text(
                statusText,
                fontSize = 10.5.sp,
                color = Color.White.copy(alpha = 0.76f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White, lineHeight = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (live) {
            val s = state.liveStats
            Text(
                if (s.width > 0) "${s.width}×${s.height} · ${s.fps}fps" else tr("端到端加密传输中", "Encrypted stream"),
                fontSize = 10.sp,
                color = Color.White.copy(alpha = 0.68f),
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Spacer(Modifier.weight(1f))
        val btnColors = when {
            live -> listOf(Color(0xFFFF6476), Color(0xFFCC2038))
            running -> listOf(Color(0x45FFFFFF), Color(0x20FFFFFF))
            else -> listOf(Color(0xFF8EFAD0), Leaf)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 36.dp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(btnColors))
                .border(0.9.dp, Color.White.copy(alpha = 0.46f), CircleShape)
                .clickable(role = Role.Button, onClick = onToggle),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = when {
                    state.videoStage != null -> tr("停止控制", "Stop")
                    running -> tr("停止待机", "Stop Standby")
                    else -> tr("开启待机", "Start Standby")
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (running || live) Color.White else Color(0xFF06291A)
            )
        }
    }
}

@Composable
private fun PermissionsOpticalCard(
    modifier: Modifier,
    checklist: HyperOsChecklistState,
    ready: Boolean,
    backendName: String,
    isEn: Boolean,
    onClick: () -> Unit
) {
    OpticalSurface(
        modifier = modifier.heightIn(min = 138.dp),
        tone = OpticalCardTone.OBSIDIAN_ICE,
        radius = 32.dp,
        padding = 15.dp,
        onClick = onClick,
        clickLabel = tr("打开引导", "Open setup wizard")
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(tr("免弹窗权限", "Permissions"), fontSize = 11.5.sp, fontWeight = FontWeight.Normal, color = Color.White.copy(alpha = 0.86f))
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.weight(0.5f))
        StatusPillLine(
            text = if (ready) {
                if (isEn) "$backendName Ready" else "$backendName 已就绪"
            } else {
                tr("需完成权限引导", "Setup required")
            },
            accent = if (ready) Leaf else Amber
        )
        Spacer(Modifier.height(5.dp))
        StatusPillLine(
            text = if (checklist.batteryOptimizationIgnored) {
                tr("省电无限制已开", "Keep-alive active")
            } else {
                tr("建议开启后台保活", "Enable keep-alive")
            },
            accent = if (checklist.batteryOptimizationIgnored) Leaf else Amber
        )
        Spacer(Modifier.weight(0.5f))
        Text(
            tr("点击复查 4 步向导", "Tap for 4-step wizard"),
            fontSize = 10.sp,
            color = Color.White.copy(alpha = 0.64f),
            maxLines = 1
        )
    }
}

@Composable
private fun StatusPillLine(text: String, accent: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(0.7.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
            .padding(horizontal = 9.dp, vertical = 5.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(Modifier.width(2.8.dp).height(13.dp).clip(CircleShape).background(accent))
        Text(text, fontSize = 10.5.sp, fontWeight = FontWeight.Normal, color = Color.White.copy(alpha = 0.94f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun stamp(epochMs: Long, isEn: Boolean): String = if (epochMs > 0) {
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(stampFormat)
} else if (isEn) "Unknown" else "时间未知"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClockSheet(data: DashboardSnapshot, onDismiss: () -> Unit) {
    val isEn = LocalAppEnglish.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(tr("锁屏时钟", "Lock Clock"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                tr("开启后，仅在主控端已连接并显示锁屏时，自动截取锁屏上方的日期与时间区域，同步给已配对的主控端。",
                    "When enabled, captures the top lock-screen clock area only while connected and syncs it to your paired controller."),
                fontSize = 14.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("自动截取锁屏时钟", "Auto-Capture Lock Clock"), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(
                    checked = data.captureEnabled,
                    onCheckedChange = { HostDashboard.setCaptureEnabled(it) }
                )
            }
            val image = data.clockImage?.takeIf { data.captureEnabled }
            if (image != null) {
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = tr("最近一次锁屏时钟截图", "Latest lock clock snapshot"),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)
                        .clip(RoundedCornerShape(18.dp)).background(Color.Black)
                )
                Text("${tr("最近截图", "Captured")} · ${stamp(data.capturedAtMs, isEn)}", fontSize = 13.sp)
            } else {
                Text(
                    if (data.captureEnabled) tr("等待下一次可读取的锁屏画面。没有截图时显示本机当前时间。", "Waiting for a readable lock screen. Local time is shown meanwhile.")
                    else tr("当前显示本机时间。关闭自动截取会清除本机保存的锁屏截图。", "Showing local time. Disabling clears any saved lock-screen snapshot."),
                    fontSize = 13.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
