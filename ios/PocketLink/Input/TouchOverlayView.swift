import PocketLinkCore
import SwiftUI
import UIKit

/// Multi-touch UIView overlay mapping touches inside the aspect-fit remote video rect
/// to normalized [0..1] coordinates with zero SwiftUI gesture recognizer latency.
/// In Full-Touchscreen mode, allows edge-gesture capture right from the iPhone bezel
/// for native Android Home / Recents / Back swipes, and detects a clean 3-finger tap
/// to open the PocketLink quick control panel without any on-screen Home button.
final class RemoteTouchUIView: UIView {
    var videoWidth: Int = 1080
    var videoHeight: Int = 2400
    var fullTouchMode: Bool = false
    var onTouchEvent: ((TouchAction, Int32, Double, Double) -> Void)?
    var onThreeFingerTap: (() -> Void)?

    private var pointerMap: [ObjectIdentifier: Int32] = [:]
    private var nextPointerId: Int32 = 1

    // 3-finger tap tracking for Full-Touchscreen quick panel invocation
    private var activeOrigins: [ObjectIdentifier: CGPoint] = [:]
    private var firstFingerTimestamp: TimeInterval = 0
    private var threeFingerTriggered = false
    private var threeFingerCancelled = false
    private var maxSimultaneousTouches = 0

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        backgroundColor = .clear
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    private func activeVideoRect() -> CGRect {
        let vw = CGFloat(max(videoWidth, 1))
        let vh = CGFloat(max(videoHeight, 1))
        let viewW = max(bounds.width, 1)
        let viewH = max(bounds.height, 1)

        let videoAspect = vw / vh
        let viewAspect = viewW / viewH

        if videoAspect > viewAspect {
            let scaledH = viewW / videoAspect
            let y = (viewH - scaledH) / 2.0
            return CGRect(x: 0, y: y, width: viewW, height: scaledH)
        } else {
            let scaledW = viewH * videoAspect
            let x = (viewW - scaledW) / 2.0
            return CGRect(x: x, y: 0, width: scaledW, height: viewH)
        }
    }

    private func acceptsStartLocation(_ loc: CGPoint, in rect: CGRect) -> Bool {
        if rect.contains(loc) { return true }
        guard fullTouchMode else { return false }
        // Expand edge capture margin so bottom/side edge swipes from iPhone bezels
        // reliably initiate native Android gesture navigation even with slight letterboxing.
        return rect.insetBy(dx: -28, dy: -32).contains(loc)
    }

    private func normalizedPoint(for touch: UITouch) -> (Double, Double)? {
        let rect = activeVideoRect()
        guard rect.width > 0, rect.height > 0 else { return nil }
        let loc = touch.location(in: self)
        let nx = Double((loc.x - rect.minX) / rect.width)
        let ny = Double((loc.y - rect.minY) / rect.height)
        return (min(max(nx, 0.0), 1.0), min(max(ny, 0.0), 1.0))
    }

    private func pointerId(for touch: UITouch, createIfNeeded: Bool) -> Int32? {
        let key = ObjectIdentifier(touch)
        if let existing = pointerMap[key] { return existing }
        guard createIfNeeded else { return nil }
        let assigned = nextPointerId
        nextPointerId = (nextPointerId % 1000) + 1
        pointerMap[key] = assigned
        return assigned
    }

    private func cancelAllForwardedPointers() {
        for (_, pid) in pointerMap {
            onTouchEvent?(.cancel, pid, 0.5, 0.5)
        }
        pointerMap.removeAll()
    }

