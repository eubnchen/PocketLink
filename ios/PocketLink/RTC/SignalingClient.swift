import Foundation
import PocketLinkCore
import WebRTC

struct IceFetchResult {
    let turnEnabled: Bool
    let servers: [RTCIceServer]
}

struct VideoQualityPreset: Equatable, Hashable {
    let label: String
    let maxSize: Int
    let bitrate: Int
    let maxFps: Int

    var compactLabel: String {
        let mbps = max(1, bitrate / 1_000_000)
        return "\(maxSize)p · \(mbps)M"
    }

    func displayLabel(en: Bool) -> String {
        if !en { return label }
        let mbps = max(1, bitrate / 1_000_000)
        switch maxSize {
        case ..<900: return "Saver 720p · \(mbps)M"
        case 900...1100 where mbps <= 4: return "Balanced 1080p · \(mbps)M"
        case 900...1100: return "HD 1080p · \(mbps)M"
        default: return "Ultra 1440p · \(mbps)M"
        }
    }

    static let presets: [VideoQualityPreset] = [
        VideoQualityPreset(label: "省流 720p · 2M", maxSize: 720, bitrate: 2_000_000, maxFps: 30),
        VideoQualityPreset(label: "均衡 1080p · 4M", maxSize: 1080, bitrate: 4_000_000, maxFps: 60),
        VideoQualityPreset(label: "高清 1080p · 6M", maxSize: 1080, bitrate: 6_000_000, maxFps: 60),
        VideoQualityPreset(label: "超清 1440p · 8M", maxSize: 1440, bitrate: 8_000_000, maxFps: 60)
    ]

    static let defaultPreset = presets[1]
}

@MainActor
protocol SignalingClientDelegate: AnyObject {
    func signalingDidOpen()
    func signalingDidUpdatePeerState(hostOnline: Bool, clientOnline: Bool)
    func signalingDidReceiveSessionReady(sessionId: String, deviceName: String)
    func signalingDidReceiveDecrypted(sessionId: String, payload: [String: Any])
    func signalingDidReceiveError(code: String, message: String)
    func signalingDidClose(reason: String, retryable: Bool)
}

@MainActor
final class SignalingClient {
    private let device: PairedDevice
    private let keys: DerivedPairKeys
    weak var delegate: SignalingClientDelegate?

    private let session: URLSession
    private var webSocketTask: URLSessionWebSocketTask?
    private var heartbeat: Task<Void, Never>?
    private var awaitingPong = false
    private var isStopped = false

    init(device: PairedDevice, keys: DerivedPairKeys) {
        self.device = device
        self.keys = keys
        let config = URLSessionConfiguration.default
        config.waitsForConnectivity = false
        self.session = URLSession(configuration: config)
    }

    private func baseHttpUrl() -> String {
        device.signalingUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
    }

    private func baseWsUrl() -> String {
        let base = baseHttpUrl()
        if base.hasPrefix("https://") {
            return "wss://" + base.dropFirst("https://".count)
        } else if base.hasPrefix("http://") {
            return "ws://" + base.dropFirst("http://".count)
        }
        return "wss://" + base
    }

    private func applyAuthHeaders(to request: inout URLRequest, action: String) {
        let ts = Int64(Date().timeIntervalSince1970)
        let nonce = PairCrypto.randomHex(16)
        let sig = PairCrypto.signWorkerRequest(
            workerToken: keys.workerToken,
            action: action,
            roomId: keys.roomId,
            role: "client",
            tsSec: ts,
            nonce: nonce
        )
        request.setValue("client", forHTTPHeaderField: "X-PL-Role")
        request.setValue(String(ts), forHTTPHeaderField: "X-PL-Ts")
        request.setValue(nonce, forHTTPHeaderField: "X-PL-Nonce")
        request.setValue(sig, forHTTPHeaderField: "X-PL-Sig")
        if !device.accessPasscode.isEmpty {
            request.setValue(device.accessPasscode, forHTTPHeaderField: "X-PL-Pass")
        }
    }

