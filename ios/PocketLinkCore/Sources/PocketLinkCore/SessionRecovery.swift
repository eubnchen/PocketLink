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
        case none, requestPicture, reduceQuality, retry
    }

    private var deadline: TimeInterval?
    private var lastReply: TimeInterval?
    private var interruptedAt: TimeInterval?
    private var missingPictureSince: TimeInterval?
    private var requested = false
    private var reduced = false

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
        reduced = false
    }

    public mutating func tick(at time: TimeInterval, awaitingVideo: Bool, mayReduce: Bool) -> Action {
        if let interruptedAt { return time - interruptedAt >= 5 ? .retry : .none }
        if let deadline, time >= deadline { return .retry }
        guard let lastReply else { return .none }
        if time - lastReply >= 12 { return .retry }
        guard awaitingVideo else {
            resetPicture()
            return .none
        }
        guard let start = missingPictureSince else {
            missingPictureSince = time
            return .none
        }
        let elapsed = time - start
        if elapsed >= (reduced ? 23 : 16) { return .retry }
        if elapsed >= 8 && mayReduce && !reduced {
            reduced = true
            return .reduceQuality
        }
        if elapsed >= 3 && !requested {
            requested = true
            return .requestPicture
        }
        return .none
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
