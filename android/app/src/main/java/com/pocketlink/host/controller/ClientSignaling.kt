package com.pocketlink.host.controller

import android.util.Log
import com.pocketlink.host.crypto.DerivedPairKeys
import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.rtc.IceFetchResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.webrtc.PeerConnection
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal fun Request.Builder.authenticateClient(
    keys: DerivedPairKeys,
    action: String,
    accessPasscode: String
): Request.Builder {
    val ts = System.currentTimeMillis() / 1000L
    val nonce = PairCrypto.randomHex(16)
    val sig = PairCrypto.signWorkerRequest(
        workerToken = keys.workerToken,
        action = action,
        roomId = keys.roomId,
        role = "client",
        tsSec = ts,
        nonce = nonce
    )
    header("X-PL-Role", "client")
    header("X-PL-Ts", ts.toString())
    header("X-PL-Nonce", nonce)
    header("X-PL-Sig", sig)
    if (accessPasscode.isNotEmpty()) {
        header("X-PL-Pass", accessPasscode)
    }
    return this
}

interface ClientSignalingCallbacks {
    fun onSignalingOpen()
    fun onPeerState(hostOnline: Boolean, clientOnline: Boolean)
    fun onSessionReady(sessionId: String, deviceName: String)
    fun onDecryptedSignal(sessionId: String, payload: JSONObject)
    fun onSignalingError(code: String, message: String)
    fun onSignalingClosed(reason: String, retryable: Boolean)
}

/**
 * Controller-role signaling client (role="client"), wire-identical to iOS SignalingClient.swift.
 */
