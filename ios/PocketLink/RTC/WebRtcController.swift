import Foundation
import PocketLinkCore
import UIKit
import WebRTC

enum RemoteConnectionState: Equatable {
    case idle
    case connecting(String)
    case waitingForHost
    case streaming
    case error(String)
}

struct RemoteTelemetry {
    var rttMs: Int = 0
    var fps: Int = 0
    var kbps: Int = 0
    var battery: Int = -1
    var charging: Bool = false
    var screenOn: Bool = true
    var route = ConnectionPath.unknown
}

private final class AuthenticatedVideoFeed: @unchecked Sendable {
    // Only used on videoQueue, including changes of connection and monitor.
    weak var channel: RTCDataChannel?
    var monitor: RemoteFrameMonitor?
    var assembler = H264StreamReassembler()
    var awaitingFrame = true
    var chunksReceived = 0
    var framesAssembled = 0
    var keyframesAssembled = 0
}

struct ReadOnlyPicture {
    let image: UIImage
    let date: Date
}

@MainActor
final class WebRtcController: NSObject, ObservableObject {
    private static let initSslOnce: Void = {
        RTCInitializeSSL()
    }()

    let device: PairedDevice
    let displayEngine = H264DisplayEngine()

    @Published private(set) var state: RemoteConnectionState = .idle
    @Published private(set) var videoWidth: Int = 1080
    @Published private(set) var videoHeight: Int = 2400
    @Published private(set) var telemetry = RemoteTelemetry()
    @Published private(set) var notifications: [SyncedNotification] = []
    @Published private(set) var toastBanner: String?
    @Published private(set) var lastRemoteClipboard: String = ""
    @Published var autoCopyRemoteClipboard: Bool = false
    @Published var physicalScreenOff: Bool = false
    @Published var selectedQuality: VideoQualityPreset = .defaultPreset

    private var keys: DerivedPairKeys?
    private var signaling: SignalingClient?
    private var sessionId: String = ""
    private var sessionRequested = false
    private var negotiating = false
    private var running = false
    private var signalOnline = false
    private var health = SessionHealth()
    private var retries = RetryBudget()
    private var signalRetries = RetryBudget()
    private var retryTask: Task<Void, Never>?
    private var repairTask: Task<Void, Never>?
    private var watchdog: Task<Void, Never>?
    private var recoveryProbe: Int64?
    private var heartbeats: [Int64: TimeInterval] = [:]
    private var candidates = EarlyCandidates<RTCIceCandidate>()
    private var quality = AdaptiveQuality(ceiling: 1)
    private(set) var adaptive = true
    private var uptime: TimeInterval { ProcessInfo.processInfo.systemUptime }

    private let factory: RTCPeerConnectionFactory
    private var peerConnection: RTCPeerConnection?
    private var videoChannel: RTCDataChannel?
    private var controlChannel: RTCDataChannel?

    @Published private(set) var screen = RemoteScreenStatus()
    @Published private(set) var pictureStage = PictureStage.waiting
    @Published private(set) var pictureIssue: String?
    @Published private(set) var repairingPicture = false
    @Published private(set) var diagnostics = SessionDiagnostics()
    private var coordinatedVideo = false
    private var hostSupportsSleep = false
    private var sleepAckContinuation: CheckedContinuation<Void, Never>?
    private var sleepAckTimeoutTask: Task<Void, Never>?
    @Published private(set) var reference: ReadOnlyPicture?
    @Published private(set) var dismissRequest: String?
    @Published private(set) var lockNotice: String?
    @Published private(set) var waking = false
    @Published private(set) var lockApproval = RemoteLockApproval()
    @Published private(set) var autoUnlock = RemoteAutoUnlock()
    private var checkAndroidLock = false
    private let beforePrompt = LockStatusCheck()
    private var lockProbe: Int64?
    private var lockRefresh: Task<Void, Never>?
    private var connectionWake = ConnectionWake()
    private let feed = AuthenticatedVideoFeed()
    private var monitorID = UUID()
    private var wantsReference = false
    // Keep the two-frame recovery rule across automatic transport replacement.
    private var lastPictureWasProtected = false
    private var loggedFirstFrame = false
    private var foreground = false
    private var inBackground = false
    private var privacySuspended = false
    private var touches: [Int32: (Double, Double)] = [:]
    private let videoQueue = DispatchQueue(label: "com.pocketlink.ios.video.ingest", qos: .userInteractive)
    private var dcAuthenticated = false
    private var pendingClientNonce: String = ""
    private var pendingHostNonce: String = ""
    private var telemetryTimer: Timer?
    private var foregroundObserver: NSObjectProtocol?

