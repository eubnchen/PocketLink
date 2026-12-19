import Foundation

/// One local approval per continuous Android authentication challenge.
/// A dark frame, an ordinary swipe screen, and a network handshake never start it.
public struct RemoteLockApproval: Equatable, Sendable {
    public enum Phase: Equatable, Sendable {
        case idle, ready, verifying, cancelled, verified
    }
    public private(set) var id: UUID?
    public private(set) var phase = Phase.idle
    private var verifiedAt: TimeInterval?

    public init() {}

    public mutating func observe(_ lock: RemoteScreenStatus.Lock?, enabled: Bool) {
        guard enabled, lock == .authenticationRequired else {
            self = Self()
            return
        }
        guard id == nil else { return }
        id = UUID()
        phase = .ready
    }

    public mutating func begin(id challenge: UUID, foreground: Bool, retry: Bool) -> Bool {
        guard foreground, id == challenge, phase == .ready || (retry && phase == .cancelled)
        else { return false }
        phase = .verifying
        return true
    }

    /// Approval permits a single wake request. It never changes the remote lock state.
    public mutating func finish(id challenge: UUID, verified: Bool, at time: TimeInterval = ProcessInfo.processInfo.systemUptime) -> Bool {
        guard id == challenge, phase == .verifying else { return false }
        phase = verified ? .verified : .cancelled
        verifiedAt = verified ? time : nil
        return verified
    }

    /// When Android completes local authentication it can still show a swipe screen.
    /// A prior local approval only covers that immediate, trusted transition.
    public func coversTrustedTransition(to status: RemoteScreenStatus,
                                         at time: TimeInterval = ProcessInfo.processInfo.systemUptime) -> Bool {
        guard phase == .verified, let verifiedAt, status.canRequestDismissal else { return false }
        return (0..<15).contains(time - verifiedAt)
    }
}
