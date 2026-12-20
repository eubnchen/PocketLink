import Foundation
import PocketLinkCore
import Testing

struct ReferenceFrameWindowTests {
    private typealias Window = ReferenceFrameWindow<Int>

    @discardableResult
    private func observe(_ window: inout Window, _ time: TimeInterval, _ dark: Bool) -> Window.Change? {
        window.observe(black: dark, time: time, date: Date(timeIntervalSince1970: time)) {
            Int(time * 100)
        }
    }

    @Test func sparseHighlightsNeverClearBlackScreenProtection() {
        for (width, height) in [(640, 360), (720, 1600), (1080, 2400), (1440, 3200)] {
            var window = Window(retainReference: true)
            var rendered = 0
            for frame in 0..<6 {
                var samples = 0
                let dark = FrameLuminance.isBlack(width: width, height: height) { x, row in
                    samples += 1
                    if row < height / 20 || row >= height - height / 20 { return 235 }
                    return samples <= frame % 5 ? 235 : 16
                }
                #expect(dark == true)
                let event = window.observe(black: dark == true, time: Double(frame) * 0.25, date: Date()) {
                    rendered += 1
                    return 1
                }
                if frame == 0 {
                    guard case .black(nil) = event else {
                        Issue.record("The initial black frame did not pause control")
                        return
                    }
                }
                #expect(window.black && window.recoveryStarted == nil)
            }
            #expect(rendered == 0)
        }
    }

    @Test func darkThemesAndReadableCaptionsRemainVisible() {
        for (width, height) in [(640, 360), (720, 1600), (1080, 2400), (1440, 3200)] {
            let darkGray = FrameLuminance.isBlack(width: width, height: height) { _, _ in 30 }
            let caption = FrameLuminance.isBlack(width: width, height: height) { x, row in
                let inLine = (height / 4..<(height / 4 + 48)).contains(row)
                return inLine && (width / 4..<3 * width / 4).contains(x) ? 120 : 16
            }
            #expect(darkGray == false && caption == false)
        }
    }

    @Test func invalidGeometryDoesNotReadPixelsOrConfirmVisibility() {
        for (width, height) in [(0, 1080), (100, 0), (63, 100), (100, 5000)] {
            var samples = 0
            let result = FrameLuminance.isBlack(width: width, height: height) { _, _ in
                samples += 1
                return 235
            }
            #expect(result == nil && samples == 0)
        }
    }

    @Test func newSessionSignalsFirstVisibleFrameExactlyOnce() {
        var window = Window()
        guard case .live = observe(&window, 0.1, false) else {
            Issue.record("First visible frame did not resume monitoring")
            return
        }
        #expect(observe(&window, 0.3, false) == nil)
        #expect(observe(&window, 1.2, false) == nil)
    }

    @Test func noReferenceStillProtectsFirstBlackFrameWithoutRendering() {
        var window = Window()
        var renders = 0
        for n in 0..<6 {
            let event = window.observe(black: n == 5, time: Double(n) / 4, date: Date()) {
                renders += 1
                return renders
            }
            if n == 5 {
                guard case .black(nil) = event else {
                    Issue.record("First dark frame must immediately pause without a reference")
                    return
                }
            }
        }
        #expect(window.black)
        #expect(renders == 0)
        #expect(window.expire(at: 100) == nil)
        #expect(window.black)
    }

    @Test func choosesVisibleFrameOneSecondBeforeOnset() {
        var window = Window(retainReference: true)
        for index in 0..<8 { observe(&window, Double(index) / 4, false) }
        guard case .black(let sample?) = observe(&window, 2, true) else {
            Issue.record("No read-only sample")
            return
        }
        #expect(sample.thumbnail == 100)
        #expect(sample.date == Date(timeIntervalSince1970: 1))
        #expect(window.black)
        #expect(observe(&window, 2.25, true) == nil)
    }

    @Test func aBrightFlashCannotAuthorizeTouches() {
        var window = Window()
        observe(&window, 0, true)
        #expect(window.black)
        observe(&window, 0.2, false)
        observe(&window, 0.3, true)
        #expect(window.recoveryStarted == nil)
        #expect(window.black)
        observe(&window, 0.7, false)
        observe(&window, 0.78, false)
        #expect(window.black)
        guard case .live = observe(&window, 0.91, false) else {
            Issue.record("No live recovery")
            return
        }
        #expect(!window.black)
    }

    @Test func aStaleRecoveryFrameCannotPairWithTheNextPicture() {
        var window = Window()
        observe(&window, 0, true)
        observe(&window, 0.2, false)
        observe(&window, 2, false)
        #expect(window.black)
        #expect(window.recoveryStarted == 2)
        observe(&window, 2.15, false)
        #expect(!window.black)
    }

    @Test func stallsDoNotLeakOldImages() {
        var window = Window(retainReference: true)
        observe(&window, 0, false)
        guard case .black(nil) = observe(&window, 2.5, true) else {
            Issue.record("Unexpected old thumbnail")
            return
        }
        #expect(window.expire(at: 40) == nil)
        #expect(window.black)
    }

    @Test func referenceExpiresEvenWithoutMoreFrames() {
        var window = Window(retainReference: true)
        observe(&window, 0, false)
        observe(&window, 1, true)
        observe(&window, 1.2, true)
        #expect(window.expire(at: 30.9) == nil)
        guard case .expired = window.expire(at: 31) else {
            Issue.record("Reference should have expired")
            return
        }
        #expect(window.black)
        #expect(window.expire(at: 35) == nil)
    }

    @Test func formatChangeDropsImagesWithoutPretendingTheScreenRecovered() {
        var window = Window(retainReference: true)
        observe(&window, 0, false)
        guard case .interrupted = window.formatChanged() else {
            Issue.record("An interruption should suspend input")
            return
        }
        guard case .black(nil) = observe(&window, 1, true) else {
            Issue.record("Old orientation image was retained")
            return
        }
        observe(&window, 1.1, false)
        guard case .interrupted = window.formatChanged() else {
            Issue.record("A format change must cancel recovery")
            return
        }
        #expect(window.black)
        observe(&window, 1.5, false)
        #expect(window.black)
        observe(&window, 1.8, false)
        #expect(!window.black)
    }

    @Test func neverRendersOrCachesBlackContent() {
        var window = Window(retainReference: true)
        var count = 0
        for n in 0..<10 {
            _ = window.observe(black: n >= 2, time: Double(n) / 10, date: Date()) {
                count += 1
                return count
            }
        }
        #expect(count == 1)
        #expect(window.black)
    }

    @Test func togglingReferenceWhileBlackDoesNotClearProtection() {
        for enabled in [false, true] {
            var window = Window(retainReference: enabled, initiallyBlack: true)
            guard case .black(nil) = observe(&window, 0, true) else {
                Issue.record("Recreated monitor did not report the first dark frame")
                return
            }
            observe(&window, 0.1, false)
            #expect(window.black)
            observe(&window, 0.25, false)
            #expect(!window.black)
        }
    }
}
