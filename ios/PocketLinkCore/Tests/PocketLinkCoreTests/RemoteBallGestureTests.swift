import Foundation
import PocketLinkCore
import Testing

struct RemoteBallGestureTests {
    private typealias Action = RemoteBallGesture.Action

    @Test func slowPullOwnsTouchAndOpensBeforeReleaseOnlyOnce() {
        var gesture = RemoteBallGesture(headroom: 320)
        let start = gesture.update(CGSize(width: 2, height: -8))
        let pause = gesture.hold()
        let crossing = gesture.update(CGSize(width: 6, height: -24))
        let further = gesture.update(CGSize(width: 10, height: -80))
        let release = gesture.update(.zero, ended: true)
        #expect([start, pause, crossing, further, release] == [Action.none, .none, .menu, .none, .none])
    }

    @Test func upwardPullStillWorksOnFinalEventOrAtTopEdge() {
        var quick = RemoteBallGesture(headroom: 320)
        var edge = RemoteBallGesture(headroom: 28)
        let flick = quick.update(CGSize(width: 13, height: -31), ended: true)
        let top = edge.update(CGSize(width: -2, height: -14))
        #expect(flick == .menu)
        #expect(top == .menu)
    }

    @Test func holdThenDragUpOnlyMovesTheDock() {
        var gesture = RemoteBallGesture(headroom: 320)
        let jitter = gesture.update(CGSize(width: 3, height: -2))
        let hold = gesture.hold()
        let up = CGSize(width: -22, height: -132)
        let moving = gesture.update(up)
        let drop = gesture.update(up, ended: true)
        #expect([jitter, hold, moving, drop] == [Action.none, .beginMove, .drag(up), .drop(up)])
    }

    @Test func releasingAStationaryHoldDoesNotNavigate() {
        var gesture = RemoteBallGesture(headroom: 320)
        _ = gesture.hold()
        let end = gesture.update(.zero, ended: true)
        #expect(end == .drop(.zero))
    }

    @Test func simpleTapsTolerateJitterAndIgnoreLateHoldTimers() {
        var gesture = RemoteBallGesture(headroom: 28)
        let tap = gesture.update(CGSize(width: 3, height: -4), ended: true)
        let stale = gesture.hold()
        #expect(tap == .tap)
        #expect(stale == .none)
    }

    @Test func sidewaysDownwardAndShortStrokesDoNotMoveOrNavigate() {
        for delta in [CGSize(width: 90, height: -30), CGSize(width: 0, height: 100),
                      CGSize(width: -45, height: 0), CGSize(width: 0, height: -15)] {
            var gesture = RemoteBallGesture(headroom: 320)
            let start = gesture.update(delta)
            let pause = gesture.hold()
            let end = gesture.update(.zero, ended: true)
            #expect([start, pause, end] == [Action.none, .none, .none])
        }
    }
}
