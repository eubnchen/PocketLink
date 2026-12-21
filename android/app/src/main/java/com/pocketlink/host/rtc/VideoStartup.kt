package com.pocketlink.host.rtc

/** Only these known values cross the control channel. Never forward shell output. */
enum class VideoStage(val wire: String, val label: String) {
    CONNECTING("connecting", "正在与 iPhone 连接"),
    PREPARING("preparing", "正在准备投屏"),
    WIRELESS("wireless", "正在启动无线调试投屏"),
    BRIDGE("shizuku", "正在启动 Shizuku 投屏"),
    ENCODER("encoder", "正在等待首帧"),
    SENDING("sending", "正在传送画面"),
    FAILED("failed", "画面启动中断")
}

/** Opening the two ordered data channels does not order messages BETWEEN them.
 * New receivers explicitly arm video after installing their authenticated feed.
 * Old receivers only need the control handshake and an open video channel. */
internal class VideoStartGate {
    private var verified = false
    private var open = false
    private var receiverReady = false
    @Volatile var started = false
        private set

    @Synchronized fun videoOpened(): Boolean {
        open = true
        return claim()
    }

    @Synchronized fun authenticated(waitForReceiver: Boolean): Boolean {
        if (verified) return false
        verified = true
        receiverReady = !waitForReceiver
        return claim()
    }

    @Synchronized fun receiverReady(): Boolean {
        if (!verified) return false
        receiverReady = true
        return claim()
    }

    private fun claim(): Boolean {
        if (started || !verified || !open || !receiverReady) return false
        started = true
        return true
    }
}
