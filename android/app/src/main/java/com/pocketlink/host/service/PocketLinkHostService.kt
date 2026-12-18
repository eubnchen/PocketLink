package com.pocketlink.host.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.pocketlink.host.MainActivity
import com.pocketlink.host.PocketLinkApp
import com.pocketlink.host.crypto.HostConfigStore
import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.rtc.SessionLiveStats
import com.pocketlink.host.rtc.SignalingCallbacks
import com.pocketlink.host.rtc.SignalingClient
import com.pocketlink.host.rtc.WebRtcHostSession
import com.pocketlink.host.scrcpy.ScrcpyVideoConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

data class HostServiceState(
    val serviceRunning: Boolean = false,
    val signalingConnected: Boolean = false,
    val signalingStatus: String = "未启动",
    val clientOnline: Boolean = false,
    val streamingActive: Boolean = false,
    val streamingStartedAtMs: Long = 0L,
    val liveStats: SessionLiveStats = SessionLiveStats()
)

object HostServiceController {
    private val _state = MutableStateFlow(HostServiceState())
    val state: StateFlow<HostServiceState> = _state.asStateFlow()

    internal fun update(transform: (HostServiceState) -> HostServiceState) {
        _state.value = transform(_state.value)
    }

    fun start(context: Context) {
        val intent = Intent(context, PocketLinkHostService::class.java).apply {
            action = PocketLinkHostService.ACTION_START
        }
        context.startForegroundService(intent)
    }

    fun stop(context: Context) {
        val intent = Intent(context, PocketLinkHostService::class.java).apply {
            action = PocketLinkHostService.ACTION_STOP
        }
        context.startService(intent)
    }

    fun reload(context: Context) {
        if (state.value.serviceRunning) {
            val intent = Intent(context, PocketLinkHostService::class.java).apply {
                action = PocketLinkHostService.ACTION_RELOAD
            }
            context.startService(intent)
        }
    }
}

class PocketLinkHostService : Service() {
    companion object {
        const val ACTION_START = "com.pocketlink.host.START"
        const val ACTION_STOP = "com.pocketlink.host.STOP"
        const val ACTION_RELOAD = "com.pocketlink.host.RELOAD"
        private const val CHANNEL_ID = "pocketlink_host_fgs"
        private const val NOTIF_ID = 4001
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var configStore: HostConfigStore
    private var signalingClient: SignalingClient? = null
    @Volatile
    private var activeSession: WebRtcHostSession? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        configStore = HostConfigStore(this)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                tearDownAll()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> {
                startHostForeground("正在重连信令…")
                restartSignaling()
            }
            else -> {
                startHostForeground("PocketLink 待机中…")
                if (signalingClient == null) {
                    restartSignaling()
                }
            }
        }
        return START_STICKY
    }

    private fun restartSignaling() {
        activeSession?.close("host_reloaded")
        activeSession = null
        signalingClient?.stop()
        signalingClient = null

        val identity = configStore.loadOrCreateIdentity()
        val keys = PairCrypto.derivePairKeys(identity.pairSecretB64Url, identity.deviceId)
        HostServiceController.update {
            it.copy(serviceRunning = true, signalingConnected = false, clientOnline = false, signalingStatus = "初始化信令…")
        }

        val client = SignalingClient(
            scope = scope,
            identity = identity,
            keys = keys,
            callbacks = object : SignalingCallbacks {
                override fun onConnectionStateChanged(connected: Boolean, message: String) {
                    HostServiceController.update {
                        it.copy(signalingConnected = connected, signalingStatus = message)
                    }
                    updateNotification(message)
                }

                override fun onPeerState(hostOnline: Boolean, clientOnline: Boolean) {
                    HostServiceController.update { it.copy(clientOnline = clientOnline) }
                    if (!clientOnline) {
                        activeSession?.close("client_offline")
                    }
                }

                override fun onSessionRequest(sessionId: String, requestedVideo: ScrcpyVideoConfig?) {
                    startRemoteSession(sessionId, requestedVideo)
                }

                override fun onDecryptedSignal(sessionId: String, payload: JSONObject) {
                    val session = activeSession
                    if (session != null && session.sessionId == sessionId) {
                        session.handleRemoteSignal(payload)
                    }
                }

                override fun onBye(sessionId: String?, reason: String?) {
                    activeSession?.close(reason ?: "bye")
                }
            }
        )
        signalingClient = client
        client.start()
    }

    private fun startRemoteSession(sessionId: String, requestedVideo: ScrcpyVideoConfig?) {
        activeSession?.close("replaced_by_new_session")
        activeSession = null
        acquireSessionWakeLock()

        val app = application as PocketLinkApp
        val identity = configStore.loadOrCreateIdentity()
        val keys = PairCrypto.derivePairKeys(identity.pairSecretB64Url, identity.deviceId)
        val defaultCfg = ScrcpyVideoConfig(
            maxSize = configStore.getVideoMaxSize(),
            bitrate = configStore.getVideoBitrate(),
            maxFps = configStore.getVideoMaxFps()
        )
        val cfg = requestedVideo ?: defaultCfg
        val sig = signalingClient ?: return

        scope.launch(Dispatchers.IO) {
            val ice = sig.fetchIceServers()
            val session = WebRtcHostSession(
                context = this@PocketLinkHostService,
                sessionId = sessionId,
                deviceName = identity.deviceName,
                keys = keys,
                activationManager = app.activationManager,
                initialVideoConfig = cfg,
                notificationSyncEnabled = configStore.isNotificationSyncEnabled(),
                sendSignal = { payload -> sig.sendEncryptedSignal(sessionId, payload) },
                onStatsUpdate = { stats ->
                    HostServiceController.update { it.copy(streamingActive = true, liveStats = stats) }
                    updateNotification("远控中 ${stats.width}×${stats.height} · ${stats.fps}fps · ${stats.kbps}kbps")
                },
                onSessionClosed = { reason ->
                    if (activeSession?.sessionId == sessionId) {
                        activeSession = null
                    }
                    releaseSessionWakeLock()
                    HostServiceController.update {
                        it.copy(
                            streamingActive = false,
                            streamingStartedAtMs = 0L,
                            liveStats = SessionLiveStats()
                        )
                    }
                    updateNotification("信令已在线（待机低功耗 · 上次结束: $reason）")
                }
            )
            activeSession = session
            session.initialize(ice)
            HostServiceController.update {
                it.copy(streamingActive = true, streamingStartedAtMs = System.currentTimeMillis())
            }
            updateNotification("正在与 iPhone 建立 P2P/WebRTC 连接…")
            sig.sendSessionReady(sessionId)
        }
    }

    private fun acquireSessionWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketLink::SessionWake").apply {
            setReferenceCounted(false)
            acquire(2 * 60 * 60 * 1000L) // safety 2h timeout
        }
    }

    private fun releaseSessionWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun tearDownAll() {
        activeSession?.close("service_stopped")
        activeSession = null
        signalingClient?.stop()
        signalingClient = null
        releaseSessionWakeLock()
        HostServiceController.update {
            HostServiceState(serviceRunning = false, signalingStatus = "已停止")
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "PocketLink 远控常驻服务",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("PocketLink 被控端")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun startHostForeground(statusText: String) {
        ServiceCompat.startForeground(
            this,
            NOTIF_ID,
            buildNotification(statusText),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
    }

    private fun updateNotification(statusText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(NOTIF_ID, buildNotification(statusText)) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        tearDownAll()
        scope.cancel()
        super.onDestroy()
    }
}
