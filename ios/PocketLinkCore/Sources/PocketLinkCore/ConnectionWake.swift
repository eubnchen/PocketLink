import Foundation

/// A single foreground connection may use its successful local biometric check
/// to wake Android, then ask the OS to dismiss a trusted lock. No PIN or key events.
public struct ConnectionWake: Sendable {
    public enum Action: Equatable, Sendable {
        case wake(UUID)
        case dismiss
    }

    private enum Stage: Equatable, Sendable {
        case idle, authorized, waking(UUID), awaitingPicture
    }

    private var stage: Stage = .idle
    private var verifiedAt: TimeInterval = 0
    /// Android accepts only one automatic wake per authenticated connection.
    /// Timeouts and lost replies cannot prove the host did not already act.
    public private(set) var wakeSent = false
    public init() {}

    public var pending: Bool { stage != .idle }

    @discardableResult
    public mutating func authorize(at time: TimeInterval) -> Bool {
        guard !pending, !wakeSent else { return false }
        stage = .authorized
        verifiedAt = time
        return true
    }

    public mutating func cancel() { stage = .idle }

    /// Do not let an approval survive a new authentication challenge.
    public static func invalidatesApproval(from previous: RemoteScreenStatus.Lock?,
                                           to current: RemoteScreenStatus.Lock?,
                                           previousOn: Bool?, screenOn: Bool?) -> Bool {
        current == .unknown || current == .open ||
        (previous == .showing && current == .authenticationRequired) ||
        (previous != nil && (screenOn == nil || (previousOn == true && screenOn == false)))
    }

    /// A trusted report can race the first decoded frame on entry or after Face ID.
    /// Wait for visibility without restarting the original approval clock.
    public mutating func consumeVisibleSwipe(to status: RemoteScreenStatus, at time: TimeInterval) -> Bool {
        guard stage == .awaitingPicture else { return false }
        guard (0..<15).contains(time - verifiedAt), status.lock == .showing, status.screenOn == true else {
            cancel()
            return false
        }
        guard status.canRequestDismissal else { return false }
        stage = .idle
        return true
    }

    public func matches(_ request: String) -> Bool {
        guard case .waking(let expected) = stage else { return false }
        return request == expected.uuidString.lowercased()
    }

    /// Called only on the authenticated handshake and its matching wake response.
    /// An open phone, missing data or expired verification ends this attempt.
    public mutating func advance(lock: RemoteScreenStatus.Lock?, screenOn: Bool?,
                                 black: Bool, at time: TimeInterval,
                                 response: String? = nil, waitingForPicture: Bool = false) -> Action? {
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
            wakeSent = true
            stage = .waking(id)
            return .wake(id)
        }
        guard screenOn, lock == .showing else { return nil }
        if waitingForPicture || black {
            stage = .awaitingPicture
            return nil
        }
        return .dismiss
    }
}