    init(
        device: PairedDevice,
        initialQuality: VideoQualityPreset = .defaultPreset,
        autoCopyClipboard: Bool = false,
        adaptive: Bool = true
    ) {
        _ = Self.initSslOnce
        self.device = device
        self.factory = RTCPeerConnectionFactory()
        super.init()
        self.selectedQuality = initialQuality
        self.adaptive = adaptive
        self.quality = AdaptiveQuality(ceiling: VideoQualityPreset.presets.firstIndex(of: initialQuality) ?? 1)
        self.autoCopyRemoteClipboard = autoCopyClipboard

        displayEngine.onRequestVideoReset = { [weak self] in
            Task { @MainActor in
                guard let self, self.dcAuthenticated, self.state == .streaming else { return }
                self.diagnostics.record("display_req_reset", at: self.uptime)
                self.requestVideoReset()
            }
        }

        displayEngine.onFrameRendered = { [weak self] isKeyFrame, width, height in
            Task { @MainActor in
                self?.didRenderPrimaryFrame(isKeyFrame: isKeyFrame, width: width, height: height)
            }
        }

        displayEngine.onDisplayStatus = { [weak self] status, error in
            Task { @MainActor in
                guard let self else { return }
                self.diagnostics.displayStatus = SessionDiagnostics.sanitizeToken(status)
                if let error {
                    let clean = SessionDiagnostics.sanitizeToken(error)
                    self.diagnostics.lastDisplayError = clean
                    self.diagnostics.record("display_\(status):\(clean)", at: self.uptime)
                }
            }
        }

        foregroundObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.willEnterForegroundNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                guard let self, self.state == .streaming else { return }
                self.refreshVideo()
            }
        }
    }

    deinit {
        retryTask?.cancel()
        repairTask?.cancel()
        watchdog?.cancel()
        telemetryTimer?.invalidate()
        if let obs = foregroundObserver {
            NotificationCenter.default.removeObserver(obs)
        }
    }

    func connect(checkLock: Bool) {
        disconnect(sendBye: false)
        running = true
        checkAndroidLock = checkLock
        autoUnlock.resetForNewSession()
        retries = RetryBudget()
        signalRetries = RetryBudget()
        selectedQuality = VideoQualityPreset.presets[quality.ceiling]
        quality = AdaptiveQuality(ceiling: quality.ceiling)
        do {
            keys = try device.deriveKeys()
            beginTransport()
        } catch {
            stopWithError("无法读取配对密钥，请重新配对")
        }
    }

    private func beginTransport() {
        guard running else { return }
        sessionId = UUID().uuidString.lowercased()
        loggedFirstFrame = false
        diagnostics.reset(at: uptime)
        state = .connecting(retries.attempts == 0 ? "正在连接信令服务…" : "正在重新建立加密连接…")
        health.negotiating(at: uptime)
        openSignal()
        guard running, !sessionId.isEmpty else { return }
        let id = sessionId
        watchdog = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                do { try await Task.sleep(for: .seconds(1)) } catch { return }
                guard let self, self.running, self.sessionId == id else { return }
                self.checkHealth()
            }
        }
    }

    private func openSignal() {
        guard running, let keys else { return }
        signaling?.delegate = nil
        signaling?.disconnect()
        let sig = SignalingClient(device: device, keys: keys)
        sig.delegate = self
        signaling = sig
        sig.connect()
    }

    func disconnect(sendBye: Bool = true) {
        resolveSleepAckWaiter()
        running = false
        lastPictureWasProtected = false
        privacySuspended = false
        physicalScreenOff = false
        retryTask?.cancel()
        retryTask = nil
        closeTransport(sendBye: sendBye)
        keys = nil
        checkAndroidLock = false
        lockApproval = RemoteLockApproval()
        autoUnlock.resetForNewSession()
        connectionWake = ConnectionWake()
        state = .idle
    }

    /// Requests the Android host to turn off and lock its screen before tearing down the session.
    func lockRemoteAndDisconnect(sendBye: Bool = true) async {
        if dcAuthenticated, controlChannel?.readyState == .open {
            if hostSupportsSleep {
                if sendControlJson(["t": "sleep"]) {
                    await waitForSleepAck(timeoutMs: 480)
                }
            } else {
                // Backward-compatible path for Android hosts prior to v2.0.3
                if sendControlJson(["t": "key", "keycode": AndroidKeycode.sleep.rawValue, "action": "tap"]) {
                    try? await Task.sleep(for: .milliseconds(220))
                }
            }
        }
        disconnect(sendBye: sendBye)
    }

    private func waitForSleepAck(timeoutMs: Int) async {
        resolveSleepAckWaiter()
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            sleepAckContinuation = continuation
            sleepAckTimeoutTask = Task { @MainActor [weak self] in
                try? await Task.sleep(for: .milliseconds(timeoutMs))
                self?.resolveSleepAckWaiter()
            }
        }
    }

    private func resolveSleepAckWaiter() {
        sleepAckTimeoutTask?.cancel()
        sleepAckTimeoutTask = nil
        let cont = sleepAckContinuation
        sleepAckContinuation = nil
        cont?.resume()
    }

    private func stopWithError(_ message: String, notify: Bool = false) {
        disconnect(sendBye: notify)
        state = .error(message)
    }

    private func closeTransport(sendBye: Bool) {
        repairTask?.cancel()
        repairTask = nil
        watchdog?.cancel()
        watchdog = nil
        signalOnline = false
        negotiating = false
        health = SessionHealth()
        pictureStage = .waiting
        pictureIssue = nil
        repairingPicture = false
        coordinatedVideo = false
        hostSupportsSleep = false
        resolveSleepAckWaiter()
        recoveryProbe = nil
        heartbeats.removeAll()
        candidates = EarlyCandidates()
        quality.resetSamples()
        telemetry = RemoteTelemetry()
        telemetryTimer?.invalidate()
        telemetryTimer = nil
        if dcAuthenticated { DashboardStore.shared.flush(device.id) }
        if sendBye, !sessionId.isEmpty {
            signaling?.sendBye(sessionId: sessionId, reason: "user_closed")
        }
        signaling?.delegate = nil
        signaling?.disconnect()
        sessionId = ""
        pendingHostNonce = ""
        pendingClientNonce = ""
        cancelTouches()
        signaling = nil
        dcAuthenticated = false
        sessionRequested = false

        videoChannel?.close()
        controlChannel?.close()
        videoChannel = nil
        controlChannel = nil
        peerConnection?.close()
        peerConnection = nil
        screen = RemoteScreenStatus()
        cancelConnectionWake()
        lockApproval.invalidate()
        autoUnlock.resetForReconnect()
        dismissRequest = nil
        lockNotice = nil
        toastBanner = nil
        notifications.removeAll()
        lastRemoteClipboard = ""
        configureMonitor()
        videoQueue.async { [feed, displayEngine] in
            feed.channel = nil
            feed.assembler = H264StreamReassembler()
            feed.chunksReceived = 0
            feed.framesAssembled = 0
            feed.keyframesAssembled = 0
            displayEngine.flushAndAwaitKeyframe()
        }
    }

    private func recover(_ message: String) {
        guard running, retryTask == nil, !sessionId.isEmpty else { return }
        guard let delay = retries.next() else {
            stopWithError("\(message)。已停止自动重连，请检查两台手机的网络和安卓待机状态。", notify: true)
            return
        }
        // Retire old channels before waiting. Never replay a gesture, biometric
        // approval, clipboard or wake when the next connection authenticates.
        closeTransport(sendBye: true)
        state = .connecting("\(message)，\(delay) 秒后重连（\(retries.attempts)/5）")
        retryTask = Task { @MainActor [weak self] in
            do {
                try await Task.sleep(for: .seconds(delay))
                while self?.foreground == false { try await Task.sleep(for: .milliseconds(200)) }
            } catch { return }
            guard let self, self.running, !Task.isCancelled else { return }
            self.retryTask = nil
            self.beginTransport()
        }
    }

    private func checkHealth() {
        guard foreground else { return }
        let waiting = dcAuthenticated && screen.waitingForPicture && screen.screenOn == true &&
            screen.lock != nil && screen.lock != .unknown && !screen.black && !lastPictureWasProtected &&
            lockApproval.phase != .verifying
        let action = health.tick(at: uptime, awaitingVideo: waiting, mayReduce: adaptive && quality.level > 0,
                                 startingEncoder: pictureStage.isStarting)
        handleHealth(action)
    }

    private func handleHealth(_ action: SessionHealth.Action) {
        switch action {
        case .none: break
        case .requestPicture:
            if coordinatedVideo && pictureStage == .waiting {
                sendControlJson(["t": "video_ready"])
            }
            requestVideoReset()
        case .reduceQuality, .restartPicture:
            let level = action == .reduceQuality ? quality.lowerForStartup(at: uptime) ?? quality.level : quality.level
            repairingPicture = true
            changeVideo(to: level, message: "正在恢复画面", restart: true)
        case .pictureUnavailable:
            repairingPicture = false
            pictureIssue = friendlyPictureIssue(fallback: pictureStage.failure)
            diagnostics.record("picture_unavailable:\(pictureStage.rawValue)", at: uptime)
        case .retry:
            diagnostics.record("health_retry", at: uptime)
            recover("连接响应超时")
        }
    }

    private func interrupted() {
        guard running else { return }
        if health.interrupted {
            // A second interruption invalidates the first resynchronization reply.
            recoveryProbe = nil
            return
        }
        health.interrupt(at: uptime)
        retries.observe(healthy: false, at: uptime)
        state = .connecting("网络切换中，正在恢复连接…")
        cancelTouches()
        cancelConnectionWake()
        lockApproval.invalidate()
        dismissRequest = nil
        recoveryProbe = nil
        heartbeats.removeAll()
        quality.resetSamples()
        configureMonitor()
    }

    private func checkRecoveredTransport() {
        guard health.interrupted, dcAuthenticated, recoveryProbe == nil else { return }
        let token = Int64.random(in: 100_000_000_000_000...999_999_999_999_999)
        recoveryProbe = token
        sendControlJson(["t": "ping", "ts": token])
    }

    private func finishRecovery(_ packet: [String: Any]) {
        guard let token = recoveryProbe, packet["ts"] as? Int64 == token,
              packet["t"] as? String == "pong", foreground else { return }
        recoveryProbe = nil
        health.authenticated(at: uptime)
        pictureIssue = nil
        pictureStage = .waiting
        repairingPicture = false
        let on = packet["screenOn"] as? Bool
        if let on { telemetry.screenOn = on }
        screen = RemoteScreenStatus()
        let lock = on == nil ? "unknown" : packet["lockState"] as? String ?? "unknown"
        updateLock(lock, screenOn: on)
        configureMonitor()
        displayEngine.flushAndAwaitKeyframe()
        requestVideoReset()
        state = .streaming
        requestDashboard()
    }

    // MARK: - Android lock and local reference image

    var acceptsInput: Bool {
        dcAuthenticated && state == .streaming && foreground && screen.acceptsInput
    }

    func setPrivacy(foreground: Bool, inBackground: Bool = false, reference: Bool) {
        let refChanged = wantsReference != reference
        let fgChanged = self.foreground != foreground
        self.foreground = foreground
        self.inBackground = inBackground
        wantsReference = reference
        let biometricBounce = !inBackground && (lockApproval.phase == .verifying || autoUnlock.inProgress)
        if !foreground {
            cancelTouches()
            if biometricBounce {
                return
            }
            privacySuspended = true
            cancelConnectionWake()
            if fgChanged || refChanged {
                configureMonitor()
            }
            return
        }
        let wasSuspended = privacySuspended
        privacySuspended = false
        guard wasSuspended || refChanged else { return }
        configureMonitor()
        if dcAuthenticated {
            if health.interrupted {
                recoveryProbe = nil
                checkRecoveredTransport()
                return
            }
            displayEngine.flushAndAwaitKeyframe()
            requestVideoReset()
        }
    }

    private func configureMonitor() {
        if screen.screenOn != false { beforePrompt.cancel() }
        let enabled = foreground && dcAuthenticated && !health.interrupted
        let retainReference = wantsReference
        let initiallyBlack = screen.black || lastPictureWasProtected
        let id = UUID()
        monitorID = id
        loggedFirstFrame = false
        reference = nil
        cancelTouches()
        screen.awaitPicture()
        videoQueue.async { [weak self, feed] in
            feed.awaitingFrame = true
            feed.monitor?.reset()
            feed.monitor = nil
            guard enabled else { return }
            let monitor = RemoteFrameMonitor(retainReference: retainReference, initiallyBlack: initiallyBlack)
            monitor.onNeedPicture = { [weak self] in
                DispatchQueue.main.async { [weak self] in
                    guard let self, self.monitorID == id, self.dcAuthenticated, self.foreground else { return }
                    self.requestVideoReset()
                }
            }
            monitor.onChange = { [weak self] event in
                // The serial decoder publishes in frame order. Ignore all older sessions.
                DispatchQueue.main.async { [weak self] in
                    guard let self, self.monitorID == id, self.dcAuthenticated, self.foreground else { return }
                    self.receivePicture(event)
                }
            }
            monitor.onStatus = { [weak self] status in
                DispatchQueue.main.async { [weak self] in
                    guard let self, self.monitorID == id else { return }
                    let clean = SessionDiagnostics.sanitizeToken(status)
                    if self.diagnostics.monitorStatus != clean {
                        self.diagnostics.monitorStatus = clean
                        if clean != "ok" {
                            self.diagnostics.record("monitor_\(clean)", at: self.uptime)
                        }
                    }
                }
            }
            feed.monitor = monitor
        }
    }

    private func didRenderPrimaryFrame(isKeyFrame: Bool, width: Int, height: Int) {
        guard dcAuthenticated, state == .streaming else { return }
        diagnostics.framesRendered += 1
        diagnostics.displayStatus = "rendering"
        if screen.waitingForPicture {
            if !loggedFirstFrame {
                loggedFirstFrame = true
                diagnostics.record("first_frame \(width)x\(height)\(isKeyFrame ? " idr" : "")", at: uptime)
            }
            if !screen.black && !lastPictureWasProtected {
                receivedPicture()
                reference = nil
                screen.decodedPicture(black: false)
                finishTrustedSwipeIfReady()
            }
        }
    }

    func refreshDiagnostics() {
        diagnostics.route = telemetry.route
        diagnostics.lockState = screen.lock?.rawValue ?? "legacy"
        diagnostics.screenOn = screen.screenOn
        diagnostics.waitingForPicture = screen.waitingForPicture
        diagnostics.black = screen.black
        diagnostics.lockCheckEnabled = checkAndroidLock
        if dcAuthenticated {
            diagnostics.autoUnlockHostReady = autoUnlock.hostReady
        }
        videoQueue.async { [weak self, feed] in
            let chunks = feed.chunksReceived
            let assembled = feed.framesAssembled
            let idrs = feed.keyframesAssembled
            DispatchQueue.main.async { [weak self] in
                guard let self else { return }
                self.diagnostics.chunksReceived = chunks
                self.diagnostics.framesAssembled = assembled
                self.diagnostics.keyframesAssembled = idrs
            }
        }
    }

    func formattedDiagnosticsSummary() -> String {
        var snapshot = diagnostics
        snapshot.route = telemetry.route
        snapshot.lockState = screen.lock?.rawValue ?? "legacy"
        snapshot.screenOn = screen.screenOn
        snapshot.waitingForPicture = screen.waitingForPicture
        snapshot.black = screen.black
        snapshot.lockCheckEnabled = checkAndroidLock
        if dcAuthenticated {
            snapshot.autoUnlockHostReady = autoUnlock.hostReady
        }
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "2.0.4"
        return snapshot.formattedSummary(appVersion: version)
    }

    private func friendlyPictureIssue(fallback: String) -> String {
        switch diagnostics.hostDetail {
        case "adb_not_connected", "activation_required":
            return "安卓无线调试未连接，请确认无线调试已开启并保持配对。"
        case "adb_open_timeout", "socket_timeout":
            return "安卓无线调试通道响应超时（\(diagnostics.hostDetail)），请点重新启动画面或重开无线调试。"
        case "jar_probe_failed", "jar_verify_failed":
            return "安卓投屏组件校验失败（\(diagnostics.hostDetail)），请点重新启动画面。"
        case "permission_denied":
            return "安卓系统拒绝投屏权限（permission_denied），请确认已开启「USB 调试（安全设置）」。"
        case "encoder_error", "display_error":
            return "安卓编码器初始化失败（\(diagnostics.hostDetail)），可降低画质后重试。"
        case "first_frame_timeout":
            return "安卓已启动投屏但超时未出首帧（first_frame_timeout），请尝试亮屏或重试。"
        case "scrcpy_exited":
            return "安卓投屏进程提前退出（scrcpy_exited），请点重新启动画面或查看连接诊断。"
        default:
            return fallback
        }
    }

    private func receivedPicture() {
        health.pictureReceived(at: uptime)
        if pictureIssue != nil { pictureIssue = nil }
        if repairingPicture { repairingPicture = false }
        if pictureStage != .waiting { pictureStage = .waiting }
    }

    private func receivePicture(_ event: RemoteFrameMonitor.Window.Change) {
        switch event {
        case .black(let sample):
            // Only mark protected-app persistence when unlocked; lockscreen PIN black frames
            // must never trap subsequent live frames behind waitingForPicture.
            if screen.lock == nil || screen.lock == .open {
                lastPictureWasProtected = true
            }
            receivedPicture()
            if screen.screenOn != false { beforePrompt.cancel() }
            cancelTouches()
            screen.decodedPicture(black: true)
            reference = wantsReference ? sample.map { ReadOnlyPicture(image: $0.thumbnail, date: $0.date) } : nil
        case .live:
            lastPictureWasProtected = false
            receivedPicture()
            reference = nil
            screen.decodedPicture(black: false)
            finishTrustedSwipeIfReady()
        case .interrupted:
            if screen.screenOn != false { beforePrompt.cancel() }
            cancelTouches()
            reference = nil
            screen.awaitPicture()
        case .expired:
            reference = nil
        case .recovering:
            break
        }
    }

    private func updateLock(_ value: String?, screenOn: Bool?, autoUnlockReady: Bool? = nil) {
        let old = screen.lock
        let previousReady = autoUnlock.hostReady
        autoUnlock.updateHostReady(autoUnlockReady)
        if let autoUnlockReady {
            diagnostics.autoUnlockHostReady = autoUnlockReady
        }
        let allowedInput = screen.acceptsInput
        let previousOn = screen.screenOn
        let refresh = screen.updateLock(value, screenOn: screenOn)
        if screen.lock == .open {
            autoUnlock.clearOnOpen()
            if !screen.black { lastPictureWasProtected = false }
        }
        if ConnectionWake.invalidatesApproval(from: old, to: screen.lock,
                                             previousOn: previousOn, screenOn: screenOn) {
            cancelConnectionWake()
            lockApproval.invalidate()
            dismissRequest = nil
        }
        if refresh {
            health.resetPicture()
            pictureStage = .waiting
            pictureIssue = nil
            repairingPicture = false
            configureMonitor()
            displayEngine.flushAndAwaitKeyframe()
            requestVideoReset()
        }
        // Never reuse an in-flight screen-off check after the display wakes up.
        // A new ID makes SwiftUI restart even when video arrives in the same render pass.
        let powerConfirmed = previousOn != screenOn && screenOn != nil
        let locked = screen.lock == .authenticationRequired || screen.lock == .showing
        if (powerConfirmed || old != screen.lock), locked, lockApproval.phase == .ready {
            beforePrompt.cancel()
            lockApproval.invalidate()
        }
        let eligibilityChanged = previousReady != autoUnlock.hostReady
        guard old != screen.lock || (powerConfirmed && locked) || (eligibilityChanged && locked) else {
            if allowedInput && !screen.acceptsInput { cancelTouches() }
            if value == "showing" { finishTrustedSwipeIfReady() }
            return
        }
        let offerBiometric = checkAndroidLock && screenOn != nil && autoUnlock.shouldOfferFaceId(lock: screen.lock)
        lockApproval.observe(screen.lock, enabled: offerBiometric)
        cancelTouches()
        dismissRequest = nil
        if screen.lock == .open { lockNotice = nil }
        finishTrustedSwipeIfReady()
    }

    func dismissUnlockBanner() {
        autoUnlock.dismissBanner()
        if !autoUnlock.inProgress { lockNotice = nil }
    }

    private func finishTrustedSwipeIfReady() {
        guard foreground, dcAuthenticated, state == .streaming, dismissRequest == nil else { return }
        let deferred = connectionWake.consumeVisibleSwipe(to: screen, at: ProcessInfo.processInfo.systemUptime)
        guard deferred || (!connectionWake.pending && lockApproval.consumeTrustedSwipe(to: screen)) else { return }
        submitDismissal(UUID().uuidString.lowercased())
    }

    /// Briefly check only the lock state, without asking for the whole dashboard.
    /// No wake, dismissal, key or touch is retried by this timer.
    private func followLockTransition() {
        lockRefresh?.cancel()
        lockRefresh = Task { @MainActor [weak self] in
            for _ in 0..<15 {
                do { try await Task.sleep(for: .milliseconds(400)) } catch { return }
                guard let self, self.foreground, self.dcAuthenticated, self.state == .streaming,
                      self.screen.lock == .authenticationRequired || self.screen.lock == .showing
                else { return }
                let time = Int64(Date().timeIntervalSince1970 * 1000)
                self.sendControlJson(["t": "ping", "ts": time])
            }
        }
    }

    var canVerifyCurrentLock: Bool {
        autoUnlock.shouldOfferFaceId(lock: screen.lock) ? screen.canAutoUnlock : screen.canCheckLock
    }

    var canOfferManualFaceIdUnlock: Bool {
        checkAndroidLock && state == .streaming && dcAuthenticated &&
            autoUnlock.shouldOfferFaceId(lock: screen.lock) && screen.canAutoUnlock &&
            lockApproval.phase != .verifying && lockApproval.phase != .ready
    }

    /// Triggered by authenticated Android lock state, independently of any dialog.
    func verifyLock(_ challenge: UUID, retry: Bool) async {
        let useAutoUnlock = autoUnlock.shouldOfferFaceId(lock: screen.lock)
        let canVerify = useAutoUnlock ? screen.canAutoUnlock : screen.canCheckLock
        guard checkAndroidLock, foreground, state == .streaming, dcAuthenticated,
              canVerify, lockApproval.id == challenge, !Task.isCancelled, !beforePrompt.isPending,
              lockApproval.phase == .ready || (retry && lockApproval.phase == .cancelled),
              !connectionWake.wakeSent, !connectionWake.pending else { return }
        let initialPower = screen.screenOn
        let initialLock = screen.lock
        // Ignore the brief keyguard transition seen as a device finishes unlocking.
        if !retry && initialPower == true {
            do { try await Task.sleep(for: .milliseconds(300)) } catch { return }
        }
        let stillEligible = useAutoUnlock ? screen.canAutoUnlock : screen.canCheckLock
        guard foreground, dcAuthenticated, state == .streaming, stillEligible,
              lockApproval.id == challenge, screen.lock == initialLock, screen.screenOn == initialPower,
              !Task.isCancelled else { return }
        let confirmed = await beforePrompt.confirm(
            screen,
            requireVisiblePicture: !useAutoUnlock
        ) { [weak self] token in
            self?.sendControlJson(["t": "ping", "ts": token])
        }
        let postConfirmEligible = useAutoUnlock ? screen.canAutoUnlock : screen.canCheckLock
        guard !Task.isCancelled, foreground, state == .streaming, dcAuthenticated,
              checkAndroidLock, lockApproval.id == challenge, postConfirmEligible,
              screen.screenOn == initialPower, screen.lock == initialLock,
              !connectionWake.wakeSent, !connectionWake.pending
        else {
            diagnostics.record("verify_confirm_abort", at: uptime)
            return
        }
        guard confirmed else {
            lockApproval.confirmationTimedOut(id: challenge)
            diagnostics.lastUnlockStatus = "confirm_timeout"
            diagnostics.record("verify_confirm_fail", at: uptime)
            lockNotice = "未确认安卓锁屏状态。可轻点下方重试。"
            return
        }
        guard lockApproval.begin(id: challenge, foreground: foreground, retry: retry) else { return }
        lockNotice = nil
        let reason = autoUnlock.shouldOfferFaceId(lock: screen.lock)
            ? "验证\(ControlAccess.name)以解锁 \(device.name)"
            : (screen.screenOn == false ? "验证身份以唤醒 \(device.name)" : "验证身份以请求收起 \(device.name) 的锁屏")
        diagnostics.lastUnlockStatus = "faceid_prompt"
        diagnostics.record("faceid_prompt", at: uptime)
        let authResult = await ControlAccess.verifyDetailed(reason: reason)
        if !authResult.accepted {
            let code = SessionDiagnostics.sanitizeToken(authResult.errorCode ?? "cancelled")
            diagnostics.lastUnlockStatus = "faceid_\(code)"
            diagnostics.record("faceid_fail:\(code)", at: uptime)
            _ = lockApproval.finish(id: challenge, verified: false)
            return
        }
        diagnostics.record("faceid_ok", at: uptime)
        // Briefly let the Face ID overlay finish animating back to active without aborting if it takes slightly longer.
        for _ in 0..<30 {
            if foreground || inBackground || Task.isCancelled { break }
            try? await Task.sleep(for: .milliseconds(50))
        }
        let abortReason: String?
        if inBackground {
            abortReason = "background"
        } else if Task.isCancelled {
            abortReason = "cancelled"
        } else if state != .streaming {
            abortReason = "not_streaming"
        } else if !dcAuthenticated {
            abortReason = "not_auth"
        } else if screen.lock != .authenticationRequired && screen.lock != .showing {
            abortReason = "lock_\(screen.lock?.rawValue ?? "nil")"
        } else {
            abortReason = nil
        }
        let valid = abortReason == nil
        guard lockApproval.finish(id: challenge, verified: valid) else {
            let tag = abortReason ?? "approval_finish"
            diagnostics.lastUnlockStatus = "abort_\(tag)"
            diagnostics.record("verify_abort:\(tag)", at: uptime)
            return
        }

        if autoUnlock.shouldOfferFaceId(lock: screen.lock) {
            dispatchAutoUnlock()
            return
        }

        // Fallback for older hosts that do not support local encrypted auto-unlock.
        guard connectionWake.authorize(at: ProcessInfo.processInfo.systemUptime) else { return }
        // Use a separate token range. A telemetry packet from the same millisecond
        // must not approve an action after the system prompt.
        let timestamp = Int64.random(in: 10_000_000_000_000...99_999_999_999_999)
        lockProbe = timestamp
        lockNotice = "iPhone 已验证，正在确认安卓锁屏状态…"
        sendControlJson(["t": "ping", "ts": timestamp])
        followLockTransition()
        Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(5))
            guard let self, self.lockProbe == timestamp else { return }
            self.cancelConnectionWake()
            self.lockNotice = "未收到锁屏确认，请检查安卓手机。"
        }
    }

    /// Explicit user tap to retry or start Face ID unlock while Android remains locked.
    func triggerManualFaceIdUnlock() async {
        if let id = lockApproval.id, lockApproval.phase == .cancelled {
            await verifyLock(id, retry: true)
            return
        }
        guard canOfferManualFaceIdUnlock, !beforePrompt.isPending else { return }
        let initialPower = screen.screenOn
        let initialLock = screen.lock
        let confirmed = await beforePrompt.confirm(
            screen,
            requireVisiblePicture: false
        ) { [weak self] token in
            self?.sendControlJson(["t": "ping", "ts": token])
        }
        guard confirmed, !Task.isCancelled, !inBackground, state == .streaming, dcAuthenticated,
              screen.lock == initialLock, screen.screenOn == initialPower,
              autoUnlock.shouldOfferFaceId(lock: screen.lock) else {
            diagnostics.lastUnlockStatus = "manual_confirm_fail"
            diagnostics.record("manual_confirm_fail", at: uptime)
            lockNotice = "未确认安卓锁屏状态，请稍后重试。"
            return
        }
        diagnostics.lastUnlockStatus = "faceid_prompt"
        diagnostics.record("faceid_prompt_manual", at: uptime)
        let authResult = await ControlAccess.verifyDetailed(reason: "验证\(ControlAccess.name)以解锁 \(device.name)")
        guard authResult.accepted else {
            let code = SessionDiagnostics.sanitizeToken(authResult.errorCode ?? "cancelled")
            diagnostics.lastUnlockStatus = "faceid_\(code)"
            diagnostics.record("faceid_fail:\(code)", at: uptime)
            return
        }
        diagnostics.record("faceid_ok", at: uptime)
        for _ in 0..<30 {
            if foreground || inBackground || Task.isCancelled { break }
            try? await Task.sleep(for: .milliseconds(50))
        }
        guard !inBackground, !Task.isCancelled, state == .streaming, dcAuthenticated,
              autoUnlock.shouldOfferFaceId(lock: screen.lock) else {
            diagnostics.lastUnlockStatus = "abort_manual"
            diagnostics.record("verify_abort:manual", at: uptime)
            return
        }
        dispatchAutoUnlock()
    }

    private func dispatchAutoUnlock() {
        let reqId = UUID().uuidString.lowercased()
        guard autoUnlock.beginRequest(id: reqId) else {
            diagnostics.record("unlock_begin_rejected", at: uptime)
            return
        }
        lockNotice = "\(ControlAccess.name)已通过，正在解锁 \(device.name)…"
        diagnostics.lastUnlockStatus = "sending"
        diagnostics.record("unlock_send", at: uptime)
        let sent = sendControlJson(["t": "unlock_device", "request": reqId])
        if !sent {
            diagnostics.lastUnlockStatus = "dc_not_open"
            diagnostics.record("unlock_dc_closed", at: uptime)
            _ = autoUnlock.handleResult(request: reqId, status: "failed")
            lockNotice = autoUnlock.banner?.message
            return
        }
        followLockTransition()
        Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(16))
            guard let self, self.autoUnlock.activeRequestId == reqId else { return }
            self.diagnostics.lastUnlockStatus = "timeout"
            self.diagnostics.record("unlock_timeout", at: self.uptime)
            _ = self.autoUnlock.handleResult(request: reqId, status: "timeout")
            self.lockNotice = self.autoUnlock.banner?.message
        }
    }

    private func handleConnectionWake(_ packet: [String: Any], response: String? = nil) {
        guard connectionWake.pending else { return }
        guard foreground, dcAuthenticated, state == .streaming, dismissRequest == nil else {
            cancelConnectionWake()
            return
        }
        let on = packet["screenOn"] as? Bool
        let lock = (packet["lockState"] as? String).flatMap(RemoteScreenStatus.Lock.init(rawValue:))
        let action = connectionWake.advance(lock: lock, screenOn: on, black: screen.black,
                                            at: ProcessInfo.processInfo.systemUptime, response: response,
                                            waitingForPicture: screen.waitingForPicture)
        switch action {
        case .wake(let request):
            let id = request.uuidString.lowercased()
            waking = true
            lockNotice = "iPhone 已验证，正在唤醒安卓手机…"
            sendControlJson(["t": "wake_keyguard", "request": id])
            Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: 8_000_000_000)
                guard let self, self.connectionWake.matches(id) else { return }
                self.cancelConnectionWake()
                self.lockNotice = "还没有收到亮屏确认，可手动唤醒。"
            }
        case .dismiss:
            waking = false
            guard screen.canRequestDismissal else { return }
            submitDismissal(UUID().uuidString.lowercased())
        case nil:
            waking = false
            if on == false, lock == .showing || lock == .authenticationRequired {
                lockNotice = "未确认亮屏，可手动唤醒。"
            } else if on == true, lock == .authenticationRequired {
                lockNotice = "iPhone 已验证。安卓已亮屏，仍需本机解锁。"
            } else if response != nil {
                lockNotice = nil
            }
        }
    }

    private func cancelConnectionWake() {
        beforePrompt.cancel()
        lockRefresh?.cancel()
        lockRefresh = nil
        if lockApproval.phase == .verified { lockApproval.invalidate() }
        if waking || lockProbe != nil { lockNotice = nil }
        lockProbe = nil
        waking = false
        connectionWake.cancel()
    }

    func requestDismissal() async {
        guard foreground, state == .streaming, dcAuthenticated, !waking, !lockApproval.dismissalSent,
              screen.canRequestDismissal, dismissRequest == nil, lockApproval.phase == .idle,
              !connectionWake.pending else { return }
        cancelConnectionWake()
        let id = UUID().uuidString.lowercased()
        dismissRequest = id
        lockNotice = "请在 iPhone 上验证身份"
        let verified = await ControlAccess.verify(reason: "确认向安卓系统申请收起锁屏")
        // The Face ID sheet can transiently interrupt the video monitor.
        if verified {
            for _ in 0..<40 {
                guard dismissRequest == id, !Task.isCancelled else { break }
                if foreground && !screen.waitingForPicture { break }
                try? await Task.sleep(for: .milliseconds(50))
            }
        }
        guard dismissRequest == id else { return }
        guard verified, !Task.isCancelled, foreground, dcAuthenticated, screen.canRequestDismissal else {
            dismissRequest = nil
            lockNotice = "验证未完成或锁屏状态已改变，未发送申请。"
            return
        }
        submitDismissal(id)
    }

    private func submitDismissal(_ id: String) {
        guard foreground, dcAuthenticated, state == .streaming, lockApproval.claimDismissal(to: screen) else {
            dismissRequest = nil
            return
        }
        followLockTransition()
        dismissRequest = id
        lockNotice = "iPhone 已验证，正在等待安卓确认"
        sendControlJson(["t": "dismiss_keyguard", "request": id])
        Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 7_000_000_000)
            guard let self, self.dismissRequest == id else { return }
            self.dismissRequest = nil
            self.lockNotice = "尚未收到解锁确认，请检查安卓手机。"
        }
    }

    private func cancelTouches() {
        if let dc = controlChannel, dc.readyState == .open {
            for (id, point) in touches {
                let data = ControlFrameEncoder.encodeTouch(action: .cancel, pointerId: id,
                    xNormalized: point.0, yNormalized: point.1)
                dc.sendData(RTCDataBuffer(data: data, isBinary: true))
            }
        }
        touches.removeAll()
    }

    // MARK: - Controls

    func sendTouch(action: TouchAction, pointerId: Int32, xNorm: Double, yNorm: Double) {
        guard acceptsInput, let dc = controlChannel, dc.readyState == .open else { return }
        guard action == .down || touches[pointerId] != nil else { return }
        if action == .up || action == .cancel { touches[pointerId] = nil }
        else { touches[pointerId] = (xNorm, yNorm) }
        let bytes = ControlFrameEncoder.encodeTouch(
            action: action,
            pointerId: pointerId,
            xNormalized: xNorm,
            yNormalized: yNorm
        )
        dc.sendData(RTCDataBuffer(data: bytes, isBinary: true))
    }

    func sendKey(_ key: AndroidKeycode) {
        guard acceptsInput else { return }
        sendControlJson(["t": "key", "keycode": key.rawValue, "action": "tap"])
    }

    func sendText(_ text: String, forcePaste: Bool = false) {
        guard acceptsInput else { return }
        guard !text.isEmpty else { return }
        sendControlJson([
            "t": "text",
            "value": text,
            "mode": forcePaste ? "paste" : "auto"
        ])
    }

    func sendClipboard(_ text: String, paste: Bool) {
        guard acceptsInput else { return }
        guard !text.isEmpty else { return }
        sendControlJson([
            "t": "clip_set",
            "text": text,
            "paste": paste
        ])
        showToast(paste ? "已粘贴到手机" : "已同步到手机剪贴板")
    }

    var isRemoteAsleep: Bool {
        screen.screenOn == false || !telemetry.screenOn
    }

    func toggleSmartScreenPower() {
        if isRemoteAsleep {
            wakeDevice()
        } else {
            togglePhysicalScreenPower()
        }
    }

    func wakeDevice() {
        cancelConnectionWake()
        physicalScreenOff = false
        sendControlJson(["t": "wake"])
        showToast("已发送亮屏唤醒")
    }

    func togglePhysicalScreenPower() {
        guard acceptsInput else { return }
        physicalScreenOff.toggle()
        sendControlJson(["t": "display_power", "on": !physicalScreenOff])
        showToast(physicalScreenOff ? "已开启息屏控机（被控端屏幕熄灭）" : "已点亮被控端屏幕")
    }

    func notifyToast(_ message: String) {
        showToast(message)
    }

    func rotateDevice() {
        guard acceptsInput else { return }
        sendControlJson(["t": "rotate"])
    }

    func refreshVideo() {
        guard dcAuthenticated, foreground, state == .streaming else { return }
        if pictureIssue != nil && screen.screenOn == true {
            health.resetPicture()
            pictureIssue = nil
            repairingPicture = true
            changeVideo(to: quality.level, message: "正在重新启动画面", restart: true)
            return
        }
        configureMonitor()
        displayEngine.flushAndAwaitKeyframe()
        requestVideoReset()
    }

    private func requestVideoReset() {
        sendControlJson(["t": "reset_video"])
    }

    func applyQuality(_ preset: VideoQualityPreset) {
        guard acceptsInput, let index = VideoQualityPreset.presets.firstIndex(of: preset) else { return }
        quality = AdaptiveQuality(ceiling: index)
        health.resetPicture()
        changeVideo(to: index, message: "已切换画质")
    }

    func setAdaptive(_ enabled: Bool) {
        adaptive = enabled
        quality.resetSamples()
        if !enabled && quality.level != quality.ceiling && acceptsInput {
            applyQuality(VideoQualityPreset.presets[quality.ceiling])
        }
    }

    private func changeVideo(to level: Int, message: String, restart: Bool = false) {
        guard state == .streaming, dcAuthenticated, foreground,
              VideoQualityPreset.presets.indices.contains(level) else { return }
        let preset = VideoQualityPreset.presets[level]
        configureMonitor()
        displayEngine.flushAndAwaitKeyframe()
        selectedQuality = preset
        pictureStage = .waiting
        sendControlJson([
            "t": "video_config",
            "restart": restart,
            "maxSize": preset.maxSize,
            "bitrate": preset.bitrate,
            "maxFps": preset.maxFps
        ])
        showToast("\(message) · \(preset.label)")
    }

    private func observeTelemetry(_ packet: [String: Any], token: Int64) {
        guard let start = heartbeats.removeValue(forKey: token) else { return }
        let now = uptime
        let elapsed = now - start
        guard (0..<12).contains(elapsed) else { return }
        health.replied(at: now)
        telemetry.rttMs = Int(elapsed * 1000)
        let stable = !screen.waitingForPicture || screen.screenOn == false
        retries.observe(healthy: stable, at: now)
        signalRetries.observe(healthy: signalOnline, at: now)
        measureRoute()
        guard acceptsInput, adaptive, let dropped = packet["dropped"] as? Int else {
            quality.resetSamples()
            return
        }
        let previous = quality.level
        if let level = quality.observe(rtt: telemetry.rttMs, dropped: dropped, at: now) {
            changeVideo(to: level, message: level < previous ? "网络拥堵，已降低画质" : "网络恢复，已提升画质")
        }
    }

    private func measureRoute() {
        guard let pc = peerConnection else { return }
        pc.statistics { [weak self, weak pc] report in
            let entries = report.statistics
            let pairID = entries.values.first(where: { $0.type == "transport" })?
                .values["selectedCandidatePairId"] as? String
            let pair = pairID.flatMap { entries[$0] } ?? entries.values.first(where: {
                $0.type == "candidate-pair" && ($0.values["nominated"] as? NSNumber)?.boolValue == true &&
                    $0.values["state"] as? String == "succeeded"
            })
            func kind(_ key: String) -> String? {
                guard let id = pair?.values[key] as? String else { return nil }
                return entries[id]?.values["candidateType"] as? String
            }
            let path = ConnectionPath(local: kind("localCandidateId"), remote: kind("remoteCandidateId"))
            Task { @MainActor in
                guard let self, let pc, self.peerConnection === pc else { return }
                self.telemetry.route = path
                self.diagnostics.route = path
            }
        }
    }

    func clearAllNotifications() {
        notifications.removeAll()
        DashboardStore.shared.clearNotifications(for: device.id)
        _ = sendControlJson(["t": "clear_notifications"])
        showToast("已清除全部通知")
    }

    @discardableResult
    private func sendControlJson(_ dict: [String: Any]) -> Bool {
        guard let dc = controlChannel, dc.readyState == .open,
              let data = ControlFrameEncoder.encodeJson(dict) else { return false }
        return dc.sendData(RTCDataBuffer(data: data, isBinary: true))
    }

    private func showToast(_ message: String) {
        toastBanner = message
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 2_500_000_000)
            if self.toastBanner == message {
                self.toastBanner = nil
            }
        }
    }

    // MARK: - WebRTC Offer Flow

    private func beginWebRtcNegotiation() {
        guard let sig = signaling, !negotiating, sessionRequested else { return }
        negotiating = true
        health.negotiating(at: uptime)
        state = .connecting("正在建立加密通道…")

        Task { @MainActor in
            let ice = await sig.fetchIceServers()
            guard self.signaling === sig else { return }

            let config = RTCConfiguration()
            config.iceServers = ice.servers
            config.sdpSemantics = .unifiedPlan
            config.continualGatheringPolicy = .gatherContinually

            let constraints = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
            guard let pc = self.factory.peerConnection(with: config, constraints: constraints, delegate: self) else {
                self.recover("无法建立视频连接")
                return
            }
            self.peerConnection = pc

            let dcCfg = RTCDataChannelConfiguration()
            dcCfg.isOrdered = true

            if let vdc = pc.dataChannel(forLabel: "video", configuration: dcCfg) {
                vdc.delegate = self
                self.videoChannel = vdc
            }
            if let cdc = pc.dataChannel(forLabel: "control", configuration: dcCfg) {
                cdc.delegate = self
                self.controlChannel = cdc
            }

            guard self.videoChannel != nil, self.controlChannel != nil else {
                self.recover("通道创建失败")
                return
            }
            pc.offer(for: constraints) { [weak self, weak pc] sdp, error in
                Task { @MainActor in
                    guard let self, let pc, self.peerConnection === pc else { return }
                    guard error == nil, let sdp else {
                        self.recover("连接协商失败")
                        return
                    }
                    pc.setLocalDescription(sdp) { [weak self, weak pc] error in
                        Task { @MainActor in
                            guard let self, let pc, self.peerConnection === pc else { return }
                            guard error == nil else {
                                self.recover("本机协商失败")
                                return
                            }
                            self.signaling?.sendEncryptedSignal(
                                sessionId: self.sessionId,
                                payload: ["kind": "offer", "sdp": sdp.sdp]
                            )
                        }
                    }
                }
            }
        }
    }

    private func requestDashboard() {
        guard dcAuthenticated else { return }
        sendControlJson(["t": "dashboard_request", "knownClock": DashboardStore.shared.knownClock(for: device.id)])
    }

    private func startTelemetryPing() {
        telemetryTimer?.invalidate()
        let id = sessionId
        let timer = Timer(timeInterval: 3.0, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self, self.sessionId == id, self.dcAuthenticated, self.foreground,
                      !self.health.interrupted else { return }
                let token = Int64(Date().timeIntervalSince1970 * 1000)
                let now = self.uptime
                self.heartbeats = self.heartbeats.filter { now - $0.value < 12 }
                self.heartbeats[token] = now
                self.sendControlJson(["t": "ping", "ts": token])
                self.requestDashboard()
            }
        }
        RunLoop.main.add(timer, forMode: .common)
        telemetryTimer = timer
    }

    private func handleControlMessage(_ data: Data) {
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = obj["t"] as? String else { return }

        guard dcAuthenticated || type == "auth_challenge" || type == "auth_ok" else { return }
        if health.interrupted && dcAuthenticated {
            finishRecovery(obj)
            return
        }
        switch type {
        case "auth_challenge":
            guard !dcAuthenticated else { return }
            guard let hostNonce = obj["nonce"] as? String,
                  let keys else { return }
            let clientNonce = PairCrypto.randomHex(16)
            pendingHostNonce = hostNonce
            pendingClientNonce = clientNonce
            let mac = PairCrypto.computeDcAuthMac(
                dcAuthKey: keys.dcAuthKey,
                firstNonce: hostNonce,
                secondNonce: clientNonce
            )
            sendControlJson([
                "t": "auth_response",
                "videoReady": true,
                "nonce": clientNonce,
                "mac": mac
            ])

        case "auth_ok":
            guard let serverMac = obj["mac"] as? String, let keys else { return }
            let expected = PairCrypto.computeDcAuthMac(
                dcAuthKey: keys.dcAuthKey,
                firstNonce: pendingClientNonce,
                secondNonce: pendingHostNonce
            )
            guard PairCrypto.constantTimeEquals(Data(serverMac.utf8), Data(expected.utf8)) else {
                disconnect(sendBye: true)
                state = .error("端到端密钥校验失败")
                return
            }
            guard !dcAuthenticated, !pendingClientNonce.isEmpty else { return }
            dcAuthenticated = true
            coordinatedVideo = obj["videoReady"] as? Bool == true
            hostSupportsSleep = obj["sleepSupported"] as? Bool == true
            health.authenticated(at: uptime)
            let hostAutoUnlockReady = obj["autoUnlockReady"] as? Bool
            diagnostics.autoUnlockHostReady = hostAutoUnlockReady
            diagnostics.lockCheckEnabled = checkAndroidLock
            updateLock(obj["lockState"] as? String,
                       screenOn: obj["screenOn"] as? Bool,
                       autoUnlockReady: hostAutoUnlockReady)
            diagnostics.record(
                "auth_ok lock=\(SessionDiagnostics.sanitizeToken(obj["lockState"] as? String)) on=\(obj["screenOn"] as? Bool ?? false) rdy=\(autoUnlock.hostReady) chk=\(checkAndroidLock)",
                at: uptime
            )
            videoQueue.async { [feed, videoChannel] in feed.channel = videoChannel }
            configureMonitor()
            if let w = obj["width"] as? Int, let h = obj["height"] as? Int, w > 0, h > 0 {
                videoWidth = w
                videoHeight = h
            }
            state = .streaming
            if let on = obj["screenOn"] as? Bool {
                telemetry.screenOn = on
                if !on { physicalScreenOff = false }
            }
            if let off = obj["physicalScreenOff"] as? Bool {
                physicalScreenOff = off
            }
            if coordinatedVideo {
                // Queue the channel and decoder first. Callbacks on the video
                // channel can race ahead of auth_ok on the control channel.
                let id = sessionId
                videoQueue.async { [weak self] in
                    DispatchQueue.main.async { [weak self] in
                        guard let self, self.sessionId == id, self.dcAuthenticated else { return }
                        self.diagnostics.record("video_ready", at: self.uptime)
                        self.sendControlJson(["t": "video_ready"])
                    }
                }
            } else {
                requestVideoReset()
            }
            requestDashboard()
            startTelemetryPing()

        case "video_stage":
            let backend = SessionDiagnostics.sanitizeToken(obj["backend"] as? String)
            if !backend.isEmpty { diagnostics.backend = backend }
            if let raw = obj["stage"] as? String {
                let cleanStage = SessionDiagnostics.sanitizeToken(raw)
                if !cleanStage.isEmpty && diagnostics.hostStage != cleanStage {
                    diagnostics.hostStage = cleanStage
                    diagnostics.record("stage:\(cleanStage)", at: uptime)
                }
            }
            guard coordinatedVideo, screen.waitingForPicture, pictureIssue == nil,
                  let identifier = obj["stage"] as? String,
                  let stage = PictureStage(rawValue: identifier),
                  stage != .decoding, stage != .waiting else { return }
            if stage != .sending || pictureStage != .decoding { pictureStage = stage }

        case "dashboard":
            guard dcAuthenticated else { return }
            DashboardStore.shared.receive(data, for: device.id)

        case "lock_status":
            if let on = obj["screenOn"] as? Bool {
                telemetry.screenOn = on
                if !on { physicalScreenOff = false }
            }
            if let off = obj["physicalScreenOff"] as? Bool {
                physicalScreenOff = off
            }
            updateLock(obj["lockState"] as? String,
                       screenOn: obj["screenOn"] as? Bool,
                       autoUnlockReady: obj["autoUnlockReady"] as? Bool)

        case "unlock_result":
            guard let reqId = obj["request"] as? String else { return }
            let status = SessionDiagnostics.sanitizeToken(obj["status"] as? String)
            let detail = SessionDiagnostics.sanitizeToken(obj["detail"] as? String)
            let on = obj["screenOn"] as? Bool
            if let on {
                telemetry.screenOn = on
                if !on { physicalScreenOff = false }
            }
            if let off = obj["physicalScreenOff"] as? Bool {
                physicalScreenOff = off
            }
            let combined = detail.isEmpty ? status : "\(status):\(detail)"
            diagnostics.lastUnlockStatus = combined
            diagnostics.record("unlock_\(combined)", at: uptime)
            _ = autoUnlock.handleResult(request: reqId, status: status, detail: detail)
            updateLock(obj["lockState"] as? String,
                       screenOn: on,
                       autoUnlockReady: obj["autoUnlockReady"] as? Bool)
            if status == "unlocked" || status == "already_unlocked" {
                lockNotice = nil
                displayEngine.flushAndAwaitKeyframe()
                requestVideoReset()
            } else {
                lockNotice = autoUnlock.banner?.message
            }

        case "wake_result":
            guard let id = obj["request"] as? String, connectionWake.matches(id) else { return }
            if let on = obj["screenOn"] as? Bool { telemetry.screenOn = on }
            updateLock(obj["lockState"] as? String, screenOn: obj["screenOn"] as? Bool)
            handleConnectionWake(obj, response: id)

        case "dismiss_result":
            guard let id = obj["request"] as? String, id == dismissRequest else { return }
            dismissRequest = nil
            updateLock(obj["lockState"] as? String, screenOn: obj["screenOn"] as? Bool)
            guard screen.lock == .showing else { return }
            switch obj["result"] as? String {
            case "not_visible": lockNotice = "安卓端 PocketLink 不在前台，请在安卓手机上解锁。"
            case "cancelled": lockNotice = "安卓已取消本次申请。"
            default: lockNotice = "安卓尚未确认解锁，请查看手机。"
            }

        case "clip_sync":
            guard acceptsInput else { return }
            if let text = obj["text"] as? String, !text.isEmpty {
                lastRemoteClipboard = text
                if autoCopyRemoteClipboard {
                    UIPasteboard.general.string = text
                    showToast("已同步手机剪贴板")
                } else {
                    showToast("收到手机剪贴板（点顶栏复制）")
                }
            }

        case "notif_history":
            if let rawItems = obj["items"],
               let jsonBytes = try? JSONSerialization.data(withJSONObject: rawItems),
               let decoded = try? JSONDecoder().decode([SyncedNotification].self, from: jsonBytes) {
                notifications = decoded.reversed()
            }

        case "notif_event":
            if let rawItem = obj["item"],
               let jsonBytes = try? JSONSerialization.data(withJSONObject: rawItem),
               let item = try? JSONDecoder().decode(SyncedNotification.self, from: jsonBytes) {
                notifications.insert(item, at: 0)
                if notifications.count > 30 {
                    notifications = Array(notifications.prefix(30))
                }
                showToast("[\(item.app)] \(item.title.isEmpty ? item.text : item.title)")
            }

        case "notif_cleared":
            notifications.removeAll()
            DashboardStore.shared.clearNotifications(for: device.id)

        case "sleep_ack":
            resolveSleepAckWaiter()

        case "pong":
            let sentTs = (obj["ts"] as? NSNumber)?.int64Value ?? 0
            if sentTs < 0 && !beforePrompt.isWaiting(for: sentTs) { return }
            if sentTs >= 10_000_000_000_000 && sentTs != lockProbe { return }
            updateLock(obj["lockState"] as? String,
                       screenOn: obj["screenOn"] as? Bool,
                       autoUnlockReady: obj["autoUnlockReady"] as? Bool)
            if sentTs < 0 {
                beforePrompt.receive(sentTs, screen: screen)
            } else if let expected = lockProbe, sentTs == expected {
                lockProbe = nil
                handleConnectionWake(obj)
            }
            observeTelemetry(obj, token: sentTs)
            telemetry.fps = (obj["fps"] as? Int) ?? telemetry.fps
            telemetry.kbps = (obj["kbps"] as? Int) ?? telemetry.kbps
            telemetry.battery = (obj["battery"] as? Int) ?? telemetry.battery
            telemetry.charging = (obj["charging"] as? Bool) ?? telemetry.charging
            telemetry.screenOn = (obj["screenOn"] as? Bool) ?? telemetry.screenOn
            if !telemetry.screenOn {
                physicalScreenOff = false
            } else if let off = obj["physicalScreenOff"] as? Bool {
                physicalScreenOff = off
            }
            if let sent = obj["framesSent"] as? Int { diagnostics.hostFramesSent = sent }
            if let ksent = obj["keyframesSent"] as? Int { diagnostics.hostKeyframesSent = ksent }
            let pongBackend = SessionDiagnostics.sanitizeToken(obj["backend"] as? String)
            if !pongBackend.isEmpty { diagnostics.backend = pongBackend }

        case "host_error", "video_ended":
            let code = obj["code"] as? String
            let detail = SessionDiagnostics.sanitizeToken(obj["detail"] as? String)
            let errBackend = SessionDiagnostics.sanitizeToken(obj["backend"] as? String)
            if !errBackend.isEmpty { diagnostics.backend = errBackend }
            if !detail.isEmpty { diagnostics.hostDetail = detail }
            diagnostics.record("\(type):\(detail.isEmpty ? (code ?? "ended") : detail)", at: uptime)
            if let pendingUnlock = autoUnlock.activeRequestId {
                let failDetail = detail.isEmpty ? "no_writer" : "no_writer_\(detail)"
                diagnostics.lastUnlockStatus = "failed:\(failDetail)"
                _ = autoUnlock.handleResult(request: pendingUnlock, status: "failed", detail: failDetail)
                lockNotice = autoUnlock.banner?.message
            }
            if code == "video_start_failed" || type == "video_ended" {
                // Never leave input enabled against the last displayed frame.
                if screen.black || lastPictureWasProtected {
                    // Keep the protected view. A manual refresh may restart video
                    // but never permits input without new, visible decoded frames.
                    cancelTouches()
                    pictureIssue = "受保护画面已中断"
                    return
                }
                configureMonitor()
                displayEngine.flushAndAwaitKeyframe()
                guard foreground, screen.lock != nil, screen.lock != .unknown,
                      screen.screenOn == true, lockApproval.phase != .verifying else { return }
                if let raw = obj["stage"] as? String, let stage = PictureStage(rawValue: raw) {
                    pictureStage = stage
                }
                let action = health.videoStopped(at: uptime, mayReduce: adaptive && quality.level > 0)
                handleHealth(action)
            } else {
                stopWithError((obj["message"] as? String) ?? "请检查安卓端远控授权", notify: true)
            }

        default:
            break
        }
    }
}

