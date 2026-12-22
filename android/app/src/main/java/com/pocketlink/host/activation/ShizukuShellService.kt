package com.pocketlink.host.activation

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.util.Log
import androidx.annotation.Keep
import com.pocketlink.host.scrcpy.ScrcpyProtocol
import com.pocketlink.host.scrcpy.ScrcpyVideoConfig
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs in UID 2000 (shell) via Shizuku UserService.
 * Opens abstract LocalSockets inside UID 2000 (avoiding Android 15 SELinux denials)
 * and bridges them over 127.0.0.1 loopback TCP authenticated with a per-session random token.
 */
@Keep
class ShizukuShellService : IShellBridge.Stub() {
    companion object {
        private const val TAG = "PocketLinkShellSvc"
    }

    @Volatile
    private var scrcpyProcess: Process? = null

    @Volatile
    private var lastError: String = ""

    private val activeClosables = mutableListOf<AutoCloseable>()

    override fun destroy() {
        stopScrcpySession()
        exitProcess(0)
    }

    override fun getServerJarSha256(targetPath: String): String {
        val file = File(targetPath)
        if (!file.exists() || !file.isFile) return ""
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    md.update(buf, 0, r)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            lastError = "SHA256 failed: ${e.message}"
            ""
        }
    }

    override fun writeServerJarChunk(targetPath: String, data: ByteArray, append: Boolean): Boolean {
        return try {
            val file = File(targetPath)
            file.parentFile?.mkdirs()
            FileOutputStream(file, append).use { it.write(data) }
            file.setReadable(true, false)
            true
        } catch (e: Exception) {
            lastError = "Write jar failed: ${e.message}"
            false
        }
    }

    override fun startScrcpySession(
        serverJarPath: String,
        scidHex: String,
        scrcpyVersion: String,
        maxSize: Int,
        bitrate: Int,
        maxFps: Int,
        loopbackPort: Int,
        authTokenHex: String
    ): Boolean {
        stopScrcpySession()
        lastError = ""
        return try {
            val config = ScrcpyVideoConfig(maxSize = maxSize, bitrate = bitrate, maxFps = maxFps)
            val cmd = mutableListOf("app_process", "/", "com.genymobile.scrcpy.Server")
            cmd.addAll(ScrcpyProtocol.buildServerArgs(scidHex, scrcpyVersion, config))

            val pb = ProcessBuilder(cmd)
            pb.environment()["CLASSPATH"] = serverJarPath
            pb.redirectErrorStream(true)
            val proc = pb.start()
            scrcpyProcess = proc

            val recentLogs = ArrayDeque<String>(16)
            thread(isDaemon = true, name = "scrcpy-stdout") {
                runCatching {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { raw ->
                            val line = raw.trim().take(200)
                            if (line.isNotEmpty()) {
                                Log.i(TAG, "[scrcpy] $line")
                                synchronized(recentLogs) {
                                    if (recentLogs.size >= 16) recentLogs.removeFirst()
                                    recentLogs.addLast(line)
                                }
                            }
                        }
                    }
                }
            }

            val socketName = "scrcpy_$scidHex"
            val videoLocal = connectLocalSocketWithRetry(socketName, proc, recentLogs)
            val controlLocal = connectLocalSocketWithRetry(socketName, proc, recentLogs)

            val videoTcp = Socket(InetAddress.getLoopbackAddress(), loopbackPort).apply {
                tcpNoDelay = true
            }
            videoTcp.getOutputStream().write("$authTokenHex:V\n".toByteArray(StandardCharsets.UTF_8))
            videoTcp.getOutputStream().flush()

            val controlTcp = Socket(InetAddress.getLoopbackAddress(), loopbackPort).apply {
                tcpNoDelay = true
            }
            controlTcp.getOutputStream().write("$authTokenHex:C\n".toByteArray(StandardCharsets.UTF_8))
            controlTcp.getOutputStream().flush()

            synchronized(activeClosables) {
                activeClosables.addAll(listOf(videoLocal, controlLocal, videoTcp, controlTcp))
            }

            pipeAsync("pl-vid-out", videoLocal.inputStream, videoTcp.getOutputStream())
            pipeAsync("pl-ctl-in", controlTcp.getInputStream(), controlLocal.outputStream)
            pipeAsync("pl-ctl-out", controlLocal.inputStream, controlTcp.getOutputStream())
            true
        } catch (e: Exception) {
            lastError = "startScrcpySession failed: ${e.message}"
            Log.e(TAG, lastError, e)
            stopScrcpySession()
            false
        }
    }

    private fun connectLocalSocketWithRetry(
        socketName: String,
        proc: Process,
        recentLogs: ArrayDeque<String>
    ): LocalSocket {
        var lastEx: Exception? = null
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive) {
                val summary = synchronized(recentLogs) {
                    ScrcpyDiagnostics.classifyLines(recentLogs.toList()).wire
                }
                throw IllegalStateException("scrcpy-server exited prematurely (code=${proc.exitValue()}, detail=$summary)")
            }
            try {
                val ls = LocalSocket()
                ls.connect(LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT))
                return ls
            } catch (e: Exception) {
                lastEx = e
                Thread.sleep(50)
            }
        }
        throw IllegalStateException("Timed out connecting to $socketName: ${lastEx?.message}", lastEx)
    }

    private fun pipeAsync(name: String, input: InputStream, output: OutputStream) {
        thread(isDaemon = true, name = name) {
            val buf = ByteArray(32 * 1024)
            try {
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                    output.flush()
                }
            } catch (_: Exception) {
                // Stream closed on session shutdown
            } finally {
                runCatching { output.close() }
                runCatching { input.close() }
            }
        }
    }

    override fun stopScrcpySession() {
        synchronized(activeClosables) {
            activeClosables.forEach { runCatching { it.close() } }
            activeClosables.clear()
        }
        val proc = scrcpyProcess
        scrcpyProcess = null
        if (proc != null) {
            runCatching { proc.destroy() }
            runCatching { proc.destroyForcibly() }
        }
    }

    override fun isScrcpyRunning(): Boolean = scrcpyProcess?.isAlive == true

    override fun getLastError(): String = lastError

    override fun runShellCommand(command: String, timeoutMs: Int): String {
        return try {
            val proc = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val out = StringBuilder(2048)
            val readerThread = thread(isDaemon = true, name = "pl-shizuku-cmd") {
                runCatching {
                    val buf = ByteArray(4096)
                    val input = proc.inputStream
                    while (out.length < 128 * 1024) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        synchronized(out) {
                            out.append(String(buf, 0, n, StandardCharsets.UTF_8))
                        }
                    }
                }
            }
            val finished = proc.waitFor(timeoutMs.coerceIn(500, 10_000).toLong(), TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
            }
            readerThread.join(250L)
            synchronized(out) { out.toString() }
        } catch (e: Exception) {
            Log.w(TAG, "runShellCommand failed: ${e.message}")
            ""
        }
    }
}
