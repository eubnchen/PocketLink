import Foundation
import PocketLinkCore
import Testing

@MainActor
struct LockStatusCheckTests {
    private func status(_ lock: String? = "auth_required", _ power: Bool? = true,
                        black: Bool? = false) -> RemoteScreenStatus {
        var result = RemoteScreenStatus()
        result.updateLock(lock, screenOn: power)
        if let black { result.decodedPicture(black: black) }
        return result
    }

    @Test func unlockedAndUnconfirmedHostsNeverStartACheck() async {
        let check = LockStatusCheck()
        for lock: String? in [nil, "unknown", "open", "unexpected"] {
            for power: Bool? in [true, false, nil] {
                for black: Bool? in [true, false, nil] {
                    let current = status(lock, power, black: black)
                    let accepted = await check.confirm(current) { _ in Issue.record("Unexpected probe") }
                    #expect(!accepted)
                }
            }
        }
    }

    @Test func swipeOnlyLockRequiresTwoIdenticalReports() async {
        for on in [true, false] {
            let check = LockStatusCheck()
            let current = status("showing", on)
            for state in ["showing", "auth_required", "unknown", "open"] {
                let accepted = await check.confirm(current) { token in
                    check.receive(token, screen: status(state, on))
                }
                #expect(accepted == (state == "showing"))
            }
        }
        for black: Bool? in [true, nil] {
            #expect(!status("showing", true, black: black).canCheckLock)
        }
    }

    @Test func swipeAfterDesktopRequiresNewVideo() {
        var screen = status("open")
        let refresh = screen.updateLock("showing", screenOn: true)
        #expect(refresh && !screen.canCheckLock && !screen.acceptsInput)
        screen.decodedPicture(black: false)
        #expect(screen.canCheckLock && screen.canRequestDismissal)
    }

    @Test func reconnectCannotReuseAnEarlierFaceCheck() throws {
        var gate = RemoteLockApproval()
        gate.observe(.showing, enabled: true)
        let id = try #require(gate.id)
        let began = gate.begin(id: id, foreground: true, retry: false)
        #expect(began)
        gate.invalidate()
        gate.observe(.showing, enabled: true)
        let stale = gate.finish(id: id, verified: true)
        #expect(!stale && gate.id == nil && !gate.dismissalSent)
    }

    @Test func awakeLockRequiresVisibleVideoAndExplicitPower() async {
        let check = LockStatusCheck()
        for current in [status("auth_required", nil), status(black: true), status(black: nil)] {
            let accepted = await check.confirm(current) { _ in Issue.record("Missing fresh lock frame") }
            #expect(!accepted)
        }
        // Auto-unlock allows confirmed FLAG_SECURE black PIN screens when requireVisiblePicture is false.
        let blackPin = status("auth_required", true, black: true)
        #expect(blackPin.canAutoUnlock)
        let allowed = await check.confirm(blackPin, requireVisiblePicture: false) { token in
            check.receive(token, screen: blackPin)
        }
        #expect(allowed)
        #expect(!status("open", true, black: true).canAutoUnlock)
    }

    @Test func lockingOverAnOpenDesktopDiscardsCachedFrame() {
        for lock in ["open", "showing", "unknown"] {
            var current = status(lock)
            let refresh = current.updateLock("auth_required", screenOn: true)
            #expect(refresh && current.waitingForPicture && !current.canCheckLock)
            current.decodedPicture(black: true)
            #expect(!current.canCheckLock)
            current.decodedPicture(black: false)
            #expect(current.canCheckLock && !current.acceptsInput)
            let repeated = current.updateLock("auth_required", screenOn: true)
            #expect(!repeated && current.canCheckLock)
        }
    }

    @Test func requiresOneMatchingReplyAndRejectsReplays() async throws {
        let check = LockStatusCheck()
        for current in [status(), status("auth_required", false, black: nil)] {
            var sent: Int64?
            let accepted = await check.confirm(current) { token in
                sent = token
                #expect(token < 0 && check.isPending && check.isWaiting(for: token))
                check.receive(1_790_000_000_000, screen: current)
                check.receive(token - 1, screen: current)
                #expect(check.isWaiting(for: token))
                check.receive(token, screen: current)
                check.receive(token, screen: status("open"))
            }
            let token = try #require(sent)
            #expect(accepted && !check.isPending && !check.isWaiting(for: token))
        }
    }

    @Test func changedOrMissingSecondReportStopsVerification() async {
        let check = LockStatusCheck()
        for reply in [status("open"), status("showing"), status("unknown"), status(nil),
                      status("auth_required", nil), status("auth_required", false),
                      status(black: true), status(black: nil)] {
            let accepted = await check.confirm(status()) { token in
                check.receive(token, screen: reply)
            }
            #expect(!accepted)
        }
        let changed = await check.confirm(status("auth_required", false)) { token in
            check.receive(token, screen: status())
        }
        #expect(!changed)
    }

    @Test func disconnectOrBackgroundDiscardsOutstandingReply() async {
        let check = LockStatusCheck()
        let accepted = await check.confirm(status()) { token in
            check.cancel()
            #expect(!check.isWaiting(for: token))
            check.receive(token, screen: status())
        }
        #expect(!accepted)
    }

    @Test func cancellationEndsPendingTaskAndDoesNotCancelNextProbe() async {
        let check = LockStatusCheck()
        let pending = Task { @MainActor in
            await check.confirm(status()) { _ in
                withUnsafeCurrentTask { $0?.cancel() }
            }
        }
        let cancelled = await pending.value
        #expect(!cancelled)
        let accepted = await check.confirm(status()) { token in check.receive(token, screen: status()) }
        #expect(accepted)
    }

    @Test func missingOrExpiredReplyCannotCauseAPrompt() async {
        let check = LockStatusCheck(timeout: .zero)
        let missing = await check.confirm(status()) { _ in }
        let late = await check.confirm(status()) { token in
            #expect(!check.isWaiting(for: token))
            check.receive(token, screen: status())
        }
        #expect(!missing && !late)
    }

    @Test func timeoutRequiresExplicitRetryOfTheSameChallenge() throws {
        var approval = RemoteLockApproval()
        approval.observe(.authenticationRequired, enabled: true)
        let challenge = try #require(approval.id)
        approval.confirmationTimedOut(id: UUID())
        #expect(approval.phase == .ready)
        approval.confirmationTimedOut(id: challenge)
        approval.observe(.authenticationRequired, enabled: true)
        #expect(approval.phase == .cancelled)
        let automatic = approval.begin(id: challenge, foreground: true, retry: false)
        let manual = approval.begin(id: challenge, foreground: true, retry: true)
        #expect(!automatic && manual)
        approval.confirmationTimedOut(id: challenge)
        #expect(approval.phase == .verifying)
    }
}
