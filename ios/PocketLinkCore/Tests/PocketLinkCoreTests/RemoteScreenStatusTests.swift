import PocketLinkCore
import Testing

struct RemoteScreenStatusTests {
    @Test func dismissalNeedsInteractiveScreenAndConfirmedPicture() {
        var status = RemoteScreenStatus()
        status.updateLock("showing", screenOn: true)
        #expect(!status.canRequestDismissal)
        status.decodedPicture(black: false)
        #expect(status.canRequestDismissal)
        for on: Bool? in [false, nil] {
            status.updateLock("showing", screenOn: on)
            #expect(!status.canRequestDismissal)
        }
        status.updateLock("showing", screenOn: true)
        status.awaitPicture()
        #expect(!status.canRequestDismissal)
        status.decodedPicture(black: true)
        #expect(!status.canRequestDismissal)
    }

    @Test func powerLossStopsInputEvenBeforeKeyguardAppears() {
        for lock: String? in ["open", nil] {
            for power: Bool? in [false, nil] {
                var status = RemoteScreenStatus()
                status.updateLock(lock, screenOn: true)
                status.decodedPicture(black: false)
                #expect(status.acceptsInput)
                status.updateLock(lock, screenOn: power)
                #expect(!status.acceptsInput)
                status.decodedPicture(black: false)
                status.updateLock(lock)
                #expect(!status.acceptsInput)
                let refresh = status.updateLock(lock, screenOn: true)
                #expect(refresh && !status.acceptsInput)
                status.decodedPicture(black: true)
                #expect(!status.acceptsInput && status.showsBlackScreenControls)
                status.decodedPicture(black: false)
                #expect(status.acceptsInput)
                let repeated = status.updateLock(lock, screenOn: true)
                #expect(!repeated && status.acceptsInput)
            }
        }
    }

    @Test func missingPowerAfterUnlockCannotRestoreInput() {
        var status = RemoteScreenStatus()
        status.updateLock("showing", screenOn: true)
        status.updateLock("open")
        status.decodedPicture(black: false)
        #expect(!status.acceptsInput)
        let confirmed = status.updateLock("open", screenOn: true)
        #expect(confirmed && !status.acceptsInput)
        status.decodedPicture(black: false)
        #expect(status.acceptsInput)
    }

    @Test func sameLockAfterPowerCycleWaitsForNewPicture() {
        for on: Bool? in [false, nil] {
            var status = RemoteScreenStatus()
            status.updateLock("showing", screenOn: true)
            status.decodedPicture(black: false)
            status.updateLock("showing", screenOn: on)
            let refresh = status.updateLock("showing", screenOn: true)
            #expect(refresh && !status.canRequestDismissal)
            status.decodedPicture(black: false)
            #expect(status.canRequestDismissal)
        }
    }

    @Test func aMissingLockReportCannotDowngradeToLegacyInput() {
        var status = RemoteScreenStatus()
        status.updateLock("open", screenOn: true)
        status.decodedPicture(black: false)
        status.updateLock(nil, screenOn: true)
        #expect(status.lock == .unknown && !status.acceptsInput)
        status.updateLock("open", screenOn: true)
        #expect(!status.acceptsInput)
        status.decodedPicture(black: false)
        #expect(status.acceptsInput)
    }

    @Test func previouslyUnconfirmedPowerNeedsNewPictureEvenIfLockChanges() {
        var status = RemoteScreenStatus()
        status.updateLock("auth_required")
        status.decodedPicture(black: false)
        let refresh = status.updateLock("showing", screenOn: true)
        #expect(refresh && !status.canRequestDismissal)
        status.decodedPicture(black: false)
        #expect(status.canRequestDismissal && !status.acceptsInput)
    }

    @Test func requiresFreshVideoWhenLeavingKeyguard() {
        var status = RemoteScreenStatus()
        status.updateLock("auth_required", screenOn: true)
        status.decodedPicture(black: status.black)
        #expect(!status.acceptsInput)
        #expect(!status.canRequestDismissal)
        status.updateLock("showing", screenOn: true)
        #expect(status.canRequestDismissal)
        #expect(!status.acceptsInput)
        let needsRefresh = status.updateLock("open", screenOn: true)
        #expect(needsRefresh)
        #expect(!status.acceptsInput)
        status.decodedPicture(black: status.black)
        #expect(status.acceptsInput)
        #expect(!status.canRequestDismissal)
    }

    @Test func blackIsIndependentOfKeyguard() {
        var status = RemoteScreenStatus()
        status.updateLock("showing", screenOn: true)
        status.decodedPicture(black: true)
        #expect(!status.canRequestDismissal)
        status.updateLock("open", screenOn: true)
        status.decodedPicture(black: status.black)
        #expect(!status.acceptsInput)
        status.decodedPicture(black: false)
        #expect(status.acceptsInput)
        status.updateLock("auth_required")
        status.decodedPicture(black: false)
        #expect(!status.acceptsInput)
    }

    @Test func waitForConfirmedPixelsAndNeverAllowBlackKeyframes() {
        var status = RemoteScreenStatus()
        status.updateLock("open")
        status.decodedPicture(black: false)
        #expect(status.acceptsInput)
        status.awaitPicture()
        #expect(!status.acceptsInput)
        status.decodedPicture(black: true)
        #expect(!status.acceptsInput)
        #expect(status.showsBlackScreenControls)
        status.awaitPicture()
        #expect(status.black && !status.acceptsInput)
        status.decodedPicture(black: false)
        #expect(status.acceptsInput)
        status.updateLock("auth_required")
        status.decodedPicture(black: false)
        #expect(!status.acceptsInput)
    }

    @Test func unknownAndLegacyHostsDiffer() {
        var status = RemoteScreenStatus()
        #expect(!status.acceptsInput)
        status.updateLock(nil)
        status.decodedPicture(black: status.black)
        #expect(status.acceptsInput)
        status.updateLock("future_state")
        status.updateLock(nil)
        #expect(!status.acceptsInput)
        #expect(!status.canRequestDismissal)
    }
}
