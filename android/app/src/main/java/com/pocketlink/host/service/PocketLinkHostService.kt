package com.pocketlink.host.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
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
import com.pocketlink.host.rtc.HostConnection
import com.pocketlink.host.rtc.SessionLiveStats
import com.pocketlink.host.rtc.SignalingCallbacks
import com.pocketlink.host.rtc.SignalingClient
import com.pocketlink.host.rtc.VideoStage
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

data class HostServiceState(
    val serviceRunning: Boolean = false,
    val signalingConnected: Boolean = false,
    val signalingStatus: String = "未启动",
    val clientOnline: Boolean = false,
    val streamingActive: Boolean = false,
    val videoStage: VideoStage? = null,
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

    // One owner for setup, replacement, network callbacks, and the foreground notification.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessions = HostConnection()
    private var setupJob: Job? = null
    private var offlineJob: Job? = null
    private var setupTimeout: Job? = null
    private var previousRoute: Network? = null
    private var seenRoute = false
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val routes = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (seenRoute && previousRoute != network) signalingClient?.networkChanged()
            previousRoute = network
            seenRoute = true
        }
        override fun onLost(network: Network) {
            if (previousRoute == network) previousRoute = null
        }
    }

    private val powerEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Refresh wireless ADB port cache while screen is awake & mDNS is unfiltered.
            if (intent.action == Intent.ACTION_SCREEN_ON || intent.action == Intent.ACTION_USER_PRESENT) {
                (application as? PocketLinkApp)?.activationManager?.wirelessAdb?.warmUpPortCacheAsync()
            }
            // Send a fresh sample only over an already authenticated channel.
            activeSession?.reportScreenState()
        }
    }
    private lateinit var configStore: HostConfigStore
    private var signalingClient: SignalingClient? = null
    @Volatile
    private var activeSession: WebRtcHostSession? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        configStore = HostConfigStore(this)
        ensureChannel()
        runCatching {
            previousRoute = connectivity?.activeNetwork
            seenRoute = true
            connectivity?.registerDefaultNetworkCallback(routes, Handler(Looper.getMainLooper()))
        }
        ContextCompat.registerReceiver(this, powerEvents, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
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
                (application as? PocketLinkApp)?.activationManager?.wirelessAdb?.warmUpPortCacheAsync()
                if (signalingClient == null) {
                    restartSignaling()
                }
            }
        }
        return START_STICKY
    }

    private fun restartSignaling() {
        endCurrent("host_reloaded")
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
                    if (activeSession == null) updateNotification(message)
                }

                override fun onPeerState(hostOnline: Boolean, clientOnline: Boolean) {
                    HostServiceController.update { it.copy(clientOnline = clientOnline) }
                    offlineJob?.cancel()
                    val ticket = sessions.current ?: return
                    if (!clientOnline) {
                        activeSession?.cancelPendingLockAction()
                        // A signaling reconnect can briefly make the client disappear.
                        offlineJob = scope.launch {
                            delay(8_000)
                            if (sessions.owns(ticket) && activeSession?.controlIsLive != true) {
                                endCurrent("client_offline")
                            }
                        }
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
                    if (sessions.matches(sessionId)) endCurrent("client_bye")
                }
            }
        )
        signalingClient = client
        client.start()
    }

    private fun startRemoteSession(sessionId: String, requestedVideo: ScrcpyVideoConfig?) {
        val sig = signalingClient ?: return
        if (sessions.matches(sessionId) || sessionId.isBlank()) return
        endCurrent("replaced_by_new_session")
        val ticket = sessions.begin(sessionId) ?: return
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
        setupTimeout = scope.launch {
            delay(35_000)
            if (sessions.owns(ticket) && activeSession?.authenticated != true) endCurrent("session_timeout")
        }
        setupJob = scope.launch {
            var starting: WebRtcHostSession? = null
            try {
                val ice = sig.fetchIceServers()
                if (!sessions.owns(ticket)) return@launch
                val session = WebRtcHostSession(
                    context = this@PocketLinkHostService,
                    sessionId = sessionId,
                    deviceName = identity.deviceName,
                    keys = keys,
                    activationManager = app.activationManager,
                    autoUnlockVault = app.autoUnlockVault,
                    initialVideoConfig = cfg,
                    notificationSyncEnabled = configStore.isNotificationSyncEnabled(),
                    sendSignal = { payload ->
                        scope.launch {
                            if (sessions.owns(ticket)) sig.sendEncryptedSignal(sessionId, payload)
                        }
                    },
                    onVideoStage = { stage ->
                        scope.launch progress@{
                            if (!sessions.owns(ticket)) return@progress
                            val sending = stage == VideoStage.SENDING
                            HostServiceController.update {
                                it.copy(
                                    streamingActive = sending,
                                    videoStage = stage,
                                    streamingStartedAtMs = if (sending && it.streamingStartedAtMs == 0L)
                                        System.currentTimeMillis() else it.streamingStartedAtMs,
                                    liveStats = SessionLiveStats()
                                )
                            }
                            updateNotification(stage.label)
                        }
                    },
                    onStatsUpdate = { stats ->
                        scope.launch {
                            if (sessions.owns(ticket) && HostServiceController.state.value.streamingActive) {
                                HostServiceController.update { it.copy(liveStats = stats) }
                                updateNotification("远控中 ${stats.width}×${stats.height} · ${stats.fps}fps · ${stats.kbps}kbps")
                            }
                        }
                    },
                    onSessionClosed = {
                        scope.launch {
                            if (sessions.owns(ticket)) endCurrent("session_closed")
                        }
                    }
                )
                starting = session
                withContext(Dispatchers.IO) { session.initialize(ice) }
                if (!sessions.owns(ticket) || session.isClosed) return@launch
                activeSession = session
                starting = null
                HostServiceController.update {
                    it.copy(streamingActive = false, videoStage = VideoStage.CONNECTING)
                }
                updateNotification("正在与主控端建立连接…")
                sig.sendSessionReady(sessionId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (sessions.owns(ticket)) endCurrent("setup_failed")
            } finally {
                starting?.close("setup_cancelled")
            }
        }
    }

    private fun endCurrent(reason: String) {
        val ticket = sessions.current ?: return
        if (!sessions.end(ticket)) return
        offlineJob?.cancel()
        setupTimeout?.cancel()
        setupJob?.cancel()
        val previous = activeSession
        activeSession = null
        previous?.close(reason)
        releaseSessionWakeLock()
        HostServiceController.update {
            it.copy(streamingActive = false, videoStage = null, streamingStartedAtMs = 0L, liveStats = SessionLiveStats())
        }
        updateNotification(HostServiceController.state.value.signalingStatus)
    }

    private fun acquireSessionWakeLock() {
        if (wakeLock?.isHeld != true) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketLink::SessionWake").apply {
                setReferenceCounted(false)
                acquire(2 * 60 * 60 * 1000L) // safety 2h timeout
            }
        }
        if (wifiLock?.isHeld != true) {
            runCatching {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                wifiLock = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "PocketLink::SessionWifi")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseSessionWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun tearDownAll() {
        sessions.current?.let { signalingClient?.sendBye(it.id, "service_stopped") }
        endCurrent("service_stopped")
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
        val stop = PendingIntent.getService(
            this, 1, Intent(this, PocketLinkHostService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止待机", stop)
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
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        )
    }

    private fun updateNotification(statusText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(NOTIF_ID, buildNotification(statusText)) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching { connectivity?.unregisterNetworkCallback(routes) }
        runCatching { unregisterReceiver(powerEvents) }
        tearDownAll()
        scope.cancel()
        super.onDestroy()
    }
}