    func fetchIceServers() async -> IceFetchResult {
        let fallback = [
            RTCIceServer(urlStrings: [
                "stun:stun.cloudflare.com:3478",
                "stun:stun.l.google.com:19302"
            ])
        ]
        guard let url = URL(string: "\(baseHttpUrl())/api/ice/\(keys.roomId)") else {
            return IceFetchResult(turnEnabled: false, servers: fallback)
        }
        var req = URLRequest(url: url)
        req.timeoutInterval = 8
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = Data("{}".utf8)
        applyAuthHeaders(to: &req, action: "ice")

        do {
            let (data, response) = try await session.data(for: req)
            guard let http = response as? HTTPURLResponse, http.statusCode == 200,
                  let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let rawServers = obj["iceServers"] as? [[String: Any]] else {
                return IceFetchResult(turnEnabled: false, servers: fallback)
            }
            let turnEnabled = (obj["turnEnabled"] as? Bool) ?? false
            var servers: [RTCIceServer] = []
            for entry in rawServers {
                guard let urls = entry["urls"] as? [String], !urls.isEmpty else { continue }
                let user = entry["username"] as? String
                let cred = entry["credential"] as? String
                if let user, let cred, !user.isEmpty {
                    servers.append(RTCIceServer(urlStrings: urls, username: user, credential: cred))
                } else {
                    servers.append(RTCIceServer(urlStrings: urls))
                }
            }
            return servers.isEmpty
                ? IceFetchResult(turnEnabled: false, servers: fallback)
                : IceFetchResult(turnEnabled: turnEnabled, servers: servers)
        } catch {
            return IceFetchResult(turnEnabled: false, servers: fallback)
        }
    }

    func connect() {
        isStopped = false
        guard let url = URL(string: "\(baseWsUrl())/ws/\(keys.roomId)") else {
            delegate?.signalingDidClose(reason: "无效的信令地址", retryable: false)
            return
        }
        var req = URLRequest(url: url)
        req.timeoutInterval = 15
        applyAuthHeaders(to: &req, action: "ws")

        let task = session.webSocketTask(with: req)
        self.webSocketTask = task
        task.resume()
        receiveLoop(task: task, opening: true)
    }

    func disconnect() {
        isStopped = true
        heartbeat?.cancel()
        heartbeat = nil
        webSocketTask?.cancel(with: .normalClosure, reason: nil)
        webSocketTask = nil
        session.invalidateAndCancel()
    }

    func sendSessionRequest(sessionId: String, quality: VideoQualityPreset) {
        let msg: [String: Any] = [
            "type": "session_request",
            "sessionId": sessionId,
            "video": [
                "maxSize": quality.maxSize,
                "bitrate": quality.bitrate,
                "maxFps": quality.maxFps
            ]
        ]
        sendJson(msg)
    }

    func sendEncryptedSignal(sessionId: String, payload: [String: Any]) {
        guard let jsonData = try? JSONSerialization.data(withJSONObject: payload),
              let plain = String(data: jsonData, encoding: .utf8),
              let enc = try? PairCrypto.encryptSignaling(
                sigE2eeKey: keys.sigE2eeKey,
                roomId: keys.roomId,
                sessionId: sessionId,
                plaintextUtf8: plain
              ) else {
            return
        }
        sendJson([
            "type": "e2ee",
            "sessionId": sessionId,
            "iv": enc.ivB64Url,
            "ct": enc.ctB64Url
        ])
    }

    func sendBye(sessionId: String, reason: String) {
        sendJson([
            "type": "bye",
            "sessionId": sessionId,
            "reason": reason
        ])
    }

