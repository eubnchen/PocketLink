package com.pocketlink.host.activation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.pocketlink.host.BuildConfig
import com.pocketlink.host.scrcpy.ScrcpyProtocol
import com.pocketlink.host.scrcpy.ScrcpyVideoConfig
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

class PocketLinkAdbConnectionManager private constructor(
    private val privKey: PrivateKey,
    private val cert: Certificate
) : AbsAdbConnectionManager() {

    init {
        hostAddress = "127.0.0.1"
        api = Build.VERSION.SDK_INT
        setThrowOnUnauthorised(true)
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
        const val KEY_PAIRING_CODE = "adb_pairing_code"
        const val ACTION_SUBMIT_PAIRING_CODE = "com.pocketlink.host.ACTION_SUBMIT_PAIRING_CODE"

        @Volatile
        internal var activeInstance: WirelessAdbBackend? = null
    }

    override val backendId = "wireless_adb"
    override val displayName = "内置无线调试"

    private val rng = SecureRandom()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _discoveredPairingPort = MutableStateFlow<Int?>(null)
    val discoveredPairingPort: StateFlow<Int?> = _discoveredPairingPort.asStateFlow()

    private val _lastPairingResult = MutableStateFlow<String>("")
    val lastPairingResult: StateFlow<String> = _lastPairingResult.asStateFlow()

    private var pairingMdns: AdbMdns? = null

    @Volatile
    private var activeServerStream: AdbStream? = null

    init {
        activeInstance = this
    }

    private fun adb(): PocketLinkAdbConnectionManager =
        PocketLinkAdbConnectionManager.getInstance(context)

    fun startPairingDiscovery() {
        stopPairingDiscovery()
        ensurePairingNotificationChannel()
        val mdns = AdbMdns(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { hostAddress, port ->
            if (port > 0) {
                Log.i(TAG, "Discovered wireless debugging pairing service on ${hostAddress?.hostAddress}:$port")
                _discoveredPairingPort.value = port
                postPairingDirectReplyNotification(port)
            }
        }
        pairingMdns = mdns
        mdns.start()
        _lastPairingResult.value = "保持配对弹窗打开，下拉通知栏，展开 PocketLink 通知并输入 6 位配对码。"
    }

    fun stopPairingDiscovery() {
        runCatching { pairingMdns?.stop() }
        pairingMdns = null
        _discoveredPairingPort.value = null
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(PAIRING_NOTIF_ID)
    }

    suspend fun pairWithCode(port: Int, pairingCode: String): Result<Unit> =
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
                    "配对端口已关闭。重新打开配对弹窗，保持弹窗打开，从通知栏输入新码。"
                } else {
                    "配对失败。请重新获取配对码，再下拉通知栏输入新的 6 位数字。"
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
            stopPairingDiscovery()
            if (!connectTls()) {
                val hint = "已配对，尚未连接。请保持 Wi-Fi 和无线调试开启，再点「检测状态」。"
                _lastPairingResult.value = hint
                return@withContext Result.failure(IOException(hint))
            }
            Result.success(Unit)
        }

    internal fun handleDirectReplyCode(code: String) {
        val port = _discoveredPairingPort.value ?: return
        scope.launch {
            val res = pairWithCode(port, code)
            if (res.isFailure && _discoveredPairingPort.value == port) {
                postPairingDirectReplyNotification(port, _lastPairingResult.value)
                return@launch
            }
            val msg = if (res.isSuccess) "无线调试配对并连接成功！" else _lastPairingResult.value
            postPairingResultNotification(msg)
        }
    }

    suspend fun connectTls(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val mgr = adb()
            val connected = mgr.isConnected || mgr.connectTls(context, 10_000L)
            if (connected) {
                _lastPairingResult.value = "无线调试已就绪"
            }
            connected
        }.getOrElse { err ->
            Log.w(TAG, "connectTls error: ${err.message}")
            false
        }
    }

    override suspend fun isReady(): Boolean = withContext(Dispatchers.IO) {
        val mgr = runCatching { adb() }.getOrNull() ?: return@withContext false
        if (mgr.isConnected) return@withContext true
        connectTls()
    }

    private fun runShellAndReadAll(command: String): String {
        val stream = adb().openStream("shell:$command")
        return stream.use { s ->
            s.openInputStream().bufferedReader(StandardCharsets.UTF_8).readText()
        }
    }

    private fun ensureServerJarPushed() {
        val existing = runCatching {
            runShellAndReadAll("sha256sum ${ScrcpyProtocol.DEFAULT_SERVER_PATH} 2>/dev/null | cut -d' ' -f1").trim()
        }.getOrDefault("")
        if (existing.equals(BuildConfig.SCRCPY_SERVER_SHA256, ignoreCase = true)) {
            return
        }
        val rawJar = context.assets.open("scrcpy-server.jar").use { it.readBytes() }
        val b64 = Base64.getEncoder().encodeToString(rawJar)
        val pushStream = adb().openStream("shell:base64 -d > ${ScrcpyProtocol.DEFAULT_SERVER_PATH} && chmod 644 ${ScrcpyProtocol.DEFAULT_SERVER_PATH}")
        pushStream.use { s ->
            val out = s.openOutputStream()
            val bytes = b64.toByteArray(StandardCharsets.US_ASCII)
            var offset = 0
            while (offset < bytes.size) {
                val chunk = minOf(16 * 1024, bytes.size - offset)
                out.write(bytes, offset, chunk)
                offset += chunk
            }
            out.flush()
        }
    }

    override suspend fun startScrcpy(config: ScrcpyVideoConfig): ScrcpySessionHandle =
        withContext(Dispatchers.IO) {
            if (!connectTls()) {
                throw IllegalStateException("无线调试未连接，请先开启无线调试并完成配对")
            }
            stopActiveServer()
            ensureServerJarPushed()

            val scidInt = rng.nextInt(0x7FFF_FFFE) + 1
            val scidHex = "%08x".format(scidInt)
            val shellCmd = ScrcpyProtocol.buildShellCommand(
                ScrcpyProtocol.DEFAULT_SERVER_PATH,
                scidHex,
                BuildConfig.SCRCPY_VERSION,
                config
            )
            val serverStream = adb().openStream("shell:$shellCmd")
            activeServerStream = serverStream

            try {
                val dest = "localabstract:scrcpy_$scidHex"
                val videoStream = openLocalAbstractWithRetry(dest)
                val controlStream = openLocalAbstractWithRetry(dest)

                ScrcpySessionHandle(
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
                stopActiveServer()
                throw e
            }
        }

    private fun openLocalAbstractWithRetry(dest: String): AdbStream {
        var lastErr: Exception? = null
        val deadline = System.currentTimeMillis() + 6_000L
        while (System.currentTimeMillis() < deadline) {
            try {
                return adb().openStream(dest)
            } catch (e: Exception) {
                lastErr = e
                Thread.sleep(60)
            }
        }
        throw IOException("连接 $dest 超时：${lastErr?.message}", lastErr)
    }

    private fun stopActiveServer() {
        runCatching { activeServerStream?.close() }
        activeServerStream = null
    }

    override fun shutdown() {
        stopPairingDiscovery()
        stopActiveServer()
        runCatching { adb().disconnect() }
    }

    private fun ensurePairingNotificationChannel() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            PAIRING_CHANNEL_ID,
            "无线调试自配对",
            NotificationManager.IMPORTANCE_HIGH
        )
        nm.createNotificationChannel(channel)
    }

    private fun postPairingDirectReplyNotification(port: Int, hint: String? = null) {
        val instructions = hint ?: "保持系统弹窗打开，点「输入配对码」，填 6 位数字后按箭头发送。"
        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel("输入 6 位配对码")
            .build()
        val intent = Intent(context, PairingReplyReceiver::class.java).apply {
            action = ACTION_SUBMIT_PAIRING_CODE
        }
        val pi = PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val action = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "输入配对码",
            pi
        ).addRemoteInput(remoteInput).build()

        val notif = NotificationCompat.Builder(context, PAIRING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("在这里输入 6 位配对码 · 端口 $port")
            .setContentText(instructions)
            .setStyle(NotificationCompat.BigTextStyle().bigText(instructions))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(action)
            .setOngoing(true)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(PAIRING_NOTIF_ID, notif) }
    }

    private fun postPairingResultNotification(message: String) {
        val notif = NotificationCompat.Builder(context, PAIRING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("PocketLink 无线调试")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .build()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(PAIRING_NOTIF_ID, notif) }
    }
}

class PairingReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WirelessAdbBackend.ACTION_SUBMIT_PAIRING_CODE) return
        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val code = results.getCharSequence(WirelessAdbBackend.KEY_PAIRING_CODE)?.toString() ?: return
        WirelessAdbBackend.activeInstance?.handleDirectReplyCode(code)
    }
}
