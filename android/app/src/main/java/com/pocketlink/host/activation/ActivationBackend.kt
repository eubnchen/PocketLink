package com.pocketlink.host.activation

import com.pocketlink.host.scrcpy.ScrcpyVideoConfig
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ScrcpySessionHandle(
    val backendName: String,
    val scidHex: String,
    val videoInput: InputStream,
    val controlInput: InputStream,
    val controlOutput: OutputStream,
    private val onClose: () -> Unit
) : Closeable {
    private val closed = AtomicBoolean(false)

    // A second caller must wait until the backend's actual stop callback has
    // finished, even after a pipe close unblocks the reader on a different thread.
    @Synchronized override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { videoInput.close() }
            runCatching { controlInput.close() }
            runCatching { controlOutput.close() }
            runCatching { onClose() }
        }
    }
}

/** Both backends have a single process-wide active server. A new WebRTC session
 * must not start one while an older session is still detaching its sockets. */
internal object RemoteStreamSlot {
    private val lock = Mutex()
    suspend fun use(block: suspend () -> Unit) = lock.withLock { block() }
}

interface ActivationBackend {
    val backendId: String
    val displayName: String
    suspend fun isReady(): Boolean
    suspend fun startScrcpy(config: ScrcpyVideoConfig): ScrcpySessionHandle
    suspend fun runShellCommand(command: String, timeoutMs: Long = 2_500L): String? = null
    fun shutdown()
}
