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
import com.pocketlink.host.activation.ScrcpySessionHandle
import com.pocketlink.host.crypto.DerivedPairKeys
import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.scrcpy.ScrcpyControlWriter
import com.pocketlink.host.scrcpy.ScrcpyDeviceMessage
import com.pocketlink.host.scrcpy.ScrcpyDeviceMessageReader
import com.pocketlink.host.scrcpy.ScrcpyVideoConfig
import com.pocketlink.host.scrcpy.ScrcpyVideoPacket
import com.pocketlink.host.scrcpy.ScrcpyVideoReader
import com.pocketlink.host.service.HostDashboard
import com.pocketlink.host.service.LockClockSampler
import com.pocketlink.host.service.LockState
import com.pocketlink.host.service.ScreenGuard
import com.pocketlink.host.service.NotificationRingBuffer
import com.pocketlink.host.service.SyncedNotificationItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    private val initialVideoConfig: ScrcpyVideoConfig,
    private val notificationSyncEnabled: Boolean,
    private val sendSignal: (JSONObject) -> Unit,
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
        private fun getFactory(context: Context): PeerConnectionFactory {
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
    private val hostAuthNonce = PairCrypto.randomHex(16)
    private val clipboardSeq = AtomicLong(1L)
    private val lastDismissMs = AtomicLong(-10_000L)
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val keyguardWake = KeyguardWake()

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
    private var scrcpyJobs: List<Job> = emptyList()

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
                if (state == PeerConnection.IceConnectionState.DISCONNECTED) keyguardWake.cancel()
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
                    if (!ok) {
                        close("set_remote_offer_failed")
                        return@SimpleSdpObserver
                    }
                    pc.createAnswer(object : SimpleSdpObserver("createAnswer", {}) {
                        override fun onCreateSuccess(answer: SessionDescription?) {
                            if (answer == null) return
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
                pc.addIceCandidate(IceCandidate(mid, mLine, cand))
            }
            "bye" -> close("remote_bye")
        }
    }

    private fun attachVideoChannel(dc: DataChannel) {
        videoChannel = dc
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit
            override fun onStateChange() {
                Log.i(TAG, "video DC state=${dc.state()}")
                if (dc.state() == DataChannel.State.OPEN && dcAuthenticated.get()) {
                    ensureScrcpyStarted()
                }
            }
            override fun onMessage(buffer: DataChannel.Buffer) = Unit
        })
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
                    sendControlJson(
                        JSONObject()
                            .put("t", "auth_challenge")
                            .put("nonce", hostAuthNonce)
                    )
                } else if (state == DataChannel.State.CLOSING || state == DataChannel.State.CLOSED) {
                    keyguardWake.cancel()
                    if (state == DataChannel.State.CLOSED) close("control_channel_closed")
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                val data = buffer.data
                val bytes = ByteArray(data.remaining())
                data.get(bytes)
                if (bytes.isEmpty()) return
                handleControlBytes(bytes)
            }
        })
    }

    private fun handleControlBytes(bytes: ByteArray) {
        val first = bytes[0]
        if (first == '{'.code.toByte()) {
            val text = String(bytes, StandardCharsets.UTF_8)
            runCatching { handleControlJson(JSONObject(text)) }
                .onFailure { Log.w(TAG, "Bad control JSON: ${it.message}") }
            return
        }

        if (!dcAuthenticated.get()) return
        val writer = controlWriter ?: return
        when (val frame = BinaryControlParser.parse(bytes)) {
            is BinaryControlFrame.Touch -> {
                // The lock may have changed since the last telemetry packet.
                // Cancel a gesture crossing that boundary instead of completing a tap.
                val action = if (frame.action == 3 || ScreenGuard.state(context) == LockState.OPEN) {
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
                if (ScreenGuard.state(context) != LockState.OPEN) return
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
            val clientNonce = obj.optString("nonce")
            val providedMac = obj.optString("mac")
            val expectedMac = PairCrypto.computeDcAuthMac(keys.dcAuthKey, hostAuthNonce, clientNonce)
            if (clientNonce.length >= 16 &&
                PairCrypto.constantTimeEquals(
                    providedMac.toByteArray(StandardCharsets.UTF_8),
                    expectedMac.toByteArray(StandardCharsets.UTF_8)
                )
            ) {
                dcAuthenticated.set(true)
                val serverMac = PairCrypto.computeDcAuthMac(keys.dcAuthKey, clientNonce, hostAuthNonce)
                sendControlJson(
                    JSONObject()
                        .put("t", "auth_ok")
                        .put("screenOn", powerManager.isInteractive)
                        .put("lockState", ScreenGuard.state(context).wire)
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
                ensureScrcpyStarted()
            } else {
                close("dc_auth_failed")
            }
            return
        }

        if (!dcAuthenticated.get()) return
        val writer = controlWriter

        when (type) {
            "key", "text", "clip_set", "rotate", "display_power" ->
                if (ScreenGuard.state(context) != LockState.OPEN) return
        }

        when (type) {
            "wake_keyguard" -> requestKeyguardWake(obj.opt("request") as? String ?: return)
            "dismiss_keyguard" -> {
                if (closed.get()) return
                val request = obj.optString("request")
                if (request.length != 36 || request.any { it !in "0123456789abcdef-" }) return
                val now = android.os.SystemClock.elapsedRealtime()
                val prior = lastDismissMs.get()
                if (now - prior < 2500L || !lastDismissMs.compareAndSet(prior, now)) return
                ScreenGuard.request(context, { dcAuthenticated.get() && !closed.get() }) { result ->
                    scope.launch {
                        if (dcAuthenticated.get() && !closed.get()) {
                            sendControlJson(JSONObject()
                                .put("t", "dismiss_result").put("request", request)
                                .put("result", result).put("lockState", ScreenGuard.state(context).wire))
                        }
                    }
                }
            }
            "dashboard_request" -> {
                // Keep snapshots off signaling and do not push new data to older controllers.
                if (!closed.get()) {
                    sendControlJson(HostDashboard.packet(obj.optLong("knownClock", 0L), notificationSyncEnabled))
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
                if (writer == null) return
                runCatching { wakeScreen(writer) }
            }
            "display_power" -> {
                if (writer == null) return
                val on = obj.optBoolean("on", true)
                runCatching { writer.setDisplayPower(on) }
            }
            "rotate" -> {
                if (writer == null) return
                runCatching { writer.rotateDevice() }
            }
            "reset_video" -> {
                if (writer == null) return
                runCatching { writer.resetVideo() }
            }
            "video_config" -> {
                val updated = ScrcpyVideoConfig(
                    maxSize = obj.optInt("maxSize", currentVideoConfig.maxSize),
                    bitrate = obj.optInt("bitrate", currentVideoConfig.bitrate),
                    maxFps = obj.optInt("maxFps", currentVideoConfig.maxFps)
                )
                currentVideoConfig = updated
                restartScrcpyWithConfig(updated)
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
                        .put("battery", battery)
                        .put("charging", charging)
                        .put("screenOn", powerManager.isInteractive)
                        .put("lockState", ScreenGuard.state(context).wire)
                )
            }
        }
    }

    private fun wakeScreen(writer: ScrcpyControlWriter) {
        writer.setDisplayPower(true)
        writer.injectKeycode(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_WAKEUP)
        writer.injectKeycode(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_WAKEUP)
    }

    private fun requestKeyguardWake(request: String) {
        val channel = controlChannel ?: return
        if (closed.get() || !keyguardWake.claim(request)) return
        val started = SystemClock.elapsedRealtime()
        val initial = ScreenGuard.state(context)
        val wasOn = powerManager.isInteractive

        scope.launch {
            fun activeSession() = isActive && !closed.get() && !keyguardWake.cancelled &&
                dcAuthenticated.get() && channel === controlChannel

            fun connected() = activeSession() && channel.state() == DataChannel.State.OPEN

            fun eligible() = !wasOn && keyguardWake.canWake(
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
        if (closed.get() || scrcpyHandle != null) return
        restartScrcpyWithConfig(currentVideoConfig)
    }

    private fun restartScrcpyWithConfig(config: ScrcpyVideoConfig) {
        stopScrcpyInternal()
        val job = scope.launch(Dispatchers.IO) {
            try {
                val handle = activationManager.startScrcpy(config)
                if (closed.get()) {
                    handle.close()
                    return@launch
                }
                scrcpyHandle = handle
                controlWriter = ScrcpyControlWriter(handle.controlOutput)

                val videoReader = ScrcpyVideoReader(handle.videoInput)
                val handshake = videoReader.readHandshake()
                Log.i(TAG, "scrcpy v5.1 video ready: device=${handshake.deviceName}")

                val clipJob = launch(Dispatchers.IO) {
                    val devReader = ScrcpyDeviceMessageReader(handle.controlInput)
                    while (isActive && !closed.get()) {
                        val msg = runCatching { devReader.readNext() }.getOrNull() ?: break
                        if (msg is ScrcpyDeviceMessage.Clipboard) {
                            if (msg.text != lastClipboardFromClient) {
                                sendControlJson(
                                    JSONObject()
                                        .put("t", "clip_sync")
                                        .put("text", msg.text)
                                )
                            }
                        }
                    }
                }

                val videoJob = launch(Dispatchers.IO) {
                    pumpVideoLoop(videoReader)
                }

                scrcpyJobs = listOf(clipJob, videoJob)
            } catch (e: Exception) {
                Log.e(TAG, "Failed starting scrcpy: ${e.message}", e)
                sendControlJson(
                    JSONObject()
                        .put("t", "host_error")
                        .put("message", e.message ?: "启动 scrcpy-server 失败")
                )
            }
        }
        scrcpyJobs = listOf(job)
    }

    private fun pumpVideoLoop(reader: ScrcpyVideoReader) {
        var droppingUntilKeyframe = false
        var lastResetRequestMs = 0L
        var windowStartMs = System.currentTimeMillis()
        var windowFrames = 0
        var windowBytes = 0L

        while (!closed.get()) {
            val packet = try {
                reader.readNextPacket()
            } catch (e: Exception) {
                Log.w(TAG, "Video reader ended: ${e.message}")
                break
            } ?: break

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
                        sendVideoFrame(dc, packet.ptsUs, isConfig = true, isKeyFrame = false, data = packet.data)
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
                                lastConfigFrame?.let { cfg ->
                                    sendVideoFrame(dc, 0L, isConfig = true, isKeyFrame = false, data = cfg)
                                }
                                droppingUntilKeyframe = false
                            } else {
                                if (now - lastResetRequestMs > 1500L) {
                                    lastResetRequestMs = now
                                    runCatching { controlWriter?.resetVideo() }
                                }
                                droppedCounter.incrementAndGet()
                                continue
                            }
                        } else {
                            droppedCounter.incrementAndGet()
                            continue
                        }
                    }

                    sendVideoFrame(
                        dc = dc,
                        ptsUs = packet.ptsUs,
                        isConfig = false,
                        isKeyFrame = packet.isKeyFrame,
                        data = packet.data
                    )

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
    ) {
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
            dc.send(DataChannel.Buffer(ByteBuffer.wrap(chunk), true))
        }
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

    private fun stopScrcpyInternal() {
        scrcpyJobs.forEach { it.cancel() }
        scrcpyJobs = emptyList()
        controlWriter = null
        runCatching { scrcpyHandle?.close() }
        scrcpyHandle = null
    }

    fun close(reason: String) {
        if (!closed.compareAndSet(false, true)) return
        keyguardWake.cancel()
        HostDashboard.stopped(usageToken)
        NotificationRingBuffer.removeListener(notifListener)
        stopScrcpyInternal()
        runCatching { videoChannel?.close() }
        runCatching { controlChannel?.close() }
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        scope.cancel()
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

/** One authenticated wake per session. A lost connection invalidates it even if ICE recovers. */
internal class KeyguardWake {
    private val used = AtomicBoolean(false)
    @Volatile var cancelled = false
        private set

    fun cancel() { cancelled = true }

    fun claim(request: String): Boolean =
        !cancelled && request.length == 36 && requestId.matches(request) &&
            used.compareAndSet(false, true)

    fun canWake(initial: LockState, current: LockState, screenOn: Boolean, ageMs: Long): Boolean =
        used.get() && !cancelled && !screenOn && ageMs in 0L until 3_000L &&
            current == initial && (current == LockState.SHOWING || current == LockState.AUTH_REQUIRED)

    private companion object {
        val requestId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}
