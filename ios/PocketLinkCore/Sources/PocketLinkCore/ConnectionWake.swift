import Foundation

/// A single foreground connection may use its successful local biometric check
/// to wake Android, then ask the OS to dismiss a trusted lock. No PIN or key events.
public struct ConnectionWake: Sendable {
    public enum Action: Equatable, Sendable {
        case wake(UUID)
        case dismiss
    }

    private enum Stage: Equatable, Sendable {
        case idle, authorized, waking(UUID)
    }

    private var stage: Stage = .idle
    private var verifiedAt: TimeInterval = 0
    public init() {}

    public var pending: Bool { stage != .idle }

    public mutating func authorize(at time: TimeInterval) {
        stage = .authorized
        verifiedAt = time
    }

    public mutating func cancel() { stage = .idle }

    public func matches(_ request: String) -> Bool {
        guard case .waking(let expected) = stage else { return false }
        return request == expected.uuidString.lowercased()
    }

    /// Called only on the authenticated handshake and its matching wake response.
    /// An open phone, missing data or expired verification ends this attempt.
    public mutating func advance(lock: RemoteScreenStatus.Lock?, screenOn: Bool?,
                                 black: Bool, at time: TimeInterval,
                                 response: String? = nil) -> Action? {
        let isInitial = stage == .authorized
        if let response {
            guard matches(response) else { return nil }
        } else if !isInitial {
            return nil
        }
        stage = .idle
        guard (0..<15).contains(time - verifiedAt), let screenOn,
              lock == .showing || lock == .authenticationRequired else { return nil }
        if isInitial && !screenOn {
            let id = UUID()
            stage = .waking(id)
            return .wake(id)
        }
        guard screenOn, !black, lock == .showing else { return nil }
        return .dismiss
    }
}
