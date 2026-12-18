package com.pocketlink.host.rtc

import com.pocketlink.host.crypto.DerivedPairKeys
import com.pocketlink.host.crypto.HostIdentity
import com.pocketlink.host.crypto.PairCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class SignalingHealthInfo(
    val passcodeRequired: Boolean,
    val turnConfigured: Boolean
)

internal fun Request.Builder.authenticateHost(
    keys: DerivedPairKeys,
    action: String,
    passcode: String
): Request.Builder {
    val ts = System.currentTimeMillis() / 1000L
    val nonce = PairCrypto.randomHex(16)
    val sig = PairCrypto.signWorkerRequest(keys.workerToken, action, keys.roomId, "host", ts, nonce)
    header("X-PL-Role", "host")
    header("X-PL-Ts", ts.toString())
    header("X-PL-Nonce", nonce)
    header("X-PL-Sig", sig)
    if (action == "ws") header("X-PL-Bind", keys.workerTokenB64Url)
    if (passcode.isNotEmpty()) header("X-PL-Pass", passcode)
    return this
}

internal fun signalingError(code: Int): String = when (code) {
    401 -> "请在系统设置中打开自动设置时间，然后重试（HTTP 401）"
    403 -> "访问被拒绝，请在设置中核对 Worker 访问口令（HTTP 403）"
    404 -> "请检查 Worker 根网址，末尾不加 /health（HTTP 404）"
    else -> "信令服务返回 HTTP $code，请检查网址和网络"
}

object SignalingHealthChecker {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    suspend fun check(rawBaseUrl: String, passcode: String, identity: HostIdentity): Result<SignalingHealthInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = rawBaseUrl.trim().trimEnd('/')
                val url = base.toHttpUrlOrNull()
                require(url != null && base.startsWith("https://") && !base.startsWith("https:///") && url.username.isEmpty() &&
                    url.password.isEmpty() && url.query == null && url.fragment == null &&
                    url.encodedPath == "/" && '\\' !in base) {
                    "请填写 https:// 开头的 Worker 根网址，末尾不加 /health"
                }
                val health = Request.Builder().url("$base/health").build()
                val info = client.newCall(health).execute().use { response ->
                    if (!response.isSuccessful) throw IOException(signalingError(response.code))
                    val json = JSONObject(response.peekBody(65536L).string())
                    require(json.optBoolean("ok") && json.optString("service") == "pocketlink-signaling" &&
                        json.has("passcodeRequired")) { "这个网址没有提供 PocketLink 信令服务" }
                    SignalingHealthInfo(json.getBoolean("passcodeRequired"), json.optBoolean("turnConfigured"))
                }
                val pass = passcode.trim()
                require(!info.passcodeRequired || pass.isNotEmpty()) {
                    "这个 Worker 必须填写访问口令。请扫码导入或填写部署时设置的口令，请勿填入无线调试的 6 位码。"
                }
                require(pass.all { it in ' '..'~' }) { "口令含有不支持的字符，请检查是否误复制了换行或中文标点" }
                if (info.passcodeRequired) {
                    val keys = PairCrypto.derivePairKeys(identity.pairSecretB64Url, identity.deviceId)
                    // v1 verifies the passcode before checking whether the host has ever connected.
                    // An ICE request checks it without opening a second socket or kicking an active host.
                    val request = Request.Builder().url("$base/api/ice/${keys.roomId}")
                        .post("{}".toRequestBody()).authenticateHost(keys, "ice", pass).build()
                    client.newCall(request).execute().use { response ->
                        verifyAccess(response.code, response.peekBody(65536L).string())
                    }
                }
                info
            }.recoverCatching { error ->
                when (error) {
                    is org.json.JSONException -> throw IOException("返回内容不符合 PocketLink 协议，请检查 Worker 网址")
                    is java.net.UnknownHostException -> throw IOException("找不到 Worker，请检查网址拼写和网络")
                    is java.net.SocketTimeoutException -> throw IOException("连接超时，请检查网络后重试")
                    is javax.net.ssl.SSLException -> throw IOException("无法建立安全连接，请检查网址和系统时间")
                    else -> throw error
                }
            }
        }

    internal fun verifyAccess(status: Int, body: String) {
        if (status == 404 && JSONObject(body).optString("error") == "ROOM_NOT_BOUND") return
        if (status != 200) throw IOException(signalingError(status))
        require(JSONObject(body).optJSONArray("iceServers")?.length()?.let { it > 0 } == true) {
            "未收到有效的连接配置，请核对 Worker 版本"
        }
    }
}
