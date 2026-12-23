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

private val Leaf = Color(0xFF28E098)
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
            val fontScale = LocalDensity.current.fontScale
            val narrowStack = maxWidth < 330.dp
            val compactScroll = narrowStack || maxHeight < 630.dp || fontScale > 1.20f
            val inset = if (maxWidth < 380.dp) 16.dp else 18.dp

            val columnModifier = if (compactScroll) {
                Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = inset, vertical = 10.dp)
            } else {
                // Single-screen fit: all optical tiles fill the viewport cleanly with zero scrolling.
                Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize()
                    .padding(horizontal = inset)
                    .padding(top = 8.dp, bottom = 12.dp)
            }

            Column(
                modifier = columnModifier,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Clean Header: PocketLink + Host pill on left, Settings icon only on right
                // (QR button lives cleanly inside the Hero card — no duplicate QR in header).
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "PocketLink",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.8).sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = tr("被控端", "Host"),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.72f else 0.85f))
                            .border(
                                1.dp,
                                Color.White.copy(alpha = if (night) 0.22f else 0.92f),
                                CircleShape
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = if (night) 0.72f else 0.88f))
                            .border(
                                1.dp,
                                Color.White.copy(alpha = if (night) 0.24f else 0.94f),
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

                // Hero Sculpted Optical Card
                OpticalHeroCard(
                    modifier = if (compactScroll) {
                        Modifier.fillMaxWidth().height(268.dp)
                    } else {
                        Modifier.fillMaxWidth().weight(1.42f)
                    },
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

                // Row 1: Dynamic Battery Optical Card + Cobalt Notification Optical Card
                WidgetPair(
                    stacked = compactScroll && narrowStack,
                    stackedCardHeight = 176.dp,
                    modifier = if (compactScroll) {
                        if (narrowStack) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().height(178.dp)
                    } else {
                        Modifier.fillMaxWidth().weight(0.98f)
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
                            onToggle = onToggleNotifSync,
                            onDetails = { showDetails = true }
                        )
                    }
                )

                // Row 2: Standby Control + Permissions & Keep-Alive
                WidgetPair(
                    stacked = compactScroll && narrowStack,
                    stackedCardHeight = 168.dp,
                    modifier = if (compactScroll) {
                        if (narrowStack) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().height(170.dp)
                    } else {
                        Modifier.fillMaxWidth().weight(0.95f)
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

                // Ultra-slim 1-line battery care pill so all 5 tiles fit 100% cleanly on one screen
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
                        .padding(horizontal = 13.dp, vertical = 7.dp),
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
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
private fun WidgetPair(
    stacked: Boolean,
    stackedCardHeight: Dp,
    modifier: Modifier,
    left: @Composable (Modifier) -> Unit,
    right: @Composable (Modifier) -> Unit
) {
    if (stacked) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            left(Modifier.fillMaxWidth().height(stackedCardHeight))
            right(Modifier.fillMaxWidth().height(stackedCardHeight))
        }
    } else {
        Row(
            modifier,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            left(Modifier.weight(1f).fillMaxHeight())
            right(Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/**
 * Sculpted frosted optical surface matching the thick milky-white inner edge bloom
 * framing a luminous chromatic glass core.
 */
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
                val rPx = radius.toPx()
                val clipRoundPath = Path().apply {
                    addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(rPx, rPx)))
                }
                val sheen = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.16f), Color.Transparent, Color.White.copy(alpha = 0.10f))
                )
                val orbitalArc = if (tone == OpticalCardTone.COBALT) {
                    Path().apply {
                        moveTo(w * 0.28f, h * 0.96f)
                        quadraticTo(w * 0.54f, h * 0.42f, w * 1.02f, h * 0.58f)
                    }
                } else null
                // Layered inward strokes create the thick velvety milky-white optical frosted glass rim
                val rimLayers = listOf(
                    30.dp.toPx() to 0.045f,
                    22.dp.toPx() to 0.085f,
                    15.dp.toPx() to 0.135f,
                    9.5.dp.toPx() to 0.21f,
                    5.0.dp.toPx() to 0.34f,
                    2.4.dp.toPx() to 0.56f,
                    1.15.dp.toPx() to 0.92f
                )
                onDrawBehind {
                    when (tone) {
                        OpticalCardTone.HERO -> {
                            drawRect(Color(0xE0162130))
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xC2172436), Color.Transparent),
                                    center = Offset(w * 0.20f, h * 0.16f),
                                    radius = maxOf(w, h) * 0.72f
                                )
                            )
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xA0A076AA), Color.Transparent),
                                    center = Offset(w * 0.90f, h * 0.54f),
                                    radius = maxOf(w, h) * 0.68f
                                )
                            )
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0xB846B8CC), Color.Transparent),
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
                    orbitalArc?.let { arc ->
                        drawPath(arc, color = Color.White.copy(alpha = 0.36f), style = Stroke(width = 1.dp.toPx()))
                    }
                    // Thick milky-white optical inner edge bloom clipped cleanly inside the squircle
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
                modifier = Modifier.fillMaxSize().padding(padding),
                content = content
            )
        }
    }
}

