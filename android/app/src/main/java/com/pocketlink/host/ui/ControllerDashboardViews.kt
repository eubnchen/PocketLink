package com.pocketlink.host.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketlink.host.controller.DeviceOrderManager
import com.pocketlink.host.controller.PairedRemoteDevice
import com.pocketlink.host.controller.RemoteDashboardSnapshot
import com.pocketlink.host.controller.RemotePresenceState
import com.pocketlink.host.controller.RemoteVideoPreset
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

private val ctrlClockFmt = DateTimeFormatter.ofPattern("HH:mm")
private val ctrlStampFmt = DateTimeFormatter.ofPattern("MM/dd HH:mm")

/**
 * Controller-mode Devices screen ("远控他机") matching iOS v1.9.0 1:1:
 * Multi-device per-device themed optical Hero pager + twin pixel-aligned capsules (Battery & Alerts).
 */
@Composable
internal fun RemoteControllerHomeSection(
    devices: List<PairedRemoteDevice>,
    defaultDeviceId: String?,
    snapshots: Map<String, RemoteDashboardSnapshot>,
    presenceStates: Map<String, RemotePresenceState>,
    defaultQuality: RemoteVideoPreset,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    isEn: Boolean,
    now: ZonedDateTime,
    onConnect: (PairedRemoteDevice) -> Unit,
    onScanAdd: () -> Unit,
    onPasteAdd: () -> Unit,
    onOpenAlertsTab: () -> Unit,
    onRenameDevice: (String, String) -> Unit,
    onRemoveDevice: (String) -> Unit,
    onMoveDeviceDelta: (String, Int) -> Unit,
    onMoveDeviceToCenter: (String) -> Unit,
    onToggleDefaultDevice: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val night = LocalIsDarkTheme.current
    var periodIndex by rememberSaveable { mutableIntStateOf(0) }
    var selectedDay by rememberSaveable { mutableIntStateOf((ZonedDateTime.now().dayOfWeek.value - 1).coerceIn(0, 6)) }
    var renamingDevice by remember { mutableStateOf<PairedRemoteDevice?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var removingDevice by remember { mutableStateOf<PairedRemoteDevice?>(null) }
    var clockDevice by remember { mutableStateOf<PairedRemoteDevice?>(null) }
    var showOrderSheet by remember { mutableStateOf(false) }

    if (devices.isEmpty()) {
        OpticalSurface(
            modifier = Modifier.fillMaxWidth(),
            tone = OpticalCardTone.HERO,
            heroTheme = HostHeroTheme.OCEAN,
            radius = 36.dp,
            padding = 24.dp,
            fillMaxHeightContent = false
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .border(0.9.dp, Color.White.copy(alpha = 0.40f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
                }
                Text(
                    tr("添加要控制的安卓设备", "Pair an Android Device"),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Text(
                    tr("扫描另一台 PocketLink 被控端的设备配对二维码，免账号端到端加密直连，和 iPhone 端完全通用。",
                        "Scan the pairing QR from another PocketLink Android host to connect with end-to-end encryption."),
                    fontSize = 12.5.sp,
                    color = Color.White.copy(alpha = 0.76f),
                    textAlign = TextAlign.Center,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onScanAdd,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(46.dp)
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr("扫码添加被控设备", "Scan Pairing QR"), fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onPasteAdd,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Icon(Icons.Default.ContentPaste, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr("从剪贴板粘贴配对码", "Paste Pairing Link"), color = Color.White)
                }
            }
        }
        return
    }

    val safeInitial = selectedIndex.coerceIn(0, (devices.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitial) { devices.size }

    LaunchedEffect(pagerState.settledPage) {
        if (pagerState.settledPage != selectedIndex) {
            onSelectedIndexChange(pagerState.settledPage)
        }
    }
    LaunchedEffect(selectedIndex, devices.size) {
        val target = selectedIndex.coerceIn(0, (devices.size - 1).coerceAtLeast(0))
        if (pagerState.currentPage != target) {
            pagerState.animateScrollToPage(target)
        }
    }

    val currentDevice = devices[pagerState.currentPage.coerceIn(0, devices.lastIndex)]
    val currentSnap = snapshots[currentDevice.id]

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        HorizontalPager(
            state = pagerState,
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxWidth()
        ) { page ->
            val dev = devices[page]
            val snap = snapshots[dev.id]
            val presence = presenceStates[dev.id] ?: RemotePresenceState.CHECKING
            RemoteDeviceHeroCard(
                device = dev,
                snapshot = snap,
                presence = presence,
                heroTheme = HostHeroTheme.forIndex(page),
                isDefaultHome = devices.size > 1 && dev.id == defaultDeviceId,
                deviceIndex = page,
                deviceCount = devices.size,
                qualityLabel = defaultQuality.compactLabel,
                now = now,
                selectedDay = selectedDay,
                periodIndex = periodIndex,
                isEn = isEn,
                onSelectDay = { selectedDay = it },
                onStepPeriod = { delta -> periodIndex = (periodIndex + delta + 4) % 4 },
                onConnect = { onConnect(dev) },
                onRename = {
                    renamingDevice = dev
                    renameDraft = dev.name
                },
                onOpenClock = { clockDevice = dev },
                onMoveLeft = { onMoveDeviceDelta(dev.id, -1) },
                onMoveRight = { onMoveDeviceDelta(dev.id, 1) },
                onMoveCenter = { onMoveDeviceToCenter(dev.id) },
                onToggleDefault = { onToggleDefaultDevice(dev.id) },
                onOpenOrderSheet = { showOrderSheet = true },
                onRemove = { removingDevice = dev }
            )
        }

        if (devices.size > 1) {
            Box(
                modifier = Modifier.fillMaxWidth().height(28.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    devices.indices.forEach { idx ->
                        val active = idx == pagerState.currentPage
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .height(6.dp)
                                .width(if (active) 22.dp else 7.dp)
                                .clip(CircleShape)
                                .background(
                                    if (active) MaterialTheme.colorScheme.onBackground
                                    else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.25f)
                                )
                                .clickable {
                                    scope.launch { pagerState.animateScrollToPage(idx) }
                                }
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .height(26.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.72f else 0.86f))
                        .border(0.9.dp, Color.White.copy(alpha = if (night) 0.24f else 0.92f), CircleShape)
                        .clickable(role = Role.Button) { showOrderSheet = true }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        Icons.Default.SwapHoriz,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = tr("排序", "Order"),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Row 2: Twin Pixel-Aligned Horizontal Capsule Tiles (Battery + Simple Alerts, NO arc)
        Row(
            modifier = Modifier.fillMaxWidth().height(116.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            RemoteBatteryCapsule(
                modifier = Modifier.weight(1f).fillMaxSize(),
                snapshot = currentSnap,
                isEn = isEn,
                onClick = { clockDevice = currentDevice }
            )
            RemoteNotificationCapsule(
                modifier = Modifier.weight(1f).fillMaxSize(),
                snapshot = currentSnap,
                isEn = isEn,
                onClick = onOpenAlertsTab
            )
        }
    }

    renamingDevice?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingDevice = null },
            title = { Text(tr("重命名设备", "Rename Device")) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    label = { Text(tr("设备名称", "Device Name")) }
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenameDevice(target.id, renameDraft)
                    renamingDevice = null
                }) { Text(tr("保存", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = { renamingDevice = null }) { Text(tr("取消", "Cancel")) }
            }
        )
    }

    removingDevice?.let { target ->
        AlertDialog(
            onDismissRequest = { removingDevice = null },
            title = { Text(tr("删除配对", "Remove Pairing")) },
            text = {
                Text(
                    tr("删除「${target.name}」后，需要重新扫码才能连接。",
                        "After removing \"${target.name}\", you must scan its QR code again to connect.")
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRemoveDevice(target.id)
                    removingDevice = null
                }) { Text(tr("确认删除", "Remove")) }
            },
            dismissButton = {
                TextButton(onClick = { removingDevice = null }) { Text(tr("取消", "Cancel")) }
            }
        )
    }

    clockDevice?.let { target ->
        RemoteClockSheet(
            deviceName = target.name,
            snapshot = snapshots[target.id],
            isEn = isEn,
            onDismiss = { clockDevice = null }
        )
    }

    if (showOrderSheet && devices.size > 1) {
        RemoteDeviceOrderSheet(
            devices = devices,
            defaultDeviceId = defaultDeviceId,
            activeDeviceId = currentDevice.id,
            presenceStates = presenceStates,
            isEn = isEn,
            onSelectDevice = { idx ->
                scope.launch { pagerState.animateScrollToPage(idx) }
            },
            onMoveDelta = onMoveDeviceDelta,
            onMoveCenter = onMoveDeviceToCenter,
            onToggleDefault = onToggleDefaultDevice,
            onDismiss = { showOrderSheet = false }
        )
    }
}

@Composable
private fun RemoteDeviceHeroCard(
    device: PairedRemoteDevice,
    snapshot: RemoteDashboardSnapshot?,
    presence: RemotePresenceState,
    heroTheme: HostHeroTheme,
    isDefaultHome: Boolean,
    deviceIndex: Int,
    deviceCount: Int,
    qualityLabel: String,
    now: ZonedDateTime,
    selectedDay: Int,
    periodIndex: Int,
    isEn: Boolean,
    onSelectDay: (Int) -> Unit,
    onStepPeriod: (Int) -> Unit,
    onConnect: () -> Unit,
    onRename: () -> Unit,
    onOpenClock: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onMoveCenter: () -> Unit,
    onToggleDefault: () -> Unit,
    onOpenOrderSheet: () -> Unit,
    onRemove: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val weekSec = if (snapshot != null && snapshot.weekSec.size == 7) snapshot.weekSec else List(7) { 0L }
    val safeDay = selectedDay.coerceIn(0, 6)
    val days = if (isEn) listOf("M", "T", "W", "T", "F", "S", "S") else listOf("一", "二", "三", "四", "五", "六", "日")
    val dayShort = if (isEn) listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        else listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    val periods = if (isEn) listOf("Today", "Week", "Month", "Total") else listOf("今日", "本周", "本月", "累计")
    val safePeriod = periodIndex.coerceIn(0, 3)
    val periodSec = snapshot?.durationSec?.getOrNull(safePeriod)
    val daySec = weekSec[safeDay]

    val statusDot = when (presence) {
        RemotePresenceState.ONLINE -> Color(0xFF28E098)
        RemotePresenceState.CHECKING -> Color(0xFFFFAF38)
        RemotePresenceState.OFFLINE -> Color.White.copy(alpha = 0.45f)
    }
    val statusText = when (presence) {
        RemotePresenceState.ONLINE -> tr("在线", "Online")
        RemotePresenceState.CHECKING -> tr("检测中", "Checking")
        RemotePresenceState.OFFLINE -> tr("离线", "Offline")
    }
    val clockText = remember(now, snapshot?.timeZoneId) {
        val zone = snapshot?.zoneId() ?: ZoneId.systemDefault()
        now.withZoneSameInstant(zone).format(ctrlClockFmt)
    }

    OpticalSurface(
        modifier = Modifier.fillMaxWidth().height(272.dp),
        tone = OpticalCardTone.HERO,
        heroTheme = heroTheme,
        radius = 36.dp,
        padding = 20.dp
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = device.name,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Normal,
                        color = Color.White.copy(alpha = 0.95f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isDefaultHome) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = tr("默认首屏设备", "Default home device"),
                            tint = Color(0xFFFFD65C),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(Modifier.size(6.5.dp).clip(CircleShape).background(statusDot))
                    Text(
                        text = statusText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (presence == RemotePresenceState.ONLINE) Color(0xFF90FAD2) else Color.White.copy(alpha = 0.68f)
                    )
                    Text(
                        text = "· $clockText · $qualityLabel",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White.copy(alpha = 0.58f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(0.85.dp, Color.White.copy(alpha = 0.30f), CircleShape)
                            .clickable(role = Role.Button) { menuExpanded = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.MoreHoriz, contentDescription = tr("设备选项", "Options"), tint = Color.White.copy(alpha = 0.86f), modifier = Modifier.size(16.dp))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text(tr("重命名设备", "Rename")) },
                            onClick = { menuExpanded = false; onRename() }
                        )
                        DropdownMenuItem(
                            text = { Text(tr("锁屏时钟详情", "Lock Clock")) },
                            onClick = { menuExpanded = false; onOpenClock() }
                        )
                        if (deviceCount > 1) {
                            HorizontalDivider()
                            if (deviceIndex > 0) {
                                DropdownMenuItem(
                                    text = { Text(tr("向左移一位", "Move Left")) },
                                    onClick = { menuExpanded = false; onMoveLeft() }
                                )
                            }
                            if (deviceIndex < deviceCount - 1) {
                                DropdownMenuItem(
                                    text = { Text(tr("向右移一位", "Move Right")) },
                                    onClick = { menuExpanded = false; onMoveRight() }
                                )
                            }
                            if (deviceCount >= 3 && deviceIndex != DeviceOrderManager.centerIndex(deviceCount)) {
                                DropdownMenuItem(
                                    text = { Text(tr("移到正中位置", "Move to Center")) },
                                    onClick = { menuExpanded = false; onMoveCenter() }
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (isDefaultHome) tr("取消默认首屏", "Clear Default Home")
                                        else tr("设为默认首屏", "Set as Default Home")
                                    )
                                },
                                onClick = { menuExpanded = false; onToggleDefault() }
                            )
                            DropdownMenuItem(
                                text = { Text(tr("调整设备排序…", "Reorder Devices…")) },
                                onClick = { menuExpanded = false; onOpenOrderSheet() }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(tr("删除配对", "Remove Pairing"), color = Color(0xFFE5394D)) },
                            onClick = { menuExpanded = false; onRemove() }
                        )
                    }
                }

                val connectGradient = when (presence) {
                    RemotePresenceState.ONLINE -> listOf(Color(0xFF3DF0AD), Color(0xFF0DAD7A))
                    RemotePresenceState.CHECKING -> listOf(Color(0xFF4CC8FF), Color(0xFF2478E8))
                    RemotePresenceState.OFFLINE -> listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.16f))
                }
                val connectGlow = when (presence) {
                    RemotePresenceState.ONLINE -> Color(0xFF28E098)
                    RemotePresenceState.CHECKING -> Color(0xFF3FB8FF)
                    RemotePresenceState.OFFLINE -> Color.Black
                }
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .shadow(
                            elevation = 10.dp,
                            shape = CircleShape,
                            ambientColor = connectGlow,
                            spotColor = connectGlow
                        )
                        .clip(CircleShape)
                        .background(Brush.verticalGradient(connectGradient))
                        .border(
                            1.5.dp,
                            Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0.85f), Color.White.copy(alpha = 0.28f))
                            ),
                            CircleShape
                        )
                        .clickable(role = Role.Button, onClick = onConnect),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.NorthEast,
                        contentDescription = tr("一键连接", "Connect"),
                        tint = Color.White,
                        modifier = Modifier.size(25.dp)
                    )
                }
            }
        }

        Spacer(Modifier.weight(0.4f))

        OpticalUsageBezierCurve(
            weekSec = weekSec,
            selectedDay = safeDay,
            modifier = Modifier.fillMaxWidth().weight(2.2f).heightIn(min = 66.dp)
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
                        .border(0.8.dp, if (active) Color.White else Color.White.copy(alpha = 0.24f), CircleShape)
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
                Modifier.size(24.dp).clip(CircleShape).clickable(role = Role.Button) { onStepPeriod(-1) },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.ChevronLeft, contentDescription = null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(15.dp))
            }
            val periodLabel = if (periodSec != null) "${periods[safePeriod]} ${formatLocalizedDuration(periodSec, isEn)}" else "${periods[safePeriod]} —"
            Text(
                text = "$periodLabel · ${dayShort[safeDay]} ${formatLocalizedDuration(daySec, isEn)}",
                fontSize = 11.5.sp,
                color = Color.White.copy(alpha = 0.86f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            Box(
                Modifier.size(24.dp).clip(CircleShape).clickable(role = Role.Button) { onStepPeriod(1) },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
private fun RemoteBatteryCapsule(
    modifier: Modifier,
    snapshot: RemoteDashboardSnapshot?,
    isEn: Boolean,
    onClick: () -> Unit
) {
    val percent = snapshot?.battery?.coerceIn(0, 100)
    val tone = when {
        percent == null -> OpticalCardTone.BATTERY_SLATE
        percent <= 25 -> OpticalCardTone.BATTERY_LOW
        percent <= 65 -> OpticalCardTone.BATTERY_MID
        else -> OpticalCardTone.BATTERY_HIGH
    }
    val statusTag = when {
        percent == null -> tr("待同步", "Pending")
        percent <= 25 -> tr("电量不足", "Low")
        percent <= 65 -> tr("半格电量", "Medium")
        else -> tr("电量充足", "Healthy")
    }

    OpticalSurface(
        modifier = modifier,
        tone = tone,
        capsule = true,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        onClick = onClick
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(Modifier.height(15.dp), contentAlignment = Alignment.Center) {
                Text(tr("设备电量", "Battery"), fontSize = 11.sp, color = Color.White.copy(alpha = 0.88f))
            }
            Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    OpticalDotMatrixText(
                        text = percent?.toString() ?: "—",
                        dotSize = if (percent == 100) 2.7.dp else 3.1.dp,
                        spacing = 1.15.dp,
                        charGap = 3.4.dp
                    )
                    if (percent != null) {
                        Text(
                            "%",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Light,
                            fontFamily = FontFamily.Monospace,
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
                    Text(statusTag, fontSize = 9.5.sp, color = Color.White.copy(alpha = 0.94f), maxLines = 1)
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
                        .background(if (snapshot?.captureEnabled == true) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.42f))
                )
                Text(
                    text = when {
                        snapshot == null -> tr("连接后同步", "Syncs on connect")
                        snapshot.captureEnabled -> tr("锁屏时钟已开启", "Lock clock on")
                        else -> tr("锁屏时钟已关闭", "Lock clock off")
                    },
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
private fun RemoteNotificationCapsule(
    modifier: Modifier,
    snapshot: RemoteDashboardSnapshot?,
    isEn: Boolean,
    onClick: () -> Unit
) {
    val authorized = snapshot?.notificationAccess == true
    val total = if (authorized) snapshot?.notifications?.sumOf { it.second } ?: 0 else 0
    val statusPill = if (snapshot != null && !authorized) tr("未开启", "Off") else tr("详情 ↗", "View ↗")
    val summary = when {
        snapshot == null -> tr("连接后同步", "Syncs on connect")
        !authorized -> tr("远端未开启同步", "Sync disabled")
        snapshot.notifications.isEmpty() -> tr("暂无活动通知", "No active alerts")
        snapshot.notifications.size == 1 -> "${snapshot.notifications.first().first} ${snapshot.notifications.first().second}"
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
        onClick = onClick
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(Modifier.height(15.dp), contentAlignment = Alignment.Center) {
                Text(tr("远端通知", "Remote Alerts"), fontSize = 11.sp, color = Color.White.copy(alpha = 0.88f))
            }
            Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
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
                    Text(statusPill, fontSize = 9.5.sp, color = Color.White.copy(alpha = 0.94f), maxLines = 1)
                }
            }
            Box(Modifier.height(14.dp), contentAlignment = Alignment.Center) {
                Text(summary, fontSize = 9.5.sp, color = Color.White.copy(alpha = 0.76f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun RemoteNotificationsTabScreen(
    devices: List<PairedRemoteDevice>,
    snapshots: Map<String, RemoteDashboardSnapshot>,
    presenceStates: Map<String, RemotePresenceState>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    isEn: Boolean,
    onClearCached: (String) -> Unit
) {
    val night = LocalIsDarkTheme.current
    val safeIdx = selectedIndex.coerceIn(0, (devices.size - 1).coerceAtLeast(0))
    val currentDevice = devices.getOrNull(safeIdx)
    val snapshot = currentDevice?.let { snapshots[it.id] }
    val total = if (snapshot?.notificationAccess == true) snapshot.notifications.sumOf { it.second } else 0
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
                if (currentDevice != null && total > 0) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.78f else 0.90f))
                            .border(1.dp, Color.White.copy(alpha = if (night) 0.24f else 0.94f), CircleShape)
                            .clickable(role = Role.Button) { onClearCached(currentDevice.id) }
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = Color(0xFFFF5264), modifier = Modifier.size(15.dp))
                        Text(tr("一键清除", "Clear All"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFFF5264))
                    }
                }
            }

            if (devices.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    devices.forEachIndexed { idx, dev ->
                        val active = idx == safeIdx
                        val online = presenceStates[dev.id] == RemotePresenceState.ONLINE
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (active) Color(0xE61A2538)
                                    else MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.7f else 0.85f)
                                )
                                .border(0.9.dp, Color.White.copy(alpha = if (active) 0.42f else 0.6f), CircleShape)
                                .clickable { onSelectedIndexChange(idx) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(if (online) Color(0xFF28E098) else Color.Gray))
                            Text(
                                dev.name,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) Color.White else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            if (currentDevice == null) {
                OpticalSurface(
                    modifier = Modifier.fillMaxWidth(),
                    tone = OpticalCardTone.HERO,
                    heroTheme = HostHeroTheme.OCEAN,
                    radius = 34.dp,
                    padding = 24.dp,
                    fillMaxHeightContent = false
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.NotificationsOff, contentDescription = null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(28.dp))
                        Text(tr("尚未添加远端设备", "No remote device paired"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text(tr("回到「设备」页扫码添加后即可查看远端通知", "Pair a device on the Devices tab first"), fontSize = 12.sp, color = Color.White.copy(alpha = 0.72f))
                    }
                }
            } else {
                OpticalSurface(
                    modifier = Modifier.fillMaxWidth(),
                    tone = OpticalCardTone.HERO,
                    heroTheme = HostHeroTheme.forIndex(safeIdx),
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
                            "${currentDevice.name} · ${tr("活动通知", "Active Alerts")}",
                            fontSize = 13.5.sp,
                            color = Color.White.copy(alpha = 0.88f)
                        )
                        Text(
                            if (isEn) "$total" else "$total 条",
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            color = Color.White
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    if (snapshot != null && snapshot.notificationAccess && snapshot.notifications.isNotEmpty()) {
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
                                    fontFamily = FontFamily.Monospace,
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
                                    snapshot == null -> tr("连接远端设备后自动同步通知统计", "Syncs automatically on connect")
                                    !snapshot.notificationAccess -> tr("被控端尚未开启轻量通知同步", "Sync not enabled on target device")
                                    else -> tr("当前暂无活动通知", "No active notifications")
                                },
                                fontSize = 13.sp,
                                color = Color.White.copy(alpha = 0.78f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteDeviceOrderSheet(
    devices: List<PairedRemoteDevice>,
    defaultDeviceId: String?,
    activeDeviceId: String,
    presenceStates: Map<String, RemotePresenceState>,
    isEn: Boolean,
    onSelectDevice: (Int) -> Unit,
    onMoveDelta: (String, Int) -> Unit,
    onMoveCenter: (String) -> Unit,
    onToggleDefault: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val night = LocalIsDarkTheme.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(tr("调整设备排序", "Reorder Devices"), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = onDismiss) {
                    Text(tr("完成", "Done"), fontWeight = FontWeight.SemiBold)
                }
            }

            // Horizontal order preview matching the Home carousel left-to-right
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                devices.forEachIndexed { idx, dev ->
                    val selected = dev.id == activeDeviceId
                    val isDefault = dev.id == defaultDeviceId
                    val posLabel = DeviceOrderManager.positionLabel(idx, devices.size, isEn)
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (selected) Color(0xE61A2538)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (night) 0.72f else 0.90f)
                            )
                            .border(
                                0.9.dp,
                                Color.White.copy(alpha = if (selected) 0.42f else 0.55f),
                                CircleShape
                            )
                            .clickable { onSelectDevice(idx) }
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (isDefault) {
                            Icon(
                                Icons.Default.Star,
                                contentDescription = null,
                                tint = Color(0xFFFFCA28),
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        if (posLabel != null) {
                            Text(
                                posLabel,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) Color.White.copy(alpha = 0.80f) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            dev.name,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }

            Text(
                tr(
                    "从上到下即主界面从左到右的滑动顺序；点亮 ★ 可将该设备设为每次打开时的默认首屏。",
                    "Top-to-bottom matches the left-to-right Home carousel. Tap ★ to open directly on that device."
                ),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                devices.forEachIndexed { idx, dev ->
                    val isDefault = dev.id == defaultDeviceId
                    val isCenter = devices.size >= 3 && devices.size % 2 == 1 && idx == DeviceOrderManager.centerIndex(devices.size)
                    val posLabel = DeviceOrderManager.positionLabel(idx, devices.size, isEn)
                    val online = presenceStates[dev.id] == RemotePresenceState.ONLINE
                    val badgeColor = if (isCenter) Color(0xFF1BB7E5) else Color(0xFF28E098)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.56f))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(badgeColor.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "${idx + 1}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = badgeColor
                            )
                        }

                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    Modifier
                                        .size(6.5.dp)
                                        .clip(CircleShape)
                                        .background(if (online) Color(0xFF28E098) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                                )
                                Text(
                                    dev.name,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (posLabel != null) {
                                Text(
                                    posLabel,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (isCenter) badgeColor else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (devices.size >= 3 && !isCenter) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                    .clickable(role = Role.Button) { onMoveCenter(dev.id) }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    tr("置中", "Center"),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        IconButton(
                            onClick = { onToggleDefault(dev.id) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                if (isDefault) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = if (isDefault) tr("取消默认首屏", "Clear default") else tr("设为默认首屏", "Set as default"),
                                tint = if (isDefault) Color(0xFFF5B400) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                        }

                        IconButton(
                            onClick = { onMoveDelta(dev.id, -1) },
                            enabled = idx > 0,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowUp,
                                contentDescription = tr("向左移一位", "Move left"),
                                tint = if (idx > 0) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f)
                            )
                        }

                        IconButton(
                            onClick = { onMoveDelta(dev.id, 1) },
                            enabled = idx < devices.lastIndex,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowDown,
                                contentDescription = tr("向右移一位", "Move right"),
                                tint = if (idx < devices.lastIndex) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteClockSheet(
    deviceName: String,
    snapshot: RemoteDashboardSnapshot?,
    isEn: Boolean,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("$deviceName · ${tr("锁屏时钟", "Lock Clock")}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            val bmp = snapshot?.clockImage?.takeIf { snapshot.captureEnabled }
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).clip(RoundedCornerShape(18.dp)).background(Color.Black)
                )
                val ts = if (snapshot.capturedAtMs > 0) {
                    Instant.ofEpochMilli(snapshot.capturedAtMs).atZone(snapshot.zoneId()).format(ctrlStampFmt)
                } else ""
                Text("${tr("最近快照", "Captured")} $ts", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(
                    when {
                        snapshot == null -> tr("首次连接后将同步远端设备的时区与锁屏时钟快照。", "Timezone and lock clock snapshot sync on first connection.")
                        !snapshot.captureEnabled -> tr("被控端未开启锁屏时钟快照，当前仅按远端时区显示时间。", "Lock clock capture is disabled on target host.")
                        else -> tr("已开启锁屏时钟，等待远控期间出现可采集的锁屏画面。", "Waiting for a readable lock screen during remote control.")
                    },
                    fontSize = 13.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
