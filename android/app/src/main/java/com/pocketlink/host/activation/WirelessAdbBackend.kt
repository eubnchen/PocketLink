package com.pocketlink.host.activation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.pocketlink.host.BuildConfig
import com.pocketlink.host.scrcpy.ScrcpyProtocol
import com.pocketlink.host.scrcpy.ScrcpyVideoConfig
import com.pocketlink.host.service.LockWindowGuard
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.conscrypt.Conscrypt
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Date
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class PocketLinkAdbConnectionManager private constructor(
    private val privKey: PrivateKey,
    private val cert: Certificate
) : AbsAdbConnectionManager() {

    init {
        hostAddress = "127.0.0.1"
        api = Build.VERSION.SDK_INT
        setThrowOnUnauthorised(true)
        setTimeout(6_000L, TimeUnit.MILLISECONDS)
    }

    override fun getPrivateKey(): PrivateKey = privKey
    override fun getCertificate(): Certificate = cert
    override fun getDeviceName(): String = "PocketLink-Host"

    companion object {
        @Volatile
        private var instance: PocketLinkAdbConnectionManager? = null

        @Synchronized
        fun getInstance(context: Context): PocketLinkAdbConnectionManager {
            instance?.let { return it }
            ensureConscryptInstalled()

            val keyFile = File(context.filesDir, "adb_private_key.pkcs8")
            val certFile = File(context.filesDir, "adb_cert.der")

            val (privKey, cert) = if (keyFile.exists() && certFile.exists()) {
                val kf = KeyFactory.getInstance("RSA")
                val pk = kf.generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                val cf = CertificateFactory.getInstance("X.509")
                val c = cf.generateCertificate(ByteArrayInputStream(certFile.readBytes()))
                pk to c
            } else {
                val kpg = KeyPairGenerator.getInstance("RSA")
                kpg.initialize(2048, SecureRandom())
                val kp = kpg.generateKeyPair()

                val now = System.currentTimeMillis()
                val subject = X500Name("CN=PocketLinkHost")
                val builder = JcaX509v3CertificateBuilder(
                    subject,
                    BigInteger.valueOf(now),
                    Date(now - 86_400_000L),
                    Date(now + 10L * 365 * 86_400_000L),
                    subject,
                    kp.public
                )
                val bcProvider = BouncyCastleProvider()
                val signer = JcaContentSignerBuilder("SHA256withRSA")
                    .setProvider(bcProvider)
                    .build(kp.private)
                val holder = builder.build(signer)
                val generatedCert = JcaX509CertificateConverter()
                    .setProvider(bcProvider)
                    .getCertificate(holder)

                keyFile.writeBytes(kp.private.encoded)
                certFile.writeBytes(generatedCert.encoded)
                kp.private to generatedCert
            }

            return PocketLinkAdbConnectionManager(privKey, cert).also { instance = it }
        }

        private fun ensureConscryptInstalled() {
            if (Security.getProvider("Conscrypt") == null) {
                runCatching { Security.insertProviderAt(Conscrypt.newProvider(), 1) }
            }
        }
    }
}

class WirelessAdbBackend(private val context: Context) : ActivationBackend {
    companion object {
        private const val TAG = "PocketLinkAdb"
        const val PAIRING_CHANNEL_ID = "pocketlink_adb_pairing"
        const val PAIRING_NOTIF_ID = 4002
        private const val PAIRING_TIMEOUT_MS = 5 * 60_000L
        const val EXTRA_PAIRING_SESSION = "pairing_session"
        const val KEY_PAIRING_CODE = "adb_pairing_code"
        const val ACTION_SUBMIT_PAIRING_CODE = "com.pocketlink.host.ACTION_SUBMIT_PAIRING_CODE"
        private const val PREFS_NAME = "pocketlink_wireless_adb_v1"
        private const val KEY_CACHED_TLS_PORT = "cached_tls_port"

        @Volatile
        internal var activeInstance: WirelessAdbBackend? = null
    }

    override val backendId = "wireless_adb"
    override val displayName = "内置无线调试"