// MARK: - SignalingClientDelegate

extension WebRtcController: SignalingClientDelegate {
    func signalingDidOpen() {
        guard running else { return }
        signalOnline = true
        diagnostics.record("sig_open", at: uptime)
        if !dcAuthenticated { state = .connecting("信令已连接，正在确认手机状态…") }
    }

    func signalingDidUpdatePeerState(hostOnline: Bool, clientOnline: Bool) {
        guard running, !dcAuthenticated else { return }
        if !hostOnline {
            if sessionRequested || negotiating {
                recover("安卓待机连接已断开")
            } else {
                state = .waitingForHost
                health.waitingForHost()
            }
            return
        }
        guard !sessionRequested else { return }
        sessionRequested = true
        health.negotiating(at: uptime)
        state = .connecting("已找到 \(device.name)，正在请求连接…")
        signaling?.sendSessionRequest(sessionId: sessionId, quality: selectedQuality)
    }

    func signalingDidReceiveSessionReady(sessionId: String, deviceName: String) {
        guard running, self.sessionId == sessionId else { return }
        beginWebRtcNegotiation()
    }

    func signalingDidReceiveDecrypted(sessionId: String, payload: [String: Any]) {
        guard running, sessionId == self.sessionId, let kind = payload["kind"] as? String else { return }
        if kind == "bye" {
            stopWithError("安卓端已结束会话")
            return
        }
        guard let pc = peerConnection else { return }
        switch kind {
        case "answer":
            guard let sdpStr = payload["sdp"] as? String else { return }
            let remote = RTCSessionDescription(type: .answer, sdp: sdpStr)
            pc.setRemoteDescription(remote) { [weak self, weak pc] err in
                Task { @MainActor in
                    guard let self, let pc, self.peerConnection === pc else { return }
                    guard err == nil else {
                        self.recover("安卓端连接协商失败")
                        return
                    }
                    for candidate in self.candidates.activate() { pc.add(candidate) { _ in } }
                }
            }
        case "ice":
            guard let cand = payload["candidate"] as? String, !cand.isEmpty else { return }
            let mid = (payload["sdpMid"] as? String) ?? "0"
            guard let line = Int32(exactly: (payload["sdpMLineIndex"] as? Int) ?? 0) else { return }
            let candidate = RTCIceCandidate(sdp: cand, sdpMLineIndex: line, sdpMid: mid)
            if let ready = candidates.accept(candidate) { pc.add(ready) { _ in } }
        default:
            break
        }
    }

