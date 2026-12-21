import Foundation

/// One automatic prompt and at most one OS dismissal request per connection.
/// Only an explicit keyguard report may arm a check. The controller still needs
/// a second matching sample before it is allowed to present local biometrics.
public struct RemoteLockApproval: Equatable, Sendable {
    public enum Phase: Equatable, Sendable {
        case idle, ready, verifying, cancelled, verified
    }
    public private(set) var id: UUID?
    public private(set) var phase = Phase.idle
    private var verifiedAt: TimeInterval?
    private var waitingForSwipe = false

    private var promptStarted = false
    public private(set) var dismissalSent = false

    public init() {}

    /// Invalidating the current challenge never replenishes the session limits.
    /// Only a new user-initiated session gets a fresh instance, never an automatic retry.
    public mutating func invalidate() {
        id = nil
        phase = .idle
        verifiedAt = nil
        waitingForSwipe = false
    }

    /// Consume before transport dispatch. A lost reply does not mean it was not received.
    public mutating func claimDismissal(to status: RemoteScreenStatus) -> Bool {
        guard !dismissalSent, status.canRequestDismissal else { return false }
        dismissalSent = true
        invalidate()
        return true
    }

    public mutating func observe(_ lock: RemoteScreenStatus.Lock?, enabled: Bool) {
        // A biometric result may arrive just after Android reports that it only
        // needs a swipe. Retain this attempt until it is consumed or invalidated.
        if enabled, lock == .showing, phase == .verifying || phase == .verified {
            waitingForSwipe = true
            return
        }
        if waitingForSwipe { invalidate() }
        guard enabled, lock == .authenticationRequired || lock == .showing else {
            invalidate()
            return
        }
        guard id == nil, !promptStarted, !dismissalSent else { return }
        id = UUID()
        phase = .ready
    }

    /// A missing confirmation may be retried explicitly. Heartbeats must not retry it.
    public mutating func confirmationTimedOut(id challenge: UUID) {
        guard id == challenge, phase == .ready else { return }
        phase = .cancelled
    }

    public mutating func begin(id challenge: UUID, foreground: Bool, retry: Bool) -> Bool {
        guard foreground, id == challenge, phase == .ready || (retry && phase == .cancelled)
        else { return false }
        // A retry is an explicit user action after cancelling the same local prompt.
        // It is never scheduled by a heartbeat or a subsequent lock transition.
        promptStarted = true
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
        invalidate()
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
