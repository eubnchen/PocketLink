package com.pocketlink.host.rtc

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import com.pocketlink.host.activation.ActivationManager
import com.pocketlink.host.activation.RemoteStreamSlot
import com.pocketlink.host.activation.ScrcpyDiagnosticCode
import com.pocketlink.host.activation.ScrcpyDiagnostics
import com.pocketlink.host.activation.ScrcpySessionHandle
import com.pocketlink.host.crypto.AutoUnlockVault
import com.pocketlink.host.crypto.DerivedPairKeys
import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.scrcpy.ScrcpyControlWriter
import com.pocketlink.host.scrcpy.ScrcpyDeviceMessage
import com.pocketlink.host.scrcpy.ScrcpyDeviceMessageReader
import com.pocketlink.host.scrcpy.ScrcpyVideoConfig
import com.pocketlink.host.scrcpy.ScrcpyVideoPacket
import com.pocketlink.host.scrcpy.ScrcpyVideoReader
import com.pocketlink.host.service.AutoUnlockEngine
import com.pocketlink.host.service.HostDashboard
import com.pocketlink.host.service.LockClockSampler
import com.pocketlink.host.service.LockState
import com.pocketlink.host.service.ScreenGuard
import com.pocketlink.host.service.UnlockResultStatus
import com.pocketlink.host.service.NotificationBridgeService
import com.pocketlink.host.service.NotificationRingBuffer
import com.pocketlink.host.service.SyncedNotificationItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

data class SessionLiveStats(
    val fps: Int = 0,
    val kbps: Int = 0,
    val droppedFrames: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val turnEnabled: Boolean = false
)