    private val rng = SecureRandom()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val connectMutex = Mutex()

    private var discoveredPairingPort: Int? = null
    @Volatile
    private var cachedTlsPort: Int = 0
    private var warmUpJob: Job? = null

    private val _lastPairingResult = MutableStateFlow<String>("")
    val lastPairingResult: StateFlow<String> = _lastPairingResult.asStateFlow()

    private var pairingMdns: AdbMdns? = null

    @Volatile
    private var activeServerStream: AdbStream? = null

    private val serverOutputLock = Any()
    private val recentServerLines = ArrayDeque<String>(24)
    private val serverExited = AtomicBoolean(false)

    init {
        activeInstance = this
        cachedTlsPort = runCatching { prefs.getInt(KEY_CACHED_TLS_PORT, 0) }.getOrDefault(0)
    }

    private fun saveCachedTlsPort(port: Int) {
        if (port !in 1..65535) return
        if (cachedTlsPort == port) return
        cachedTlsPort = port
        runCatching { prefs.edit().putInt(KEY_CACHED_TLS_PORT, port).apply() }
    }

    /**
     * Returns true only when Android explicitly reports `adb_wifi_enabled == 0`.
     * Returns false when enabled (1) or unreadable (-1) to avoid false negatives on custom ROMs.
     */
    fun isWirelessDebuggingExplicitlyOff(): Boolean {
        val flag = runCatching {
            Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", -1)
        }.getOrDefault(-1)
        return flag == 0
    }

    /**
     * Quietly discovers and caches the active wireless ADB TLS port while the screen is awake
     * and mDNS multicast is unfiltered, so future screen-off remote wakes connect over loopback
     * in ~30ms without waiting on blocked mDNS.
     */
    fun warmUpPortCacheAsync() {
        if (isWirelessDebuggingExplicitlyOff()) return
        if (warmUpJob?.isActive == true) return
        warmUpJob = scope.launch(Dispatchers.IO) {
            withMulticastLock {
                discoverTlsConnectTarget(timeoutMs = 3_000L)
            }
        }
    }

