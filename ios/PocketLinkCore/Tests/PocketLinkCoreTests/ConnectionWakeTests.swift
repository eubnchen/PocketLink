import Foundation
import PocketLinkCore
import Testing

struct ConnectionWakeTests {
    private func start() -> ConnectionWake {
        var flow = ConnectionWake()
        flow.authorize(at: 10)
        return flow
    }

    @Test func newLockCycleCancelsOldApproval() {
        typealias Lock = RemoteScreenStatus.Lock
        for previous: Lock? in [nil, .authenticationRequired, .showing, .open, .unknown] {
            func invalidates(_ next: Lock, _ wasOn: Bool?, _ on: Bool?) -> Bool {
                ConnectionWake.invalidatesApproval(from: previous, to: next, previousOn: wasOn, screenOn: on)
            }
            #expect(invalidates(.open, true, true))
            #expect(invalidates(.unknown, true, true))
            #expect(invalidates(.authenticationRequired, true, true) == (previous == .showing))
            #expect(!invalidates(.showing, true, true))
            #expect(!invalidates(.showing, false, false))
            #expect(!invalidates(.showing, false, true))
            #expect(invalidates(.showing, true, false) == (previous != nil))
            #expect(invalidates(.showing, true, nil) == (previous != nil))
        }
    }

    @Test func waitForVisibleFrameWithoutExtendingBiometricApproval() {
        for outcome in ["visible", "expired", "cancelled", "dark", "relocked", "off"] {
            var flow = start()
            var screen = RemoteScreenStatus()
            screen.updateLock("showing", screenOn: true)
            let early = flow.advance(lock: .showing, screenOn: true, black: false, at: 12,
                                     waitingForPicture: screen.waitingForPicture)
            #expect(early == nil && flow.pending)
            let stillWaiting = flow.consumeVisibleSwipe(to: screen, at: 13)
            #expect(!stillWaiting)
            if outcome == "cancelled" { flow.cancel() }
            if outcome == "off" { screen.updateLock("showing", screenOn: false) }
            if outcome == "relocked" { screen.updateLock("auth_required", screenOn: true) }
            screen.decodedPicture(black: outcome == "dark")
            let granted = flow.consumeVisibleSwipe(to: screen, at: outcome == "expired" ? 25 : 14)
            #expect(granted == (outcome == "visible"))
            let duplicate = flow.consumeVisibleSwipe(to: screen, at: 26)
            #expect(!duplicate && !flow.pending)
        }
    }

    @Test func noApprovalOrStaleApprovalDoesNothing() {
        for time in [9.0, 25, 26] {
            var flow = start()
            let action = flow.advance(lock: .showing, screenOn: true, black: false, at: time)
            #expect(action == nil)
            #expect(!flow.pending)
        }
        var disabled = ConnectionWake()
        let action = disabled.advance(lock: .showing, screenOn: false, black: false, at: 11)
        #expect(action == nil)
    }

    @Test func openUnknownAndLegacyPhonesNeverTriggerLater() {
        for lock: RemoteScreenStatus.Lock? in [.open, .unknown, nil] {
            for on: Bool? in [true, false, nil] {
                var flow = start()
                let action = flow.advance(lock: lock, screenOn: on, black: false, at: 11)
                #expect(action == nil)
                let repeatAction = flow.advance(lock: .showing, screenOn: true, black: false, at: 12)
                #expect(repeatAction == nil)
            }
        }
    }

    @Test func neverDismissesLocalAuthenticationOrBlackPages() {
        for lock: RemoteScreenStatus.Lock in [.showing, .authenticationRequired] {
            for black in [true, false] {
                var flow = start()
                let action = flow.advance(lock: lock, screenOn: true, black: black, at: 11)
                #expect(action == (lock == .showing && !black ? .dismiss : nil))
                #expect(flow.pending == (lock == .showing && black))
            }
        }
    }

