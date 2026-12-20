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
    var turnEnabled: Bool = false
}

private final class AuthenticatedVideoFeed: @unchecked Sendable {
    // Only used on videoQueue, including changes of connection and monitor.
    weak var channel: RTCDataChannel?
    var monitor: RemoteFrameMonitor?
    var assembler = H264StreamReassembler()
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

    private let factory: RTCPeerConnectionFactory
    private var peerConnection: RTCPeerConnection?
    private var videoChannel: RTCDataChannel?
    private var controlChannel: RTCDataChannel?

    @Published private(set) var screen = RemoteScreenStatus()
    @Published private(set) var reference: ReadOnlyPicture?
    @Published private(set) var dismissRequest: String?
    @Published private(set) var lockNotice: String?
    @Published private(set) var waking = false
    @Published private(set) var lockApproval = RemoteLockApproval()
    private var checkAndroidLock = false
    private var lockProbe: Int64?
    private var lockRefresh: Task<Void, Never>?
    private var connectionWake = ConnectionWake()
    private let feed = AuthenticatedVideoFeed()
    private var monitorID = UUID()
    private var wantsReference = false
    private var foreground = false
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
        autoCopyClipboard: Bool = false
    ) {
        _ = Self.initSslOnce
        self.device = device
        self.factory = RTCPeerConnectionFactory()
        super.init()
        self.selectedQuality = initialQuality
        self.autoCopyRemoteClipboard = autoCopyClipboard

        displayEngine.onRequestVideoReset = { [weak self] in
            Task { @MainActor in
                self?.refreshVideo()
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
        if let obs = foregroundObserver {
            NotificationCenter.default.removeObserver(obs)
        }
    }

    func connect(verifiedWake: Bool = false, checkLock: Bool = false) {
        disconnect(sendBye: false)
        checkAndroidLock = checkLock
        if verifiedWake { connectionWake.authorize(at: ProcessInfo.processInfo.systemUptime) }
        do {
            let derived = try device.deriveKeys()
            self.keys = derived
            self.sessionId = UUID().uuidString.lowercased()
            self.sessionRequested = false
            self.state = .connecting("正在连接 Cloudflare 信令服…")

            let sig = SignalingClient(device: device, keys: derived)
            sig.delegate = self
            self.signaling = sig
            sig.connect()
        } catch {
            self.state = .error("密钥解析失败：\(error.localizedDescription)")
        }
    }

    func disconnect(sendBye: Bool = true) {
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
        checkAndroidLock = false
        lockApproval = RemoteLockApproval()
        cancelConnectionWake()
        connectionWake = ConnectionWake()
        dismissRequest = nil
        lockNotice = nil
        toastBanner = nil
        notifications.removeAll()
        lastRemoteClipboard = ""
        configureMonitor()
        videoQueue.async { [feed, displayEngine] in
            feed.channel = nil
            feed.assembler = H264StreamReassembler()
            displayEngine.flushAndAwaitKeyframe()
        }
        state = .idle
    }

    // MARK: - Android lock and local reference image

    var acceptsInput: Bool {
        dcAuthenticated && state == .streaming && foreground && screen.acceptsInput
    }

    func setPrivacy(foreground: Bool, reference: Bool) {
        let changed = self.foreground != foreground || wantsReference != reference
        self.foreground = foreground
        wantsReference = reference
        if !foreground {
            cancelTouches()
            cancelConnectionWake()
        }
        guard changed else { return }
        configureMonitor()
        if foreground && dcAuthenticated {
            displayEngine.flushAndAwaitKeyframe()
            requestVideoReset()
        }
    }

    private func configureMonitor() {
        let enabled = foreground && dcAuthenticated
        let retainReference = wantsReference
        let initiallyBlack = screen.black
        let id = UUID()
        monitorID = id
        reference = nil
        cancelTouches()
        screen.awaitPicture()
        videoQueue.async { [weak self, feed] in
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
            feed.monitor = monitor
        }
    }

    private func receivePicture(_ event: RemoteFrameMonitor.Window.Change) {
        switch event {
        case .black(let sample):
            cancelTouches()
            screen.decodedPicture(black: true)
            reference = wantsReference ? sample.map { ReadOnlyPicture(image: $0.thumbnail, date: $0.date) } : nil
        case .live:
            reference = nil
            screen.decodedPicture(black: false)
            finishTrustedSwipeIfReady()
        case .interrupted:
            cancelTouches()
            reference = nil
            screen.awaitPicture()
        case .expired:
            reference = nil
        case .recovering:
            break
        }
    }

    private func updateLock(_ value: String?, screenOn: Bool?) {
        let old = screen.lock
        let allowedInput = screen.acceptsInput
        let previousOn = screen.screenOn
        let refresh = screen.updateLock(value, screenOn: screenOn)
        if ConnectionWake.invalidatesApproval(from: old, to: screen.lock,
                                             previousOn: previousOn, screenOn: screenOn) {
            cancelConnectionWake()
            lockApproval.invalidate()
            dismissRequest = nil
        }
        if refresh {
            configureMonitor()
            displayEngine.flushAndAwaitKeyframe()
            requestVideoReset()
        }
        // Older hosts may first include power state in a heartbeat. Do not
        // start an on-demand prompt from an incomplete report.
        let powerConfirmed = previousOn == nil && screenOn != nil
        guard old != screen.lock || (powerConfirmed && screen.lock == .authenticationRequired) else {
            if allowedInput && !screen.acceptsInput { cancelTouches() }
            if value == "showing" { finishTrustedSwipeIfReady() }
            return
        }
        lockApproval.observe(screen.lock, enabled: checkAndroidLock && screenOn != nil)
        cancelTouches()
        dismissRequest = nil
        lockNotice = nil
        finishTrustedSwipeIfReady()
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

    /// Triggered by authenticated Android lock state, independently of any dialog.
    func verifyLock(_ challenge: UUID, retry: Bool) async {
        guard state == .streaming, dcAuthenticated, screen.lock == .authenticationRequired,
              !connectionWake.wakeSent, !connectionWake.pending,
              !Task.isCancelled, lockApproval.begin(id: challenge, foreground: foreground, retry: retry)
        else { return }
        let accepted = await ControlAccess.verify(reason: "验证身份以唤醒 \(device.name)")
        // The system sheet can return its result just before the scene becomes active.
        if accepted {
            for _ in 0..<20 where !foreground && !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(50))
            }
        }
        let valid = accepted && foreground && !Task.isCancelled && state == .streaming &&
            dcAuthenticated && (screen.lock == .authenticationRequired || screen.lock == .showing)
        guard lockApproval.finish(id: challenge, verified: valid) else { return }
        // Re-read the actual lock state after the local prompt. No cached telemetry
        // can authorize waking an app that has since been unlocked.
        guard connectionWake.authorize(at: ProcessInfo.processInfo.systemUptime) else { return }
        let timestamp = Int64(Date().timeIntervalSince1970 * 1000)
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
              screen.canRequestDismissal, dismissRequest == nil else { return }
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
        showToast(physicalScreenOff ? "已开启息屏隐私模式（被控端屏幕熄灭）" : "已恢复被控端屏幕显示")
    }

    func rotateDevice() {
        guard acceptsInput else { return }
        sendControlJson(["t": "rotate"])
    }

    func refreshVideo() {
        guard dcAuthenticated, foreground, state == .streaming else { return }
        configureMonitor()
        displayEngine.flushAndAwaitKeyframe()
        requestVideoReset()
    }

    private func requestVideoReset() {
        sendControlJson(["t": "reset_video"])
    }

    func applyQuality(_ preset: VideoQualityPreset) {
        guard acceptsInput else { return }
        configureMonitor()
        displayEngine.flushAndAwaitKeyframe()
        selectedQuality = preset
        sendControlJson([
            "t": "video_config",
            "maxSize": preset.maxSize,
            "bitrate": preset.bitrate,
            "maxFps": preset.maxFps
        ])
        showToast("已切换画质：\(preset.label)")
    }

    private func sendControlJson(_ dict: [String: Any]) {
        guard let dc = controlChannel, dc.readyState == .open,
              let data = ControlFrameEncoder.encodeJson(dict) else { return }
        dc.sendData(RTCDataBuffer(data: data, isBinary: true))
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
        guard let sig = signaling else { return }
        state = .connecting("正在获取 ICE/TURN 并建立加密通道…")

        Task { @MainActor in
            let ice = await sig.fetchIceServers()
            guard self.signaling === sig else { return }
            self.telemetry.turnEnabled = ice.turnEnabled

            let config = RTCConfiguration()
            config.iceServers = ice.servers
            config.sdpSemantics = .unifiedPlan
            config.continualGatheringPolicy = .gatherContinually

            let constraints = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
            guard let pc = self.factory.peerConnection(with: config, constraints: constraints, delegate: self) else {
                self.state = .error("无法创建 RTCPeerConnection")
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

            pc.offer(for: constraints) { [weak self] sdp, error in
                guard let self else { return }
                if let error {
                    Task { @MainActor in self.state = .error("Offer 生成失败：\(error.localizedDescription)") }
                    return
                }
                guard let sdp else { return }
                pc.setLocalDescription(sdp) { [weak self] setErr in
                    guard let self else { return }
                    if let setErr {
                        Task { @MainActor in self.state = .error("Local SDP 失败：\(setErr.localizedDescription)") }
                        return
                    }
                    Task { @MainActor in
                        guard self.peerConnection === pc else { return }
                        self.signaling?.sendEncryptedSignal(
                            sessionId: self.sessionId,
                            payload: ["kind": "offer", "sdp": sdp.sdp]
                        )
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
        telemetryTimer = Timer.scheduledTimer(withTimeInterval: 3.0, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self, self.dcAuthenticated else { return }
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                self.sendControlJson(["t": "ping", "ts": nowMs])
                self.requestDashboard()
            }
        }
    }

    private func handleControlMessage(_ data: Data) {
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = obj["t"] as? String else { return }

        guard dcAuthenticated || type == "auth_challenge" || type == "auth_ok" else { return }
        switch type {
        case "auth_challenge":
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
            updateLock(obj["lockState"] as? String, screenOn: obj["screenOn"] as? Bool)
            videoQueue.async { [feed, videoChannel] in feed.channel = videoChannel }
            configureMonitor()
            if let w = obj["width"] as? Int, let h = obj["height"] as? Int, w > 0, h > 0 {
                videoWidth = w
                videoHeight = h
            }
            state = .streaming
            if let on = obj["screenOn"] as? Bool { telemetry.screenOn = on }
            if connectionWake.pending { followLockTransition() }
            handleConnectionWake(obj)
            requestVideoReset()
            requestDashboard()
            startTelemetryPing()

        case "dashboard":
            guard dcAuthenticated else { return }
            DashboardStore.shared.receive(data, for: device.id)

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

        case "pong":
            updateLock(obj["lockState"] as? String, screenOn: obj["screenOn"] as? Bool)
            let sentTs = (obj["ts"] as? Int64) ?? 0
            if let expected = lockProbe, sentTs == expected {
                lockProbe = nil
                handleConnectionWake(obj)
            }
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            if sentTs > 0 {
                telemetry.rttMs = max(0, Int(nowMs - sentTs))
            }
            telemetry.fps = (obj["fps"] as? Int) ?? telemetry.fps
            telemetry.kbps = (obj["kbps"] as? Int) ?? telemetry.kbps
            telemetry.battery = (obj["battery"] as? Int) ?? telemetry.battery
            telemetry.charging = (obj["charging"] as? Bool) ?? telemetry.charging
            telemetry.screenOn = (obj["screenOn"] as? Bool) ?? telemetry.screenOn

        case "host_error":
            let msg = (obj["message"] as? String) ?? "被控端启动抓屏失败"
            state = .error(msg)

        default:
            break
        }
    }
}

// MARK: - SignalingClientDelegate

extension WebRtcController: SignalingClientDelegate {
    nonisolated func signalingDidOpen() {
        Task { @MainActor in
            self.state = .connecting("信令已连，等待被控端在线…")
        }
    }

    nonisolated func signalingDidUpdatePeerState(hostOnline: Bool, clientOnline: Bool) {
        Task { @MainActor in
            if hostOnline {
                if !self.sessionRequested {
                    self.sessionRequested = true
                    self.state = .connecting("正在唤醒 \(self.device.name) 并启动视频流…")
                    self.signaling?.sendSessionRequest(
                        sessionId: self.sessionId,
                        quality: self.selectedQuality
                    )
                }
            } else {
                if self.state != .streaming {
                    self.state = .waitingForHost
                }
            }
        }
    }

    nonisolated func signalingDidReceiveSessionReady(sessionId: String, deviceName: String) {
        Task { @MainActor in
            guard sessionId == self.sessionId else { return }
            self.beginWebRtcNegotiation()
        }
    }

    nonisolated func signalingDidReceiveDecrypted(sessionId: String, payload: [String: Any]) {
        Task { @MainActor in
            guard sessionId == self.sessionId, let pc = self.peerConnection else { return }
            guard let kind = payload["kind"] as? String else { return }
            switch kind {
            case "answer":
                guard let sdpStr = payload["sdp"] as? String else { return }
                let remote = RTCSessionDescription(type: .answer, sdp: sdpStr)
                pc.setRemoteDescription(remote) { [weak self] err in
                    if let err {
                        Task { @MainActor in self?.state = .error("Remote Answer 失败：\(err.localizedDescription)") }
                    }
                }
            case "ice":
                guard let cand = payload["candidate"] as? String else { return }
                let mid = (payload["sdpMid"] as? String) ?? "0"
                let mLine = Int32((payload["sdpMLineIndex"] as? Int) ?? 0)
                pc.add(RTCIceCandidate(sdp: cand, sdpMLineIndex: mLine, sdpMid: mid)) { _ in }
            case "bye":
                self.disconnect(sendBye: false)
                self.state = .error("被控端已结束会话")
            default:
                break
            }
        }
    }

    nonisolated func signalingDidReceiveError(code: String, message: String) {
        Task { @MainActor in
            if code == "HOST_OFFLINE" {
                self.state = .waitingForHost
                self.sessionRequested = false
            } else {
                self.state = .error("\(code): \(message)")
            }
        }
    }

    nonisolated func signalingDidClose(reason: String) {
        Task { @MainActor in
            if self.state != .idle && self.state != .streaming {
                self.state = .error("信令断开：\(reason)")
            }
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
            if newState == .failed || newState == .disconnected {
                self.cancelConnectionWake()
                self.lockApproval.invalidate()
                self.dismissRequest = nil
                self.state = .error("WebRTC 连接中断，请点击重连")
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

    nonisolated func dataChannelDidChangeState(_ dataChannel: RTCDataChannel) {}

    nonisolated func dataChannel(_ dataChannel: RTCDataChannel, didReceiveMessageWith buffer: RTCDataBuffer) {
        let label = dataChannel.label
        let rawData = buffer.data
        if label == "video" {
            videoQueue.async { [weak self] in
                guard let self, self.feed.channel === dataChannel,
                      let frame = self.feed.assembler.ingestChunk(rawData) else { return }
                self.feed.monitor?.ingest(frame, sps: self.feed.assembler.latestSps,
                                          pps: self.feed.assembler.latestPps)
                self.displayEngine.enqueue(frame: frame)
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
