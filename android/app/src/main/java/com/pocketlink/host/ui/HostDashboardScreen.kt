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
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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

private val Leaf = Color(0xFF28E098)
private val CyanGlass = Color(0xFF42C4FF)
private val Coral = Color(0xFFFF5264)
private val Amber = Color(0xFFFFAF38)
private val Mono = FontFamily.Monospace
private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
private val stampFormat = DateTimeFormatter.ofPattern("MM/dd HH:mm")

private enum class OpticalCardTone {
    HERO,
    BATTERY_HIGH,
    BATTERY_MID,
    BATTERY_LOW,
    BATTERY_SLATE,
    COBALT
}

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
    val isEn = LocalAppEnglish.current
    val night = LocalIsDarkTheme.current
    val snapshot by HostDashboard.state.collectAsStateWithLifecycle()
    var showClock by rememberSaveable { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var showQrSheet by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    var selectedDay by rememberSaveable { mutableIntStateOf((ZonedDateTime.now().dayOfWeek.value - 1).coerceIn(0, 6)) }
    var periodIndex by rememberSaveable { mutableIntStateOf(0) }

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
            val stacked = maxWidth < 340.dp || LocalDensity.current.fontScale > 1.24f
            val inset = if (maxWidth < 380.dp) 16.dp else 20.dp
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = inset)
                    .padding(top = 12.dp, bottom = 30.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header: PocketLink + Host pill + QR & Settings actions
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "PocketLink",
                        fontSize = 27.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.8).sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = tr("被控端", "Host"),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.72f else 0.85f))
                            .border(
                                1.dp,
                                Color.White.copy(alpha = if (night) 0.22f else 0.90f),
                                CircleShape
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    HeaderGlassPillButton(
                        night = night,
                        label = tr("配对码", "Pair QR"),
                        icon = Icons.Default.QrCode2,
                        onClick = { showQrSheet = true }
                    )
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.72f else 0.86f))
                            .border(
                                1.dp,
                                Color.White.copy(alpha = if (night) 0.24f else 0.92f),
                                CircleShape
                            )
                            .clickable(role = Role.Button, onClick = onOpenSettings),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Tune,
                            contentDescription = tr("设置", "Settings"),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                // Optical Frosted Hero Card (matching iOS Scheme 2, 34.dp rounded rectangle)
                OpticalHeroCard(
                    identity = identity,
                    snapshot = snapshot,
                    serviceState = serviceState,
                    now = now,
                    selectedDay = selectedDay,
                    periodIndex = periodIndex,
                    isEn = isEn,
                    onSelectDay = { selectedDay = it },
                    onStepPeriod = { delta -> periodIndex = (periodIndex + delta + 4) % 4 },
                    onShowQr = { showQrSheet = true },
                    onToggleService = onToggleService
                )

                // Row 1: Dynamic Battery Optical Card + Cobalt Notification Optical Card (34.dp squircles)
                WidgetPair(
                    stacked = stacked,
                    left = { modifier ->
                        OpticalBatteryCard(
                            modifier = modifier,
                            snapshot = snapshot,
                            isEn = isEn,
                            onClick = { showClock = true }
                        )
                    },
                    right = { modifier ->
                        OpticalNotificationCard(
                            modifier = modifier,
                            snapshot = snapshot,
                            enabled = notifSyncEnabled,
                            permission = checklist.notificationListenerEnabled,
                            isEn = isEn,
                            onToggle = onToggleNotifSync,
                            onDetails = { showDetails = true }
                        )
                    }
                )

                // Row 2: Standby Control + Permissions & Keep-Alive (matching 34.dp optical glass)
                WidgetPair(
                    stacked = stacked,
                    left = { modifier ->
                        StandbyOpticalCard(
                            modifier = modifier,
                            state = serviceState,
                            ready = activationReady,
                            now = now,
                            isEn = isEn,
                            onToggle = onToggleService
                        )
                    },
                    right = { modifier ->
                        PermissionsOpticalCard(
                            modifier = modifier,
                            checklist = checklist,
                            ready = activationReady,
                            backendName = activeBackendName,
                            isEn = isEn,
                            onClick = onOpenWizard
                        )
                    }
                )

                // Subtle Battery Care Footer
                OpticalSurface(
                    modifier = Modifier.fillMaxWidth(),
                    tone = OpticalCardTone.HERO,
                    radius = 26.dp,
                    padding = 15.dp
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("80%", fontFamily = Mono, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                tr("长期插电放在桌面？", "Always plugged in on your desk?"),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                tr("建议在手机「电池保护」中开启 80% 充电上限以延长电池寿命",
                                    "Enable an 80% charge limit in Android Battery Protection to preserve battery health."),
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showQrSheet) {
        PairingQrBottomSheet(identity, serviceState, activationReady, { showQrSheet = false }, onResetPairing)
    }
    if (showClock) {
        ClockSheet(snapshot) { showClock = false }
    }
    if (showDetails) {
        NotificationSheet(snapshot, notifSyncEnabled, checklist.notificationListenerEnabled, onGrantListener) {
            showDetails = false
        }
    }
}

