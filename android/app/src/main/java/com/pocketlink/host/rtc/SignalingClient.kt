package com.pocketlink.host.rtc

import android.util.Log
import com.pocketlink.host.crypto.DerivedPairKeys
import com.pocketlink.host.crypto.HostIdentity
import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.scrcpy.ScrcpyVideoConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

data class IceFetchResult(
    val turnEnabled: Boolean,
    val iceServers: List<PeerConnection.IceServer>
)

interface SignalingCallbacks {
    fun onConnectionStateChanged(connected: Boolean, message: String)
    fun onPeerState(hostOnline: Boolean, clientOnline: Boolean)
    fun onSessionRequest(sessionId: String, requestedVideo: ScrcpyVideoConfig?)
    fun onDecryptedSignal(sessionId: String, payload: JSONObject)
    fun onBye(sessionId: String?, reason: String?)
}

class SignalingClient(
    private val scope: CoroutineScope,
    private val identity: HostIdentity,
    private val keys: DerivedPairKeys,
    private val callbacks: SignalingCallbacks
) {
    companion object {
        private const val TAG = "PocketLinkSig"
        private const val HEARTBEAT_MS = 45_000L
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private val stopped = AtomicBoolean(false)

    @Volatile
    private var webSocket: WebSocket? = null
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null
    private val retry = StandbyRetry()
    private var waitingForPong = false
    private val iceClient = httpClient.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()

    private fun baseHttpUrl(): String = identity.signalingUrl.trim().trimEnd('/')

    private fun baseWsUrl(): String {
        val base = baseHttpUrl()
        return when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            else -> "wss://$base"
        }
    }

    fun start() {
        stopped.set(false)
        connectNow()
    }

    fun stop() {
        stopped.set(true)
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        val previous = webSocket
        webSocket = null
        previous?.close(1000, "host_stopped")
    }

    // The default route changed. Never wait for TCP to time out on the old network.
    fun networkChanged() {
        if (stopped.get() || retry.blocked) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch(Dispatchers.Main) {
            delay(450)
            if (stopped.get() || retry.blocked) return@launch
            val previous = webSocket
            webSocket = null
            heartbeatJob?.cancel()
            previous?.cancel()
            connectNow()
        }
    }

    // Queue every socket callback on the same dispatcher as start, stop and networkChanged.
    // WebSocket identity also rejects a delayed close from a replaced connection.
    private fun current(ws: WebSocket, block: () -> Unit) {
        scope.launch(Dispatchers.Main) {
            if (!stopped.get() && webSocket === ws) block()
        }
    }

    private fun connectNow() {
        if (stopped.get() || retry.blocked || webSocket != null) return
        if (baseHttpUrl().isBlank()) {
            callbacks.onConnectionStateChanged(false, "未配置信令地址")
            return
        }
        val request = runCatching {
            Request.Builder().url("${baseWsUrl()}/ws/${keys.roomId}").apply {
                authenticateHost(keys, "ws", identity.accessPasscode)
            }.build()
        }.getOrElse {
            callbacks.onConnectionStateChanged(false, "请检查 Worker 网址")
            return
        }
        callbacks.onConnectionStateChanged(false, "正在连接信令服务…")
        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) = current(ws) {
                callbacks.onConnectionStateChanged(true, "信令已在线（待机低功耗）")
                startHeartbeat(ws)
            }

            override fun onMessage(ws: WebSocket, text: String) = current(ws) {
                when (text) {
                    "pong" -> {
                        waitingForPong = false
                        retry.confirmed()
                    }
                    "ping" -> ws.send("pong")
                    else -> handleIncomingJson(text)
                }
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
                current(ws) { lost(ws, close = code) }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) = current(ws) {
                lost(ws, close = code)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) = current(ws) {
                lost(ws, http = response?.code)
            }
        })
    }

    private fun startHeartbeat(ws: WebSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.Main) {
            while (isActive && !stopped.get() && webSocket === ws) {
                waitingForPong = true
                if (!ws.send("ping")) {
                    lost(ws)
                    return@launch
                }
                delay(15_000L)
                if (waitingForPong) {
                    lost(ws)
                    return@launch
                }
                delay(HEARTBEAT_MS - 15_000L)
            }
        }
    }

    private fun lost(ws: WebSocket, http: Int? = null, close: Int? = null) {
        if (stopped.get() || webSocket !== ws) return
        webSocket = null
        heartbeatJob?.cancel()
        ws.cancel()
        val backoff = retry.failure(http, close)
        val hint = if (close == 4001) "此待机连接已被替换，请检查配对" else
            http?.let(::signalingError) ?: "信令暂时断开"
        if (backoff == null) {
            reconnectJob?.cancel()
            callbacks.onConnectionStateChanged(false, "$hint，请检查后重新启动待机")
            return
        }
        callbacks.onConnectionStateChanged(false, "$hint，正在重连…")
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch(Dispatchers.Main) {
            delay(backoff)
            connectNow()
        }
    }

    private fun handleIncomingJson(raw: String) {
        try {
            val obj = JSONObject(raw)
            when (obj.optString("type")) {
                "peer_state" -> {
                    callbacks.onPeerState(
                        hostOnline = obj.optBoolean("hostOnline", false),
                        clientOnline = obj.optBoolean("clientOnline", false)
                    )
                }
                "session_request" -> {
                    val sessionId = obj.optString("sessionId")
                    if (sessionId.isNotEmpty()) {
                        val vObj = obj.optJSONObject("video")
                        val cfg = if (vObj != null) {
                            ScrcpyVideoConfig(
                                maxSize = vObj.optInt("maxSize", 1080),
                                bitrate = vObj.optInt("bitrate", 4_000_000),
                                maxFps = vObj.optInt("maxFps", 60)
                            )
                        } else null
                        callbacks.onSessionRequest(sessionId, cfg)
                    }
                }
                "e2ee" -> {
                    val sessionId = obj.optString("sessionId")
                    val iv = obj.optString("iv")
                    val ct = obj.optString("ct")
                    if (sessionId.isNotEmpty() && iv.isNotEmpty() && ct.isNotEmpty()) {
                        val plain = PairCrypto.decryptSignaling(keys.sigE2eeKey, keys.roomId, sessionId, iv, ct)
                        callbacks.onDecryptedSignal(sessionId, JSONObject(plain))
                    }
                }
                "bye" -> {
                    val sid = obj.optString("sessionId", "").ifEmpty { null }
                    val reason = obj.optString("reason", "").ifEmpty { null }
                    callbacks.onBye(sid, reason)
                }
                "error" -> {
                    Log.w(TAG, "Signaling error: ${obj.optString("code")} ${obj.optString("message")}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed handling signaling message: ${e.message}")
        }
    }

    fun sendSessionReady(sessionId: String) {
        val msg = JSONObject()
            .put("type", "session_ready")
            .put("sessionId", sessionId)
            .put("deviceName", identity.deviceName)
        webSocket?.send(msg.toString())
    }

    fun sendEncryptedSignal(sessionId: String, payload: JSONObject) {
        val encrypted = PairCrypto.encryptSignaling(
            sigE2eeKey = keys.sigE2eeKey,
            roomId = keys.roomId,
            sessionId = sessionId,
            plaintextUtf8 = payload.toString()
        )
        val envelope = JSONObject()
            .put("type", "e2ee")
            .put("sessionId", sessionId)
            .put("iv", encrypted.ivB64Url)
            .put("ct", encrypted.ctB64Url)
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
        val reqBuilder = Request.Builder()
            .url(url)
            .post("{}".toRequestBody("application/json".toMediaType()))
        reqBuilder.authenticateHost(keys, "ice", identity.accessPasscode)

        try {
            iceClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("ICE HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)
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
                        val b = PeerConnection.IceServer.builder(urls)
                        val username = item.optString("username", "")
                        val credential = item.optString("credential", "")
                        if (username.isNotEmpty()) b.setUsername(username)
                        if (credential.isNotEmpty()) b.setPassword(credential)
                        servers.add(b.createIceServer())
                    }
                }
                if (servers.isEmpty()) IceFetchResult(false, fallback)
                else IceFetchResult(turnEnabled, servers)
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetchIceServers fallback to STUN: ${e.message}")
            IceFetchResult(false, fallback)
        }
    }
}
