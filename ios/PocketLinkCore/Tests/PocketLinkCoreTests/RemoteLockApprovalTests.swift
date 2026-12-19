import Foundation
import PocketLinkCore
import Testing

struct RemoteLockApprovalTests {
    @Test func onlyAConfirmedAndroidChallengeArmsVerification() {
        var gate = RemoteLockApproval()
        for lock: RemoteScreenStatus.Lock? in [nil, .unknown, .open, .showing] {
            gate.observe(lock, enabled: true)
            #expect(gate.id == nil)
        }
        gate.observe(.authenticationRequired, enabled: false)
        #expect(gate.id == nil)
        gate.observe(.authenticationRequired, enabled: true)
        #expect(gate.phase == .ready)
    }

    @Test func noRepeatedPromptOnHeartbeatOrCancellation() throws {
        var gate = RemoteLockApproval()
        gate.observe(.authenticationRequired, enabled: true)
        let id = try #require(gate.id)
        let background = gate.begin(id: id, foreground: false, retry: false)
        #expect(!background)
        let started = gate.begin(id: id, foreground: true, retry: false)
        #expect(started)
        gate.observe(.authenticationRequired, enabled: true)
        let repeated = gate.begin(id: id, foreground: true, retry: false)
        #expect(!repeated)
        let cancelled = gate.finish(id: id, verified: false)
        #expect(!cancelled)
        gate.observe(.authenticationRequired, enabled: true)
        let automatic = gate.begin(id: id, foreground: true, retry: false)
        #expect(!automatic)
        let userRetry = gate.begin(id: id, foreground: true, retry: true)
        #expect(userRetry)
        let verified = gate.finish(id: id, verified: true)
        #expect(verified)
        let duplicate = gate.finish(id: id, verified: true)
        #expect(!duplicate)
    }

    @Test func lateResultsNeverAuthorizeAnotherSessionOrLock() throws {
        var gate = RemoteLockApproval()
        gate.observe(.authenticationRequired, enabled: true)
        let id = try #require(gate.id)
        _ = gate.begin(id: id, foreground: true, retry: false)
        gate.observe(.open, enabled: true)
        gate.observe(.authenticationRequired, enabled: true)
        #expect(gate.id != id)
        let stale = gate.finish(id: id, verified: true)
        #expect(!stale)
        #expect(gate.phase == .ready)
        let next = try #require(gate.id)
        _ = gate.begin(id: next, foreground: true, retry: false)
        gate = RemoteLockApproval()
        let disconnected = gate.finish(id: next, verified: true)
        #expect(!disconnected)
    }

    @Test func onlyFreshVerificationCoversTheFollowingTrustedSwipe() throws {
        var gate = RemoteLockApproval()
        var screen = RemoteScreenStatus()
        screen.updateLock("auth_required")
        gate.observe(screen.lock, enabled: true)
        let id = try #require(gate.id)
        _ = gate.begin(id: id, foreground: true, retry: false)
        _ = gate.finish(id: id, verified: true, at: 10)
        #expect(!gate.coversTrustedTransition(to: screen, at: 11))
        screen.updateLock("showing")
        #expect(gate.coversTrustedTransition(to: screen, at: 11))
        #expect(!gate.coversTrustedTransition(to: screen, at: 25))
        screen.setBlack(true)
        #expect(!gate.coversTrustedTransition(to: screen, at: 11))
        gate.observe(.open, enabled: true)
        screen.setBlack(false)
        #expect(!gate.coversTrustedTransition(to: screen, at: 12))
    }

    @Test func iphoneIdentityCannotGrantAndroidInput() throws {
        var gate = RemoteLockApproval()
        var screen = RemoteScreenStatus()
        screen.updateLock("auth_required")
        screen.receivedKeyframe()
        gate.observe(screen.lock, enabled: true)
        let id = try #require(gate.id)
        _ = gate.begin(id: id, foreground: true, retry: false)
        _ = gate.finish(id: id, verified: true)
        #expect(!screen.acceptsInput)
        screen.updateLock("open")
        #expect(!screen.acceptsInput)
        screen.receivedKeyframe()
        #expect(screen.acceptsInput)
    }
}
