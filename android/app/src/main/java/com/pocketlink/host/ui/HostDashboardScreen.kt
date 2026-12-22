package com.pocketlink.host.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketlink.host.activation.HyperOsChecklistState
import com.pocketlink.host.crypto.HostIdentity
import com.pocketlink.host.service.DashboardSnapshot
import com.pocketlink.host.service.HostDashboard
import com.pocketlink.host.service.HostServiceState
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// Adaptive Liquid Glass tokens harmonized with the iOS 27 visual system.
private val Ink: Color @Composable get() = MaterialTheme.colorScheme.onSurface
private val Pencil: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val Leaf = Color(0xFF1CD48C)
private val CyanGlass = Color(0xFF2CB5FF)
private val Coral = Color(0xFFFF4D62)
private val Amber = Color(0xFFFFA537)
private val Mist: Color @Composable get() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
private val Mono = FontFamily.Monospace
private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
private val dayFormat = DateTimeFormatter.ofPattern("M月d日  EEEE", Locale.CHINA)
private val stampFormat = DateTimeFormatter.ofPattern("MM/dd HH:mm")

@Composable
internal fun HostDashboardScreen(
    identity: HostIdentity,
    serviceState: HostServiceState,
    checklist: HyperOsChecklistState,
    activationReady: Boolean,
    activeBackendName: String,
    notifSyncEnabled: Boolean,
    onToggleService: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWizard: () -> Unit,
    onGrantListener: () -> Unit,
    onToggleNotifSync: (Boolean) -> Unit,
    onResetPairing: () -> Unit
) {
    val snapshot by HostDashboard.state.collectAsStateWithLifecycle()
    var showClock by rememberSaveable { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var showQrSheet by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(serviceState.streamingActive) {
        while (true) {
            now = ZonedDateTime.now()
            delay(if (serviceState.streamingActive) 1_000L else 60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    Scaffold(containerColor = Color.Transparent) { insets ->
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(insets),
            contentAlignment = Alignment.TopCenter
        ) {
            val stacked = maxWidth < 330.dp || LocalDensity.current.fontScale > 1.24f
            val inset = if (maxWidth < 380.dp) 14.dp else 19.dp
            Column(
                modifier = Modifier.widthIn(max = 620.dp).fillMaxSize()
                    .verticalScroll(rememberScrollState()).padding(horizontal = inset)
                    .padding(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "PocketLink", fontSize = 28.sp, fontWeight = FontWeight.Black,
                        letterSpacing = (-1.2).sp, color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "被控端", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalIconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.size(46.dp).border(
                            1.dp,
                            Color.White.copy(alpha = if (isSystemInDarkTheme()) 0.24f else 0.85f),
                            CircleShape
                        ),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "设置")
                    }
                }
                Plate(Modifier.fillMaxWidth()) {
                    if (stacked) {
                        ClockFace(snapshot, now, { showClock = true }, Modifier.fillMaxWidth().height(186.dp))
                        Usage(snapshot, now.dayOfWeek.value, Modifier.fillMaxWidth().padding(top = 10.dp))
                    } else {
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            ClockFace(snapshot, now, { showClock = true }, Modifier.weight(.46f).fillMaxHeight())
                            Usage(snapshot, now.dayOfWeek.value, Modifier.weight(.54f))
                        }
                    }
                }
                WidgetPair(stacked, left = { modifier ->
                    Standby(modifier, serviceState, activationReady, now, onToggleService)
                }, right = { modifier ->
                    PairDevice(modifier, identity.deviceName, serviceState) { showQrSheet = true }
                })
                WidgetPair(stacked, left = { modifier ->
                    Permissions(modifier, checklist, activationReady, activeBackendName, onOpenWizard)
                }, right = { modifier ->
                    NotificationOverview(
                        modifier, snapshot, notifSyncEnabled, checklist.notificationListenerEnabled,
                        onToggleNotifSync, onDetails = { showDetails = true }
                    )
                })
                BatteryFooter(snapshot.battery)
            }
        }
    }
    if (showQrSheet) {
        PairingQrBottomSheet(identity, serviceState, activationReady, { showQrSheet = false }, onResetPairing)
    }
    if (showClock) ClockSheet(snapshot) { showClock = false }
    if (showDetails) {
        NotificationSheet(snapshot, notifSyncEnabled, checklist.notificationListenerEnabled, onGrantListener) {
            showDetails = false
        }
    }
}

