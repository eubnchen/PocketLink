package com.pocketlink.host.controller

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.Surface
import com.pocketlink.host.BuildConfig
import com.pocketlink.host.crypto.DerivedPairKeys
import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.rtc.EarlyCandidates
import com.pocketlink.host.rtc.WebRtcHostSession
import com.pocketlink.host.service.SyncedNotificationItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class RemoteConnPhase {
    IDLE,
    CONNECTING,
    WAITING_HOST,
    STREAMING,
    ERROR
}

data class RemoteControllerUiState(
    val phase: RemoteConnPhase = RemoteConnPhase.IDLE,
    val statusText: String = "",
    val errorText: String? = null,
    val videoWidth: Int = 1080,
    val videoHeight: Int = 2400,
    val firstFrameRendered: Boolean = false,
    val rttMs: Int = 0,
    val fps: Int = 0,
    val kbps: Int = 0,
    val battery: Int = -1,
    val charging: Boolean = false,
    val screenOn: Boolean = true,
    val physicalScreenOff: Boolean = false,
    val lockState: String = "unknown",
    val autoUnlockReady: Boolean = false,
    val unlockBusy: Boolean = false,
    val unlockPromptNeeded: Boolean = false,
    val backend: String = "",
    val route: String = "检测中",
    val videoStage: String = "",
    val selectedQuality: RemoteVideoPreset = RemoteVideoPreset.BALANCED,
    val notifications: List<SyncedNotificationItem> = emptyList(),
    val lastRemoteClipboard: String = "",
    val toastMessage: String? = null,
    val chunksReceived: Int = 0,
    val framesAssembled: Int = 0,
    val keyframesAssembled: Int = 0,
    val hostFramesSent: Int = 0,
    val hostKeyframesSent: Int = 0
)

/**
 * Full WebRTC Controller session for Android-to-Android remote control.
 * Speaks the exact same encrypted signaling, binary touch, H.264 chunking,
 * auto-unlock, clipboard, and notification sync protocol as iOS WebRtcController.
 */
