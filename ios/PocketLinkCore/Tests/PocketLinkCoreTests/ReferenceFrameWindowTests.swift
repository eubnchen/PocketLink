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

    @Test func newSessionSignalsFirstVisibleFrameExactlyOnce() {
        var window = Window()
        #expect(observe(&window, 0, true) == nil)
        guard case .live = observe(&window, 0.1, false) else {
            Issue.record("First visible frame did not resume monitoring")
            return
        }
        #expect(observe(&window, 0.3, false) == nil)
        #expect(observe(&window, 1.2, false) == nil)
    }

    @Test func choosesVisibleFrameOneSecondBeforeOnset() {
        var window = Window()
        for index in 0..<8 { observe(&window, Double(index) / 4, false) }
        #expect(observe(&window, 2, true) == nil)
        guard case .black(let sample?) = observe(&window, 2.25, true) else {
            Issue.record("No read-only sample")
            return
        }
        #expect(sample.thumbnail == 100)
        #expect(sample.date == Date(timeIntervalSince1970: 1))
        #expect(window.black)
    }

    @Test func ignoresSingleFlashesAndDebouncesRecovery() {
        var window = Window()
        observe(&window, 0, true)
        observe(&window, 0.2, false)
        observe(&window, 0.3, true)
        observe(&window, 0.35, true)
        #expect(!window.black)
        observe(&window, 0.55, true)
        observe(&window, 0.7, false)
        observe(&window, 0.95, true)
        #expect(window.black)
        observe(&window, 1.2, false)
        guard case .live = observe(&window, 1.4, false) else {
            Issue.record("No live recovery")
            return
        }
        #expect(!window.black)
        #expect(window.expire(at: 40) == nil)
    }

    @Test func stallsDoNotCreateFalseTransitionsOrLeakOldImages() {
        var window = Window()
        observe(&window, 0, false)
        observe(&window, 2.5, true)
        #expect(observe(&window, 4.5, true) == nil)
        guard case .black(nil) = observe(&window, 4.75, true) else {
            Issue.record("Unexpected old thumbnail")
            return
        }
        #expect(window.expire(at: 40) == nil)
    }

    @Test func referenceExpiresEvenWithoutMoreFrames() {
        var window = Window()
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
        var window = Window()
        observe(&window, 0, false)
        #expect(window.formatChanged() == nil)
        observe(&window, 1, true)
        guard case .black(nil) = observe(&window, 1.2, true) else {
            Issue.record("Old orientation image was retained")
            return
        }
        guard case .expired = window.formatChanged() else {
            Issue.record("Reference must be dismissed on format changes")
            return
        }
        #expect(window.black)
        observe(&window, 1.5, false)
        #expect(window.black)
        observe(&window, 1.8, false)
        #expect(!window.black)
    }

    @Test func neverRendersOrCachesBlackContent() {
        var window = Window()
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
}