    private func resetThreeFingerStateIfIdle() {
        if activeOrigins.isEmpty {
            threeFingerTriggered = false
            threeFingerCancelled = false
            maxSimultaneousTouches = 0
            firstFingerTimestamp = 0
        }
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        let rect = activeVideoRect()
        let now = ProcessInfo.processInfo.systemUptime

        if fullTouchMode {
            if activeOrigins.isEmpty {
                firstFingerTimestamp = now
                threeFingerTriggered = false
                threeFingerCancelled = false
                maxSimultaneousTouches = 0
            }
            for touch in touches {
                activeOrigins[ObjectIdentifier(touch)] = touch.location(in: self)
            }
            maxSimultaneousTouches = max(maxSimultaneousTouches, activeOrigins.count)
            if activeOrigins.count >= 3 && !threeFingerCancelled && (now - firstFingerTimestamp) <= 0.30 {
                // Cancel forwarded pointers immediately so 3-finger tap never leaks stray clicks to Android.
                cancelAllForwardedPointers()
                threeFingerTriggered = true
                return
            }
        }

        if threeFingerTriggered { return }

        for touch in touches {
            let loc = touch.location(in: self)
            guard acceptsStartLocation(loc, in: rect) else { continue }
            guard let pid = pointerId(for: touch, createIfNeeded: true),
                  let (nx, ny) = normalizedPoint(for: touch) else { continue }
            onTouchEvent?(.down, pid, nx, ny)
        }
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        if fullTouchMode {
            for touch in touches {
                if let origin = activeOrigins[ObjectIdentifier(touch)] {
                    let loc = touch.location(in: self)
                    if hypot(loc.x - origin.x, loc.y - origin.y) > 28 {
                        threeFingerCancelled = true
                    }
                }
            }
            if threeFingerTriggered { return }
        }

        for touch in touches {
            guard let pid = pointerId(for: touch, createIfNeeded: false),
                  let (nx, ny) = normalizedPoint(for: touch) else { continue }
            onTouchEvent?(.move, pid, nx, ny)
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        let now = ProcessInfo.processInfo.systemUptime

        if fullTouchMode {
            for touch in touches {
                activeOrigins.removeValue(forKey: ObjectIdentifier(touch))
            }
            if threeFingerTriggered {
                if activeOrigins.isEmpty {
                    let validTap = !threeFingerCancelled && maxSimultaneousTouches == 3 && (now - firstFingerTimestamp) <= 0.55
                    resetThreeFingerStateIfIdle()
                    if validTap {
                        onThreeFingerTap?()
                    }
                }
                return
            }
            resetThreeFingerStateIfIdle()
        }

        for touch in touches {
            let key = ObjectIdentifier(touch)
            guard let pid = pointerMap.removeValue(forKey: key),
                  let (nx, ny) = normalizedPoint(for: touch) else { continue }
            onTouchEvent?(.up, pid, nx, ny)
        }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        if fullTouchMode {
            for touch in touches {
                activeOrigins.removeValue(forKey: ObjectIdentifier(touch))
            }
            resetThreeFingerStateIfIdle()
        }

        for touch in touches {
            let key = ObjectIdentifier(touch)
            guard let pid = pointerMap.removeValue(forKey: key),
                  let (nx, ny) = normalizedPoint(for: touch) else { continue }
            onTouchEvent?(.cancel, pid, nx, ny)
        }
    }
}

struct TouchOverlayView: UIViewRepresentable {
    let videoWidth: Int
    let videoHeight: Int
    var fullTouchMode: Bool = false
    var onThreeFingerTap: (() -> Void)? = nil
    let onTouch: (TouchAction, Int32, Double, Double) -> Void

    func makeUIView(context: Context) -> RemoteTouchUIView {
        let view = RemoteTouchUIView()
        view.videoWidth = videoWidth
        view.videoHeight = videoHeight
        view.fullTouchMode = fullTouchMode
        view.onTouchEvent = onTouch
        view.onThreeFingerTap = onThreeFingerTap
        return view
    }

    func updateUIView(_ uiView: RemoteTouchUIView, context: Context) {
        uiView.videoWidth = videoWidth
        uiView.videoHeight = videoHeight
        uiView.fullTouchMode = fullTouchMode
        uiView.onTouchEvent = onTouch
        uiView.onThreeFingerTap = onThreeFingerTap
    }
}