@Composable
private fun HeaderGlassPillButton(
    night: Boolean,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .height(40.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.72f else 0.86f))
            .border(1.dp, Color.White.copy(alpha = if (night) 0.24f else 0.92f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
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
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            left(Modifier.weight(1f).fillMaxHeight())
            right(Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun OpticalSurface(
    modifier: Modifier,
    tone: OpticalCardTone,
    radius: Dp = 34.dp,
    padding: Dp = 18.dp,
    onClick: (() -> Unit)? = null,
    clickLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(radius)
    val rimBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.62f),
            Color.White.copy(alpha = 0.22f),
            Color.White.copy(alpha = 0.42f)
        )
    )
    Box(
        modifier
            .shadow(
                elevation = 16.dp,
                shape = shape,
                ambientColor = Color(0x40060C18),
                spotColor = Color(0x40060C18)
            )
            .clip(shape)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val sheen = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.18f), Color.Transparent, Color.White.copy(alpha = 0.06f))
                )
                onDrawBehind {
                    when (tone) {
                        OpticalCardTone.HERO -> {
                            drawRect(Color(0xD91A2230))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xA6324259), Color.Transparent),
                                    center = Offset(w * 0.18f, h * 0.12f),
                                    radius = maxOf(w, h) * 0.72f
                                )
                            )
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0x708C6EA0), Color.Transparent),
                                    center = Offset(w * 0.88f, h * 0.52f),
                                    radius = maxOf(w, h) * 0.68f
                                )
                            )
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0x6E4D9EB8), Color.Transparent),
                                    center = Offset(w * 0.48f, h * 0.96f),
                                    radius = maxOf(w, h) * 0.68f
                                )
                            )
                        }
                        OpticalCardTone.BATTERY_HIGH -> {
                            drawRect(Color(0xDF143640))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xDE22E09A), Color(0x8E2AA89F), Color(0x6614323D)),
                                    center = Offset(w * 0.50f, h * 0.06f),
                                    radius = maxOf(w, h) * 0.95f
                                )
                            )
                        }
                        OpticalCardTone.BATTERY_MID -> {
                            drawRect(Color(0xE04A2B18))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xEBFFB638), Color(0xB0E67A2C), Color(0x70522E1A)),
                                    center = Offset(w * 0.50f, h * 0.08f),
                                    radius = maxOf(w, h) * 0.95f
                                )
                            )
                        }
                        OpticalCardTone.BATTERY_LOW -> {
                            drawRect(Color(0xE44A1624))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xF0FF5266), Color(0xC2D12E50), Color(0x784E1826)),
                                    center = Offset(w * 0.50f, h * 0.10f),
                                    radius = maxOf(w, h) * 0.95f
                                )
                            )
                        }
                        OpticalCardTone.BATTERY_SLATE -> {
                            drawRect(Color(0xDB263040))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xA65C708C), Color(0x702A3446)),
                                    center = Offset(w * 0.50f, h * 0.12f),
                                    radius = maxOf(w, h) * 0.92f
                                )
                            )
                        }
                        OpticalCardTone.COBALT -> {
                            drawRect(Color(0xDF283354))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xDE4D63A3), Color(0xA07080B8), Color(0x7490A4D0)),
                                    center = Offset(w * 0.50f, h * 0.08f),
                                    radius = maxOf(w, h) * 0.98f
                                )
                            )
                        }
                    }
                    drawRect(sheen)
                }
            }
            .border(1.dp, rimBrush, shape)
            .then(
                if (onClick == null) Modifier
                else Modifier.clickable(role = Role.Button, onClickLabel = clickLabel, onClick = onClick)
            )
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(padding),
                content = content
            )
        }
    }
}