class AndroidRemoteController(
    private val context: Context,
    val device: PairedRemoteDevice,
    private val remoteStore: PairedRemoteStore,
    initialQuality: RemoteVideoPreset,
    private val autoBiometricUnlock: Boolean,
    private val autoCopyClipboard: Boolean
) {
    companion object {
        private const val TAG = "PocketLinkAndroidCtrl"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _uiState = MutableStateFlow(RemoteControllerUiState(selectedQuality = initialQuality))
    val uiState: StateFlow<RemoteControllerUiState> = _uiState.asStateFlow()

    private val reassembler = H264StreamReassembler()
    private val decoder = HardwareH264SurfaceDecoder(
        onDimensionsChanged = { w, h ->
            _uiState.update { it.copy(videoWidth = w, videoHeight = h) }
        },
        onFirstFrameRendered = {
            _uiState.update {
                it.copy(
                    phase = RemoteConnPhase.STREAMING,
                    firstFrameRendered = true,
                    statusText = "正在远控"
                )
            }
        }
    )

    private val stopped = AtomicBoolean(false)
    private val dcAuthenticated = AtomicBoolean(false)
    private val videoReadySent = AtomicBoolean(false)
    private val biometricTriggeredForSession = AtomicBoolean(false)
    private val chunksCount = AtomicInteger(0)
    private val framesCount = AtomicInteger(0)
    private val keyframesCount = AtomicInteger(0)

    private var keys: DerivedPairKeys? = null
    private var signaling: ClientSignaling? = null
    private var peerConnection: PeerConnection? = null
    private var videoChannel: DataChannel? = null
    private var controlChannel: DataChannel? = null

    private var sessionId: String = ""
    private var negotiating = false
    private var sessionRequested = false
    private var hostSupportsSleep = false
    @Volatile private var sleepAckDeferred: CompletableDeferred<Unit>? = null
    private var expectedServerMac: String? = null
    private val earlyCandidates = EarlyCandidates<IceCandidate>()
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var toastJob: Job? = null
    private var lastPingSentAtMs = 0L
    private var lastPingToken = 0L

    fun attachSurface(surface: Surface?) {
        decoder.attachSurface(surface)
    }

    fun start() {
        stopped.set(false)
        val derived = runCatching { device.deriveKeys() }.getOrElse {
            _uiState.update { s ->
                s.copy(phase = RemoteConnPhase.ERROR, errorText = "设备配对密钥无效，请重新扫码配对。")
            }
            return
        }
        keys = derived
        _uiState.update {
            it.copy(
                phase = RemoteConnPhase.CONNECTING,
                statusText = "正在连接信令服务…",
                errorText = null,
                firstFrameRendered = false
            )
        }
        connectSignaling(derived)
    }

    fun reconnect() {
        teardownPeer()
        signaling?.disconnect()
        signaling = null
        biometricTriggeredForSession.set(false)
        start()
    }

    suspend fun lockAndStop() {
        if (!stopped.get() && dcAuthenticated.get() && controlChannel?.state() == DataChannel.State.OPEN) {
            if (hostSupportsSleep) {
                val ack = CompletableDeferred<Unit>()
                sleepAckDeferred = ack
                if (sendControlJson(JSONObject().put("t", "sleep"))) {
                    withTimeoutOrNull(480L) { ack.await() }
                }
                sleepAckDeferred = null
            } else {
                sendKeycode(KeyEvent.KEYCODE_SLEEP)
                delay(220L)
            }
        }
        stop()
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        sleepAckDeferred?.complete(Unit)
        sleepAckDeferred = null
        pingJob?.cancel()
        reconnectJob?.cancel()
        toastJob?.cancel()
        if (sessionId.isNotEmpty()) {
            signaling?.sendBye(sessionId, "client_exit")
        }
        teardownPeer()
        signaling?.disconnect()
        signaling = null
        decoder.release()
        scope.cancel()
    }

    private fun connectSignaling(derived: DerivedPairKeys) {
        signaling?.disconnect()
        val sig = ClientSignaling(
            scope = scope,
            device = device,
            keys = derived,
            callbacks = object : ClientSignalingCallbacks {
                override fun onSignalingOpen() {
                    if (stopped.get()) return
                    _uiState.update { it.copy(phase = RemoteConnPhase.WAITING_HOST, statusText = "等待被控端响应…") }
                }

                override fun onPeerState(hostOnline: Boolean, clientOnline: Boolean) {
                    if (stopped.get()) return
                    if (hostOnline) {
                        if (!sessionRequested && !negotiating) {
                            requestSession()
                        }
                    } else {
                        if (peerConnection == null) {
                            _uiState.update {
                                it.copy(
                                    phase = RemoteConnPhase.WAITING_HOST,
                                    statusText = "被控端当前离线，等待其上线…"
                                )
                            }
                        }
                    }
                }

                override fun onSessionReady(sessionId: String, deviceName: String) {
                    if (stopped.get() || sessionId != this@AndroidRemoteController.sessionId) return
                    beginWebRtcOffer()
                }

                override fun onDecryptedSignal(sessionId: String, payload: JSONObject) {
                    if (stopped.get() || sessionId != this@AndroidRemoteController.sessionId) return
                    handleRemoteSignal(payload)
                }

                override fun onSignalingError(code: String, message: String) {
                    if (stopped.get()) return
                    if (code == "host_offline") {
                        sessionRequested = false
                        _uiState.update {
                            it.copy(phase = RemoteConnPhase.WAITING_HOST, statusText = "被控端暂时离线，等待重连…")
                        }
                    } else {
                        showToast(message)
                    }
                }

                override fun onSignalingClosed(reason: String, retryable: Boolean) {
                    if (stopped.get()) return
                    teardownPeer()
                    if (retryable) {
                        _uiState.update {
                            it.copy(phase = RemoteConnPhase.CONNECTING, statusText = "$reason，正在重连…")
                        }
                        reconnectJob?.cancel()
                        reconnectJob = scope.launch {
                            delay(2_000L)
                            if (!stopped.get()) {
                                keys?.let { connectSignaling(it) }
                            }
                        }
                    } else {
                        _uiState.update {
                            it.copy(phase = RemoteConnPhase.ERROR, errorText = reason)
                        }
                    }
                }
            }
        )
        signaling = sig
        sig.connect()
    }

    private fun requestSession() {
        val sig = signaling ?: return
        sessionRequested = true
        sessionId = PairCrypto.randomHex(12)
        _uiState.update { it.copy(phase = RemoteConnPhase.CONNECTING, statusText = "正在发起加密远控会话…") }
        sig.sendSessionRequest(sessionId, _uiState.value.selectedQuality)
    }

    private fun beginWebRtcOffer() {
        val sig = signaling ?: return
        if (negotiating || stopped.get()) return
        negotiating = true
        _uiState.update { it.copy(phase = RemoteConnPhase.CONNECTING, statusText = "正在建立 WebRTC 加密通道…") }

        scope.launch {
            val ice = sig.fetchIceServers()
            if (stopped.get() || signaling !== sig) return@launch

            val factory = WebRtcHostSession.getFactory(context)
            val rtcConfig = PeerConnection.RTCConfiguration(ice.iceServers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
                iceCandidatePoolSize = 2
            }

            val pc = factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
                override fun onSignalingChange(newState: PeerConnection.SignalingState?) = Unit

                override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                    scope.launch {
                        when (newState) {
                            PeerConnection.IceConnectionState.CONNECTED,
                            PeerConnection.IceConnectionState.COMPLETED -> {
                                _uiState.update {
                                    it.copy(route = if (ice.turnEnabled) "直连 / 中继" else "P2P 直连")
                                }
                            }
                            PeerConnection.IceConnectionState.FAILED,
                            PeerConnection.IceConnectionState.DISCONNECTED -> {
                                if (!stopped.get() && _uiState.value.phase == RemoteConnPhase.STREAMING) {
                                    showToast("网络波动，正在尝试恢复连接…")
                                }
                            }
                            else -> Unit
                        }
                    }
                }

                override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
                override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) = Unit

                override fun onIceCandidate(candidate: IceCandidate?) {
                    if (candidate == null || stopped.get()) return
                    signaling?.sendEncryptedSignal(
                        sessionId,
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
                override fun onDataChannel(dc: DataChannel?) = Unit
                override fun onRenegotiationNeeded() = Unit
                override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) = Unit
            })

            if (pc == null) {
                negotiating = false
                _uiState.update { it.copy(phase = RemoteConnPhase.ERROR, errorText = "无法初始化 WebRTC 连接") }
                return@launch
            }
            peerConnection = pc

            // Create ordered "video" and "control" DataChannels matching Host labels exactly
            val videoDc = pc.createDataChannel("video", DataChannel.Init().apply { ordered = true })
            val controlDc = pc.createDataChannel("control", DataChannel.Init().apply { ordered = true })
            videoChannel = videoDc
            controlChannel = controlDc

            attachVideoChannel(videoDc)
            attachControlChannel(controlDc)

            pc.createOffer(object : SdpObserver {
                override fun onCreateSuccess(desc: SessionDescription?) {
                    if (desc == null || stopped.get()) return
                    pc.setLocalDescription(object : SdpObserver {
                        override fun onSetSuccess() {
                            signaling?.sendEncryptedSignal(
                                sessionId,
                                JSONObject()
                                    .put("kind", "offer")
                                    .put("sdp", desc.description)
                            )
                        }
                        override fun onSetFailure(err: String?) {
                            Log.w(TAG, "setLocalDescription failed: $err")
                        }
                        override fun onCreateSuccess(p0: SessionDescription?) = Unit
                        override fun onCreateFailure(p0: String?) = Unit
                    }, desc)
                }
                override fun onSetSuccess() = Unit
                override fun onCreateFailure(err: String?) {
                    scope.launch {
                        _uiState.update { it.copy(phase = RemoteConnPhase.ERROR, errorText = "创建会话 Offer 失败：$err") }
                    }
                }
                override fun onSetFailure(err: String?) = Unit
            }, MediaConstraints())
        }
    }

    private fun handleRemoteSignal(payload: JSONObject) {
        val pc = peerConnection ?: return
        when (payload.optString("kind")) {
            "answer" -> {
                val sdp = payload.optString("sdp")
                if (sdp.isEmpty()) return
                pc.setRemoteDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        earlyCandidates.ready().forEach { pc.addIceCandidate(it) }
                    }
                    override fun onSetFailure(err: String?) {
                        Log.w(TAG, "setRemoteDescription failed: $err")
                    }
                    override fun onCreateSuccess(p0: SessionDescription?) = Unit
                    override fun onCreateFailure(p0: String?) = Unit
                }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
            }
            "ice" -> {
                val sdp = payload.optString("candidate")
                val mid = payload.optString("sdpMid")
                val idx = payload.optInt("sdpMLineIndex", 0)
                if (sdp.isNotEmpty()) {
                    val candidate = IceCandidate(mid, idx, sdp)
                    earlyCandidates.accept(candidate)?.let { pc.addIceCandidate(it) }
                }
            }
        }
    }

    private fun attachVideoChannel(dc: DataChannel) {
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit

            override fun onStateChange() {
                if (dc.state() == DataChannel.State.OPEN) {
                    maybeArmVideo()
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                if (stopped.get() || !dcAuthenticated.get()) return
                val data = buffer.data
                val bytes = ByteArray(data.remaining())
                data.get(bytes)
                if (bytes.isEmpty()) return

                val chunks = chunksCount.incrementAndGet()
                val frame = reassembler.ingestChunk(bytes) ?: return
                val frames = framesCount.incrementAndGet()
                val keysCount = if (frame.isKeyFrame) keyframesCount.incrementAndGet() else keyframesCount.get()
                decoder.decodeFrame(frame)
                if (frames == 1 || frames % 30 == 0) {
                    _uiState.update {
                        it.copy(
                            chunksReceived = chunks,
                            framesAssembled = frames,
                            keyframesAssembled = keysCount
                        )
                    }
                }
            }
        })
    }

    private fun attachControlChannel(dc: DataChannel) {
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit

            override fun onStateChange() {
                scope.launch {
                    when (dc.state()) {
                        DataChannel.State.OPEN -> {
                            _uiState.update { it.copy(statusText = "正在校验端到端密钥…") }
                        }
                        DataChannel.State.CLOSED -> {
                            if (!stopped.get() && _uiState.value.phase != RemoteConnPhase.ERROR) {
                                _uiState.update {
                                    it.copy(phase = RemoteConnPhase.ERROR, errorText = "远控控制通道已断开")
                                }
                            }
                        }
                        else -> Unit
                    }
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                if (stopped.get()) return
                val data = buffer.data
                val bytes = ByteArray(data.remaining())
                data.get(bytes)
                if (bytes.isEmpty()) return
                val text = String(bytes, StandardCharsets.UTF_8)
                scope.launch {
                    runCatching { handleControlJson(JSONObject(text)) }
                        .onFailure { Log.w(TAG, "Control JSON parse error: ${it.message}") }
                }
            }
        })
    }

    private fun maybeArmVideo() {
        if (dcAuthenticated.get() && videoChannel?.state() == DataChannel.State.OPEN &&
            videoReadySent.compareAndSet(false, true)
        ) {
            sendControlJson(JSONObject().put("t", "video_ready"))
        }
    }

    private fun handleControlJson(obj: JSONObject) {
        val derived = keys ?: return
        when (obj.optString("t")) {
            "auth_challenge" -> {
                val hostNonce = obj.optString("nonce")
                if (hostNonce.length < 16) return
                val clientNonce = PairCrypto.randomHex(16)
                val mac = PairCrypto.computeDcAuthMac(derived.dcAuthKey, hostNonce, clientNonce)
                expectedServerMac = PairCrypto.computeDcAuthMac(derived.dcAuthKey, clientNonce, hostNonce)
                // Always arm video AFTER auth_ok confirms dcAuthenticated, avoiding any early SPS/PPS drop.
                sendControlJson(
                    JSONObject()
                        .put("t", "auth_response")
                        .put("nonce", clientNonce)
                        .put("mac", mac)
                        .put("videoReady", true)
                )
            }

            "auth_ok" -> {
                val serverMac = obj.optString("mac")
                val expected = expectedServerMac
                if (expected == null || !PairCrypto.constantTimeEquals(
                        serverMac.toByteArray(StandardCharsets.UTF_8),
                        expected.toByteArray(StandardCharsets.UTF_8)
                    )
                ) {
                    _uiState.update { it.copy(phase = RemoteConnPhase.ERROR, errorText = "端到端身份校验失败") }
                    teardownPeer()
                    return
                }
                dcAuthenticated.set(true)
                hostSupportsSleep = obj.optBoolean("sleepSupported", false)
                val lockState = obj.optString("lockState", "unknown")
                val screenOn = obj.optBoolean("screenOn", true)
                val physicalOff = obj.optBoolean("physicalScreenOff", false)
                val autoUnlockReady = obj.optBoolean("autoUnlockReady", false)
                val w = obj.optInt("width", 1080).coerceAtLeast(1)
                val h = obj.optInt("height", 2400).coerceAtLeast(1)

                val shouldPromptUnlock = autoBiometricUnlock &&
                    lockState == "auth_required" &&
                    autoUnlockReady &&
                    biometricTriggeredForSession.compareAndSet(false, true)

                _uiState.update {
                    it.copy(
                        statusText = "正在启动远端画面…",
                        videoWidth = w,
                        videoHeight = h,
                        lockState = lockState,
                        screenOn = screenOn,
                        physicalScreenOff = physicalOff,
                        autoUnlockReady = autoUnlockReady,
                        unlockPromptNeeded = shouldPromptUnlock
                    )
                }

                maybeArmVideo()
                sendControlJson(
                    JSONObject()
                        .put("t", "dashboard_request")
                        .put("knownClock", remoteStore.knownClockMs(device.id))
                )
                startPingLoop()
            }

            "video_stage" -> {
                val stage = obj.optString("stage")
                val backend = obj.optString("backend")
                val detail = obj.optString("detail")
                val stageLabel = when (stage) {
                    "preparing" -> "正在准备投屏…"
                    "wireless" -> "正在启动远端无线调试投屏…"
                    "shizuku" -> "正在启动远端 Shizuku 投屏…"
                    "encoder" -> "正在等待远端编码首帧…"
                    "sending" -> "正在接收画面…"
                    "failed" -> friendlyHostError(detail, "远端画面启动中断")
                    else -> stage
                }
                _uiState.update {
                    it.copy(
                        videoStage = stage,
                        backend = backend.ifEmpty { it.backend },
                        statusText = if (it.firstFrameRendered) it.statusText else stageLabel
                    )
                }
                if (stage == "failed") {
                    _uiState.update {
                        it.copy(
                            phase = RemoteConnPhase.ERROR,
                            errorText = friendlyHostError(detail, "远端画面启动中断")
                        )
                    }
                }
            }

            "host_error" -> {
                val detail = obj.optString("detail").ifEmpty { obj.optString("code") }
                val fallback = obj.optString("message", "被控端暂时无法启动画面")
                val backend = obj.optString("backend")
                val stage = obj.optString("stage")
                val msg = friendlyHostError(detail, fallback)
                _uiState.update {
                    it.copy(
                        phase = RemoteConnPhase.ERROR,
                        backend = backend.ifEmpty { it.backend },
                        videoStage = stage.ifEmpty { "failed" },
                        errorText = msg,
                        statusText = msg
                    )
                }
            }

            "video_ended" -> {
                val detail = obj.optString("detail")
                val backend = obj.optString("backend")
                val msg = friendlyHostError(detail, "远端画面流已中断，请点击重新连接")
                _uiState.update {
                    it.copy(
                        phase = RemoteConnPhase.ERROR,
                        backend = backend.ifEmpty { it.backend },
                        videoStage = "failed",
                        errorText = msg,
                        statusText = msg
                    )
                }
            }

            "lock_status" -> {
                val lockState = obj.optString("lockState", _uiState.value.lockState)
                val screenOn = obj.optBoolean("screenOn", _uiState.value.screenOn)
                val physicalOff = if (!screenOn) false else obj.optBoolean("physicalScreenOff", _uiState.value.physicalScreenOff)
                val autoUnlockReady = obj.optBoolean("autoUnlockReady", _uiState.value.autoUnlockReady)
                val shouldPrompt = autoBiometricUnlock &&
                    lockState == "auth_required" &&
                    autoUnlockReady &&
                    biometricTriggeredForSession.compareAndSet(false, true)
                _uiState.update {
                    it.copy(
                        lockState = lockState,
                        screenOn = screenOn,
                        physicalScreenOff = physicalOff,
                        autoUnlockReady = autoUnlockReady,
                        unlockPromptNeeded = it.unlockPromptNeeded || shouldPrompt
                    )
                }
            }

            "dashboard" -> {
                remoteStore.receiveDashboardPacket(device.id, obj)
            }

            "notif_history" -> {
                val arr = obj.optJSONArray("items") ?: return
                val list = mutableListOf<SyncedNotificationItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    list.add(
                        SyncedNotificationItem(
                            id = o.optString("id"),
                            pkg = o.optString("pkg"),
                            app = o.optString("app"),
                            title = o.optString("title"),
                            text = o.optString("text"),
                            ts = o.optLong("ts")
                        )
                    )
                }
                _uiState.update { it.copy(notifications = list.reversed()) }
            }

            "notif_event" -> {
                val o = obj.optJSONObject("item") ?: return
                val item = SyncedNotificationItem(
                    id = o.optString("id"),
                    pkg = o.optString("pkg"),
                    app = o.optString("app"),
                    title = o.optString("title"),
                    text = o.optString("text"),
                    ts = o.optLong("ts")
                )
                _uiState.update {
                    it.copy(notifications = (listOf(item) + it.notifications).take(30))
                }
                showToast("[${item.app}] ${item.title.ifEmpty { item.text }}")
            }

            "notif_cleared" -> {
                _uiState.update { it.copy(notifications = emptyList()) }
                remoteStore.clearRemoteNotifications(device.id)
            }

            "sleep_ack" -> {
                sleepAckDeferred?.complete(Unit)
                sleepAckDeferred = null
            }

            "clip_sync" -> {
                val text = obj.optString("text")
                if (text.isNotEmpty()) {
                    _uiState.update { it.copy(lastRemoteClipboard = text) }
                    if (autoCopyClipboard) {
                        copyToLocalClipboard(text)
                        showToast("已同步远端剪贴板")
                    } else {
                        showToast("收到远端剪贴板（可在快捷面板复制）")
                    }
                }
            }

            "unlock_result" -> {
                val status = obj.optString("status")
                val lockState = obj.optString("lockState", _uiState.value.lockState)
                val screenOn = obj.optBoolean("screenOn", _uiState.value.screenOn)
                val physicalOff = obj.optBoolean("physicalScreenOff", _uiState.value.physicalScreenOff)
                _uiState.update {
                    it.copy(
                        unlockBusy = false,
                        unlockPromptNeeded = false,
                        lockState = lockState,
                        screenOn = screenOn,
                        physicalScreenOff = physicalOff
                    )
                }
                when (status) {
                    "unlocked", "already_unlocked" -> showToast("远端手机已解锁")
                    "not_configured" -> showToast("远端尚未在设置中配置自动解锁密码")
                    else -> showToast("自动解锁未完成（$status），可手动滑动解锁")
                }
            }

            "pong" -> {
                val ts = obj.optLong("ts", 0L)
                val rtt = if (ts == lastPingToken && lastPingSentAtMs > 0L) {
                    (SystemClock.elapsedRealtime() - lastPingSentAtMs).toInt().coerceIn(1, 9999)
                } else _uiState.value.rttMs
                val screenOn = obj.optBoolean("screenOn", true)
                val physicalOff = if (!screenOn) false else obj.optBoolean("physicalScreenOff", false)
                _uiState.update {
                    it.copy(
                        rttMs = rtt,
                        fps = obj.optInt("fps", it.fps),
                        kbps = obj.optInt("kbps", it.kbps),
                        battery = obj.optInt("battery", it.battery),
                        charging = obj.optBoolean("charging", it.charging),
                        screenOn = screenOn,
                        physicalScreenOff = physicalOff,
                        lockState = obj.optString("lockState", it.lockState),
                        autoUnlockReady = obj.optBoolean("autoUnlockReady", it.autoUnlockReady),
                        backend = obj.optString("backend", it.backend),
                        hostFramesSent = obj.optInt("framesSent", it.hostFramesSent),
                        hostKeyframesSent = obj.optInt("keyframesSent", it.hostKeyframesSent)
                    )
                }
            }
        }
    }

    private fun startPingLoop() {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive && !stopped.get() && dcAuthenticated.get()) {
                lastPingToken = System.currentTimeMillis()
                lastPingSentAtMs = SystemClock.elapsedRealtime()
                sendControlJson(JSONObject().put("t", "ping").put("ts", lastPingToken))
                delay(2_000L)
            }
        }
    }

    // --- Interactive Control Commands ---

    fun sendTouch(action: Int, pointerId: Int, xNorm: Float, yNorm: Float, pressure: Float? = null) {
        if (!dcAuthenticated.get()) return
        val dc = controlChannel ?: return
        if (dc.state() != DataChannel.State.OPEN) return
        val bytes = BinaryControlEncoder.encodeTouch(action, pointerId, xNorm, yNorm, pressure)
        dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), true))
    }

    fun sendKeycode(keycode: Int, action: String = "tap", meta: Int = 0) {
        if (!dcAuthenticated.get()) return
        sendControlJson(
            JSONObject()
                .put("t", "key")
                .put("keycode", keycode)
                .put("action", action)
                .put("meta", meta)
        )
    }

    fun sendText(text: String) {
        if (!dcAuthenticated.get() || text.isEmpty()) return
        sendControlJson(
            JSONObject()
                .put("t", "text")
                .put("value", text)
                .put("mode", "paste")
        )
    }

    fun toggleScreenPower() {
        if (!dcAuthenticated.get()) return
        val s = _uiState.value
        if (!s.screenOn) {
            sendControlJson(JSONObject().put("t", "wake"))
            showToast("已发送亮屏唤醒")
        } else {
            val nextOn = s.physicalScreenOff
            sendControlJson(JSONObject().put("t", "display_power").put("on", nextOn))
            _uiState.update { it.copy(physicalScreenOff = !nextOn) }
            showToast(if (nextOn) "已恢复远端实体屏幕亮屏" else "已进入息屏控机模式")
        }
    }

    fun triggerUnlockAfterBiometric() {
        if (!dcAuthenticated.get()) return
        _uiState.update { it.copy(unlockBusy = true, unlockPromptNeeded = false) }
        sendControlJson(
            JSONObject()
                .put("t", "unlock_device")
                .put("request", PairCrypto.randomHex(8))
        )
    }

    fun dismissUnlockPrompt() {
        _uiState.update { it.copy(unlockPromptNeeded = false) }
    }

    fun sendLocalClipboardToRemote(paste: Boolean = false) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
        if (text.isEmpty()) {
            showToast("本机剪贴板为空")
            return
        }
        sendControlJson(
            JSONObject()
                .put("t", "clip_set")
                .put("text", text)
                .put("paste", paste)
        )
        showToast(if (paste) "已粘贴本机剪贴板到远端" else "已发送到远端剪贴板")
    }

    fun copyRemoteClipboardLocally() {
        val text = _uiState.value.lastRemoteClipboard
        if (text.isEmpty()) {
            showToast("暂未收到远端剪贴板内容")
            return
        }
        copyToLocalClipboard(text)
        showToast("已复制远端剪贴板到本机")
    }

    fun applyQuality(preset: RemoteVideoPreset) {
        _uiState.update { it.copy(selectedQuality = preset) }
        if (!dcAuthenticated.get()) return
        sendControlJson(
            JSONObject()
                .put("t", "video_config")
                .put("maxSize", preset.maxSize)
                .put("bitrate", preset.bitrate)
                .put("maxFps", preset.maxFps)
                .put("restart", true)
        )
        decoder.resetForNewStream()
        showToast("已切换画质：${preset.compactLabel}")
    }

    fun requestVideoRefresh() {
        if (!dcAuthenticated.get()) return
        sendControlJson(JSONObject().put("t", "reset_video"))
        showToast("已请求刷新关键帧")
    }

    fun clearAllNotifications() {
        _uiState.update { it.copy(notifications = emptyList()) }
        remoteStore.clearRemoteNotifications(device.id)
        sendControlJson(JSONObject().put("t", "clear_notifications"))
        showToast("已清除全部通知")
    }

    fun formattedDiagnosticsSummary(): String {
        val s = _uiState.value
        return buildString {
            appendLine("PocketLink 诊断摘要 v${BuildConfig.VERSION_NAME} (Android 主控)")
            appendLine("目标设备: ${device.name} | 路由: ${s.route}")
            appendLine("远端后端: ${s.backend.ifEmpty { "—" }} | 阶段: ${s.videoStage.ifEmpty { "—" }}")
            appendLine("延迟: ${s.rttMs}ms | 画面: ${s.videoWidth}x${s.videoHeight} | ${s.fps}fps · ${s.kbps}kbps")
            appendLine("锁屏: ${s.lockState} | 屏幕: ${if (s.screenOn) "on" else "off"} | 息屏控机: ${if (s.physicalScreenOff) "是" else "否"}")
            appendLine("远端发送: frames=${s.hostFramesSent}, keyframes=${s.hostKeyframesSent}")
            append("本机接收: chunks=${s.chunksReceived}, assembled=${s.framesAssembled}, idr=${s.keyframesAssembled}, rendered=${decoder.renderedFrames.get()}")
        }
    }

    private fun friendlyHostError(detail: String, fallback: String): String = when (detail) {
        "adb_wifi_disabled" ->
            "被控端「无线调试」开关当前已关闭（adb_wifi_disabled）。请在被控端开发者选项中重新打开无线调试后重试。"
        "activation_required", "adb_not_connected" ->
            "被控端无线调试未连接或未完成授权（$detail）。请在被控端点击首页「免弹窗权限」完成无线调试配对并确保无线调试开关已开。"
        "adb_open_timeout", "socket_timeout" ->
            "被控端无线调试响应超时（$detail），请重开被控端无线调试后重试。"
        "permission_denied" ->
            "被控端系统拒绝投屏或模拟触控权限（permission_denied），请在被控端开发者选项中开启「USB 调试（安全设置）」或「禁止权限监控」。"
        "jar_probe_failed", "jar_verify_failed" ->
            "被控端投屏组件校验失败（$detail），请点击重新连接。"
        "encoder_error", "display_error" ->
            "被控端视频编码器初始化失败（$detail），可先降低画质后重试。"
        "first_frame_timeout" ->
            "被控端已启动投屏但超时未出首帧（first_frame_timeout），可先点亮被控端屏幕后重试。"
        "scrcpy_exited", "video_eof" ->
            "被控端投屏进程提前退出（$detail），请点击重新连接或检查无线调试状态。"
        else -> if (detail.isNotEmpty()) "$fallback（$detail）" else fallback
    }

    private fun copyToLocalClipboard(text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("PocketLink", text))
    }

    private fun sendControlJson(obj: JSONObject): Boolean {
        val dc = controlChannel ?: return false
        if (dc.state() != DataChannel.State.OPEN) return false
        val raw = obj.toString().toByteArray(StandardCharsets.UTF_8)
        return dc.send(DataChannel.Buffer(ByteBuffer.wrap(raw), true))
    }

    private fun showToast(msg: String) {
        _uiState.update { it.copy(toastMessage = msg) }
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(2_400L)
            _uiState.update { if (it.toastMessage == msg) it.copy(toastMessage = null) else it }
        }
    }

    private fun teardownPeer() {
        pingJob?.cancel()
        pingJob = null
        dcAuthenticated.set(false)
        videoReadySent.set(false)
        hostSupportsSleep = false
        sleepAckDeferred?.complete(Unit)
        sleepAckDeferred = null
        negotiating = false
        sessionRequested = false
        reassembler.reset()
        decoder.resetForNewStream()
        runCatching { videoChannel?.close() }
        runCatching { controlChannel?.close() }
        runCatching { peerConnection?.close() }
        videoChannel = null
        controlChannel = null
        peerConnection = null
    }
}
