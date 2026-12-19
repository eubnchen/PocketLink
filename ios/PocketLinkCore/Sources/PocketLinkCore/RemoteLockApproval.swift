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
    private var waitingForSwipe = false

    public init() {}

    public mutating func observe(_ lock: RemoteScreenStatus.Lock?, enabled: Bool) {
        // A biometric result may arrive just after Android reports that it only
        // needs a swipe. Retain this attempt until it is consumed or invalidated.
        if enabled, lock == .showing, phase == .verifying || phase == .verified {
            waitingForSwipe = true
            return
        }
        if waitingForSwipe { self = Self() }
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

    /// A fresh lock report must confirm that dismissal is still appropriate.
    public mutating func consumeTrustedSwipe(to status: RemoteScreenStatus,
                                            at time: TimeInterval = ProcessInfo.processInfo.systemUptime) -> Bool {
        guard waitingForSwipe, coversTrustedTransition(to: status, at: time) else { return false }
        self = Self()
        return true
    }

    /// When Android completes local authentication it can still show a swipe screen.
    /// A prior local approval only covers that immediate, trusted transition.
    public func coversTrustedTransition(to status: RemoteScreenStatus,
                                         at time: TimeInterval = ProcessInfo.processInfo.systemUptime) -> Bool {
        guard phase == .verified, let verifiedAt, status.canRequestDismissal else { return false }
        return (0..<15).contains(time - verifiedAt)
    }
}