class ClientSignaling(
    private val scope: CoroutineScope,
    private val device: PairedRemoteDevice,
    private val keys: DerivedPairKeys,
    private val callbacks: ClientSignalingCallbacks
) {
    companion object {
        private const val TAG = "PocketLinkClientSig"
        private const val HEARTBEAT_MS = 45_000L
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private val iceClient = httpClient.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
    private val stopped = AtomicBoolean(false)

    @Volatile
    private var webSocket: WebSocket? = null
    private var heartbeatJob: Job? = null
    private var waitingForPong = false

    private fun baseHttpUrl(): String = device.signalingUrl.trim().trimEnd('/')

    private fun baseWsUrl(): String {
        val base = baseHttpUrl()
        return when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            else -> "wss://$base"
        }
    }

    fun connect() {
        stopped.set(false)
        if (webSocket != null) return
        val request = runCatching {
            Request.Builder()
                .url("${baseWsUrl()}/ws/${keys.roomId}")
                .authenticateClient(keys, "ws", device.accessPasscode)
                .build()
        }.getOrElse {
            callbacks.onSignalingClosed("无效的信令网址", retryable = false)
            return
        }

        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                dispatchIfCurrent(ws) {
                    callbacks.onSignalingOpen()
                    startHeartbeat(ws)
                }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                dispatchIfCurrent(ws) {
                    when (text) {
                        "pong" -> waitingForPong = false
                        "ping" -> ws.send("pong")
                        else -> handleIncomingJson(text)
                    }
                }
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
                dispatchIfCurrent(ws) { handleClosed(ws, httpCode = null, closeCode = code, err = null) }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                dispatchIfCurrent(ws) { handleClosed(ws, httpCode = null, closeCode = code, err = null) }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                dispatchIfCurrent(ws) { handleClosed(ws, httpCode = response?.code, closeCode = null, err = t) }
            }
        })
    }

    fun disconnect() {
        stopped.set(true)
        heartbeatJob?.cancel()
        heartbeatJob = null
        val prev = webSocket
        webSocket = null
        prev?.close(1000, "client_closed")
    }

    fun sendSessionRequest(sessionId: String, quality: RemoteVideoPreset) {
        val msg = JSONObject()
            .put("type", "session_request")
            .put("sessionId", sessionId)
            .put(
                "video",
                JSONObject()
                    .put("maxSize", quality.maxSize)
                    .put("bitrate", quality.bitrate)
                    .put("maxFps", quality.maxFps)
            )
        webSocket?.send(msg.toString())
    }

    fun sendEncryptedSignal(sessionId: String, payload: JSONObject) {
        val enc = runCatching {
            PairCrypto.encryptSignaling(
                sigE2eeKey = keys.sigE2eeKey,
                roomId = keys.roomId,
                sessionId = sessionId,
                plaintextUtf8 = payload.toString()
            )
        }.getOrNull() ?: return
        val envelope = JSONObject()
            .put("type", "e2ee")
            .put("sessionId", sessionId)
            .put("iv", enc.ivB64Url)
            .put("ct", enc.ctB64Url)
        webSocket?.send(envelope.toString())
    }

    fun sendBye(sessionId: String, reason: String) {
        val msg = JSONObject()
            .put("type", "bye")
            .put("sessionId", sessionId)
            .put("reason", reason)
        webSocket?.send(msg.toString())
    }

    suspend fun fetchIceServers(): IceFetchResult = withContext(Dispatchers.IO) {
        val fallback = listOf(
            PeerConnection.IceServer.builder(
                listOf("stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302")
            ).createIceServer()
        )
        val url = "${baseHttpUrl()}/api/ice/${keys.roomId}"
        val req = runCatching {
            Request.Builder()
                .url(url)
                .post("{}".toRequestBody("application/json".toMediaType()))
                .authenticateClient(keys, "ice", device.accessPasscode)
                .build()
        }.getOrNull() ?: return@withContext IceFetchResult(false, fallback)

        try {
            iceClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("ICE HTTP ${resp.code}")
                val json = JSONObject(resp.body?.string().orEmpty())
                val turnEnabled = json.optBoolean("turnEnabled", false)
                val arr = json.optJSONArray("iceServers")
                val servers = mutableListOf<PeerConnection.IceServer>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val urlsArr = item.optJSONArray("urls") ?: continue
                        val urls = mutableListOf<String>()
                        for (j in 0 until urlsArr.length()) {
                            val u = urlsArr.optString(j)
                            if (u.isNotBlank()) urls.add(u)
                        }
                        if (urls.isEmpty()) continue
                        val builder = PeerConnection.IceServer.builder(urls)
                        val username = item.optString("username", "")
                        val credential = item.optString("credential", "")
                        if (username.isNotEmpty()) builder.setUsername(username)
                        if (credential.isNotEmpty()) builder.setPassword(credential)
                        servers.add(builder.createIceServer())
                    }
                }
                if (servers.isEmpty()) IceFetchResult(false, fallback)
                else IceFetchResult(turnEnabled, servers)
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetchIceServers fallback: ${e.message}")
            IceFetchResult(false, fallback)
        }
    }

    private fun dispatchIfCurrent(ws: WebSocket, block: () -> Unit) {
        scope.launch(Dispatchers.Main) {
            if (!stopped.get() && webSocket === ws) block()
        }
    }

    private fun startHeartbeat(ws: WebSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.Main) {
            while (isActive && !stopped.get() && webSocket === ws) {
                waitingForPong = true
                if (!ws.send("ping")) {
                    handleClosed(ws, httpCode = null, closeCode = null, err = null)
                    return@launch
                }
                delay(15_000L)
                if (waitingForPong) {
                    handleClosed(ws, httpCode = null, closeCode = null, err = null)
                    return@launch
                }
                delay(HEARTBEAT_MS - 15_000L)
            }
        }
    }

    private fun handleClosed(ws: WebSocket, httpCode: Int?, closeCode: Int?, err: Throwable?) {
        if (stopped.get() || webSocket !== ws) return
        webSocket = null
        heartbeatJob?.cancel()
        ws.cancel()

        val replaced = closeCode == 4001
        val retryable = !replaced && httpCode !in setOf(401, 403, 404)
        val reason = when {
            replaced -> "此连接已被另一台主控端替换"
            httpCode == 401 -> "请检查两台手机的自动日期与时间，再重新扫码配对（HTTP 401）"
            httpCode == 403 -> "访问被拒绝（HTTP 403），请确认被控端 Worker 口令后重扫配对码"
            httpCode == 404 -> "找不到该设备（HTTP 404），请确认被控端待机已开启后重扫配对码"
            httpCode != null && httpCode >= 400 -> "信令服务返回 HTTP $httpCode"
            else -> err?.localizedMessage ?: "信令连接已断开"
        }
        callbacks.onSignalingClosed(reason, retryable)
    }

    private fun handleIncomingJson(raw: String) {
        runCatching {
            val obj = JSONObject(raw)
            when (obj.optString("type")) {
                "peer_state" -> callbacks.onPeerState(
                    hostOnline = obj.optBoolean("hostOnline", false),
                    clientOnline = obj.optBoolean("clientOnline", false)
                )
                "session_ready" -> {
                    val sid = obj.optString("sessionId")
                    if (sid.isNotEmpty()) {
                        callbacks.onSessionReady(sid, obj.optString("deviceName", device.name))
                    }
                }
                "e2ee" -> {
                    val sid = obj.optString("sessionId")
                    val iv = obj.optString("iv")
                    val ct = obj.optString("ct")
                    if (sid.isNotEmpty() && iv.isNotEmpty() && ct.isNotEmpty()) {
                        val plain = PairCrypto.decryptSignaling(keys.sigE2eeKey, keys.roomId, sid, iv, ct)
                        callbacks.onDecryptedSignal(sid, JSONObject(plain))
                    }
                }
                "error" -> callbacks.onSignalingError(
                    obj.optString("code", "error"),
                    obj.optString("message", "信令返回错误")
                )
                "bye" -> callbacks.onSignalingClosed(
                    obj.optString("reason", "对端已结束连接"),
                    retryable = false
                )
            }
        }.onFailure {
            Log.w(TAG, "Incoming signal parse error: ${it.message}")
        }
    }
}

