package com.pocketlink.host.activation

import java.io.IOException
import kotlinx.coroutines.TimeoutCancellationException

/**
 * Strictly allowlisted diagnostic codes safe to send over the authenticated control channel.
 * Raw shell output, file paths, and device-specific logs never leave the host.
 */
enum class ScrcpyDiagnosticCode(val wire: String) {
    OK("ok"),
    ACTIVATION_REQUIRED("activation_required"),
    ADB_WIFI_DISABLED("adb_wifi_disabled"),
    ADB_NOT_CONNECTED("adb_not_connected"),
    ADB_OPEN_TIMEOUT("adb_open_timeout"),
    JAR_PROBE_FAILED("jar_probe_failed"),
    JAR_VERIFY_FAILED("jar_verify_failed"),
    SOCKET_TIMEOUT("socket_timeout"),
    SCRCPY_EXITED("scrcpy_exited"),
    PERMISSION_DENIED("permission_denied"),
    ENCODER_ERROR("encoder_error"),
    DISPLAY_ERROR("display_error"),
    FIRST_FRAME_TIMEOUT("first_frame_timeout"),
    VIDEO_EOF("video_eof"),
    STARTUP_TIMEOUT("startup_timeout"),
    UNKNOWN("unknown")
}

class ScrcpyStartException(
    val code: ScrcpyDiagnosticCode,
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

internal object ScrcpyDiagnostics {
    fun classifyLines(lines: List<String>): ScrcpyDiagnosticCode {
        if (lines.isEmpty()) return ScrcpyDiagnosticCode.SCRCPY_EXITED
        val joined = lines.joinToString("\n").lowercase()
        return when {
            joined.contains("securityexception") ||
                joined.contains("permission denied") ||
                joined.contains("inject_events") ||
                joined.contains("capture_video_output") -> ScrcpyDiagnosticCode.PERMISSION_DENIED

            joined.contains("mediacodec") ||
                joined.contains("configure failed") ||
                joined.contains("encoder") ||
                joined.contains("codec") -> ScrcpyDiagnosticCode.ENCODER_ERROR

            joined.contains("virtualdisplay") ||
                joined.contains("surface") ||
                joined.contains("display") -> ScrcpyDiagnosticCode.DISPLAY_ERROR

            else -> ScrcpyDiagnosticCode.SCRCPY_EXITED
        }
    }

    fun classifyException(error: Throwable, serverLines: List<String> = emptyList()): ScrcpyDiagnosticCode {
        if (error is ScrcpyStartException) return error.code
        if (serverLines.isNotEmpty()) {
            val fromLines = classifyLines(serverLines)
            if (fromLines != ScrcpyDiagnosticCode.SCRCPY_EXITED) return fromLines
        }
        if (error is TimeoutCancellationException) return ScrcpyDiagnosticCode.STARTUP_TIMEOUT
        val msg = error.message.orEmpty().lowercase()
        return when {
            msg.contains("未激活") || msg.contains("shizuku 未运行") -> ScrcpyDiagnosticCode.ACTIVATION_REQUIRED
            msg.contains("无线调试」开关已关闭") || msg.contains("adb_wifi_disabled") -> ScrcpyDiagnosticCode.ADB_WIFI_DISABLED
            msg.contains("无线调试未连接") || msg.contains("not connected to adb") -> ScrcpyDiagnosticCode.ADB_NOT_CONNECTED
            msg.contains("server verification failed") -> ScrcpyDiagnosticCode.JAR_VERIFY_FAILED
            msg.contains("server check") -> ScrcpyDiagnosticCode.JAR_PROBE_FAILED
            msg.contains("timed out opening") || msg.contains("timed out connecting") -> ScrcpyDiagnosticCode.SOCKET_TIMEOUT
            msg.contains("permission") || msg.contains("securityexception") || msg.contains("detail=permission_denied") -> ScrcpyDiagnosticCode.PERMISSION_DENIED
            msg.contains("detail=encoder_error") -> ScrcpyDiagnosticCode.ENCODER_ERROR
            msg.contains("detail=display_error") -> ScrcpyDiagnosticCode.DISPLAY_ERROR
            msg.contains("exited prematurely") -> ScrcpyDiagnosticCode.SCRCPY_EXITED
            else -> ScrcpyDiagnosticCode.UNKNOWN
        }
    }
}
