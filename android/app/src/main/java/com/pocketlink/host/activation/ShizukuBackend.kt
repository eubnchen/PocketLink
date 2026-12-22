package com.pocketlink.host.activation

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.pocketlink.host.BuildConfig
import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.scrcpy.ScrcpyProtocol
import com.pocketlink.host.scrcpy.ScrcpyVideoConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

class ShizukuBackend(private val context: Context) : ActivationBackend {
    override val backendId = "shizuku"
    override val displayName = "Shizuku"

    private val rng = SecureRandom()

    @Volatile
    private var bridge: IShellBridge? = null

    private var connection: ServiceConnection? = null

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(context, ShizukuShellService::class.java))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    fun isShizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean {
        if (!isShizukuRunning()) return false
        return runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun requestPermission(requestCode: Int = 1001) {
        if (isShizukuRunning() && !hasPermission()) {
            Shizuku.requestPermission(requestCode)
        }
    }

    override suspend fun isReady(): Boolean = isShizukuRunning() && hasPermission()

    override suspend fun runShellCommand(command: String, timeoutMs: Long): String? =
        withContext(Dispatchers.IO) {
            if (!isReady()) return@withContext null
            runCatching {
                val shell = ensureBridge()
                withTimeout(timeoutMs + 500L) {
                    shell.runShellCommand(command, timeoutMs.toInt())
                }
            }.getOrNull()
        }

    private suspend fun ensureBridge(): IShellBridge {
        bridge?.let { if (it.asBinder().isBinderAlive) return it }

        val deferred = CompletableDeferred<IShellBridge>()
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val stub = IShellBridge.Stub.asInterface(service)
                bridge = stub
                if (!deferred.isCompleted && stub != null) {
                    deferred.complete(stub)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                bridge = null
            }
        }
        connection = conn

        withContext(Dispatchers.Main) {
            Shizuku.bindUserService(userServiceArgs, conn)
        }
        return withTimeout(8_000L) { deferred.await() }
    }

    private fun ensureServerJarPushed(shell: IShellBridge) {
        val currentHash = shell.getServerJarSha256(ScrcpyProtocol.DEFAULT_SERVER_PATH)
        if (currentHash.equals(BuildConfig.SCRCPY_SERVER_SHA256, ignoreCase = true)) {
            return
        }
        context.assets.open("scrcpy-server.jar").use { input ->
            val buf = ByteArray(128 * 1024)
            var first = true
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                val chunk = if (read == buf.size) buf else buf.copyOf(read)
                val ok = shell.writeServerJarChunk(
                    ScrcpyProtocol.DEFAULT_SERVER_PATH,
                    chunk,
                    !first
                )
                if (!ok) {
                    throw IOException("Failed writing scrcpy-server.jar via Shizuku: ${shell.lastError}")
                }
                first = false
            }
        }
    }

    override suspend fun startScrcpy(config: ScrcpyVideoConfig): ScrcpySessionHandle =
        withContext(Dispatchers.IO) {
            if (!isReady()) {
                throw IllegalStateException("Shizuku 未运行或未授权")
            }
            val shell = ensureBridge()
            ensureServerJarPushed(shell)

            val scidInt = rng.nextInt(0x7FFF_FFFE) + 1
            val scidHex = "%08x".format(scidInt)
            val tokenHex = PairCrypto.randomHex(32)

            val serverSocket = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
            serverSocket.soTimeout = 5_000
            val port = serverSocket.localPort
            val pendingSockets = mutableListOf<Socket>()

            try {
                val started = shell.startScrcpySession(
                    ScrcpyProtocol.DEFAULT_SERVER_PATH,
                    scidHex,
                    BuildConfig.SCRCPY_VERSION,
                    config.maxSize,
                    config.bitrate,
                    config.maxFps,
                    port,
                    tokenHex
                )
                if (!started) {
                    throw IOException("Shizuku 启动 scrcpy 失败: ${shell.lastError}")
                }

                var videoSock: Socket? = null
                var controlSock: Socket? = null
                repeat(2) {
                    val accepted = serverSocket.accept().also { pendingSockets.add(it) }
                    accepted.soTimeout = 3_000
                    accepted.tcpNoDelay = true
                    val line = readHeaderLine(accepted)
                    accepted.soTimeout = 0 // Static screens can be idle indefinitely.
                    when (line) {
                        "$tokenHex:V" -> videoSock = accepted
                        "$tokenHex:C" -> controlSock = accepted
                        else -> {
                            accepted.close()
                            throw SecurityException("Rejected unauthorized loopback connection")
                        }
                    }
                }
                serverSocket.close()

                val vSock = videoSock ?: throw IOException("Video socket missing")
                val cSock = controlSock ?: throw IOException("Control socket missing")

                ScrcpySessionHandle(
                    backendName = displayName,
                    scidHex = scidHex,
                    videoInput = vSock.getInputStream(),
                    controlInput = cSock.getInputStream(),
                    controlOutput = cSock.getOutputStream(),
                    onClose = {
                        runCatching { vSock.close() }
                        runCatching { cSock.close() }
                        runCatching { shell.stopScrcpySession() }
                    }
                )
            } catch (e: Exception) {
                pendingSockets.forEach { runCatching { it.close() } }
                runCatching { serverSocket.close() }
                runCatching { shell.stopScrcpySession() }
                throw e
            }
        }

    private fun readHeaderLine(socket: Socket): String {
        val sb = StringBuilder()
        val input = socket.getInputStream()
        while (sb.length < 128) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    override fun shutdown() {
        runCatching { bridge?.stopScrcpySession() }
        connection?.let { conn ->
            runCatching { Shizuku.unbindUserService(userServiceArgs, conn, true) }
        }
        connection = null
        bridge = null
    }
}