enum class RemotePresenceState {
    CHECKING,
    ONLINE,
    OFFLINE
}

/**
 * Lightweight presence monitor showing live Online / Offline badges for paired remote devices.
 * Automatically suspends while a full remote session is active so it never competes for the client slot.
 */
class RemotePresenceMonitor(private val scope: CoroutineScope) {
    private val _states = MutableStateFlow<Map<String, RemotePresenceState>>(emptyMap())
    val states: StateFlow<Map<String, RemotePresenceState>> = _states.asStateFlow()

    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private val activeSockets = LinkedHashMap<String, WebSocket>()
    private var suspended = false

    fun sync(devices: List<PairedRemoteDevice>) {
        if (suspended) return
        val wantedIds = devices.map { it.id }.toSet()
        activeSockets.keys.filterNot { it in wantedIds }.forEach { id ->
            activeSockets.remove(id)?.close(1000, "removed")
        }
        val next = _states.value.toMutableMap()
        next.keys.retainAll(wantedIds)
        devices.forEach { dev ->
            if (!activeSockets.containsKey(dev.id)) {
                next[dev.id] = RemotePresenceState.CHECKING
                probeDevice(dev)
            }
        }
        _states.value = next
    }

    fun suspendAll() {
        suspended = true
        activeSockets.values.forEach { it.close(1000, "session_active") }
        activeSockets.clear()
    }

    fun resumeAndSync(devices: List<PairedRemoteDevice>) {
        suspended = false
        sync(devices)
    }

    fun markOnline(deviceId: String) {
        val next = _states.value.toMutableMap()
        next[deviceId] = RemotePresenceState.ONLINE
        _states.value = next
    }

    private fun probeDevice(device: PairedRemoteDevice) {
        val keys = runCatching { device.deriveKeys() }.getOrNull() ?: run {
            updateState(device.id, RemotePresenceState.OFFLINE)
            return
        }
        val base = device.signalingUrl.trim().trimEnd('/')
        val wsUrl = when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            else -> "wss://$base"
        }
        val req = runCatching {
            Request.Builder()
                .url("$wsUrl/ws/${keys.roomId}")
                .authenticateClient(keys, "ws", device.accessPasscode)
                .build()
        }.getOrNull() ?: run {
            updateState(device.id, RemotePresenceState.OFFLINE)
            return
        }

        val ws = probeClient.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text == "ping") {
                    webSocket.send("pong")
                    return
                }
                runCatching {
                    val obj = JSONObject(text)
                    if (obj.optString("type") == "peer_state") {
                        val online = obj.optBoolean("hostOnline", false)
                        updateState(device.id, if (online) RemotePresenceState.ONLINE else RemotePresenceState.OFFLINE)
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                onLost(device.id, webSocket)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onLost(device.id, webSocket)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onLost(device.id, webSocket)
            }
        })
        activeSockets[device.id] = ws
    }

    private fun onLost(deviceId: String, ws: WebSocket) {
        scope.launch(Dispatchers.Main) {
            if (activeSockets[deviceId] === ws) {
                activeSockets.remove(deviceId)
                updateState(deviceId, RemotePresenceState.OFFLINE)
            }
        }
    }

    private fun updateState(deviceId: String, state: RemotePresenceState) {
        scope.launch(Dispatchers.Main) {
            val next = _states.value.toMutableMap()
            next[deviceId] = state
            _states.value = next
        }
    }
}
