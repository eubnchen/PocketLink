package com.pocketlink.host.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Hd
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketlink.host.controller.AndroidRemoteController
import com.pocketlink.host.controller.BinaryControlEncoder
import com.pocketlink.host.controller.PairedRemoteDevice
import com.pocketlink.host.controller.PairedRemoteStore
import com.pocketlink.host.controller.RemoteConnPhase
import com.pocketlink.host.controller.RemoteHudStyle
import com.pocketlink.host.controller.RemoteVideoPreset
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val remoteTimeFmt = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun RemoteControlScreen(
    device: PairedRemoteDevice,
    remoteStore: PairedRemoteStore,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val isEn = LocalAppEnglish.current
    var exitingWithLock by remember { mutableStateOf(false) }
    val hudStyle by remoteStore.hudStyle.collectAsStateWithLifecycle()
    val defaultQuality by remoteStore.defaultQuality.collectAsStateWithLifecycle()
    val autoBiometric by remoteStore.autoBiometricUnlock.collectAsStateWithLifecycle()
    val autoCopyClip by remoteStore.autoCopyRemoteClipboard.collectAsStateWithLifecycle()

    val controller = remember(device.id) {
        AndroidRemoteController(
            context = context.applicationContext,
            device = device,
            remoteStore = remoteStore,
            initialQuality = defaultQuality,
            autoBiometricUnlock = autoBiometric,
            autoCopyClipboard = autoCopyClip
        )
    }
    val ui by controller.uiState.collectAsStateWithLifecycle()

    var showPanel by remember { mutableStateOf(false) }
    var showNotifications by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var keyboardDraft by remember { mutableStateOf("") }
    var showFullTouchHint by remember { mutableStateOf(hudStyle == RemoteHudStyle.FULL_TOUCH) }
    var surfaceSize by remember { mutableStateOf(IntSize.Zero) }

    // Keep screen awake + immersive bars in full-touch mode
    DisposableEffect(activity, hudStyle) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val insetsController = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (hudStyle == RemoteHudStyle.FULL_TOUCH && insetsController != null) {
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    DisposableEffect(controller) {
        controller.start()
        onDispose {
            controller.stop()
        }
    }

    LaunchedEffect(ui.phase, hudStyle) {
        if (ui.phase == RemoteConnPhase.STREAMING && hudStyle == RemoteHudStyle.FULL_TOUCH) {
            showFullTouchHint = true
            delay(3_600L)
            showFullTouchHint = false
        }
    }

    fun launchBiometricUnlock() {
        val act = activity
        if (act == null) {
            controller.triggerUnlockAfterBiometric()
            return
        }
        val cancelSignal = CancellationSignal()
        val prompt = BiometricPrompt.Builder(act)
            .setTitle(if (isEn) "Unlock ${device.name}" else "验证身份以解锁 ${device.name}")
            .setSubtitle(
                if (isEn) "Authorizes one remote unlock using the PIN saved on the target device"
                else "验证通过后将通知远端设备使用本机加密密码自动解锁"
            )
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        prompt.authenticate(
            cancelSignal,
            act.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    controller.triggerUnlockAfterBiometric()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    controller.dismissUnlockPrompt()
                }
            }
        )
    }

    LaunchedEffect(ui.unlockPromptNeeded) {
        if (ui.unlockPromptNeeded) {
            launchBiometricUnlock()
        }
    }

    // System Back forwards KEYCODE_BACK to remote Android while streaming (feels 100% native!)
    BackHandler {
        when {
            showKeyboardBar -> showKeyboardBar = false
            showPanel -> showPanel = false
            showNotifications -> showNotifications = false
            showDiagnostics -> showDiagnostics = false
            ui.phase == RemoteConnPhase.STREAMING -> controller.sendKeycode(KeyEvent.KEYCODE_BACK)
            else -> onExit()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Aspect-fit SurfaceView canvas + direct multi-touch coordinate mapping
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { surfaceSize = it }
                .pointerInteropFilter { event ->
                    if (ui.phase != RemoteConnPhase.STREAMING) return@pointerInteropFilter false
                    // 3-finger tap triggers Quick Panel in Full-Touch mode
                    if (hudStyle == RemoteHudStyle.FULL_TOUCH &&
                        event.actionMasked == MotionEvent.ACTION_POINTER_DOWN &&
                        event.pointerCount == 3
                    ) {
                        showKeyboardBar = false
                        showPanel = true
                        return@pointerInteropFilter true
                    }
                    dispatchTouchToRemote(
                        event = event,
                        containerSize = surfaceSize,
                        videoWidth = ui.videoWidth,
                        videoHeight = ui.videoHeight,
                        send = controller::sendTouch
                    )
                    true
                },
            contentAlignment = Alignment.Center
        ) {
            val aspectW = ui.videoWidth.coerceAtLeast(1).toFloat()
            val aspectH = ui.videoHeight.coerceAtLeast(1).toFloat()
            val viewW = surfaceSize.width.toFloat().coerceAtLeast(1f)
            val viewH = surfaceSize.height.toFloat().coerceAtLeast(1f)
            val scale = minOf(viewW / aspectW, viewH / aspectH)
            val fitW = with(LocalDensity.current) { (aspectW * scale).toDp() }
            val fitH = with(LocalDensity.current) { (aspectH * scale).toDp() }

            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                controller.attachSurface(holder.surface)
                            }
                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                controller.attachSurface(holder.surface)
                            }
                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                controller.attachSurface(null)
                            }
                        })
                    }
                },
                modifier = if (surfaceSize.width > 0 && surfaceSize.height > 0) {
                    Modifier.size(fitW, fitH)
                } else {
                    Modifier.fillMaxSize()
                }
            )
        }

        // Top-center double-tap zone in Full-Touch mode for one-handed Quick Panel access
        if (hudStyle == RemoteHudStyle.FULL_TOUCH && ui.phase == RemoteConnPhase.STREAMING && !showKeyboardBar) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .size(width = 160.dp, height = 40.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = {
                            showKeyboardBar = false
                            showPanel = true
                        })
                    }
            )
        }

        // Connecting / Waiting / Error Overlay
        if (ui.phase != RemoteConnPhase.STREAMING) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xD80A0E17)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .padding(horizontal = 28.dp)
                        .clip(RoundedCornerShape(30.dp))
                        .background(Color(0xEE141B29))
                        .border(1.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(30.dp))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (ui.phase == RemoteConnPhase.ERROR) {
                        Text(
                            tr("连接中断", "Connection Failed"),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            ui.errorText ?: tr("无法连接到远端设备", "Unable to reach remote device"),
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.78f),
                            textAlign = TextAlign.Center
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onExit) {
                                Text(tr("返回", "Back"), color = Color.White)
                            }
                            OutlinedButton(onClick = { showDiagnostics = true }) {
                                Text(tr("诊断", "Diag"), color = Color.White)
                            }
                            Button(onClick = { controller.reconnect() }) {
                                Text(tr("重新连接", "Retry"))
                            }
                        }
                    } else {
                        CircularProgressIndicator(color = Color(0xFF38EBA8), strokeWidth = 3.dp)
                        Text(device.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text(
                            ui.statusText.ifEmpty { tr("正在建立加密通道…", "Establishing encrypted session…") },
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.78f),
                            textAlign = TextAlign.Center
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TextButton(onClick = { showDiagnostics = true }) {
                                Text(tr("查看诊断", "Diagnostics"), color = Color(0xFF38EBA8))
                            }
                            TextButton(onClick = onExit) {
                                Text(tr("取消返回", "Cancel"), color = Color.White.copy(alpha = 0.75f))
                            }
                        }
                    }
                }
            }
        }

        // Top HUD hints, Unlock Pill & Toast Banner
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 8.dp, start = 14.dp, end = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (hudStyle == RemoteHudStyle.BOTTOM_BAR && ui.phase == RemoteConnPhase.STREAMING) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "${device.name} · ${ui.rttMs}ms · ${ui.fps}fps",
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        tr("断开", "Exit"),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFFF6B7A),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onExit)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }

            if (showFullTouchHint && hudStyle == RemoteHudStyle.FULL_TOUCH && ui.phase == RemoteConnPhase.STREAMING) {
                Text(
                    text = tr(
                        "全触屏模式 · 返回键透传远端 · 三指轻点或双击顶部中间打开快捷面板",
                        "Full-Touch · Back key goes to remote · 3-finger tap or top-center double-tap for panel"
                    ),
                    fontSize = 11.sp,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black.copy(alpha = 0.74f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }

            if (ui.phase == RemoteConnPhase.STREAMING && ui.lockState == "auth_required" && ui.autoUnlockReady && !ui.unlockBusy) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xDD142033))
                        .border(0.9.dp, Color(0xFF38EBA8).copy(alpha = 0.65f), CircleShape)
                        .clickable { launchBiometricUnlock() }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.Fingerprint, contentDescription = null, tint = Color(0xFF38EBA8), modifier = Modifier.size(16.dp))
                    Text(
                        tr("点击生物识别自动解锁 ${device.name}", "Tap to Biometric Unlock ${device.name}"),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }

            ui.toastMessage?.let { toast ->
                Text(
                    text = toast,
                    fontSize = 12.sp,
                    color = Color.White,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.82f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }

        // Floating Orb HUD (when user selects FLOATING_BALL)
        if (hudStyle == RemoteHudStyle.FLOATING_BALL && ui.phase == RemoteConnPhase.STREAMING && !showKeyboardBar) {
            DraggableFloatingOrb(
                badgeCount = ui.notifications.size,
                onTap = { showPanel = true }
            )
        }

        // Bottom Bar HUD (when user selects BOTTOM_BAR)
        if (hudStyle == RemoteHudStyle.BOTTOM_BAR && ui.phase == RemoteConnPhase.STREAMING && !showKeyboardBar) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(Color(0xD8111724))
                    .border(0.9.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomHudIcon(Icons.Default.ArrowBack, tr("返回", "Back")) { controller.sendKeycode(KeyEvent.KEYCODE_BACK) }
                BottomHudIcon(Icons.Default.Home, tr("桌面", "Home")) { controller.sendKeycode(KeyEvent.KEYCODE_HOME) }
                BottomHudIcon(Icons.Default.ViewCarousel, tr("多任务", "Recents")) { controller.sendKeycode(KeyEvent.KEYCODE_APP_SWITCH) }
                BottomHudIcon(Icons.Default.Keyboard, tr("键盘", "Keyboard")) { showKeyboardBar = true }
                BottomHudIcon(Icons.Default.Tune, tr("面板", "Panel")) { showPanel = true }
            }
        }

        // Native Keyboard Input Bar (Full Chinese IME + Emoji support)
        if (showKeyboardBar) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .imePadding()
                    .navigationBarsPadding()
                    .fillMaxWidth()
                    .background(Color(0xF0121826))
                    .border(0.8.dp, Color.White.copy(alpha = 0.16f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = keyboardDraft,
                    onValueChange = { keyboardDraft = it },
                    placeholder = { Text(tr("输入中文或英文发送到远端…", "Type text for remote…"), fontSize = 13.sp, color = Color.White.copy(alpha = 0.5f)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color(0xFF38EBA8),
                        unfocusedBorderColor = Color.White.copy(alpha = 0.28f),
                        cursorColor = Color(0xFF38EBA8)
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (keyboardDraft.isNotEmpty()) {
                            controller.sendText(keyboardDraft)
                            keyboardDraft = ""
                        } else {
                            controller.sendKeycode(KeyEvent.KEYCODE_ENTER)
                        }
                    }),
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { controller.sendKeycode(KeyEvent.KEYCODE_DEL) }) {
                    Icon(Icons.Default.Backspace, contentDescription = tr("退格", "Backspace"), tint = Color.White)
                }
                IconButton(onClick = {
                    if (keyboardDraft.isNotEmpty()) {
                        controller.sendText(keyboardDraft)
                        keyboardDraft = ""
                    } else {
                        controller.sendKeycode(KeyEvent.KEYCODE_ENTER)
                    }
                }) {
                    Icon(Icons.Default.Send, contentDescription = tr("发送", "Send"), tint = Color(0xFF38EBA8))
                }
                IconButton(onClick = { showKeyboardBar = false }) {
                    Icon(Icons.Default.Close, contentDescription = tr("关闭键盘", "Close"), tint = Color.White.copy(alpha = 0.78f))
                }
            }
        }
    }

    // Quick Control Panel Bottom Sheet
    if (showPanel) {
        var showMoreTools by remember { mutableStateOf(false) }
        ModalBottomSheet(
            onDismissRequest = { showPanel = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(device.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "${ui.route} · ${ui.rttMs}ms · ${ui.fps}fps" +
                                if (ui.battery in 0..100) " · ${ui.battery}%" else "",
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { showPanel = false }) {
                        Text(tr("关闭", "Close"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                // Core Actions Grid
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PanelActionTile(
                        icon = Icons.Default.Keyboard,
                        label = tr("原机键盘", "Keyboard"),
                        modifier = Modifier.weight(1f)
                    ) {
                        showPanel = false
                        showKeyboardBar = true
                    }
                    PanelActionTile(
                        icon = if (!ui.screenOn || ui.physicalScreenOff) Icons.Default.WbSunny else Icons.Default.Bedtime,
                        label = when {
                            !ui.screenOn -> tr("亮屏唤醒", "Wake Up")
                            ui.physicalScreenOff -> tr("恢复亮屏", "Screen On")
                            else -> tr("息屏控机", "Screen Off")
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        showPanel = false
                        controller.toggleScreenPower()
                    }
                    PanelActionTile(
                        icon = Icons.Default.Notifications,
                        label = tr("通知(${ui.notifications.size})", "Alerts(${ui.notifications.size})"),
                        modifier = Modifier.weight(1f)
                    ) {
                        showPanel = false
                        showNotifications = true
                    }
                }

                // Navigation & Volume Row
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallNavChip(Icons.Default.ArrowBack, tr("返回", "Back"), Modifier.weight(1f)) {
                        showPanel = false
                        controller.sendKeycode(KeyEvent.KEYCODE_BACK)
                    }
                    SmallNavChip(Icons.Default.Home, tr("桌面", "Home"), Modifier.weight(1f)) {
                        showPanel = false
                        controller.sendKeycode(KeyEvent.KEYCODE_HOME)
                    }
                    SmallNavChip(Icons.Default.ViewCarousel, tr("多任务", "Recents"), Modifier.weight(1f)) {
                        showPanel = false
                        controller.sendKeycode(KeyEvent.KEYCODE_APP_SWITCH)
                    }
                    SmallNavChip(Icons.Default.VolumeDown, tr("音量-", "Vol-"), Modifier.weight(1f)) {
                        controller.sendKeycode(KeyEvent.KEYCODE_VOLUME_DOWN)
                    }
                    SmallNavChip(Icons.Default.VolumeUp, tr("音量+", "Vol+"), Modifier.weight(1f)) {
                        controller.sendKeycode(KeyEvent.KEYCODE_VOLUME_UP)
                    }
                }

                if (ui.lockState == "auth_required" && ui.autoUnlockReady) {
                    Button(
                        onClick = {
                            showPanel = false
                            launchBiometricUnlock()
                        },
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("生物识别一键解锁远端", "Biometric Auto-Unlock"))
                    }
                }

                // Collapsible Secondary Tools
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { showMoreTools = !showMoreTools }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        tr("更多工具（画质 · 剪贴板 · 诊断）", "More Tools (Quality · Clipboard · Diagnostics)"),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Icon(
                        if (showMoreTools) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (showMoreTools) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    showPanel = false
                                    showQualitySheet = true
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Hd, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(ui.selectedQuality.compactLabel, fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    showPanel = false
                                    controller.requestVideoRefresh()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("刷新画面", "Refresh"), fontSize = 12.sp)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    showPanel = false
                                    controller.sendLocalClipboardToRemote(paste = true)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("粘贴到远端", "Paste Remote"), fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    showPanel = false
                                    controller.copyRemoteClipboardLocally()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("复制远端剪贴板", "Copy Remote"), fontSize = 12.sp)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    showPanel = false
                                    controller.sendKeycode(KeyEvent.KEYCODE_POWER)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("电源键", "Power"), fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    showPanel = false
                                    showDiagnostics = true
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("连接诊断", "Diagnostics"), fontSize = 12.sp)
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            if (exitingWithLock) return@Button
                            exitingWithLock = true
                            showPanel = false
                            scope.launch {
                                controller.lockAndStop()
                                exitingWithLock = false
                                onExit()
                            }
                        },
                        enabled = !exitingWithLock,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF16B474),
                            contentColor = Color.White
                        ),
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().height(50.dp)
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            tr("结束远控并锁屏", "Disconnect & Lock"),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Button(
                        onClick = {
                            showPanel = false
                            onExit()
                        },
                        enabled = !exitingWithLock,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFE5394D),
                            contentColor = Color.White
                        ),
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().height(50.dp)
                    ) {
                        Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            tr("结束远控", "Disconnect"),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }

    // In-Session Notifications Drawer (with One-Tap Clear All!)
    if (showNotifications) {
        ModalBottomSheet(
            onDismissRequest = { showNotifications = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        tr("${device.name} 通知", "${device.name} Alerts"),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (ui.notifications.isNotEmpty()) {
                        TextButton(onClick = { controller.clearAllNotifications() }) {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = Color(0xFFFF5264), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr("一键清除", "Clear All"), color = Color(0xFFFF5264), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (ui.notifications.isEmpty()) {
                    Text(
                        tr("暂无同步通知。在被控端开启「轻量通知同步」后，连接时将自动显示最近 20 条通知。",
                            "No synced alerts. Enable Lightweight Alert Sync on the host to show recent alerts here."),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ui.notifications.forEach { item ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(item.app, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                        Text(
                                            Instant.ofEpochMilli(item.ts).atZone(ZoneId.systemDefault()).format(remoteTimeFmt),
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (item.title.isNotEmpty()) {
                                        Text(item.title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    if (item.text.isNotEmpty()) {
                                        Text(item.text, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Quality Switcher Sheet
    if (showQualitySheet) {
        ModalBottomSheet(
            onDismissRequest = { showQualitySheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(tr("切换远控画质", "Video Quality"), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                RemoteVideoPreset.entries.forEach { preset ->
                    val active = preset == ui.selectedQuality
                    OutlinedButton(
                        onClick = {
                            showQualitySheet = false
                            controller.applyQuality(preset)
                        },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            (if (isEn) preset.labelEn else preset.labelZh) + if (active) " ✓" else "",
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }

    // Diagnostics Sheet
    if (showDiagnostics) {
        val summary = controller.formattedDiagnosticsSummary()
        ModalBottomSheet(
            onDismissRequest = { showDiagnostics = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(tr("连接诊断摘要", "Session Diagnostics"), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    summary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(14.dp)
                )
                Button(
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("PocketLink Diagnostics", summary))
                        Toast.makeText(context, if (isEn) "Diagnostics copied" else "诊断摘要已复制", Toast.LENGTH_SHORT).show()
                    },
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(tr("复制诊断摘要", "Copy Diagnostics"))
                }
            }
        }
    }
}

@Composable
private fun DraggableFloatingOrb(
    badgeCount: Int,
    onTap: () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxW = with(LocalDensity.current) { maxWidth.toPx() }
        val maxH = with(LocalDensity.current) { maxHeight.toPx() }
        val orbPx = with(LocalDensity.current) { 48.dp.toPx() }
        var offsetX by remember(maxW) { mutableFloatStateOf((maxW - orbPx - 24f).coerceAtLeast(16f)) }
        var offsetY by remember(maxH) { mutableFloatStateOf((maxH * 0.62f).coerceIn(120f, (maxH - orbPx - 120f).coerceAtLeast(120f))) }

        Box(
            modifier = Modifier
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .size(48.dp)
                .clip(CircleShape)
                .background(Color(0xC8141C2B))
                .border(1.dp, Color.White.copy(alpha = 0.42f), CircleShape)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = {
                            offsetX = if (offsetX + orbPx / 2f < maxW / 2f) 16f else (maxW - orbPx - 16f).coerceAtLeast(16f)
                        }
                    ) { change, dragAmount ->
                        change.consume()
                        offsetX = (offsetX + dragAmount.x).coerceIn(8f, (maxW - orbPx - 8f).coerceAtLeast(8f))
                        offsetY = (offsetY + dragAmount.y).coerceIn(80f, (maxH - orbPx - 80f).coerceAtLeast(80f))
                    }
                }
                .clickable(onClick = onTap),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Tune, contentDescription = tr("远控快捷面板", "Remote Panel"), tint = Color.White, modifier = Modifier.size(20.dp))
            if (badgeCount > 0) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-8).dp, y = 8.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFF5264))
                )
            }
        }
    }
}

@Composable
private fun BottomHudIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(19.dp))
        Text(label, fontSize = 10.sp, color = Color.White.copy(alpha = 0.86f))
    }
}

@Composable
private fun PanelActionTile(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 14.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SmallNavChip(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(17.dp))
            Text(label, fontSize = 10.sp, maxLines = 1)
        }
    }
}

private fun dispatchTouchToRemote(
    event: MotionEvent,
    containerSize: IntSize,
    videoWidth: Int,
    videoHeight: Int,
    send: (action: Int, pointerId: Int, xNorm: Float, yNorm: Float, pressure: Float?) -> Unit
) {
    if (containerSize.width <= 0 || containerSize.height <= 0 || videoWidth <= 0 || videoHeight <= 0) return
    val viewW = containerSize.width.toFloat()
    val viewH = containerSize.height.toFloat()
    val scale = minOf(viewW / videoWidth.toFloat(), viewH / videoHeight.toFloat())
    val contentW = videoWidth * scale
    val contentH = videoHeight * scale
    val left = (viewW - contentW) * 0.5f
    val top = (viewH - contentH) * 0.5f

    fun mapAndSend(action: Int, pointerIndex: Int) {
        val pid = event.getPointerId(pointerIndex)
        val nx = ((event.getX(pointerIndex) - left) / contentW).coerceIn(0f, 1f)
        val ny = ((event.getY(pointerIndex) - top) / contentH).coerceIn(0f, 1f)
        val pressure = if (action == BinaryControlEncoder.TOUCH_UP || action == BinaryControlEncoder.TOUCH_CANCEL) 0f
        else event.getPressure(pointerIndex).coerceIn(0.1f, 1f)
        send(action, pid, nx, ny, pressure)
    }

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN,
        MotionEvent.ACTION_POINTER_DOWN -> mapAndSend(BinaryControlEncoder.TOUCH_DOWN, event.actionIndex)

        MotionEvent.ACTION_MOVE -> {
            for (idx in 0 until event.pointerCount) {
                mapAndSend(BinaryControlEncoder.TOUCH_MOVE, idx)
            }
        }

        MotionEvent.ACTION_UP,
        MotionEvent.ACTION_POINTER_UP -> mapAndSend(BinaryControlEncoder.TOUCH_UP, event.actionIndex)

        MotionEvent.ACTION_CANCEL -> {
            for (idx in 0 until event.pointerCount) {
                mapAndSend(BinaryControlEncoder.TOUCH_CANCEL, idx)
            }
        }
    }
}