@Composable
private fun WidgetPair(
    stacked: Boolean,
    left: @Composable (Modifier) -> Unit,
    right: @Composable (Modifier) -> Unit
) {
    if (stacked) {
        left(Modifier.fillMaxWidth())
        right(Modifier.fillMaxWidth())
    } else {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            left(Modifier.weight(1f).fillMaxHeight())
            right(Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun Plate(
    modifier: Modifier,
    onClick: (() -> Unit)? = null,
    label: String? = null,
    padding: Int = 12,
    content: @Composable ColumnScope.() -> Unit
) {
    val night = isSystemInDarkTheme()
    val shape = RoundedCornerShape(28.dp)
    val glassFill = if (night) {
        Brush.linearGradient(
            colors = listOf(Color(0xD81B273F), Color(0xBC101828)),
            start = Offset.Zero,
            end = Offset(480f, 520f)
        )
    } else {
        Brush.linearGradient(
            colors = listOf(Color(0xEBFFFFFF), Color(0xC9F1F6FE)),
            start = Offset.Zero,
            end = Offset(480f, 520f)
        )
    }
    val rimBrush = Brush.linearGradient(
        colors = if (night) {
            listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.20f))
        } else {
            listOf(Color.White.copy(alpha = 0.96f), Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.78f))
        }
    )
    val contentInk = MaterialTheme.colorScheme.onSurface
    Box(
        modifier
            .shadow(if (night) 16.dp else 10.dp, shape, ambientColor = Color.Black.copy(alpha = 0.24f), spotColor = Color.Black.copy(alpha = 0.22f))
            .clip(shape)
            .background(glassFill)
            .border(1.dp, rimBrush, shape)
            .then(if (onClick == null) Modifier else Modifier.clickable(
                role = Role.Button, onClickLabel = label, onClick = onClick
            ))
    ) {
        CompositionLocalProvider(LocalContentColor provides contentInk) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(padding.dp),
                content = content
            )
        }
    }
}

@Composable
private fun ClockFace(
    data: DashboardSnapshot, now: ZonedDateTime, onClick: () -> Unit, modifier: Modifier
) {
    val image = data.clockImage?.takeIf { data.captureEnabled }
    Box(
        modifier.clip(RoundedCornerShape(17.dp)).background(Color(0xFF171E20))
            .clickable(role = Role.Button, onClickLabel = "锁屏时钟设置", onClick = onClick)
    ) {
        if (image == null) {
            MistClockArt(Modifier.matchParentSize())
            Column(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    now.format(clockFormat), fontSize = 26.sp, fontWeight = FontWeight.SemiBold,
                    lineHeight = 32.sp, fontFamily = Mono, letterSpacing = (-1).sp, color = Color.White
                )
                Text(now.format(dayFormat), fontSize = 11.sp, color = Color(0xDEFFFFFF), lineHeight = 17.sp)
            }
        } else {
            // A blurred continuation fills unused space without clipping the time or date.
            val bitmap = remember(image) { image.asImageBitmap() }
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                Image(
                    bitmap = bitmap, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize().blur(18.dp), alpha = .5f
                )
            }
            Image(
                bitmap = bitmap, contentDescription = "被控端锁屏日期和时间截图",
                contentScale = ContentScale.Fit, modifier = Modifier.matchParentSize().padding(bottom = 25.dp)
            )
            Text(
                "截图 · " + stamp(data.capturedAtMs),
                color = Color.White, fontSize = 10.sp, fontFamily = Mono,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp)
                    .background(Color(0x8F141A1D), CircleShape).padding(horizontal = 6.dp)
            )
        }
        if (image == null) {
            Row(
                Modifier.padding(8.dp).clip(CircleShape).background(Color(0xB2202627))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Lock, null, tint = Color.White, modifier = Modifier.size(12.dp))
                Text(
                    if (data.captureEnabled) "等待锁屏" else "锁屏时钟",
                    fontSize = 10.sp, lineHeight = 13.sp, color = Color.White
                )
            }
        }
    }
}

private fun stamp(epochMs: Long): String = if (epochMs > 0) {
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(stampFormat)
} else "时间未知"

private fun duration(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    return String.format(Locale.ROOT, "%02d:%02d:%02d", safe / 3600, safe / 60 % 60, safe % 60)
}