    @Test func blackBeforeOrAfterWakeReplyRequiresOneFreshLiveFrame() throws {
        for darkFirst in [true, false] {
            var flow = start()
            var screen = RemoteScreenStatus()
            screen.updateLock("auth_required", screenOn: false)
            guard case .wake(let id) = flow.advance(lock: screen.lock, screenOn: false, black: false, at: 11)
            else { Issue.record("Expected wake"); return }
            screen.updateLock("showing", screenOn: true)
            if darkFirst { screen.decodedPicture(black: true) }
            let action = flow.advance(lock: screen.lock, screenOn: true, black: screen.black, at: 12,
                                      response: id.uuidString.lowercased(), waitingForPicture: screen.waitingForPicture)
            #expect(action == nil && flow.pending && !flow.matches(id.uuidString.lowercased()))
            if !darkFirst { screen.decodedPicture(black: true) }
            let hidden = flow.consumeVisibleSwipe(to: screen, at: 13)
            #expect(!hidden)
            screen.decodedPicture(black: false)
            let shown = flow.consumeVisibleSwipe(to: screen, at: 14)
            let twice = flow.consumeVisibleSwipe(to: screen, at: 15)
            #expect(shown && !twice)
        }
    }

    @Test func wakeOnlyOnceAndCheckLatestLock() throws {
        for result: RemoteScreenStatus.Lock in [.authenticationRequired, .showing, .open, .unknown] {
            var flow = start()
            guard case .wake(let id) = flow.advance(lock: .authenticationRequired, screenOn: false,
                                                       black: false, at: 11) else {
                Issue.record("Expected wake only")
                return
            }
            let unexpected = flow.advance(lock: .showing, screenOn: true, black: false, at: 12,
                                          response: UUID().uuidString.lowercased())
            #expect(unexpected == nil)
            #expect(flow.pending)
            let response = id.uuidString.lowercased()
            let accepted = flow.advance(lock: result, screenOn: true, black: false, at: 13, response: response)
            #expect(accepted == (result == .showing ? .dismiss : nil))
            let duplicate = flow.advance(lock: .showing, screenOn: true, black: false, at: 14, response: response)
            #expect(duplicate == nil)
        }
    }

    @Test func sameSessionNeverReissuesWakeAfterLostOrReceivedReply() {
        for outcome in ["lost", "auth", "trusted", "open", "timeout"] {
            var flow = start()
            guard case .wake(let first) = flow.advance(lock: .authenticationRequired,
                                                      screenOn: false, black: true, at: 11) else {
                Issue.record("Expected an initial wake")
                return
            }
            let request = first.uuidString.lowercased()
            #expect(flow.wakeSent)
            let repeated = flow.authorize(at: 11.5)
            #expect(!repeated)
            #expect(flow.matches(request))
            if outcome == "lost" {
                flow.cancel()
            } else {
                let lock: RemoteScreenStatus.Lock = outcome == "open" ? .open :
                    outcome == "trusted" ? .showing : .authenticationRequired
                let next = flow.advance(lock: lock, screenOn: true, black: false,
                                        at: outcome == "timeout" ? 29 : 12, response: request)
                #expect(next == (outcome == "trusted" ? .dismiss : nil))
            }
            flow.cancel()
            let afterRelock = flow.authorize(at: 45)
            #expect(!afterRelock)
            let extra = flow.advance(lock: .authenticationRequired, screenOn: false, black: true, at: 46)
            #expect(extra == nil)
            #expect(!flow.pending)
            var reconnected = ConnectionWake()
            let fresh = reconnected.authorize(at: 50)
            #expect(fresh)
            #expect(!reconnected.matches(request))
            #expect(!reconnected.wakeSent)
        }
    }

    @Test func cancellationBeforeDispatchDoesNotUseTheWakeSlot() {
        var flow = start()
        flow.cancel()
        let stale = flow.advance(lock: .authenticationRequired, screenOn: false, black: true, at: 11)
        #expect(stale == nil)
        #expect(!flow.wakeSent)
        let approved = flow.authorize(at: 20)
        #expect(approved)
        let sent = flow.advance(lock: .authenticationRequired, screenOn: false, black: true, at: 21)
        #expect(sent != nil && flow.wakeSent)
    }

    @Test func noDismissalIfCancelledStillAsleepOrExpired() {
        for mode in 0...3 {
            var flow = start()
            guard case .wake(let id) = flow.advance(lock: .showing, screenOn: false, black: false, at: 11)
            else { Issue.record("Expected a wake request"); return }
            if mode == 0 { flow.cancel() }
            let next = flow.advance(lock: .showing, screenOn: mode != 1, black: mode == 2,
                                    at: mode == 3 ? 25 : 12, response: id.uuidString.lowercased())
            #expect(next == nil)
            #expect(flow.pending == (mode == 2))
        }
    }
}