class WebRtcHostSession(
    private val context: Context,
    val sessionId: String,
    private val deviceName: String,
    private val keys: DerivedPairKeys,
    private val activationManager: ActivationManager,
    private val autoUnlockVault: AutoUnlockVault,
    private val initialVideoConfig: ScrcpyVideoConfig,
    private val notificationSyncEnabled: Boolean,
    private val sendSignal: (JSONObject) -> Unit,
    private val onVideoStage: (VideoStage) -> Unit,
    private val onStatsUpdate: (SessionLiveStats) -> Unit,
    private val onSessionClosed: (String) -> Unit
) {
    companion object {
        private const val TAG = "PocketLinkRtcHost"
        private const val HIGH_WATER_BYTES = 384L * 1024L
        private const val LOW_WATER_BYTES = 64L * 1024L

        @Volatile
        private var factory: PeerConnectionFactory? = null

        @Synchronized
        internal fun getFactory(context: Context): PeerConnectionFactory {
            factory?.let { return it }
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
            )
            return PeerConnectionFactory.builder()
                .createPeerConnectionFactory()
                .also { factory = it }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = AtomicBoolean(false)
    private val usageToken = Any()
    private val usageStarted = AtomicBoolean(false)
    private val clockSampler = LockClockSampler(context, usageToken)
    private val dcAuthenticated = AtomicBoolean(false)
    private val challengeSent = AtomicBoolean(false)
    private val hostAuthNonce = PairCrypto.randomHex(16)
    private val clipboardSeq = AtomicLong(1L)
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val keyguard = KeyguardSession()
    private val unlockEngine = AutoUnlockEngine(context, autoUnlockVault, activationManager)
    private val unlockAttempted = AtomicBoolean(false)

    @Volatile
    private var peerConnection: PeerConnection? = null
    @Volatile
    private var videoChannel: DataChannel? = null
    @Volatile
    private var controlChannel: DataChannel? = null

    @Volatile
    private var scrcpyHandle: ScrcpySessionHandle? = null
    @Volatile
    private var controlWriter: ScrcpyControlWriter? = null
    @Volatile
    private var streamJob: Job? = null
    @Volatile
    private var streamFailedDetail: String? = null
    private val streamLock = Any()
    private val videoStart = VideoStartGate()
    private val remoteCandidates = EarlyCandidates<IceCandidate>()
    @Volatile private var lastControlAt = 0L
    @Volatile private var interrupted = false
    @Volatile private var physicalScreenOff = false

    val isClosed: Boolean get() = closed.get()
    val authenticated: Boolean get() = dcAuthenticated.get() && !closed.get()
    val controlIsLive: Boolean get() = authenticated && !interrupted &&
        SystemClock.elapsedRealtime() - lastControlAt < 8_000

    fun reportScreenState() {
        if (!authenticated) return
        val interactive = powerManager.isInteractive
        if (!interactive) physicalScreenOff = false
        sendControlJson(JSONObject().put("t", "lock_status")
            .put("screenOn", interactive)
            .put("physicalScreenOff", physicalScreenOff)
            .put("lockState", ScreenGuard.state(context).wire)
            .put("autoUnlockReady", autoUnlockVault.isReady()))
    }

    fun cancelPendingLockAction() { keyguard.cancelIfPending() }

    @Volatile
    private var currentWidth = 1080
    @Volatile
    private var currentHeight = 2400
    @Volatile
    private var currentVideoConfig = initialVideoConfig
    @Volatile
    private var lastClipboardFromClient: String? = null
    @Volatile
    private var lastConfigFrame: ByteArray? = null
    @Volatile
    private var turnEnabled = false

    private val frameCounter = AtomicInteger(0)
    private val droppedCounter = AtomicInteger(0)
    private val framesSentCounter = AtomicLong(0L)
    private val keyframesSentCounter = AtomicLong(0L)
    @Volatile
    private var activeBackendId = ""
    @Volatile
    private var measuredFps = 0
    @Volatile
    private var measuredKbps = 0

    private val notifListener: (SyncedNotificationItem) -> Unit = { item ->
        if (notificationSyncEnabled && dcAuthenticated.get()) {
            sendControlJson(
                JSONObject()
                    .put("t", "notif_event")
                    .put("item", item.toJson())
            )
        }
    }

    fun initialize(iceFetchResult: IceFetchResult) {
        turnEnabled = iceFetchResult.turnEnabled
        val rtcConfig = PeerConnection.RTCConfiguration(iceFetchResult.iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        val pc = getFactory(context).createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                Log.i(TAG, "ICE state=$state")
                if (state == PeerConnection.IceConnectionState.DISCONNECTED) {
                    interrupted = true
                    cancelPendingLockAction()
                } else if (state == PeerConnection.IceConnectionState.CONNECTED ||
                    state == PeerConnection.IceConnectionState.COMPLETED) {
                    interrupted = false
                }
                if (state == PeerConnection.IceConnectionState.FAILED ||
                    state == PeerConnection.IceConnectionState.CLOSED
                ) {
                    close("ice_${state.name.lowercase()}")
                }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (candidate == null || closed.get()) return
                sendSignal(
                    JSONObject()
                        .put("kind", "ice")
                        .put("candidate", candidate.sdp)
                        .put("sdpMid", candidate.sdpMid)
                        .put("sdpMLineIndex", candidate.sdpMLineIndex)
                )
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
            override fun onAddStream(stream: MediaStream?) = Unit
            override fun onRemoveStream(stream: MediaStream?) = Unit
            override fun onDataChannel(dc: DataChannel?) {
                if (dc == null) return
                when (dc.label()) {
                    "video" -> attachVideoChannel(dc)
                    "control" -> attachControlChannel(dc)
                }
            }
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) = Unit
        })

        if (pc == null) {
            close("peer_connection_create_failed")
            return
        }
        peerConnection = pc
        if (notificationSyncEnabled) {
            NotificationRingBuffer.addListener(notifListener)
        }
    }

    fun handleRemoteSignal(payload: JSONObject) {
        if (closed.get()) return
        val pc = peerConnection ?: return
        when (payload.optString("kind")) {
            "offer" -> {
                val sdp = payload.optString("sdp")
                if (sdp.isEmpty()) return
                val remote = SessionDescription(SessionDescription.Type.OFFER, sdp)
                pc.setRemoteDescription(SimpleSdpObserver("setRemoteOffer") { ok ->
                    if (closed.get()) return@SimpleSdpObserver
                    if (!ok) {
                        close("set_remote_offer_failed")
                        return@SimpleSdpObserver
                    }
                    remoteCandidates.ready().forEach { pc.addIceCandidate(it) }
                    pc.createAnswer(object : SimpleSdpObserver("createAnswer", {}) {
                        override fun onCreateSuccess(answer: SessionDescription?) {
                            if (answer == null || closed.get()) return
                            pc.setLocalDescription(SimpleSdpObserver("setLocalAnswer") { setOk ->
                                if (setOk) {
                                    sendSignal(
                                        JSONObject()
                                            .put("kind", "answer")
                                            .put("sdp", answer.description)
                                    )
                                } else {
                                    close("set_local_answer_failed")
                                }
                            }, answer)
                        }

                        override fun onCreateFailure(err: String?) {
                            Log.e(TAG, "createAnswer failed: $err")
                            close("create_answer_failed")
                        }
                    }, MediaConstraints())
                }, remote)
            }
            "ice" -> {
                val cand = payload.optString("candidate")
                if (cand.isEmpty()) return
                val mid = payload.optString("sdpMid", "0")
                val mLine = payload.optInt("sdpMLineIndex", 0)
                remoteCandidates.accept(IceCandidate(mid, mLine, cand))?.let { pc.addIceCandidate(it) }
            }
            "bye" -> close("remote_bye")
        }
    }

    private fun attachVideoChannel(dc: DataChannel) {
        if (closed.get() || videoChannel != null) return
        videoChannel = dc
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit
            override fun onStateChange() {
                Log.i(TAG, "video DC state=${dc.state()}")
                if (dc.state() == DataChannel.State.OPEN) {
                    if (videoStart.videoOpened()) ensureScrcpyStarted()
                } else if (dc.state() == DataChannel.State.CLOSED) {
                    close("video_channel_closed")
                }
            }
            override fun onMessage(buffer: DataChannel.Buffer) = Unit
        })
        // Fast peers may be OPEN before the observer was installed.
        if (dc.state() == DataChannel.State.OPEN && videoStart.videoOpened()) ensureScrcpyStarted()
    }

    private fun challengeIfOpen(dc: DataChannel) {
        if (closed.get() || controlChannel !== dc || dc.state() != DataChannel.State.OPEN ||
            !challengeSent.compareAndSet(false, true)) return
        sendControlJson(JSONObject().put("t", "auth_challenge").put("nonce", hostAuthNonce))
    }

    private fun attachControlChannel(dc: DataChannel) {
        // Authentication and pending commands belong to a single channel per session.
        if (closed.get() || controlChannel != null) return
        controlChannel = dc
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit
            override fun onStateChange() {
                val state = dc.state()
                Log.i(TAG, "control DC state=$state")
                if (state == DataChannel.State.OPEN) {
                    challengeIfOpen(dc)
                } else if (state == DataChannel.State.CLOSING || state == DataChannel.State.CLOSED) {
                    keyguard.cancel()
                    if (state == DataChannel.State.CLOSED) close("control_channel_closed")
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                if (closed.get() || controlChannel !== dc) return
                val data = buffer.data
                val bytes = ByteArray(data.remaining())
                data.get(bytes)
                if (bytes.isEmpty()) return
                handleControlBytes(bytes)
            }
        })
        challengeIfOpen(dc)
    }

    private fun allowsInput() = authenticated && !interrupted &&
        ScreenGuard.state(context).allowsInput(powerManager.isInteractive)

    private fun handleControlBytes(bytes: ByteArray) {
        val first = bytes[0]
        if (first == '{'.code.toByte()) {
            val text = String(bytes, StandardCharsets.UTF_8)
            runCatching { handleControlJson(JSONObject(text)) }
                .onFailure { Log.w(TAG, "Bad control JSON: ${it.message}") }
            return
        }

        if (!authenticated) return
        lastControlAt = SystemClock.elapsedRealtime()
        val writer = controlWriter ?: return
        when (val frame = BinaryControlParser.parse(bytes)) {
            is BinaryControlFrame.Touch -> {
                // The lock may have changed since the last telemetry packet.
                // Cancel a gesture crossing that boundary instead of completing a tap.
                val action = if (frame.action == 3 || allowsInput()) {
                    frame.action
                } else if (frame.action == 1) {
                    3
                } else return
                val w = currentWidth.coerceAtLeast(1)
                val h = currentHeight.coerceAtLeast(1)
                val x = ((frame.xNorm / 65535f) * (w - 1)).roundToInt().coerceIn(0, w - 1)
                val y = ((frame.yNorm / 65535f) * (h - 1)).roundToInt().coerceIn(0, h - 1)
                runCatching {
                    writer.injectTouch(
                        action = action,
                        pointerId = frame.pointerId.toLong(),
                        x = x,
                        y = y,
                        screenWidth = w,
                        screenHeight = h,
                        pressureU16 = frame.pressureU16
                    )
                }
            }
            is BinaryControlFrame.Scroll -> {
                if (!allowsInput()) return
                val w = currentWidth.coerceAtLeast(1)
                val h = currentHeight.coerceAtLeast(1)
                val x = ((frame.xNorm / 65535f) * (w - 1)).roundToInt().coerceIn(0, w - 1)
                val y = ((frame.yNorm / 65535f) * (h - 1)).roundToInt().coerceIn(0, h - 1)
                runCatching {
                    writer.injectScroll(x, y, w, h, frame.hScroll, frame.vScroll)
                }
            }
            null -> Unit
        }
    }

    private fun handleControlJson(obj: JSONObject) {
        val type = obj.optString("t")
        if (type == "auth_response") {
            if (!challengeSent.get() || dcAuthenticated.get()) return
            val clientNonce = obj.optString("nonce")
            val providedMac = obj.optString("mac")
            val expectedMac = PairCrypto.computeDcAuthMac(keys.dcAuthKey, hostAuthNonce, clientNonce)
            if (clientNonce.length >= 16 &&
                PairCrypto.constantTimeEquals(
                    providedMac.toByteArray(StandardCharsets.UTF_8),
                    expectedMac.toByteArray(StandardCharsets.UTF_8)
                )
            ) {
                if (!dcAuthenticated.compareAndSet(false, true)) return
                lastControlAt = SystemClock.elapsedRealtime()
                scope.launch {
                    while (isActive && authenticated) {
                        delay(5_000)
                        if (SystemClock.elapsedRealtime() - lastControlAt > 30_000) {
                            close("control_timeout")
                            break
                        }
                    }
                }
                val serverMac = PairCrypto.computeDcAuthMac(keys.dcAuthKey, clientNonce, hostAuthNonce)
                val waitForReceiver = obj.optBoolean("videoReady", false)
                val startNow = videoStart.authenticated(waitForReceiver)
                sendControlJson(
                    JSONObject()
                        .put("t", "auth_ok")
                        .put("videoReady", waitForReceiver)
                        .put("sleepSupported", true)
                        .put("screenOn", powerManager.isInteractive)
                        .put("physicalScreenOff", physicalScreenOff)
                        .put("lockState", ScreenGuard.state(context).wire)
                        .put("autoUnlockReady", autoUnlockVault.isReady())
                        .put("mac", serverMac)
                        .put("deviceName", deviceName)
                        .put("width", currentWidth)
                        .put("height", currentHeight)
                )
                if (notificationSyncEnabled) {
                    val arr = JSONArray()
                    NotificationRingBuffer.snapshot().forEach { arr.put(it.toJson()) }
                    sendControlJson(JSONObject().put("t", "notif_history").put("items", arr))
                }
                if (startNow) ensureScrcpyStarted()
            } else {
                close("dc_auth_failed")
            }
            return
        }

        if (!authenticated) return
        lastControlAt = SystemClock.elapsedRealtime()
        val writer = controlWriter

        when (type) {
            "key", "text", "clip_set", "rotate", "display_power" ->
                if (!allowsInput()) return
        }

        when (type) {
            "wake_keyguard" -> if (!interrupted) requestKeyguardWake(obj.opt("request") as? String ?: return)
            "unlock_device" -> {
                val channel = controlChannel ?: return
                val request = obj.opt("request") as? String ?: return
                if (closed.get() || interrupted || !authenticated) return
                if (ScreenGuard.state(context) == LockState.OPEN) {
                    sendControlJson(
                        JSONObject()
                            .put("t", "unlock_result")
                            .put("request", request)
                            .put("status", UnlockResultStatus.ALREADY_UNLOCKED.wire)
                            .put("screenOn", powerManager.isInteractive)
                            .put("lockState", LockState.OPEN.wire)
                            .put("autoUnlockReady", autoUnlockVault.isReady())
                    )
                    return
                }
                if (!unlockAttempted.compareAndSet(false, true)) {
                    sendControlJson(
                        JSONObject()
                            .put("t", "unlock_result")
                            .put("request", request)
                            .put("status", UnlockResultStatus.ALREADY_ATTEMPTED.wire)
                            .put("screenOn", powerManager.isInteractive)
                            .put("lockState", ScreenGuard.state(context).wire)
                            .put("autoUnlockReady", autoUnlockVault.isReady())
                    )
                    return
                }
                ensureScrcpyStarted()
                scope.launch {
                    fun activeSession() = isActive && authenticated && !interrupted && channel === controlChannel
                    val result = unlockEngine.executeUnlock(
                        getBackendId = { activeBackendId },
                        getWriter = { controlWriter },
                        getStreamFailure = { streamFailedDetail },
                        getDimensions = { currentWidth to currentHeight },
                        isSessionActive = ::activeSession,
                        wake = ::wakeScreen
                    )
                    if (activeSession()) {
                        physicalScreenOff = result.physicalScreenOff
                        sendControlJson(
                            JSONObject()
                                .put("t", "unlock_result")
                                .put("request", request)
                                .put("status", result.status.wire)
                                .put("detail", result.detail)
                                .put("screenOn", powerManager.isInteractive)
                                .put("physicalScreenOff", physicalScreenOff)
                                .put("lockState", ScreenGuard.state(context).wire)
                                .put("autoUnlockReady", autoUnlockVault.isReady())
                        )
                    }
                }
            }
            "dismiss_keyguard" -> {
                val channel = controlChannel ?: return
                val request = obj.opt("request") as? String ?: return
                if (closed.get() || interrupted || !keyguard.claimDismissal(request)) return
                val started = SystemClock.elapsedRealtime()
                fun active() = authenticated && !interrupted &&
                    channel === controlChannel && !keyguard.cancelled
                // Check once on receipt and again on the main thread. A stale request
                // must not survive a power change, a locked phone or a disconnected peer.
                fun eligible() = active() && keyguard.canDismiss(
                    ScreenGuard.state(context), powerManager.isInteractive,
                    SystemClock.elapsedRealtime() - started
                )
                fun reply(result: String) {
                    scope.launch {
                        if (active()) {
                            sendControlJson(JSONObject()
                                .put("t", "dismiss_result").put("request", request)
                                .put("screenOn", powerManager.isInteractive)
                                .put("result", result).put("lockState", ScreenGuard.state(context).wire))
                        }
                    }
                }
                if (eligible()) ScreenGuard.request(context, ::active, ::eligible, ::reply)
                else reply("check")
            }
            "dashboard_request" -> {
                // Keep snapshots off signaling and do not push new data to older controllers.
                if (!closed.get()) {
                    sendControlJson(HostDashboard.packet(obj.optLong("knownClock", 0L), notificationSyncEnabled))
                }
            }
            "clear_notifications" -> {
                if (!closed.get()) {
                    NotificationBridgeService.clearAllClearable()
                    sendControlJson(JSONObject().put("t", "notif_cleared"))
                    sendControlJson(HostDashboard.packet(0L, notificationSyncEnabled))
                }
            }
            "key" -> {
                if (writer == null) return
                val keycode = obj.optInt("keycode", -1)
                if (keycode < 0) return
                val meta = obj.optInt("meta", 0)
                when (obj.optString("action", "tap")) {
                    "down" -> runCatching { writer.injectKeycode(KeyEvent.ACTION_DOWN, keycode, 0, meta) }
                    "up" -> runCatching { writer.injectKeycode(KeyEvent.ACTION_UP, keycode, 0, meta) }
                    else -> runCatching {
                        writer.injectKeycode(KeyEvent.ACTION_DOWN, keycode, 0, meta)
                        writer.injectKeycode(KeyEvent.ACTION_UP, keycode, 0, meta)
                    }
                }
            }
            "text" -> {
                if (writer == null) return
                val value = obj.optString("value")
                if (value.isEmpty()) return
                val isPureAscii = value.length <= 64 && value.all { it.code in 0x20..0x7E }
                runCatching {
                    if (isPureAscii && obj.optString("mode", "auto") != "paste") {
                        writer.injectText(value)
                    } else {
                        // Atomic paste supports Chinese, Emoji, and full Unicode natively without ADBKeyboard
                        lastClipboardFromClient = value
                        writer.setClipboard(clipboardSeq.getAndIncrement(), paste = true, text = value)
                    }
                }
            }
            "wake" -> {
                if (writer == null || interrupted) return
                physicalScreenOff = false
                runCatching { wakeScreen(writer) }
            }
            "sleep" -> {
                if (writer == null || interrupted || closed.get()) return
                val channel = controlChannel ?: return
                physicalScreenOff = false
                scope.launch {
                    val locked = sleepScreen(writer)
                    if (isActive && !closed.get() && channel === controlChannel) {
                        sendControlJson(
                            JSONObject()
                                .put("t", "sleep_ack")
                                .put("locked", locked)
                                .put("screenOn", powerManager.isInteractive)
                        )
                    }
                }
            }
            "display_power" -> {
                if (writer == null) return
                val on = obj.optBoolean("on", true)
                physicalScreenOff = !on
                runCatching { writer.setDisplayPower(on) }
            }
            "rotate" -> {
                if (writer == null) return
                runCatching { writer.rotateDevice() }
            }
            "video_ready" -> if (videoStart.receiverReady()) ensureScrcpyStarted()
            "reset_video" -> {
                if (writer == null) return
                // A blocked debug pipe must not stall control-channel heartbeats.
                scope.launch {
                    if (writer === controlWriter && authenticated) runCatching {
                        withTimeout(2_000L) { runInterruptible { writer.resetVideo() } }
                    }
                }
            }
            "video_config" -> {
                if (!videoStart.started || videoChannel?.state() != DataChannel.State.OPEN) return
                val updated = ScrcpyVideoConfig(
                    maxSize = obj.optInt("maxSize", currentVideoConfig.maxSize),
                    bitrate = obj.optInt("bitrate", currentVideoConfig.bitrate),
                    maxFps = obj.optInt("maxFps", currentVideoConfig.maxFps)
                )
                if (updated != currentVideoConfig || streamJob == null || obj.optBoolean("restart", false)) {
                    currentVideoConfig = updated
                    restartScrcpyWithConfig(updated)
                } else {
                    scope.launch { if (writer === controlWriter) runCatching { writer?.resetVideo() } }
                }
            }
            "clip_set" -> {
                if (writer == null) return
                val text = obj.optString("text")
                val paste = obj.optBoolean("paste", false)
                lastClipboardFromClient = text
                runCatching { writer.setClipboard(clipboardSeq.getAndIncrement(), paste, text) }
            }
            "ping" -> {
                val ts = obj.optLong("ts", 0L)
                val (battery, charging) = readBatteryStatus()
                sendControlJson(
                    JSONObject()
                        .put("t", "pong")
                        .put("ts", ts)
                        .put("fps", measuredFps)
                        .put("kbps", measuredKbps)
                        .put("dropped", droppedCounter.get())
                        .put("framesSent", framesSentCounter.get())
                        .put("keyframesSent", keyframesSentCounter.get())
                        .put("backend", activeBackendId)
                        .put("battery", battery)
                        .put("charging", charging)
                        .put("screenOn", powerManager.isInteractive)
                        .put("physicalScreenOff", physicalScreenOff)
                        .put("lockState", ScreenGuard.state(context).wire)
                        .put("autoUnlockReady", autoUnlockVault.isReady())
                )
            }
        }
    }

    private fun wakeScreen(writer: ScrcpyControlWriter) {
        writer.setDisplayPower(true)
        writer.injectKeycode(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_WAKEUP)
        writer.injectKeycode(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_WAKEUP)
    }

    private suspend fun sleepScreen(writer: ScrcpyControlWriter): Boolean {
        if (!powerManager.isInteractive) return true
        runCatching {
            writer.injectKeycode(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SLEEP)
            writer.injectKeycode(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SLEEP)
        }
        delay(180L)
        if (!powerManager.isInteractive) return true
        // Some OEM skins filter KEYCODE_SLEEP; fall back to KEYCODE_POWER only while still interactive.
        runCatching {
            writer.injectKeycode(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_POWER)
            writer.injectKeycode(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_POWER)
        }
        delay(120L)
        return !powerManager.isInteractive
    }

    private fun requestKeyguardWake(request: String) {
        val channel = controlChannel ?: return
        if (closed.get() || !keyguard.claimWake(request)) return
        val started = SystemClock.elapsedRealtime()
        val initial = ScreenGuard.state(context)
        val wasOn = powerManager.isInteractive

        scope.launch {
            fun activeSession() = isActive && !closed.get() && !interrupted && !keyguard.cancelled &&
                dcAuthenticated.get() && channel === controlChannel

            fun connected() = activeSession() && channel.state() == DataChannel.State.OPEN

            fun eligible() = !wasOn && keyguard.canWake(
                initial, ScreenGuard.state(context), powerManager.isInteractive,
                SystemClock.elapsedRealtime() - started
            )

            // auth_ok can arrive before scrcpy is ready. Never queue work past a lock change.
            while (connected() && eligible()) {
                val writer = controlWriter
                if (writer == null) {
                    delay(50L)
                    continue
                }
                val sent = synchronized(writer) {
                    // Avoid calling WebRTC while holding the writer lock used by its callbacks.
                    eligible() && activeSession() && writer === controlWriter &&
                        runCatching { wakeScreen(writer) }.isSuccess
                }
                if (sent) {
                    // Android reports the new interactive state asynchronously.
                    val deadline = SystemClock.elapsedRealtime() + 1_500L
                    while (connected() && !powerManager.isInteractive &&
                        SystemClock.elapsedRealtime() < deadline) delay(50L)
                }
                break
            }
            if (connected()) {
                sendControlJson(JSONObject()
                    .put("t", "wake_result").put("request", request)
                    .put("screenOn", powerManager.isInteractive)
                    .put("lockState", ScreenGuard.state(context).wire))
            }
        }
    }

    @Synchronized
    private fun ensureScrcpyStarted() {
        if (!authenticated || videoChannel?.state() != DataChannel.State.OPEN) return
        restartScrcpyWithConfig(currentVideoConfig, onlyIfIdle = true)
    }

    private fun restartScrcpyWithConfig(config: ScrcpyVideoConfig, onlyIfIdle: Boolean = false) {
        synchronized(streamLock) {
            if (closed.get() || (onlyIfIdle && streamJob != null)) return
            stopStreamLocked()
            val job = scope.launch(start = CoroutineStart.LAZY) {
                // A second channel opening or a quality change must never start a
                // second encoder while the previous handshake is still returning.
                RemoteStreamSlot.use { runStream(config) }
            }
            streamJob = job
            job.start()
        }
    }

    private fun reportVideo(stage: VideoStage) {
        if (!authenticated) return
        onVideoStage(stage)
        val msg = JSONObject().put("t", "video_stage").put("stage", stage.wire)
        if (activeBackendId.isNotEmpty()) msg.put("backend", activeBackendId)
        sendControlJson(msg)
    }

    private suspend fun runStream(config: ScrcpyVideoConfig) {
        val owner = kotlinx.coroutines.currentCoroutineContext()[Job] ?: return
        fun current() = owner.isActive && authenticated && streamJob === owner
        var stream: ScrcpySessionHandle? = null
        var startupTimer: Job? = null
        val firstFrameTimedOut = AtomicBoolean(false)
        var stage = VideoStage.PREPARING
        fun report(next: VideoStage) {
            if (!current()) return
            stage = next
            reportVideo(next)
        }
        try {
            if (!current()) return
            streamFailedDetail = null
            report(VideoStage.PREPARING)
            // Assign inside the timeout so even a cancellation at the return
            // boundary still leaves the handle owned by our finally block.
            // Keep a sleeping locked phone dark until the controller completes biometric
            // authorization or explicitly wakes the device.
            val effectiveConfig = config.copy(powerOn = ScreenGuard.state(context) == LockState.OPEN)
            withTimeout(24_000L) {
                stream = activationManager.startScrcpy(effectiveConfig) { backend ->
                    activeBackendId = backend
                    report(if (backend == "wireless_adb") VideoStage.WIRELESS else VideoStage.BRIDGE)
                }
            }
            val handle = checkNotNull(stream)
            synchronized(streamLock) {
                if (!current()) return
                scrcpyHandle = handle
                controlWriter = ScrcpyControlWriter(handle.controlOutput)
            }
            report(VideoStage.ENCODER)
            val pending = AtomicBoolean(true)
            startupTimer = scope.launch {
                delay(8_000L)
                // A sleeping screen can legitimately produce no packets.
                if (current() && powerManager.isInteractive && pending.compareAndSet(true, false)) {
                    firstFrameTimedOut.set(true)
                    runCatching { handle.close() }
                }
            }
            val video = ScrcpyVideoReader(handle.videoInput)
            runInterruptible { video.readHandshake() }
            if (!current()) return
            val clipJob = scope.launch {
                val messages = ScrcpyDeviceMessageReader(handle.controlInput)
                while (isActive && current()) {
                    val msg = runCatching { messages.readNext() }.getOrNull() ?: break
                    if (current() && msg is ScrcpyDeviceMessage.Clipboard && msg.text != lastClipboardFromClient) {
                        sendControlJson(JSONObject().put("t", "clip_sync").put("text", msg.text))
                    }
                }
            }
            try {
                pumpVideoLoop(video, ::current) {
                    if (pending.compareAndSet(true, false)) {
                        startupTimer.cancel()
                        report(VideoStage.SENDING)
                    }
                }
            } finally {
                clipJob.cancel()
            }
            if (current()) {
                val detail = if (firstFrameTimedOut.get()) {
                    ScrcpyDiagnosticCode.FIRST_FRAME_TIMEOUT
                } else {
                    ScrcpyDiagnosticCode.VIDEO_EOF
                }
                onVideoStage(VideoStage.FAILED)
                sendControlJson(
                    JSONObject()
                        .put("t", "video_ended")
                        .put("stage", stage.wire)
                        .put("backend", activeBackendId)
                        .put("detail", detail.wire)
                )
            }
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            if (current()) {
                val detail = ScrcpyDiagnostics.classifyException(e)
                streamFailedDetail = detail.wire
                val activation = detail == ScrcpyDiagnosticCode.ACTIVATION_REQUIRED ||
                    detail == ScrcpyDiagnosticCode.ADB_WIFI_DISABLED ||
                    detail == ScrcpyDiagnosticCode.ADB_NOT_CONNECTED
                val message = when (detail) {
                    ScrcpyDiagnosticCode.ADB_WIFI_DISABLED -> "被控端「无线调试」开关已关闭，请重新开启无线调试"
                    ScrcpyDiagnosticCode.ADB_NOT_CONNECTED -> "被控端无线调试未连接，请确认无线调试已开启并完成配对"
                    ScrcpyDiagnosticCode.ACTIVATION_REQUIRED -> "请先在安卓端完成远控授权"
                    else -> "安卓暂时无法启动画面"
                }
                onVideoStage(VideoStage.FAILED)
                sendControlJson(
                    JSONObject()
                        .put("t", "host_error")
                        .put("stage", stage.wire)
                        .put("backend", activeBackendId)
                        .put("detail", detail.wire)
                        .put("code", if (activation) "activation_required" else "video_start_failed")
                        .put("message", message)
                )
            }
        } finally {
            startupTimer?.cancel()
            synchronized(streamLock) {
                if (streamJob === owner) {
                    streamJob = null
                    controlWriter = null
                    scrcpyHandle = null
                    lastConfigFrame = null
                }
            }
            runCatching { stream?.close() }
        }
    }

    private fun pumpVideoLoop(reader: ScrcpyVideoReader, current: () -> Boolean, firstFrame: () -> Unit) {
        var sentPicture = false
        var droppingUntilKeyframe = false
        var lastResetRequestMs = 0L
        var windowStartMs = System.currentTimeMillis()
        var windowFrames = 0
        var windowBytes = 0L

        while (current()) {
            val packet = try {
                reader.readNextPacket()
            } catch (e: Exception) {
                Log.w(TAG, "Video reader ended: ${e.message}")
                break
            } ?: break

            if (!current()) break
            when (packet) {
                is ScrcpyVideoPacket.SessionMeta -> {
                    currentWidth = packet.width
                    currentHeight = packet.height
                    Log.i(TAG, "scrcpy SessionMeta: ${currentWidth}x${currentHeight}")
                }
                is ScrcpyVideoPacket.Frame -> {
                    val dc = videoChannel
                    if (dc == null || dc.state() != DataChannel.State.OPEN) {
                        if (packet.isConfig) lastConfigFrame = packet.data
                        continue
                    }

                    if (packet.isConfig) {
                        lastConfigFrame = packet.data
                        if (!sendVideoFrame(dc, packet.ptsUs, isConfig = true, isKeyFrame = false, data = packet.data)) {
                            droppingUntilKeyframe = true
                        }
                        continue
                    }

                    val buffered = dc.bufferedAmount()
                    if (buffered > HIGH_WATER_BYTES) {
                        droppingUntilKeyframe = true
                        droppedCounter.incrementAndGet()
                        continue
                    }

                    if (droppingUntilKeyframe) {
                        if (buffered < LOW_WATER_BYTES) {
                            val now = System.currentTimeMillis()
                            if (packet.isKeyFrame) {
                                // Resend cached SPS/PPS before keyframe for guaranteed decoder sync
                                val config = lastConfigFrame
                                if (config != null && !sendVideoFrame(dc, 0L, true, false, config)) continue
                                droppingUntilKeyframe = false
                            } else {
                                if (now - lastResetRequestMs > 1500L) {
                                    lastResetRequestMs = now
                                    val activeWriter = controlWriter
                                    if (activeWriter != null) {
                                        scope.launch {
                                            if (activeWriter === controlWriter && authenticated) {
                                                runCatching {
                                                    withTimeout(2_000L) {
                                                        runInterruptible { activeWriter.resetVideo() }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                droppedCounter.incrementAndGet()
                                continue
                            }
                        } else {
                            droppedCounter.incrementAndGet()
                            continue
                        }
                    }

                    if (!sentPicture && !packet.isKeyFrame) continue
                    val sent = sendVideoFrame(
                        dc = dc,
                        ptsUs = packet.ptsUs,
                        isConfig = false,
                        isKeyFrame = packet.isKeyFrame,
                        data = packet.data
                    )

                    if (!sent) {
                        droppedCounter.incrementAndGet()
                        droppingUntilKeyframe = true
                        continue
                    }
                    if (!current()) break
                    framesSentCounter.incrementAndGet()
                    if (packet.isKeyFrame) keyframesSentCounter.incrementAndGet()
                    if (!sentPicture) {
                        sentPicture = true
                        firstFrame()
                    }
                    if (dcAuthenticated.get() && !closed.get()) {
                        if (usageStarted.compareAndSet(false, true)) {
                            HostDashboard.started(usageToken)
                            if (closed.get()) HostDashboard.stopped(usageToken)
                        }
                        if (packet.isKeyFrame && HostDashboard.state.value.captureEnabled) {
                            runCatching {
                                clockSampler.offer(scope, currentWidth, currentHeight, lastConfigFrame, packet.data)
                            }
                        }
                    }
                    windowFrames++
                    windowBytes += packet.data.size
                    val now = System.currentTimeMillis()
                    val elapsed = now - windowStartMs
                    if (elapsed >= 1000L) {
                        measuredFps = ((windowFrames * 1000L) / elapsed).toInt()
                        measuredKbps = ((windowBytes * 8L) / elapsed).toInt()
                        windowFrames = 0
                        windowBytes = 0L
                        windowStartMs = now
                        onStatsUpdate(
                            SessionLiveStats(
                                fps = measuredFps,
                                kbps = measuredKbps,
                                droppedFrames = droppedCounter.get(),
                                width = currentWidth,
                                height = currentHeight,
                                turnEnabled = turnEnabled
                            )
                        )
                    }
                }
            }
        }
    }

    private fun sendVideoFrame(
        dc: DataChannel,
        ptsUs: Long,
        isConfig: Boolean,
        isKeyFrame: Boolean,
        data: ByteArray
    ): Boolean {
        val frameId = frameCounter.incrementAndGet()
        val ptsMs = ((ptsUs / 1000L) and 0xFFFF_FFFFL).toInt()
        val chunks = VideoPacketCodec.chunkFrame(
            frameId = frameId,
            ptsMs = ptsMs,
            width = currentWidth,
            height = currentHeight,
            isConfig = isConfig,
            isKeyFrame = isKeyFrame,
            payload = data
        )
        for (chunk in chunks) {
            if (!dc.send(DataChannel.Buffer(ByteBuffer.wrap(chunk), true))) return false
        }
        return true
    }

    private fun sendControlJson(obj: JSONObject) {
        val dc = controlChannel ?: return
        if (dc.state() != DataChannel.State.OPEN) return
        val raw = obj.toString().toByteArray(StandardCharsets.UTF_8)
        dc.send(DataChannel.Buffer(ByteBuffer.wrap(raw), true))
    }

    private fun readBatteryStatus(): Pair<Int, Boolean> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }

    private fun stopStreamLocked() {
        val old = scrcpyHandle
        streamJob?.cancel()
        streamJob = null
        controlWriter = null
        scrcpyHandle = null
        lastConfigFrame = null
        // Closing the old pipes unblocks the readers. Do not block the WebRTC callback.
        if (old != null) CoroutineScope(Dispatchers.IO).launch { old.close() }
    }

    fun close(reason: String) {
        if (!closed.compareAndSet(false, true)) return
        keyguard.cancel()
        HostDashboard.stopped(usageToken)
        NotificationRingBuffer.removeListener(notifListener)
        synchronized(streamLock) { stopStreamLocked() }
        val pc = peerConnection
        peerConnection = null
        val video = videoChannel
        val control = controlChannel
        videoChannel = null
        controlChannel = null
        scope.cancel()
        // WebRTC forbids disposing a PeerConnection from one of its own callbacks.
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { video?.close() }
            runCatching { control?.close() }
            runCatching { pc?.close() }
            runCatching { pc?.dispose() }
        }
        onSessionClosed(reason)
    }
}

private fun SyncedNotificationItem.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("pkg", pkg)
    .put("app", app)
    .put("title", title)
    .put("text", text)
    .put("ts", ts)

private open class SimpleSdpObserver(
    private val label: String,
    private val onSetDone: (Boolean) -> Unit
) : SdpObserver {
    override fun onCreateSuccess(sdp: SessionDescription?) = Unit
    override fun onSetSuccess() = onSetDone(true)
    override fun onCreateFailure(err: String?) {
        Log.e("PocketLinkSdp", "$label create failure: $err")
    }
    override fun onSetFailure(err: String?) {
        Log.e("PocketLinkSdp", "$label set failure: $err")
        onSetDone(false)
    }
}
