import Foundation

/// Scoped to one deliberate connection. A successful handshake alone does not
/// replenish the budget, otherwise flapping transports can retry forever.
public struct RetryBudget: Sendable {
    public private(set) var attempts = 0
    private var healthySince: TimeInterval?
    private static let delays = [1, 2, 4, 8, 15]

    public init() {}

    public mutating func next() -> Int? {
        healthySince = nil
        guard attempts < Self.delays.count else { return nil }
        defer { attempts += 1 }
        return Self.delays[attempts]
    }

    public mutating func observe(healthy: Bool, at time: TimeInterval) {
        guard healthy else { healthySince = nil; return }
        if let start = healthySince {
            if time - start >= 20 { attempts = 0 }
        } else {
            healthySince = time
        }
    }
}

/// All times are monotonic seconds. No frame-rate test here. A still image,
/// protected picture or sleeping host can legitimately produce no new frames.
public struct SessionHealth: Sendable {
    public enum Action: Equatable, Sendable {
        case none, requestPicture, reduceQuality, restartPicture, pictureUnavailable, retry
    }

    private var deadline: TimeInterval?
    private var lastReply: TimeInterval?
    private var interruptedAt: TimeInterval?
    private var missingPictureSince: TimeInterval?
    private var requested = false
    private var repairing = false
    private var paused = false
    private var sawStartup = false
    private var leftStartup = false
    private var lastRecoveredAt: TimeInterval?

    public init() {}
    public var interrupted: Bool { interruptedAt != nil }

    public mutating func negotiating(at time: TimeInterval) {
        deadline = time + 30
    }

    public mutating func waitingForHost() {
        deadline = nil
    }

    public mutating func authenticated(at time: TimeInterval) {
        deadline = nil
        interruptedAt = nil
        lastReply = time
        lastRecoveredAt = nil
        resetPicture()
    }

    public mutating func interrupt(at time: TimeInterval) {
        if interruptedAt == nil { interruptedAt = time }
        resetPicture()
    }

    public mutating func replied(at time: TimeInterval) {
        lastReply = time
    }

    public mutating func resetPicture() {
        missingPictureSince = nil
        requested = false
        repairing = false
        paused = false
        sawStartup = false
        leftStartup = false
    }

    public mutating func pictureReceived(at time: TimeInterval) {
        if repairing { lastRecoveredAt = time }
        resetPicture()
    }

    /// A live control channel is not a failed transport. Give the encoder one
    /// retry in place, including at fixed/minimum quality, then wait for the user.
    public mutating func videoStopped(at time: TimeInterval, mayReduce: Bool) -> Action {
        guard lastReply != nil, !interrupted, !paused else { return .none }
        // One frame immediately followed by another EOF is still a failed
        // recovery. It must not start a tight loop of encoder launches.
        if repairing || lastRecoveredAt.map({ time - $0 < 5 }) == true {
            paused = true
            return .pictureUnavailable
        }
        repairing = true
        sawStartup = false
        leftStartup = false
        requested = false
        missingPictureSince = time
        return mayReduce ? .reduceQuality : .restartPicture
    }

    public mutating func tick(at time: TimeInterval, awaitingVideo: Bool, mayReduce: Bool,
                              startingEncoder: Bool = false) -> Action {
        if let interruptedAt { return time - interruptedAt >= 5 ? .retry : .none }
        if let deadline, time >= deadline { return .retry }
        guard let lastReply else { return .none }
        if time - lastReply >= 12 { return .retry }
        guard awaitingVideo else {
            resetPicture()
            return .none
        }
        guard !paused else { return .none }
        if startingEncoder && !leftStartup { sawStartup = true }
        if !startingEncoder && sawStartup && !leftStartup {
            // A late first keyframe deserves a full receive/decode window.
            // Count that transition only once even if stages arrive out of order.
            leftStartup = true
            missingPictureSince = time
            requested = false
        }
        guard let start = missingPictureSince else {
            missingPictureSince = time
            return .none
        }
        let elapsed = time - start
        // Android may still be resolving the local debugging connection and
        // starting the server. Do not cancel it at 8 s while it is making progress.
        // Stage announcements never move the deadline forward.
        let stillStarting = startingEncoder && !leftStartup
        let limit: TimeInterval = stillStarting ? 32 : (repairing ? 15 : 8)
        if elapsed >= limit {
            return videoStopped(at: time, mayReduce: mayReduce)
        }
        if stillStarting { return .none }
        if elapsed >= 3 && !requested {
            requested = true
            return .requestPicture
        }
        return .none
    }
}

/// Only explicit stage identifiers received after authentication are displayed.
public enum PictureStage: String, Sendable {
    case waiting, preparing, wireless, shizuku, encoder, sending, decoding

    public var isStarting: Bool {
        self == .preparing || self == .wireless || self == .shizuku || self == .encoder
    }

    public var status: String {
        switch self {
        case .waiting: return "已连接，等待安卓画面"
        case .preparing: return "安卓正在准备投屏"
        case .wireless: return "正在启动无线调试投屏"
        case .shizuku: return "正在启动 Shizuku 投屏"
        case .encoder: return "正在等待安卓生成首帧"
        case .sending: return "安卓已发送，正在接收画面"
        case .decoding: return "已收到画面，正在解码"
        }
    }

    public var failure: String {
        switch self {
        case .wireless: return "无线调试投屏未启动。请确认安卓的无线调试仍已开启。"
        case .shizuku: return "投屏未启动。请确认 Shizuku 正在运行且已授权。"
        case .encoder: return "安卓未生成首帧，已暂停自动重试。"
        case .sending: return "安卓已发出画面，iPhone 未收到完整视频帧。"
        case .decoding: return "已收到视频，iPhone 暂时无法解码。"
        case .waiting, .preparing: return "投屏未启动，已暂停自动重试。"
        }
    }
}

/// ICE candidates can beat the remote SDP on both ends. This queue is owned by
/// one peer connection and is discarded in its entirety on replacement.
public struct EarlyCandidates<Value> {
    private var pending: [Value] = []
    private var ready = false

    public init() {}

    public mutating func accept(_ value: Value) -> Value? {
        if ready { return value }
        if pending.count < 128 { pending.append(value) }
        return nil
    }

    public mutating func activate() -> [Value] {
        ready = true
        defer { pending.removeAll() }
        return pending
    }
}

public enum ConnectionPath: String, Sendable {
    case unknown = "检测中"
    case direct = "直连"
    case relay = "中继"

    public init(local: String?, remote: String?) {
        let plain = ["host", "srflx", "prflx"]
        if local == "relay" || remote == "relay" { self = .relay }
        else if let local, let remote, plain.contains(local), plain.contains(remote) { self = .direct }
        else { self = .unknown }
    }
}
