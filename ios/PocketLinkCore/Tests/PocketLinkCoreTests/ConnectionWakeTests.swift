import Foundation
import PocketLinkCore
import Testing

struct ConnectionWakeTests {
    private func start() -> ConnectionWake {
        var flow = ConnectionWake()
        flow.authorize(at: 10)
        return flow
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
                #expect(!flow.pending)
            }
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

    @Test func noDismissalIfCancelledStillAsleepOrExpired() {
        for mode in 0...3 {
            var flow = start()
            guard case .wake(let id) = flow.advance(lock: .showing, screenOn: false, black: false, at: 11)
            else { Issue.record("Expected a wake request"); return }
            if mode == 0 { flow.cancel() }
            let next = flow.advance(lock: .showing, screenOn: mode != 1, black: mode == 2,
                                    at: mode == 3 ? 25 : 12, response: id.uuidString.lowercased())
            #expect(next == nil)
            #expect(!flow.pending)
        }
    }
}