@Composable
private fun OpticalHeroCard(
    identity: HostIdentity,
    snapshot: DashboardSnapshot,
    serviceState: HostServiceState,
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
        modifier = Modifier.fillMaxWidth(),
        tone = OpticalCardTone.HERO,
        radius = 34.dp,
        padding = 20.dp
    ) {
        // Top row: Device Name + Live Status + Clock + Quick Actions
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = identity.deviceName,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusDot)
                    )
                    Text(
                        text = statusText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (serviceState.signalingConnected || serviceState.streamingActive) {
                            Color(0xFF8FFAD0)
                        } else {
                            Color.White.copy(alpha = 0.72f)
                        }
                    )
                    Text(
                        text = "· ${now.format(clockFormat)}",
                        fontSize = 11.5.sp,
                        fontFamily = Mono,
                        color = Color.White.copy(alpha = 0.65f)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.11f))
                        .border(1.dp, Color.White.copy(alpha = 0.30f), CircleShape)
                        .clickable(role = Role.Button, onClick = onShowQr),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = tr("配对二维码", "Pairing QR"), tint = Color.White, modifier = Modifier.size(18.dp))
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (serviceState.serviceRunning) Leaf.copy(alpha = 0.24f)
                            else Color.White.copy(alpha = 0.12f)
                        )
                        .border(
                            1.1.dp,
                            if (serviceState.serviceRunning) Leaf.copy(alpha = 0.78f)
                            else Color.White.copy(alpha = 0.45f),
                            CircleShape
                        )
                        .clickable(role = Role.Button, onClick = onToggleService),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.PowerSettingsNew,
                        contentDescription = tr("开关待机", "Toggle Standby"),
                        tint = Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Interactive Smooth Glowing Bezier Curve (Mon–Sun)
        OpticalUsageBezierCurve(
            weekSec = weekSec,
            selectedDay = safeDay,
            modifier = Modifier.fillMaxWidth().height(76.dp)
        )

        Spacer(Modifier.height(10.dp))

        // 7 Circular Mon–Sun Selector Pills
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            days.forEachIndexed { idx, label ->
                val active = idx == safeDay
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(if (active) Color.White else Color.White.copy(alpha = 0.05f))
                        .border(
                            1.dp,
                            if (active) Color.White else Color.White.copy(alpha = 0.28f),
                            CircleShape
                        )
                        .clickable(role = Role.Button) { onSelectDay(idx) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) Color(0xFF101622) else Color.White.copy(alpha = 0.76f)
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Bottom Period Switcher (< 累计 56 分钟 · 周三 12 分钟 >)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onStepPeriod(-1) },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.ChevronLeft, contentDescription = null, tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(17.dp))
            }
            Text(
                text = "${periods[safePeriod]} ${formatLocalizedDuration(periodSec, isEn)} · ${dayShortNames[safeDay]} ${formatLocalizedDuration(daySec, isEn)}",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.90f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onStepPeriod(1) },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(17.dp))
            }
        }
    }
}

