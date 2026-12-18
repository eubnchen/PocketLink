import PocketLinkCore
import Testing

struct RemoteScreenStatusTests {
    @Test func requiresFreshVideoWhenLeavingKeyguard() {
        var status = RemoteScreenStatus()
        status.updateLock("auth_required")
        status.receivedKeyframe()
        #expect(!status.acceptsInput)
        #expect(!status.canRequestDismissal)
        status.updateLock("showing")
        #expect(status.canRequestDismissal)
        #expect(!status.acceptsInput)
        let needsRefresh = status.updateLock("open")
        #expect(needsRefresh)
        #expect(!status.acceptsInput)
        status.receivedKeyframe()
        #expect(status.acceptsInput)
        #expect(!status.canRequestDismissal)
    }

    @Test func blackIsIndependentOfKeyguard() {
        var status = RemoteScreenStatus()
        status.updateLock("showing")
        status.setBlack(true)
        #expect(!status.canRequestDismissal)
        status.updateLock("open")
        status.receivedKeyframe()
        #expect(!status.acceptsInput)
        status.setBlack(false)
        #expect(status.acceptsInput)
        status.updateLock("auth_required")
        status.setBlack(false)
        #expect(!status.acceptsInput)
    }

    @Test func unknownAndLegacyHostsDiffer() {
        var status = RemoteScreenStatus()
        #expect(!status.acceptsInput)
        status.updateLock(nil)
        status.receivedKeyframe()
        #expect(status.acceptsInput)
        status.updateLock("future_state")
        status.updateLock(nil)
        #expect(!status.acceptsInput)
        #expect(!status.canRequestDismissal)
    }
}
