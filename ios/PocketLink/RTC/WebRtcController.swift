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

    private let reassembler = H264StreamReassembler()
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
                self?.requestVideoReset()
            }
        }

        foregroundObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.willEnterForegroundNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                guard let self, self.state == .streaming else { return }
                self.displayEngine.flushAndAwaitKeyframe()
                self.requestVideoReset()
            }
        }
    }

    deinit {
        if let obs = foregroundObserver {
            NotificationCenter.default.removeObserver(obs)
        }
    }

    func connect() {
        disconnect(sendBye: false)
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
        signaling?.disconnect()
        signaling = nil
        dcAuthenticated = false
        sessionRequested = false

        videoChannel?.close()
        controlChannel?.close()
        videoChannel = nil
        controlChannel = nil
        peerConnection?.close()
        peerConnection = nil
        videoQueue.async { [reassembler] in
            reassembler.reset()
        }
        state = .idle
    }

    // MARK: - Controls

    func sendTouch(action: TouchAction, pointerId: Int32, xNorm: Double, yNorm: Double) {
        guard dcAuthenticated, let dc = controlChannel, dc.readyState == .open else { return }
        let bytes = ControlFrameEncoder.encodeTouch(
            action: action,
            pointerId: pointerId,
            xNormalized: xNorm,
            yNormalized: yNorm
        )
        dc.sendData(RTCDataBuffer(data: bytes, isBinary: true))
    }

    func sendKey(_ key: AndroidKeycode) {
        sendControlJson(["t": "key", "keycode": key.rawValue, "action": "tap"])
    }

    func sendText(_ text: String, forcePaste: Bool = false) {
        guard !text.isEmpty else { return }
        sendControlJson([
            "t": "text",
            "value": text,
            "mode": forcePaste ? "paste" : "auto"
        ])
    }

    func sendClipboard(_ text: String, paste: Bool) {
        guard !text.isEmpty else { return }
        sendControlJson([
            "t": "clip_set",
            "text": text,
            "paste": paste
        ])
        showToast(paste ? "已粘贴到手机" : "已同步到手机剪贴板")
    }

    func wakeDevice() {
        physicalScreenOff = false
        sendControlJson(["t": "wake"])
        showToast("已发送亮屏唤醒")
    }

    func togglePhysicalScreenPower() {
        physicalScreenOff.toggle()
        sendControlJson(["t": "display_power", "on": !physicalScreenOff])
        showToast(physicalScreenOff ? "已开启息屏隐私模式（被控端屏幕熄灭）" : "已恢复被控端屏幕显示")
    }

    func rotateDevice() {
        sendControlJson(["t": "rotate"])
    }

    func requestVideoReset() {
        sendControlJson(["t": "reset_video"])
    }

    func applyQuality(_ preset: VideoQualityPreset) {
        selectedQuality = preset
        sendControlJson([
            "t": "video_config",
            "maxSize": preset.maxSize,
            "bitrate": preset.bitrate,
            "maxFps": preset.maxFps
        ])
        displayEngine.flushAndAwaitKeyframe()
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
                state = .error("端到端密钥校验失败")
                disconnect(sendBye: true)
                return
            }
            dcAuthenticated = true
            if let w = obj["width"] as? Int, let h = obj["height"] as? Int, w > 0, h > 0 {
                videoWidth = w
                videoHeight = h
            }
            state = .streaming
            requestDashboard()
            startTelemetryPing()

        case "dashboard":
            guard dcAuthenticated else { return }
            DashboardStore.shared.receive(data, for: device.id)

        case "clip_sync":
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
            let sentTs = (obj["ts"] as? Int64) ?? 0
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
                self.state = .error("被控端已结束会话")
                self.disconnect(sendBye: false)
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
            if newState == .failed || newState == .disconnected {
                self.state = .error("WebRTC 连接中断，请点击重连")
            }
        }
    }

    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        Task { @MainActor in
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
                guard let self, let frame = self.reassembler.ingestChunk(rawData) else { return }
                self.displayEngine.enqueue(frame: frame)
                if frame.width > 0 && frame.height > 0 {
                    Task { @MainActor in
                        if self.videoWidth != frame.width || self.videoHeight != frame.height {
                            self.videoWidth = frame.width
                            self.videoHeight = frame.height
                        }
                    }
                }
            }
        } else if label == "control" {
            Task { @MainActor in
                self.handleControlMessage(rawData)
            }
        }
    }
}