@Composable
private fun OpticalUsageBezierCurve(
    weekSec: List<Long>,
    selectedDay: Int,
    modifier: Modifier
) {
    Canvas(modifier) {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val insetX = 16.dp.toPx()
        val topPad = 14.dp.toPx()
        val bottomY = h - 10.dp.toPx()
        val peak = (weekSec.maxOrNull() ?: 0L).coerceAtLeast(60L).toFloat()
        val hasAny = weekSec.any { it > 0L }

        val dashGuide = PathEffect.dashPathEffect(floatArrayOf(5f, 8f), 0f)
        listOf(bottomY, topPad + (bottomY - topPad) * 0.48f).forEachIndexed { idx, y ->
            drawLine(
                color = Color.White.copy(alpha = if (idx == 0) 0.22f else 0.11f),
                start = Offset(4.dp.toPx(), y),
                end = Offset(w - 4.dp.toPx(), y),
                strokeWidth = 1.dp.toPx(),
                pathEffect = dashGuide
            )
        }

        val pts = List(7) { i ->
            val x = insetX + (i / 6f) * (w - insetX * 2f).coerceAtLeast(1f)
            val v = (weekSec.getOrNull(i) ?: 0L).coerceAtLeast(0L).toFloat()
            val norm = if (hasAny) (v / peak) else 0.14f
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

        drawPath(
            path = curve,
            color = Color.White.copy(alpha = 0.24f),
            style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = curve,
            color = Color.White.copy(alpha = 0.92f),
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val focus = pts[selectedDay.coerceIn(0, 6)]
        drawLine(
            color = Color.White.copy(alpha = 0.62f),
            start = Offset(focus.x, focus.y + 4.dp.toPx()),
            end = Offset(focus.x, bottomY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f), 0f)
        )
        drawCircle(color = Color.White.copy(alpha = 0.18f), radius = 11.dp.toPx(), center = focus)
        drawCircle(
            color = Color.White.copy(alpha = 0.66f),
            radius = 11.dp.toPx(),
            center = focus,
            style = Stroke(width = 1.dp.toPx())
        )
        drawCircle(color = Color.White, radius = 3.2.dp.toPx(), center = focus)
    }
}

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
        modifier = modifier.heightIn(min = 176.dp),
        tone = tone,
        radius = 34.dp,
        padding = 16.dp,
        onClick = onClick,
        clickLabel = tr("锁屏时钟设置", "Lock clock settings")
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(tr("设备电量", "Battery"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.86f))
            Text(
                text = statusTag,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.34f), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }

        Spacer(Modifier.weight(1f))

        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(vertical = 8.dp)) {
            Text(
                text = percent?.toString() ?: "—",
                fontSize = 36.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = Mono,
                letterSpacing = (-1).sp,
                color = Color.White
            )
            if (percent != null) {
                Text(
                    text = "%",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = Mono,
                    color = Color.White.copy(alpha = 0.84f),
                    modifier = Modifier.padding(start = 2.dp, bottom = 5.dp)
                )
            }
        }

        Spacer(Modifier.weight(1f))

        // Luminous white progress bar
        Box(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.22f))
        ) {
            val fraction = (percent ?: 0) / 100f
            if (fraction > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction.coerceIn(0.08f, 1f))
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.94f))
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (snapshot.captureEnabled) Color.White else Color.White.copy(alpha = 0.45f))
            )
            Text(
                text = if (snapshot.captureEnabled) tr("锁屏时钟已开启", "Lock clock on") else tr("锁屏时钟已关闭", "Lock clock off"),
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.80f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun OpticalNotificationCard(
    modifier: Modifier,
    snapshot: DashboardSnapshot,
    enabled: Boolean,
    permission: Boolean,
    isEn: Boolean,
    onToggle: (Boolean) -> Unit,
    onDetails: () -> Unit
) {
    val authorized = enabled && permission && snapshot.notificationAccess
    val total = if (authorized) snapshot.notifications.sumOf { it.second } else 0
    val dotColors = listOf(Color(0xFF47E6A6), Color(0xFF57C7FA), Color(0xFFFAC247))

    OpticalSurface(
        modifier = modifier.heightIn(min = 176.dp),
        tone = OpticalCardTone.COBALT,
        radius = 34.dp,
        padding = 16.dp,
        onClick = onDetails,
        clickLabel = tr("查看各应用活动通知", "View active app notifications")
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(tr("安卓通知", "Alerts"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.86f))
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = Leaf,
                    uncheckedThumbColor = Color.White.copy(alpha = 0.9f),
                    uncheckedTrackColor = Color.White.copy(alpha = 0.22f),
                    uncheckedBorderColor = Color.Transparent
                ),
                modifier = Modifier
                    .scale(0.80f)
                    .semantics { contentDescription = if (isEn) "Notification Sync" else "轻量通知同步" }
            )
        }

        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 6.dp, bottom = 8.dp)) {
            Text(
                text = if (authorized) "$total" else "—",
                fontSize = 31.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = Mono,
                color = Color.White
            )
            if (authorized) {
                Text(
                    text = if (isEn) (if (total == 1) " item" else " items") else " 条",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.82f),
                    modifier = Modifier.padding(bottom = 5.dp)
                )
            }
        }

        Spacer(Modifier.weight(1f))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black.copy(alpha = 0.22f))
                .border(0.8.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (authorized && snapshot.notifications.isNotEmpty()) {
                snapshot.notifications.take(3).forEachIndexed { idx, (name, count) ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(dotColors[idx % dotColors.size]))
                        Text(
                            name,
                            fontSize = 11.sp,
                            color = Color.White.copy(alpha = 0.92f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text("$count", fontSize = 11.sp, fontFamily = Mono, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Notifications, contentDescription = null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(13.dp))
                    Text(
                        text = when {
                            !enabled -> tr("可选开关 · 已关闭", "Optional · Off")
                            !permission -> tr("需授予通知权限", "Grant access")
                            !snapshot.notificationAccess -> tr("等待同步通知", "Syncing…")
                            else -> tr("暂无活动通知", "No active alerts")
                        },
                        fontSize = 11.sp,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 2
                    )
                }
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
        state.videoStage != null -> tr("iPhone · 连接中", "iPhone · Connecting")
        online -> tr("已在线 · 低功耗待机", "Online · Low Power")
        running -> state.signalingStatus
        else -> tr("待机未开启", "Standby Off")
    }
    val title = when {
        live -> tr("正在传送画面", "Streaming to iPhone")
        state.videoStage != null -> state.videoStage.label
        online && !ready -> tr("已在线，待激活", "Online, Needs Setup")
        online -> tr("已就绪，等待连接", "Ready for Control")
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
        modifier = modifier.heightIn(min = 166.dp),
        tone = OpticalCardTone.HERO,
        radius = 34.dp,
        padding = 16.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dotTint))
            Text(
                statusText,
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.76f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White, lineHeight = 21.sp)
        if (live) {
            val s = state.liveStats
            Text(
                if (s.width > 0) "${s.width}×${s.height} · ${s.fps}fps" else tr("端到端加密传输中", "Encrypted stream active"),
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.70f),
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(10.dp))
        val btnColors = when {
            live -> listOf(Color(0xFFFF6476), Color(0xFFCC2038))
            running -> listOf(Color(0x55FFFFFF), Color(0x28FFFFFF))
            else -> listOf(Color(0xFF8EFAD0), Leaf)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 42.dp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(btnColors))
                .border(1.dp, Color.White.copy(alpha = 0.46f), CircleShape)
                .clickable(role = Role.Button, onClick = onToggle),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = when {
                    state.videoStage != null -> tr("停止控制", "Stop")
                    running -> tr("停止待机", "Stop Standby")
                    else -> tr("开启待机", "Start Standby")
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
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
        modifier = modifier.heightIn(min = 166.dp),
        tone = OpticalCardTone.HERO,
        radius = 34.dp,
        padding = 16.dp,
        onClick = onClick,
        clickLabel = tr("打开引导", "Open setup wizard")
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(tr("免弹窗权限", "Permissions"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.86f))
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.height(10.dp))
        StatusPillLine(
            text = if (ready) {
                if (isEn) "$backendName Ready" else "$backendName 已就绪"
            } else {
                tr("需完成权限引导", "Setup required")
            },
            accent = if (ready) Leaf else Amber
        )
        Spacer(Modifier.height(8.dp))
        StatusPillLine(
            text = if (checklist.batteryOptimizationIgnored) {
                tr("省电无限制已开", "Keep-alive active")
            } else {
                tr("建议开启后台保活", "Enable keep-alive")
            },
            accent = if (checklist.batteryOptimizationIgnored) Leaf else Amber
        )
        Spacer(Modifier.weight(1f))
        Text(
            tr("点击复查 4 步向导", "Tap to review 4-step wizard"),
            fontSize = 11.sp,
            color = Color.White.copy(alpha = 0.66f),
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

@Composable
private fun StatusPillLine(text: String, accent: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(Modifier.width(3.dp).height(16.dp).clip(CircleShape).background(accent))
        Text(text, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 2, lineHeight = 15.sp)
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
                tr("开启后，仅在 iPhone 已连接并显示锁屏时，自动截取锁屏上方的日期与时间区域，同步给已配对的 iPhone。",
                    "When enabled, captures the top lock-screen clock area only while connected and syncs it to your paired iPhone."),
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationSheet(
    data: DashboardSnapshot,
    enabled: Boolean,
    hasListener: Boolean,
    onGrantListener: () -> Unit,
    onDismiss: () -> Unit
) {
    val isEn = LocalAppEnglish.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(tr("各应用活动通知", "Active App Notifications"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                when {
                    !enabled -> tr("如需要统计，请先开启主页「安卓通知」开关。", "Turn on the Alerts switch on the home screen first.")
                    !data.notificationAccess -> tr("请在系统中授予通知使用权，并等待同步。", "Grant Notification Access in Android Settings to sync counts.")
                    data.notifications.isEmpty() -> tr("当前没有活动通知。", "No active notifications right now.")
                    else -> tr("按系统通知栏中仍存在的通知统计。应用合并通知时，条数可能与应用内未读消息数不同。",
                        "Counts active items currently in Android's notification shade.")
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 21.sp
            )
            if (enabled && !hasListener) {
                OutlinedButton(onClick = onGrantListener) { Text(tr("前往系统授予通知使用权", "Open Notification Access Settings")) }
            }
            if (enabled && data.notificationAccess) {
                data.notifications.forEach { (name, count) ->
                    Row(
                        Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(name, modifier = Modifier.weight(1f))
                        Text(if (isEn) "$count" else "$count 条", fontFamily = Mono, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