@Composable
private fun Usage(data: DashboardSnapshot, day: Int, modifier: Modifier) {
    var period by rememberSaveable { mutableIntStateOf(0) }
    val periods = listOf("今日", "本周", "本月", "累计")
    val seconds = data.durationSec.getOrNull(period) ?: 0L
    val days = data.weekSec
    val peak = (days.maxOrNull() ?: 0L).coerceAtLeast(1L)
    Column(
        modifier.clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClickLabel = "切换控制时长") { period = (period + 1) % 4 }
            .padding(top = 5.dp, bottom = 3.dp, end = 3.dp, start = 1.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${periods[period]}控制时长", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                lineHeight = 16.sp, color = Pencil, modifier = Modifier.weight(1f)
            )
            Icon(Icons.Default.SwapHoriz, null, tint = Pencil, modifier = Modifier.size(17.dp))
        }
        Text(
            duration(seconds),
            fontSize = if (seconds >= 360_000L) 19.sp else 23.sp,
            lineHeight = 32.sp, fontWeight = FontWeight.Bold, fontFamily = Mono,
            letterSpacing = (-.8).sp, color = Ink
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 3.dp, bottom = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            periods.forEachIndexed { index, label ->
                val active = period == index
                Text(
                    label, fontSize = 10.sp, lineHeight = 17.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (active) Color(0xFF06291B) else Pencil,
                    modifier = Modifier.weight(1f).clip(CircleShape)
                        .background(if (active) Leaf.copy(alpha = 0.85f) else Mist)
                        .clickable(role = Role.Button) { period = index }
                        .padding(vertical = 2.dp)
                )
            }
        }
        Text("本周分布", color = Pencil, fontSize = 10.sp, lineHeight = 14.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            "一二三四五六日".forEachIndexed { index, label ->
                val value = days.getOrNull(index) ?: 0L
                Column(
                    Modifier.weight(1f).semantics(mergeDescendants = true) {
                        contentDescription = "周$label 控制时长 ${duration(value)}"
                    },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Canvas(
                        Modifier.fillMaxWidth().padding(top = 4.dp).height(32.dp)
                            .clip(CircleShape).background(Mist)
                    ) {
                        val bar = if (day == index + 1) CyanGlass else Leaf
                        val filled = if (value > 0L) (size.height * value.toFloat() / peak).coerceAtLeast(3.dp.toPx()) else 0f
                        if (filled > 0f) {
                            drawRoundRect(
                                Brush.verticalGradient(listOf(bar, bar.copy(alpha = 0.65f))),
                                Offset(0f, size.height - filled),
                                Size(size.width, filled),
                                CornerRadius(size.width / 2f)
                            )
                        }
                    }
                    Text(
                        label.toString(), fontSize = 10.sp, lineHeight = 16.sp,
                        fontWeight = if (day == index + 1) FontWeight.Bold else FontWeight.Normal,
                        color = if (day == index + 1) CyanGlass else Pencil
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoText(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 12.sp, lineHeight = 17.sp, color = Pencil, modifier = modifier)
}

@Composable
private fun WidgetHeading(title: String, icon: ImageVector, dot: Color? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (dot != null) Signal(dot)
        Text(
            title, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Ink, lineHeight = 17.sp,
            modifier = Modifier.weight(1f)
        )
        Icon(icon, null, tint = Pencil, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun Signal(tint: Color) {
    Box(Modifier.size(12.dp).background(tint.copy(alpha = .16f), CircleShape).padding(2.dp)
        .background(tint, CircleShape))
}

@Composable
private fun Standby(
    modifier: Modifier, state: HostServiceState, ready: Boolean, now: ZonedDateTime, onToggle: () -> Unit
) {
    val live = state.streamingActive
    val running = state.serviceRunning
    val online = state.signalingConnected
    val uptime = if (state.streamingStartedAtMs > 0L) {
        (now.toInstant().toEpochMilli() - state.streamingStartedAtMs) / 1_000L
    } else 0L
    val status = when {
        live -> "Live · ${duration(uptime)}"
        state.videoStage != null -> "iPhone · 连接状态"
        online -> "已在线 · 低功耗待机"
        running -> state.signalingStatus
        else -> "待机未开启"
    }
    val title = when {
        live -> "正在向 iPhone 传送画面"
        state.videoStage != null -> state.videoStage.label
        online && !ready -> "已在线，待激活"
        online -> "已就绪，等待连接"
        running -> "正在连接信令服务"
        else -> "一键开启远程待命"
    }
    val tint = when {
        live -> Coral
        online -> Leaf
        running -> Amber
        else -> Color(0xFFA0A4A4)
    }

    Plate(modifier, padding = 14) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Signal(tint)
            Text(
                status, color = Pencil, fontSize = 11.sp, lineHeight = 16.sp,
                fontFamily = if (live) Mono else FontFamily.Default
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(title, fontWeight = FontWeight.Bold, color = Ink, fontSize = 17.sp, lineHeight = 23.sp)
        if (live) {
            val s = state.liveStats
            InfoText(
                if (s.width > 0) "${s.width}×${s.height} · ${s.fps} fps · ${s.kbps} kbps" else "端到端加密画面传输中",
                Modifier.padding(top = 5.dp)
            )
        } else if (!ready) {
            InfoText("点下方「免弹窗权限与保活」，任选一种方式激活", Modifier.padding(top = 5.dp))
        }
        Spacer(Modifier.height(12.dp))
        Spacer(Modifier.weight(1f))
        val colors = when {
            live -> listOf(Color(0xFFFF6476), Color(0xFFCC2038))
            running -> listOf(Color(0xFF394964), Color(0xFF1D283D))
            else -> listOf(Color(0xFF8EFAD0), Color(0xFF1CD48C))
        }
        Box(
            Modifier.fillMaxWidth().shadow(6.dp, CircleShape).clip(CircleShape)
                .background(Brush.verticalGradient(colors))
                .border(1.dp, Color.White.copy(alpha = .52f), CircleShape)
                .clickable(role = Role.Button, onClick = onToggle)
                .heightIn(min = 46.dp).padding(horizontal = 4.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                when { state.videoStage != null -> "停止控制"; running -> "停止待机"; else -> "开启远控待机" },
                color = if (running || live) Color.White else Color(0xFF06291A),
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp
            )
        }
    }
}

@Composable
private fun PairDevice(modifier: Modifier, name: String, state: HostServiceState, onClick: () -> Unit) {
    Plate(modifier, onClick, "查看配对二维码", 14) {
        WidgetHeading(
            "IPHONE 配对", Icons.Default.QrCode2,
            when { state.streamingActive -> Coral; state.clientOnline -> Leaf; else -> null }
        )
        Spacer(Modifier.weight(1f))
        PairedHandsets(Modifier.fillMaxWidth().padding(vertical = 12.dp).height(50.dp))
        Spacer(Modifier.weight(1f))
        Text(name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Ink, lineHeight = 21.sp)
        InfoText(
            when {
                state.streamingActive -> "正在向 iPhone 传送画面"
                state.videoStage != null -> state.videoStage.label
                state.clientOnline -> "iPhone 已在线 · 点此查看二维码"
                else -> "点此展示面对面扫码二维码"
            },
            Modifier.padding(top = 3.dp)
        )
    }
}

@Composable
private fun Permissions(
    modifier: Modifier, checklist: HyperOsChecklistState, ready: Boolean, name: String, onClick: () -> Unit
) {
    Plate(modifier, onClick, "打开引导", 14) {
        WidgetHeading("免弹窗权限与保活", Icons.Default.ChevronRight)
        Spacer(Modifier.height(12.dp))
        Spacer(Modifier.weight(1f))
        EventRow(
            if (ready) "$name 已就绪" else "需要完成初始权限引导",
            if (ready) Leaf else Amber
        )
        Spacer(Modifier.height(7.dp))
        EventRow(
            if (checklist.batteryOptimizationIgnored) "已开启省电无限制 · 点此随时复查"
            else "建议完成 4 步向导，确保息屏随时可唤醒",
            if (checklist.batteryOptimizationIgnored) Leaf else Amber
        )
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun EventRow(text: String, tint: Color) {
    Row(
        Modifier.fillMaxWidth().background(Mist, RoundedCornerShape(10.dp))
            .padding(8.dp).height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Spacer(Modifier.width(3.dp).fillMaxHeight().background(tint, CircleShape))
        Text(text, fontSize = 12.sp, color = Ink, fontWeight = FontWeight.Medium, lineHeight = 17.sp)
    }
}

@Composable
private fun NotificationOverview(
    modifier: Modifier, data: DashboardSnapshot, enabled: Boolean, permission: Boolean,
    onToggle: (Boolean) -> Unit, onDetails: () -> Unit
) {
    val authorized = enabled && permission && data.notificationAccess
    Plate(modifier, onDetails, "查看各应用活动通知", 14) {
        WidgetHeading("轻量通知同步", Icons.Default.ChevronRight)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                if (authorized) "${data.notifications.sumOf { it.second }} 条" else "—",
                fontSize = 18.sp, fontFamily = Mono, fontWeight = FontWeight.Bold, color = Ink,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = enabled, onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF25BC69),
                    uncheckedThumbColor = Color(0xFFFDFDFD), uncheckedTrackColor = Color(0xFFBEC2C1),
                    uncheckedBorderColor = Color.Transparent
                ),
                modifier = Modifier.semantics { contentDescription = "轻量通知同步" }
            )
        }
        if (authorized && data.notifications.isNotEmpty()) {
            data.notifications.take(2).forEachIndexed { index, (name, count) ->
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Signal(if (index == 0) Coral else Amber)
                    Text(
                        name, color = Ink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        lineHeight = 16.sp, modifier = Modifier.weight(1f)
                    )
                    Text("$count", color = Ink, fontFamily = Mono, fontSize = 12.sp, lineHeight = 16.sp)
                }
            }
        } else if (authorized) {
            InfoText("暂无活动通知")
        } else {
            Icon(
                Icons.Default.Notifications, null, modifier = Modifier.size(25.dp),
                tint = if (enabled) Amber else Color(0xFF878D8A)
            )
        }
        Spacer(Modifier.height(6.dp))
        Spacer(Modifier.weight(1f))
        InfoText(
            when {
                !enabled -> "可选开关 · 关闭不影响远控"
                !permission -> "需在系统授予通知使用权"
                !data.notificationAccess -> "等待系统同步通知"
                else -> "已开启 · 连接时同步最近 20 条通知"
            }
        )
    }
}

@Composable
private fun BatteryFooter(level: Int?) {
    Plate(Modifier.fillMaxWidth(), padding = 14) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(15.dp)) {
            val percent = level?.coerceIn(0, 100)
            val tint = when {
                percent == null -> Pencil
                percent <= 20 -> Coral
                percent <= 35 -> Amber
                else -> Leaf
            }
            Column(Modifier.width(85.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (percent == null) "电池" else "$percent%",
                    fontFamily = Mono, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink
                )
                Canvas(
                    Modifier.fillMaxWidth().padding(top = 6.dp).height(11.dp)
                        .clip(CircleShape).background(Mist)
                        .semantics { contentDescription = "手机电量" }
                ) {
                    val end = size.width * (percent ?: 0) / 100f
                    if (end > 0) clipRect(right = end) {
                        drawRoundRect(
                            Brush.horizontalGradient(listOf(tint, tint.copy(alpha = .72f))),
                            cornerRadius = CornerRadius(size.height / 2f)
                        )
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Text("长期插电放在桌面？", color = Ink, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                InfoText("建议在手机「电池保护」中开启 80% 充电上限以延长电池寿命", Modifier.padding(top = 3.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClockSheet(data: DashboardSnapshot, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("锁屏时钟", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                "开启后，仅在 iPhone 已连接并显示锁屏时，自动截取锁屏上方的日期与时间区域，同步给已配对的 iPhone。该区域可能包含你放在时钟附近的其他内容。",
                fontSize = 14.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("自动截取锁屏时钟", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(
                    checked = data.captureEnabled, onCheckedChange = { HostDashboard.setCaptureEnabled(it) },
                    modifier = Modifier.semantics { contentDescription = "自动截取锁屏时钟" }
                )
            }
            val image = data.clockImage?.takeIf { data.captureEnabled }
            if (image != null) {
                Image(
                    bitmap = image.asImageBitmap(), contentDescription = "最近一次锁屏时钟截图",
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)
                        .clip(RoundedCornerShape(18.dp)).background(Color.Black)
                )
                Text("最近截图 · ${stamp(data.capturedAtMs)}", fontSize = 13.sp)
            } else {
                Text(
                    if (data.captureEnabled) "等待下一次可读取的锁屏画面。没有截图时显示本机当前时间。"
                    else "当前显示本机时间。关闭自动截取会清除本机保存的锁屏截图。",
                    fontSize = 13.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationSheet(
    data: DashboardSnapshot, enabled: Boolean, hasListener: Boolean,
    onGrantListener: () -> Unit, onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("各应用活动通知", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                when {
                    !enabled -> "如需要统计，请先开启主页「轻量通知同步」。"
                    !data.notificationAccess -> "请在系统中授予通知使用权，并等待同步。"
                    data.notifications.isEmpty() -> "当前没有活动通知。"
                    else -> "按系统通知栏中仍存在的通知统计。应用合并通知时，条数可能与应用内未读消息数不同。"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 21.sp
            )
            if (enabled && !hasListener) {
                OutlinedButton(onClick = onGrantListener) { Text("前往系统授予通知使用权") }
            }
            if (enabled && data.notificationAccess) {
                data.notifications.forEach { (name, count) ->
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(name, modifier = Modifier.weight(1f))
                        Text("$count 条", fontFamily = Mono, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
