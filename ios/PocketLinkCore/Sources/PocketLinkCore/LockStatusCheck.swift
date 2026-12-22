import Foundation

/// Recheck a lock over the authenticated control channel before presenting local biometrics.
/// Negative tokens cannot be confused with positive millisecond telemetry timestamps.
@MainActor
public final class LockStatusCheck {
    private struct Request {
        let token: Int64
        let screenOn: Bool
        let lock: RemoteScreenStatus.Lock
        let requireVisiblePicture: Bool
        let deadline: ContinuousClock.Instant
        let result: CheckedContinuation<Bool, Never>
    }

    private var pending: Request?
    private var timer: Task<Void, Never>?
    private let timeout: Duration

    public init(timeout: Duration = .seconds(3)) {
        self.timeout = timeout
    }

    public var isPending: Bool { pending != nil }

    public func confirm(
        _ screen: RemoteScreenStatus,
        requireVisiblePicture: Bool = true,
        send: (Int64) -> Void
    ) async -> Bool {
        let eligible = requireVisiblePicture ? screen.canCheckLock : screen.canAutoUnlock
        guard eligible, let lock = screen.lock, let screenOn = screen.screenOn, !Task.isCancelled else { return false }
        cancel()
        let token = Int64.random(in: -9_000_000_000_000 ... -1)
        let deadline = ContinuousClock.now.advanced(by: timeout)
        return await withTaskCancellationHandler {
            await withCheckedContinuation { result in
                guard !Task.isCancelled else { return result.resume(returning: false) }
                pending = Request(
                    token: token,
                    screenOn: screenOn,
                    lock: lock,
                    requireVisiblePicture: requireVisiblePicture,
                    deadline: deadline,
                    result: result
                )
                timer = Task { [weak self] in
                    do { try await Task.sleep(until: deadline, clock: .continuous) } catch { return }
                    self?.finish(token, accepted: false)
                }
                send(token)
            }
        } onCancel: {
            Task { @MainActor [weak self] in self?.finish(token, accepted: false) }
        }
    }

    /// Reject late or duplicate replies before they can affect the displayed lock state.
    public func isWaiting(for token: Int64) -> Bool {
        guard let pending, pending.token == token else { return false }
        return ContinuousClock.now < pending.deadline
    }

    public func receive(_ token: Int64, screen: RemoteScreenStatus) {
        guard let pending, pending.token == token else { return }
        let eligible = pending.requireVisiblePicture ? screen.canCheckLock : screen.canAutoUnlock
        finish(token, accepted: isWaiting(for: token) && eligible &&
               screen.lock == pending.lock && screen.screenOn == pending.screenOn)
    }

    public func cancel() {
        if let pending { finish(pending.token, accepted: false) }
    }

    private func finish(_ token: Int64, accepted: Bool) {
        guard let pending, pending.token == token else { return }
        self.pending = nil
        timer?.cancel()
        timer = nil
        pending.result.resume(returning: accepted)
    }
}
