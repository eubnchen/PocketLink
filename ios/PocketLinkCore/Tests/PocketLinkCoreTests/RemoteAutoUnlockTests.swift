import Foundation
import PocketLinkCore
import Testing

struct RemoteAutoUnlockTests {
    @Test func offersFaceIdOnlyWhenLockedAndEligible() {
        var state = RemoteAutoUnlock()
        #expect(!state.shouldOfferFaceId(lock: .open))
        #expect(!state.shouldOfferFaceId(lock: .unknown))
        #expect(!state.shouldOfferFaceId(lock: nil))
        #expect(!state.shouldOfferFaceId(lock: .authenticationRequired))
        #expect(state.shouldOfferFaceId(lock: .showing))

        state.updateHostReady(true)
        #expect(state.shouldOfferFaceId(lock: .authenticationRequired))
        #expect(!state.shouldOfferFaceId(lock: .open))
    }

    @Test func enforcesSingleAttemptAcrossReconnectsAndMapsFailureBanners() {
        var state = RemoteAutoUnlock()
        state.updateHostReady(true)

        let first = state.beginRequest(id: "req-1")
        let second = state.beginRequest(id: "req-2")
        #expect(first)
        #expect(!second)
        #expect(!state.shouldOfferFaceId(lock: .authenticationRequired))

        // Ignore mismatched request IDs.
        let wrongId = state.handleResult(request: "other", status: "pin_rejected")
        #expect(!wrongId)
        #expect(state.inProgress)

        let rejected = state.handleResult(request: "req-1", status: "pin_rejected")
        #expect(rejected)
        #expect(!state.inProgress)
        #expect(state.banner?.title == "自动解锁未成功")
        #expect(state.banner?.isError == true)

        // Automatic transport reconnect must never reset the per-session attempt limit.
        state.resetForReconnect()
        #expect(state.attemptedInSession)
        #expect(!state.shouldOfferFaceId(lock: .authenticationRequired))

        // Clearing on desktop open removes stale banner; fresh session resets attempt budget.
        state.clearOnOpen()
        #expect(state.banner == nil)

        state.resetForNewSession()
        state.updateHostReady(true)
        #expect(!state.attemptedInSession)
        #expect(state.shouldOfferFaceId(lock: .authenticationRequired))
    }

    @Test func clearsBannerOnSuccessfulUnlockAndHandlesOverlayBlock() {
        var state = RemoteAutoUnlock()
        state.updateHostReady(true)
        let started = state.beginRequest(id: "req-ok")
        let unlocked = state.handleResult(request: "req-ok", status: "unlocked")
        #expect(started && unlocked)
        #expect(state.banner == nil)

        state.resetForNewSession()
        state.updateHostReady(true)
        let overlayStart = state.beginRequest(id: "req-overlay")
        let overlayBlocked = state.handleResult(request: "req-overlay", status: "blocked_overlay")
        #expect(overlayStart && overlayBlocked)
        #expect(state.banner?.message.contains("防误触") == true)

        state.resetForNewSession()
        state.updateHostReady(true)
        let stealthStart = state.beginRequest(id: "req-stealth")
        let stealthRejected = state.handleResult(
            request: "req-stealth",
            status: "pin_rejected",
            detail: "stealth_com.android.systemui"
        )
        #expect(stealthStart && stealthRejected)
        #expect(state.banner?.message.contains("解锁时熄灭本机屏幕") == true)

        state.resetForNewSession()
        state.updateHostReady(true)
        let adbOffStart = state.beginRequest(id: "req-adb-off")
        let adbOffResult = state.handleResult(
            request: "req-adb-off",
            status: "failed",
            detail: "no_writer_adb_wifi_disabled"
        )
        #expect(adbOffStart && adbOffResult)
        #expect(state.banner?.message.contains("无线调试") == true)
    }
}