    func signalingDidReceiveError(code: String, message: String) {
        guard running else { return }
        if code == "HOST_OFFLINE" {
            guard !dcAuthenticated else { return }
            if negotiating {
                recover("安卓暂时离线")
                return
            }
            state = .waitingForHost
            health.waitingForHost()
            sessionRequested = false
        } else {
            stopWithError("信令错误（\(code)）\(message)")
        }
    }

    func signalingDidClose(reason: String, retryable: Bool) {
        guard running else { return }
        signalOnline = false
        guard retryable else {
            stopWithError(reason)
            return
        }
        guard dcAuthenticated else {
            recover(retries.attempts >= 5 ? reason : "信令中断")
            return
        }
        // The picture and controls may still be healthy. Rejoin the room without
        // tearing down the peer or creating a fresh lock-approval allowance.
        guard repairTask == nil, let delay = signalRetries.next() else { return }
        let id = sessionId
        repairTask = Task { @MainActor [weak self] in
            do { try await Task.sleep(for: .seconds(delay)) } catch { return }
            guard let self, self.running, self.sessionId == id, self.dcAuthenticated else { return }
            self.repairTask = nil
            self.openSignal()
        }
    }
}

// MARK: - RTCPeerConnectionDelegate & RTCDataChannelDelegate

extension WebRtcController: RTCPeerConnectionDelegate, RTCDataChannelDelegate {
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCSignalingState) {}
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didAdd stream: RTCMediaStream) {}
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didRemove stream: RTCMediaStream) {}
    nonisolated func peerConnectionShouldNegotiate(_ peerConnection: RTCPeerConnection) {}
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceGatheringState) {}
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {}

    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceConnectionState) {
        Task { @MainActor in
            guard self.peerConnection === peerConnection else { return }
            switch newState {
            case .disconnected: self.interrupted()
            case .failed, .closed: self.recover("媒体连接中断")
            case .connected, .completed: self.checkRecoveredTransport()
            default: break
            }
        }
    }

    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        Task { @MainActor in
            guard self.peerConnection === peerConnection else { return }
            self.signaling?.sendEncryptedSignal(
                sessionId: self.sessionId,
                payload: [
                    "kind": "ice",
                    "candidate": candidate.sdp,
                    "sdpMid": candidate.sdpMid ?? "0",
                    "sdpMLineIndex": Int(candidate.sdpMLineIndex)
                ]
            )
        }
    }

    nonisolated func dataChannelDidChangeState(_ dataChannel: RTCDataChannel) {
        Task { @MainActor in
            guard self.controlChannel === dataChannel || self.videoChannel === dataChannel else { return }
            if dataChannel.readyState == .closed { self.recover("远控通道已关闭") }
        }
    }

    nonisolated func dataChannel(_ dataChannel: RTCDataChannel, didReceiveMessageWith buffer: RTCDataBuffer) {
        let label = dataChannel.label
        let rawData = buffer.data
        if label == "video" {
            videoQueue.async { [weak self] in
                guard let self, self.feed.channel === dataChannel else { return }
                self.feed.chunksReceived += 1
                guard let frame = self.feed.assembler.ingestChunk(rawData) else { return }
                if !frame.isConfig {
                    self.feed.framesAssembled += 1
                    if frame.isKeyFrame { self.feed.keyframesAssembled += 1 }
                }
                if self.feed.awaitingFrame, !frame.isConfig {
                    self.feed.awaitingFrame = false
                    let chunks = self.feed.chunksReceived
                    let assembled = self.feed.framesAssembled
                    let idrs = self.feed.keyframesAssembled
                    Task { @MainActor in
                        guard self.videoChannel === dataChannel, self.dcAuthenticated else { return }
                        self.diagnostics.chunksReceived = chunks
                        self.diagnostics.framesAssembled = assembled
                        self.diagnostics.keyframesAssembled = idrs
                        if self.screen.waitingForPicture, self.pictureIssue == nil {
                            self.pictureStage = .decoding
                        }
                    }
                }
                self.displayEngine.enqueue(frame: frame)
                self.feed.monitor?.ingest(frame, sps: self.feed.assembler.latestSps,
                                          pps: self.feed.assembler.latestPps)
                if frame.width > 0 && frame.height > 0 {
                    Task { @MainActor in
                        guard self.videoChannel === dataChannel, self.dcAuthenticated else { return }
                        if self.videoWidth != frame.width || self.videoHeight != frame.height {
                            self.videoWidth = frame.width
                            self.videoHeight = frame.height
                        }
                    }
                }
            }
        } else if label == "control" {
            Task { @MainActor in
                guard self.controlChannel === dataChannel else { return }
                self.handleControlMessage(rawData)
            }
        }
    }
}
