import Foundation
import PocketLinkCore
import Testing

struct RemoteBallGestureTests {
    private func menu(
        x: CGFloat = 0, y: CGFloat = -72,
        vx: CGFloat = 0, vy: CGFloat = -480,
        seconds: TimeInterval = 0.16, space: CGFloat = 320
    ) -> Bool {
        RemoteBallGesture.opensMenu(
            translation: CGSize(width: x, height: y),
            velocity: CGPoint(x: vx, y: vy),
            elapsed: seconds,
            headroom: space
        )
    }

    @Test func testUpwardFlickOpensMenuWithoutNeedingALongPress() {
        #expect(menu())
        #expect(menu(x: 12, vy: -100))
        #expect(menu(x: -16, y: -55, seconds: 0.30))
    }

    @Test func testVerticalRepositionAndRestingBeforeReleaseRemainDrags() {
        #expect(!menu(vy: -70, seconds: 0.35))
        #expect(!menu(vy: 0))
        #expect(!menu(y: -235, seconds: 0.55))
        #expect(!menu(y: -110, vy: 22))
    }

    @Test func testSidewaysDownwardAndShortMotionsCannotOpenMenu() {
        #expect(!menu(x: -120))
        #expect(!menu(x: 80))
        #expect(!menu(y: 55))
        #expect(!menu(y: -12))
        #expect(!menu(vx: 520))
        #expect(!menu(y: 0, seconds: 0))
    }

    @Test func testShortUpwardFlickOnlyWorksWhenThereIsLittleHeadroom() {
        #expect(menu(y: -23, space: 28))
        #expect(!menu(y: -23))
        #expect(!menu(y: -10, space: 12))
    }
}