    private func sendJson(_ dict: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: dict),
              let text = String(data: data, encoding: .utf8) else { return }
        sendRawText(text)
    }

    private func sendRawText(_ text: String) {
        guard let socket = webSocketTask else { return }
        socket.send(.string(text)) { [weak self] error in
            guard let error else { return }
            Task { @MainActor in self?.failed(socket, error) }
        }
    }

    private static func connectionMessage(for error: Error, response: URLResponse?) -> String {
        switch (response as? HTTPURLResponse)?.statusCode {
        case 401:
            return "请检查两台手机的自动日期和时间，再重新扫码配对（HTTP 401）"
        case 403:
            return "访问被拒绝（HTTP 403）。请在安卓端验证并保存 Worker 网址和访问口令，等安卓信令在线后，用 iPhone 重扫设备配对码。"
        case 404:
            return "找不到设备（HTTP 404）。请确认安卓端信令已在线，再重扫设备配对码。"
        case let status? where status >= 400:
            return "信令服务返回 HTTP \(status)，请稍后重试或检查 Worker 配置。"
        default:
            if (error as? URLError)?.code == .badServerResponse {
                return "服务拒绝连接。请在安卓端验证网址和访问口令，等信令在线后，用 iPhone 重扫设备配对码。"
            }
            return error.localizedDescription
        }
    }

    private func failed(_ socket: URLSessionWebSocketTask, _ error: Error) {
        guard !isStopped, webSocketTask === socket else { return }
        let http = (socket.response as? HTTPURLResponse)?.statusCode ?? 0
        let replaced = socket.closeCode.rawValue == 4001
        let reason = replaced ? "此连接已被另一台控制端替换" :
            Self.connectionMessage(for: error, response: socket.response)
        let retryable = !replaced && ![401, 403, 404].contains(http)
        disconnect()
        delegate?.signalingDidClose(reason: reason, retryable: retryable)
    }

    private func startHeartbeat(_ socket: URLSessionWebSocketTask) {
        heartbeat?.cancel()
        heartbeat = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                do { try await Task.sleep(for: .seconds(25)) } catch { return }
                guard self?.webSocketTask === socket else { return }
                self?.awaitingPong = true
                self?.sendRawText("ping")
                do { try await Task.sleep(for: .seconds(15)) } catch { return }
                guard let self, self.webSocketTask === socket else { return }
                if self.awaitingPong {
                    self.failed(socket, URLError(.timedOut))
                    return
                }
            }
        }
    }

    private func receiveLoop(task: URLSessionWebSocketTask, opening: Bool = false) {
        task.receive { [weak self] result in
            Task { @MainActor [weak self] in
                guard let self, !self.isStopped, self.webSocketTask === task else { return }
                switch result {
                case .success(let message):
                    if opening {
                        self.startHeartbeat(task)
                        self.delegate?.signalingDidOpen()
                    }
                    if case .string(let text) = message {
                        if text == "pong" { self.awaitingPong = false }
                        else if text != "ping" { self.handleIncomingText(text) }
                    }
                    if self.webSocketTask === task { self.receiveLoop(task: task) }
                case .failure(let error):
                    self.failed(task, error)
                }
            }
        }
    }

    private func handleIncomingText(_ text: String) {
        guard let data = text.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = obj["type"] as? String else {
            return
        }

        switch type {
        case "peer_state":
            let hostOnline = (obj["hostOnline"] as? Bool) ?? false
            let clientOnline = (obj["clientOnline"] as? Bool) ?? false
            delegate?.signalingDidUpdatePeerState(hostOnline: hostOnline, clientOnline: clientOnline)
        case "session_ready":
            if let sessionId = obj["sessionId"] as? String {
                let name = (obj["deviceName"] as? String) ?? device.name
                delegate?.signalingDidReceiveSessionReady(sessionId: sessionId, deviceName: name)
            }
        case "e2ee":
            guard let sessionId = obj["sessionId"] as? String,
                  let iv = obj["iv"] as? String,
                  let ct = obj["ct"] as? String,
                  let plain = try? PairCrypto.decryptSignaling(
                    sigE2eeKey: keys.sigE2eeKey,
                    roomId: keys.roomId,
                    sessionId: sessionId,
                    ivB64Url: iv,
                    ctB64Url: ct
                  ),
                  let plainData = plain.data(using: .utf8),
                  let payload = try? JSONSerialization.jsonObject(with: plainData) as? [String: Any] else {
                return
            }
            delegate?.signalingDidReceiveDecrypted(sessionId: sessionId, payload: payload)
        case "bye":
            if let id = obj["sessionId"] as? String {
                delegate?.signalingDidReceiveDecrypted(sessionId: id, payload: ["kind": "bye"])
            }
        case "error":
            let code = (obj["code"] as? String) ?? "UNKNOWN"
            let message = (obj["message"] as? String) ?? "信令错误"
            delegate?.signalingDidReceiveError(code: code, message: message)
        default:
            break
        }
    }
}