    private inline fun <T> withMulticastLock(block: () -> T): T {
        val wm = runCatching {
            context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        }.getOrNull()
        val lock = runCatching {
            wm?.createMulticastLock("PocketLink::AdbMdns")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        return try {
            block()
        } finally {
            runCatching { if (lock?.isHeld == true) lock.release() }
        }
    }

    private suspend fun discoverTlsConnectTarget(timeoutMs: Long): Pair<String, Int>? {
        val found = CompletableDeferred<Pair<String, Int>>()
        var mdns: AdbMdns? = null
        return try {
            mdns = AdbMdns(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT) { host, port ->
                if (port in 1..65535) {
                    saveCachedTlsPort(port)
                    val ip = host?.hostAddress?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
                    if (!found.isCompleted) found.complete(ip to port)
                }
            }
            mdns.start()
            withTimeoutOrNull(timeoutMs) { found.await() }
        } catch (cancelled: CancellationException) {
            if (cancelled !is TimeoutCancellationException) throw cancelled
            null
        } catch (e: Exception) {
            Log.w(TAG, "mDNS TLS connect discovery failed: ${e.message}")
            null
        } finally {
            runCatching { mdns?.stop() }
        }
    }

    private suspend fun tryDirectConnect(mgr: PocketLinkAdbConnectionManager, host: String, port: Int): Boolean {
        if (port !in 1..65535) return false
        return try {
            withTimeout(2_500L) {
                runInterruptible(Dispatchers.IO) {
                    mgr.connect(host, port)
                }
            }
        } catch (cancelled: CancellationException) {
            if (cancelled !is TimeoutCancellationException) throw cancelled
            runCatching { mgr.disconnect() }
            false
        } catch (e: Exception) {
            Log.d(TAG, "Direct wireless ADB connect $host:$port failed: ${e.message}")
            runCatching { mgr.disconnect() }
            false
        }
    }

    private fun adb(): PocketLinkAdbConnectionManager =
        PocketLinkAdbConnectionManager.getInstance(context)

    private val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val pairingChannelEnabled: Boolean
        get() {
            val channel = notifications.getNotificationChannel(PAIRING_CHANNEL_ID) ?: return true
            return channel.importance != NotificationManager.IMPORTANCE_NONE &&
                channel.group?.let { notifications.getNotificationChannelGroup(it)?.isBlocked } != true
        }

    // Own the prompt independently of mDNS. Discovery only saves typing the port.
    private var pairingSession: Long? = null
    private var pairingTimeout: Job? = null
    private var submitting = false

    fun startPairingDiscovery(): Boolean {
        if (submitting) {
            _lastPairingResult.value = "正在配对，请稍候。"
            return false
        }
        cancelPairingIfActive()
        val id = android.os.SystemClock.elapsedRealtimeNanos()
        pairingSession = id
        _lastPairingResult.value = "打开无线调试的配对码弹窗，保持弹窗打开，从左上角下拉并展开配对通知。"
        if (!postPairingPrompt()) {
            cancelPairingIfActive()
            return false
        }

        pairingTimeout = scope.launch {
            delay(PAIRING_TIMEOUT_MS)
            while (pairingSession == id && submitting) delay(1_000L)
            if (pairingSession == id) {
                cancelPairingIfActive()
                _lastPairingResult.value = "配对通知已过期，请重新点「开始配对」。"
            }
        }
        runCatching {
            val mdns = AdbMdns(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { _, port ->
                scope.launch {
                    if (pairingSession != id) return@launch
                    val detected = port.takeIf { it in 1..65535 }
                    if (detected == discoveredPairingPort) return@launch
                    discoveredPairingPort = detected
                    if (!submitting) postPairingPrompt()
                }
            }
            pairingMdns = mdns
            mdns.start()
        }.onFailure {
            // The manual reply action is already available, even if discovery cannot start.
            _lastPairingResult.value = "未能自动识别端口，请在配对通知里输入端口、空格和 6 位码。"
        }
        return true
    }

    fun cancelPairingIfActive() {
        if (pairingSession == null) return
        pairingSession = null
        pairingTimeout?.cancel()
        pairingTimeout = null
        runCatching { pairingMdns?.stop() }
        pairingMdns = null
        discoveredPairingPort = null
        runCatching { notifications.cancel(PAIRING_NOTIF_ID) }
    }

    suspend fun pairWithCode(port: Int, pairingCode: String): Result<Unit> =
        withContext(Dispatchers.Main.immediate) {
            if (submitting) return@withContext Result.failure(IllegalStateException("正在配对"))
            submitting = true
            try {
                val result = pairOnDevice(port, pairingCode)
                if (result.isFailure) return@withContext result
                cancelPairingIfActive()
                if (!connectTls()) {
                    val hint = "已配对，尚未连接。请保持 Wi-Fi 和无线调试开启，再点「检测状态」。"
                    _lastPairingResult.value = hint
                    return@withContext Result.failure(IOException(hint))
                }
                Result.success(Unit)
            } finally {
                submitting = false
            }
        }

    private suspend fun pairOnDevice(port: Int, pairingCode: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val code = pairingCode.trim()
            val message = when {
                code.length != 6 || !code.all { it in '0'..'9' } ->
                    "请输入配对弹窗里的 6 位数字"
                port !in 1..65535 -> "请使用配对弹窗里的端口"
                else -> null
            }
            if (message != null) {
                _lastPairingResult.value = message
                return@withContext Result.failure(IllegalArgumentException(message))
            }
            val paired = try {
                adb().pair("127.0.0.1", port, code)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                val hint = if (error is java.net.ConnectException ||
                    error.message.orEmpty().contains("ECONNREFUSED")) {
                    "端口已关闭，请重新打开配对弹窗，保持弹窗打开，用新的端口和 6 位码配对。"
                } else {
                    "配对失败，请重新获取配对码，核对弹窗里的端口和 6 位码。"
                }
                _lastPairingResult.value = hint
                return@withContext Result.failure(IOException(hint, error))
            }
            if (!paired) {
                val hint = "配对失败，请核对配对弹窗里的端口和 6 位配对码"
                _lastPairingResult.value = hint
                return@withContext Result.failure(IOException(hint))
            }
            _lastPairingResult.value = "配对成功，正在连接无线调试…"
            Result.success(Unit)
        }

    internal fun handleDirectReplyCode(sessionId: Long, input: String, finish: () -> Unit) {
        // Keep the receiver alive for the initial exchange, not a long connection timeout.
        val work = scope.launch {
            if (pairingSession == null) {
                postPairingResultNotification("配对已过期，请回 PocketLink 重新点「开始配对」。")
                return@launch
            }
            if (pairingSession != sessionId || submitting) return@launch
            val reply = PairingReply.parse(input, discoveredPairingPort)
            if (reply == null) {
                val hint = if (discoveredPairingPort == null) {
                    "还没识别到端口。请输入弹窗里冒号后的端口、空格和 6 位配对码。"
                } else {
                    "请填 6 位配对码。端口变化时，可输入新端口、空格和新配对码。"
                }
                _lastPairingResult.value = hint
                postPairingPrompt(hint)
                return@launch
            }
            val result = pairWithCode(reply.port, reply.code)
            if (pairingSession == sessionId) {
                postPairingPrompt(_lastPairingResult.value)
            } else if (pairingSession == null) {
                postPairingResultNotification(
                    if (result.isSuccess) "无线调试已连接，请回 PocketLink 继续。" else _lastPairingResult.value
                )
            }
        }
        scope.launch {
            try {
                withTimeoutOrNull(8_000L) { work.join() }
            } finally {
                finish()
            }
        }
    }

    suspend fun connectTls(forceReconnect: Boolean = false): Boolean = connectMutex.withLock {
        withContext(Dispatchers.IO) {
            val mgr = adb()
            if (!forceReconnect && mgr.isConnected) {
                _lastPairingResult.value = "无线调试已就绪"
                if (cachedTlsPort !in 1..65535) warmUpPortCacheAsync()
                return@withContext true
            }
            if (forceReconnect) {
                runCatching { mgr.disconnect() }
            }
            if (isWirelessDebuggingExplicitlyOff()) {
                _lastPairingResult.value = "无线调试开关当前已关闭，请重新开启无线调试"
                return@withContext false
            }

            // Tier 1: Direct loopback connect to cached TLS port (~30ms, works even while screen-off Doze drops mDNS).
            val cached = cachedTlsPort
            if (cached in 1..65535 && tryDirectConnect(mgr, "127.0.0.1", cached)) {
                _lastPairingResult.value = "无线调试已就绪"
                return@withContext true
            }

            // Tier 2 & 3: Hold Wi-Fi MulticastLock so NsdManager/mDNS receives replies even when screen is off.
            val connected = withMulticastLock {
                val discovered = discoverTlsConnectTarget(timeoutMs = 4_500L)
                if (discovered != null) {
                    val (ip, port) = discovered
                    if (tryDirectConnect(mgr, "127.0.0.1", port)) {
                        return@withMulticastLock true
                    }
                    if (ip != "127.0.0.1" && tryDirectConnect(mgr, ip, port)) {
                        return@withMulticastLock true
                    }
                }
                try {
                    runInterruptible(Dispatchers.IO) {
                        mgr.connectTls(context, 4_500L)
                    }
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    false
                } catch (e: Exception) {
                    Log.w(TAG, "Wireless debugging connection unavailable: ${e.message}")
                    runCatching { mgr.disconnect() }
                    false
                }
            }
            if (connected) {
                _lastPairingResult.value = "无线调试已就绪"
            }
            connected
        }
    }

    override suspend fun isReady(): Boolean = connectTls(forceReconnect = false)

    override suspend fun runShellCommand(command: String, timeoutMs: Long): String? =
        withContext(Dispatchers.IO) {
            if (!connectTls(forceReconnect = false)) return@withContext null
            try {
                openStreamBounded("shell:$command", minOf(timeoutMs, 2_000L)).use { stream ->
                    withTimeout(timeoutMs) {
                        runInterruptible(Dispatchers.IO) {
                            readShellUntilMarker(stream.openInputStream(), LockWindowGuard.PROBE_END_MARKER)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                if (cancelled !is TimeoutCancellationException) throw cancelled
                null
            } catch (e: Exception) {
                Log.w(TAG, "Wireless ADB shell command failed: ${e.message}")
                null
            }
        }

    private fun readShellUntilMarker(input: java.io.InputStream, marker: String): String {
        val out = StringBuilder(2048)
        val buf = ByteArray(4096)
        val maxChars = 128 * 1024
        while (out.length < maxChars) {
            val count = input.read(buf)
            if (count <= 0) break
            out.append(String(buf, 0, count, StandardCharsets.UTF_8))
            if (out.contains(marker)) break
        }
        return out.toString()
    }

    private suspend fun openStreamBounded(dest: String, timeoutMs: Long): AdbStream {
        return try {
            withTimeout(timeoutMs) {
                runInterruptible(Dispatchers.IO) {
                    adb().openStream(dest)
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            throw ScrcpyStartException(
                ScrcpyDiagnosticCode.ADB_OPEN_TIMEOUT,
                "ADB stream open timed out ($dest)",
                timeout
            )
        }
    }

    private suspend fun ensureServerJarPushed() {
        val path = ScrcpyProtocol.DEFAULT_SERVER_PATH
        // Keep the newline outside the substitution so that a missing file
        // returns a definite empty digest. Do not wait for the shell to close.
        val probe = "printf 'PL:%s\\n' \"$(sha256sum $path 2>/dev/null | cut -d' ' -f1)\""
        val digest = openStreamBounded("shell:$probe", 3_000L).use { stream ->
            withTimeout(3_000L) {
                runInterruptible(Dispatchers.IO) {
                    ServerProbe.readDigest(stream.openInputStream())
                }
            }
        }
        if (BuildConfig.SCRCPY_SERVER_SHA256.equals(digest, ignoreCase = true)) return

        val jar = context.assets.open("scrcpy-server.jar").use { it.readBytes() }
        val bytes = Base64.getEncoder().encode(jar)
        // Bound the reader by the actual payload length. Closing a channel
        // immediately after flush can discard the last write on some devices.
        val command = "head -c ${bytes.size} | base64 -d > $path && chmod 644 $path; $probe"
        val installed = openStreamBounded("shell:$command", 3_000L).use { stream ->
            withTimeout(8_000L) {
                runInterruptible(Dispatchers.IO) {
                    val out = stream.openOutputStream()
                    var offset = 0
                    while (offset < bytes.size) {
                        val chunk = minOf(16 * 1024, bytes.size - offset)
                        out.write(bytes, offset, chunk)
                        offset += chunk
                    }
                    out.flush()
                    ServerProbe.readDigest(stream.openInputStream())
                }
            }
        }
        if (!BuildConfig.SCRCPY_SERVER_SHA256.equals(installed, ignoreCase = true)) {
            throw ScrcpyStartException(ScrcpyDiagnosticCode.JAR_VERIFY_FAILED, "Server verification failed")
        }
    }

    override suspend fun startScrcpy(config: ScrcpyVideoConfig): ScrcpySessionHandle =
        withContext(Dispatchers.IO) {
            var lastError: Exception? = null
            for (attempt in 0..1) {
                if (!connectTls(forceReconnect = attempt > 0)) {
                    val notConnected = ScrcpyStartException(
                        ScrcpyDiagnosticCode.ADB_NOT_CONNECTED,
                        "无线调试未连接，请先开启无线调试并完成配对"
                    )
                    lastError = notConnected
                    if (attempt == 0) continue
                    throw notConnected
                }
                stopActiveServer()
                var handle: ScrcpySessionHandle? = null
                try {
                    ensureServerJarPushed()
                    val opened = openServer(config)
                    handle = opened
                    return@withContext opened
                } catch (cancelled: CancellationException) {
                    handle?.close()
                    if (cancelled !is TimeoutCancellationException) throw cancelled
                    lastError = ScrcpyStartException(
                        ScrcpyDiagnosticCode.ADB_OPEN_TIMEOUT,
                        "Wireless ADB startup timed out",
                        cancelled
                    )
                } catch (e: Exception) {
                    handle?.close()
                    lastError = e
                    Log.w(TAG, "Wireless ADB startScrcpy attempt ${attempt + 1} failed: ${e.message}")
                }
                // Tear down potentially stale TLS state or wedged libadb streams before retry.
                stopActiveServer()
                runCatching { adb().disconnect() }
                if (attempt == 0) delay(200L)
            }
            val lines = snapshotServerLines()
            val err = lastError ?: IOException("Wireless ADB startup failed")
            val code = ScrcpyDiagnostics.classifyException(err, lines)
            throw ScrcpyStartException(code, err.message ?: code.wire, err)
        }

    private suspend fun openServer(config: ScrcpyVideoConfig): ScrcpySessionHandle {
        val scidHex = "%08x".format(rng.nextInt(0x7FFF_FFFE) + 1)
        val cmd = ScrcpyProtocol.buildShellCommand(
            ScrcpyProtocol.DEFAULT_SERVER_PATH, scidHex, BuildConfig.SCRCPY_VERSION, config
        )
        clearServerLines()
        val serverStream = openStreamBounded("shell:$cmd", 3_000L)
        activeServerStream = serverStream
        startServerOutputDrain(serverStream)

        var video: AdbStream? = null
        var control: AdbStream? = null
        try {
            // Let app_process initialize and bind its abstract socket before polling so adbd does
            // not fire rapid sub-millisecond A_CLSE rejections into libadb's AdbConnection.open().
            for (step in 0 until 5) {
                if (serverExited.get()) break
                delay(50L)
            }
            if (serverExited.get()) {
                val lines = snapshotServerLines()
                throw ScrcpyStartException(
                    ScrcpyDiagnostics.classifyLines(lines),
                    "scrcpy-server exited before sockets opened"
                )
            }
            val dest = "localabstract:scrcpy_$scidHex"
            val videoStream = openLocalAbstractWithRetry(dest).also { video = it }
            val controlStream = openLocalAbstractWithRetry(dest).also { control = it }
            return ScrcpySessionHandle(
                backendName = displayName,
                scidHex = scidHex,
                videoInput = videoStream.openInputStream(),
                controlInput = controlStream.openInputStream(),
                controlOutput = controlStream.openOutputStream(),
                onClose = {
                    runCatching { videoStream.close() }
                    runCatching { controlStream.close() }
                    stopActiveServer()
                }
            )
        } catch (e: Exception) {
            runCatching { video?.close() }
            runCatching { control?.close() }
            stopActiveServer()
            throw e
        }
    }

    private suspend fun openLocalAbstractWithRetry(dest: String): AdbStream {
        var lastErr: IOException? = null
        val deadlineMs = SystemClock.elapsedRealtime() + 5_500L
        while (SystemClock.elapsedRealtime() < deadlineMs) {
            if (serverExited.get()) {
                val lines = snapshotServerLines()
                throw ScrcpyStartException(
                    ScrcpyDiagnostics.classifyLines(lines),
                    "scrcpy-server exited while waiting for $dest"
                )
            }
            try {
                return openStreamBounded(dest, 1_500L)
            } catch (e: ScrcpyStartException) {
                // Bounded open timeout indicates a wedged libadb wait(); abort to reset TLS & retry cleanly.
                throw e
            } catch (e: IOException) {
                lastErr = e
                delay(120L)
            }
        }
        val lines = snapshotServerLines()
        val code = if (lines.isNotEmpty()) ScrcpyDiagnostics.classifyLines(lines)
            else ScrcpyDiagnosticCode.SOCKET_TIMEOUT
        throw ScrcpyStartException(code, "Timed out opening screen stream", lastErr)
    }

    private fun clearServerLines() {
        serverExited.set(false)
        synchronized(serverOutputLock) {
            recentServerLines.clear()
        }
    }

    private fun snapshotServerLines(): List<String> = synchronized(serverOutputLock) {
        recentServerLines.toList()
    }

    private fun startServerOutputDrain(stream: AdbStream) {
        thread(isDaemon = true, name = "pl-adb-scrcpy-log") {
            try {
                stream.openInputStream().bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                    lines.forEach { raw ->
                        val line = raw.trim().take(200)
                        if (line.isNotEmpty()) {
                            Log.i(TAG, "[scrcpy] $line")
                            synchronized(serverOutputLock) {
                                if (recentServerLines.size >= 20) recentServerLines.removeFirst()
                                recentServerLines.addLast(line)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Stream closed normally on shutdown or server exit.
            } finally {
                if (activeServerStream === stream) {
                    serverExited.set(true)
                }
            }
        }
    }

    private fun stopActiveServer() {
        runCatching { activeServerStream?.close() }
        activeServerStream = null
    }

    override fun shutdown() {
        warmUpJob?.cancel()
        warmUpJob = null
        scope.launch { cancelPairingIfActive() }
        stopActiveServer()
        runCatching { adb().disconnect() }
    }

    private fun ensurePairingNotificationChannel() {
        val channel = NotificationChannel(
            PAIRING_CHANNEL_ID,
            "无线调试自配对",
            NotificationManager.IMPORTANCE_HIGH
        )
        notifications.createNotificationChannel(channel)
    }

    private fun postPairingPrompt(hint: String? = null): Boolean {
        val id = pairingSession ?: return false
        val port = discoveredPairingPort
        val instructions = hint ?: if (port == null) {
            "打开无线调试的配对码弹窗。未识别端口时，输入弹窗里冒号后的端口、空格和 6 位码。"
        } else {
            "保持配对弹窗打开，填写 6 位数字，按箭头发送。端口不符时，可输入新端口、空格和 6 位码。"
        }
        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel(if (port == null) "端口 空格 6位码" else "输入 6 位配对码")
            .build()
        val intent = Intent(context, PairingReplyReceiver::class.java).apply {
            action = ACTION_SUBMIT_PAIRING_CODE
            putExtra(EXTRA_PAIRING_SESSION, id)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val action = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            if (port == null) "输入端口和配对码" else "输入配对码",
            pi
        ).addRemoteInput(remoteInput).build()

        val notif = NotificationCompat.Builder(context, PAIRING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(if (port == null) "无线调试配对 · 可手填端口" else "输入 6 位配对码 · 端口 $port")
            .setContentText(instructions)
            .setStyle(NotificationCompat.BigTextStyle().bigText(instructions))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(PAIRING_TIMEOUT_MS)
            .addAction(action)
            .setOngoing(true)
            .build()
        return runCatching {
            ensurePairingNotificationChannel()
            if (!notifications.areNotificationsEnabled() || !pairingChannelEnabled) {
                _lastPairingResult.value = "请允许应用通知，打开「无线调试自配对」分类，或用小窗手动配对。"
                return false
            }
            notifications.notify(PAIRING_NOTIF_ID, notif)
            true
        }.getOrElse {
            _lastPairingResult.value = "配对通知发送失败，请展开手动配对，使用小窗或分屏输入。"
            false
        }
    }

    private fun postPairingResultNotification(message: String) {
        val notif = NotificationCompat.Builder(context, PAIRING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("PocketLink 无线调试")
            .setTimeoutAfter(60_000L)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .build()
        runCatching { notifications.notify(PAIRING_NOTIF_ID, notif) }
    }
}

class PairingReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WirelessAdbBackend.ACTION_SUBMIT_PAIRING_CODE) return
        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val code = results.getCharSequence(WirelessAdbBackend.KEY_PAIRING_CODE)?.toString() ?: return
        val backend = WirelessAdbBackend.activeInstance ?: return
        val sessionId = intent.getLongExtra(WirelessAdbBackend.EXTRA_PAIRING_SESSION, -1L)
        val pending = goAsync()
        backend.handleDirectReplyCode(sessionId, code) { pending.finish() }
    }
}