/** Crisp glowing 5×7 LED dot-matrix numeral view matching the iOS optical tiles 1:1. */
@Composable
private fun OpticalDotMatrixText(
    text: String,
    dotSize: Dp = 3.8.dp,
    spacing: Dp = 1.4.dp,
    charGap: Dp = 4.6.dp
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
        modifier = modifier.heightIn(min = 238.dp),
        tone = OpticalCardTone.HERO,
        radius = 36.dp,
        padding = 20.dp
    ) {
        // Airy top row: Regular-weight title + live status + delicate hairline circular orbs
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = identity.deviceName,
                    fontSize = 19.sp,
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
                        fontSize = 11.5.sp,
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
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(0.85.dp, Color.White.copy(alpha = 0.34f), CircleShape)
                        .clickable(role = Role.Button, onClick = onShowQr),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = tr("配对二维码", "Pairing QR"), tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(18.dp))
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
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
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(Modifier.weight(0.5f))

        // Feathered Fine White Bezier Usage Curve + Glassy Focus Lens
        OpticalUsageBezierCurve(
            weekSec = weekSec,
            selectedDay = safeDay,
            modifier = Modifier.fillMaxWidth().weight(2.2f).heightIn(min = 66.dp)
        )

        Spacer(Modifier.weight(0.4f))

        // 7 Whisper-Thin Mon–Sun Day Rings
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            days.forEachIndexed { idx, label ->
                val active = idx == safeDay
                Box(
                    modifier = Modifier
                        .size(30.dp)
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
                        fontSize = 10.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) Color(0xFF101622) else Color.White.copy(alpha = 0.60f)
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Bottom Airy Period Switcher
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onStepPeriod(-1) },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.ChevronLeft, contentDescription = null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(16.dp))
            }
            Text(
                text = "${periods[safePeriod]} ${formatLocalizedDuration(periodSec, isEn)} · ${dayShortNames[safeDay]} ${formatLocalizedDuration(daySec, isEn)}",
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                color = Color.White.copy(alpha = 0.86f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onStepPeriod(1) },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(16.dp))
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
        val insetX = 15.dp.toPx()
        val topPad = 15.dp.toPx()
        val bottomY = h - 9.dp.toPx()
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
        drawCircle(color = Color.White.copy(alpha = 0.14f), radius = 12.5.dp.toPx(), center = focus)
        drawCircle(
            color = Color.White.copy(alpha = 0.54f),
            radius = 12.5.dp.toPx(),
            center = focus,
            style = Stroke(width = 0.85.dp.toPx())
        )
        drawCircle(color = Color.White, radius = 2.6.dp.toPx(), center = focus)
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
        modifier = modifier.heightIn(min = 152.dp),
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
            Text(tr("设备电量", "Battery"), fontSize = 11.5.sp, fontWeight = FontWeight.Normal, color = Color.White.copy(alpha = 0.86f))
            Text(
                text = statusTag,
                fontSize = 10.sp,
                fontWeight = FontWeight.Normal,
                color = Color.White.copy(alpha = 0.94f),
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.42f), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 2.5.dp)
            )
        }

        Spacer(Modifier.weight(1f))

        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OpticalDotMatrixText(
                text = percent?.toString() ?: "—",
                dotSize = if (percent == 100) 3.1.dp else 3.7.dp,
                spacing = 1.3.dp,
                charGap = 4.4.dp
            )
            if (percent != null) {
                Text(
                    text = "%",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Light,
                    fontFamily = Mono,
                    color = Color.White.copy(alpha = 0.80f),
                    modifier = Modifier.padding(bottom = 1.dp)
                )
            }
        }

        Spacer(Modifier.weight(1f))

        Box(
            Modifier
                .fillMaxWidth()
                .height(5.5.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.20f))
        ) {
            val fraction = (percent ?: 0) / 100f
            if (fraction > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction.coerceIn(0.08f, 1f))
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.92f))
                )
            }
        }

        Spacer(Modifier.height(7.dp))

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(
                Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(if (snapshot.captureEnabled) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.42f))
            )
            Text(
                text = if (snapshot.captureEnabled) tr("锁屏时钟已开启", "Lock clock on") else tr("锁屏时钟已关闭", "Lock clock off"),
                fontSize = 10.5.sp,
                color = Color.White.copy(alpha = 0.78f),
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
        modifier = modifier.heightIn(min = 152.dp),
        tone = OpticalCardTone.COBALT,
        radius = 34.dp,
        padding = 16.dp,
        onClick = onDetails,
        clickLabel = tr("查看各应用活动通知", "View active app notifications")
    ) {
        Row(
            Modifier.fillMaxWidth().height(26.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(tr("安卓通知", "Alerts"), fontSize = 11.5.sp, fontWeight = FontWeight.Normal, color = Color.White.copy(alpha = 0.86f))
            Box(Modifier.size(width = 42.dp, height = 26.dp), contentAlignment = Alignment.CenterEnd) {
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
                        .scale(0.72f)
                        .semantics { contentDescription = if (isEn) "Notification Sync" else "轻量通知同步" }
                )
            }
        }

        Spacer(Modifier.weight(0.6f))

        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            OpticalDotMatrixText(
                text = if (authorized) "$total" else "—",
                dotSize = if (total >= 100) 3.0.dp else 3.5.dp,
                spacing = 1.3.dp,
                charGap = 4.2.dp
            )
            if (authorized) {
                Text(
                    text = if (isEn) (if (total == 1) "item" else "items") else "条",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Normal,
                    color = Color.White.copy(alpha = 0.78f),
                    modifier = Modifier.padding(bottom = 1.dp)
                )
            }
        }

        Spacer(Modifier.weight(1f))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(15.dp))
                .background(Color.Black.copy(alpha = 0.14f))
                .border(0.75.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(15.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (authorized && snapshot.notifications.isNotEmpty()) {
                snapshot.notifications.take(2).forEachIndexed { idx, (name, count) ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(Modifier.size(5.5.dp).clip(CircleShape).background(dotColors[idx % dotColors.size]))
                        Text(
                            name,
                            fontSize = 11.sp,
                            color = Color.White.copy(alpha = 0.92f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text("$count", fontSize = 11.sp, fontFamily = Mono, fontWeight = FontWeight.Medium, color = Color.White)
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
                        fontSize = 10.5.sp,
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
        modifier = modifier.heightIn(min = 148.dp),
        tone = OpticalCardTone.OBSIDIAN_ICE,
        radius = 34.dp,
        padding = 16.dp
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
        Spacer(Modifier.height(6.dp))
        Text(title, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, color = Color.White, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (live) {
            val s = state.liveStats
            Text(
                if (s.width > 0) "${s.width}×${s.height} · ${s.fps}fps" else tr("端到端加密传输中", "Encrypted stream"),
                fontSize = 10.5.sp,
                color = Color.White.copy(alpha = 0.68f),
                modifier = Modifier.padding(top = 3.dp)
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
                .heightIn(min = 38.dp)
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
                fontSize = 12.5.sp,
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
        modifier = modifier.heightIn(min = 148.dp),
        tone = OpticalCardTone.OBSIDIAN_ICE,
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
        Spacer(Modifier.height(6.dp))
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
            fontSize = 10.5.sp,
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
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(Modifier.width(2.8.dp).height(14.dp).clip(CircleShape).background(accent))
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.Normal, color = Color.White.copy(alpha = 0.94f), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
