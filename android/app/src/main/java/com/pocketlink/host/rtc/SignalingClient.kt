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

data class SignalingHealthInfo(
    val ok: Boolean,
    val passcodeRequired: Boolean,
    val turnConfigured: Boolean
)

object SignalingHealthChecker {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    suspend fun check(rawBaseUrl: String): Result<SignalingHealthInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = rawBaseUrl.trim().trimEnd('/')
            require(clean.startsWith("https://") || clean.startsWith("http://")) {
                "请输入以 https:// 开头的完整地址"
            }
            val req = Request.Builder().url("$clean/health").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("服务器返回 HTTP ${resp.code}")
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                if (!json.optBoolean("ok", false)) {
                    throw IOException("响应格式不匹配 PocketLink 信令服务")
                }
                SignalingHealthInfo(
                    ok = true,
                    passcodeRequired = json.optBoolean("passcodeRequired", false),
                    turnConfigured = json.optBoolean("turnConfigured", false)
                )
            }
        }
    }
}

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
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val stopped = AtomicBoolean(false)

    @Volatile
    private var webSocket: WebSocket? = null
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null
    private var retryAttempt = 0

    private fun baseHttpUrl(): String = identity.signalingUrl.trim().trimEnd('/')

    private fun baseWsUrl(): String {
        val base = baseHttpUrl()
        return when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            else -> "wss://$base"
        }
    }

    private fun applyAuthHeaders(builder: Request.Builder, action: String, includeBind: Boolean) {
        val ts = System.currentTimeMillis() / 1000L
        val nonce = PairCrypto.randomHex(16)
        val sig = PairCrypto.signWorkerRequest(
            workerToken = keys.workerToken,
            action = action,
            roomId = keys.roomId,
            role = "host",
            tsSec = ts,
            nonce = nonce
        )
        builder.header("X-PL-Role", "host")
        builder.header("X-PL-Ts", ts.toString())
        builder.header("X-PL-Nonce", nonce)
        builder.header("X-PL-Sig", sig)
        if (includeBind) {
            builder.header("X-PL-Bind", keys.workerTokenB64Url)
        }
        if (identity.accessPasscode.isNotEmpty()) {
            builder.header("X-PL-Pass", identity.accessPasscode)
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
        webSocket?.close(1000, "host_stopped")
        webSocket = null
        callbacks.onConnectionStateChanged(false, "已停止")
    }

    private fun connectNow() {
        if (stopped.get()) return
        val base = baseHttpUrl()
        if (base.isBlank()) {
            callbacks.onConnectionStateChanged(false, "未配置信令地址")
            return
        }

        val url = "${baseWsUrl()}/ws/${keys.roomId}"
        val reqBuilder = Request.Builder().url(url)
        applyAuthHeaders(reqBuilder, action = "ws", includeBind = true)

        callbacks.onConnectionStateChanged(false, "正在连接信令服…")
        webSocket = httpClient.newWebSocket(reqBuilder.build(), object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                retryAttempt = 0
                callbacks.onConnectionStateChanged(true, "信令已在线（待机低功耗）")
                startHeartbeat(ws)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (text == "pong" || text == "ping") return
                handleIncomingJson(text)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(code, reason)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                heartbeatJob?.cancel()
                if (webSocket === ws) webSocket = null
                if (!stopped.get()) {
                    callbacks.onConnectionStateChanged(false, "信令断开($code)，准备重连…")
                    scheduleReconnect()
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                heartbeatJob?.cancel()
                if (webSocket === ws) webSocket = null
                val httpCode = response?.code
                Log.w(TAG, "WS failure http=$httpCode err=${t.message}")
                if (!stopped.get()) {
                    val hint = if (httpCode != null) "HTTP $httpCode" else (t.message ?: "网络异常")
                    callbacks.onConnectionStateChanged(false, "信令连接失败($hint)，稍后重连…")
                    scheduleReconnect()
                }
            }
        })
    }

    private fun startHeartbeat(ws: WebSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive && !stopped.get() && webSocket === ws) {
                delay(HEARTBEAT_MS)
                runCatching { ws.send("ping") }
            }
        }
    }

    private fun scheduleReconnect() {
        if (stopped.get()) return
        reconnectJob?.cancel()
        val backoffMs = minOf(30_000L, 2_000L shl minOf(retryAttempt, 4))
        retryAttempt++
        reconnectJob = scope.launch(Dispatchers.IO) {
            delay(backoffMs)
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
        applyAuthHeaders(reqBuilder, action = "ice", includeBind = false)

        try {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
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
