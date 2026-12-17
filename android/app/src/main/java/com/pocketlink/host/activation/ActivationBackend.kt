package com.pocketlink.host.activation

import com.pocketlink.host.scrcpy.ScrcpyVideoConfig
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

class ScrcpySessionHandle(
    val backendName: String,
    val scidHex: String,
    val videoInput: InputStream,
    val controlInput: InputStream,
    val controlOutput: OutputStream,
    private val onClose: () -> Unit
) : Closeable {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { videoInput.close() }
            runCatching { controlInput.close() }
            runCatching { controlOutput.close() }
            runCatching { onClose() }
        }
    }
}

interface ActivationBackend {
    val backendId: String
    val displayName: String
    suspend fun isReady(): Boolean
    suspend fun startScrcpy(config: ScrcpyVideoConfig): ScrcpySessionHandle
    fun shutdown()
}
