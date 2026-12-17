import PocketLinkCore
import SwiftUI
import UIKit

/// Multi-touch UIView overlay mapping touches strictly inside the aspect-fit remote video rect
/// to normalized [0..1] coordinates with zero SwiftUI gesture recognizer latency.
final class RemoteTouchUIView: UIView {
    var videoWidth: Int = 1080
    var videoHeight: Int = 2400
    var onTouchEvent: ((TouchAction, Int32, Double, Double) -> Void)?

    private var pointerMap: [ObjectIdentifier: Int32] = [:]
    private var nextPointerId: Int32 = 1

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

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        let rect = activeVideoRect()
        for touch in touches {
            let loc = touch.location(in: self)
            guard rect.contains(loc) else { continue }
            guard let pid = pointerId(for: touch, createIfNeeded: true),
                  let (nx, ny) = normalizedPoint(for: touch) else { continue }
            onTouchEvent?(.down, pid, nx, ny)
        }
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        for touch in touches {
            guard let pid = pointerId(for: touch, createIfNeeded: false),
                  let (nx, ny) = normalizedPoint(for: touch) else { continue }
            onTouchEvent?(.move, pid, nx, ny)
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        for touch in touches {
            let key = ObjectIdentifier(touch)
            guard let pid = pointerMap.removeValue(forKey: key),
                  let (nx, ny) = normalizedPoint(for: touch) else { continue }
            onTouchEvent?(.up, pid, nx, ny)
        }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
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
    let onTouch: (TouchAction, Int32, Double, Double) -> Void

    func makeUIView(context: Context) -> RemoteTouchUIView {
        let view = RemoteTouchUIView()
        view.videoWidth = videoWidth
        view.videoHeight = videoHeight
        view.onTouchEvent = onTouch
        return view
    }

    func updateUIView(_ uiView: RemoteTouchUIView, context: Context) {
        uiView.videoWidth = videoWidth
        uiView.videoHeight = videoHeight
        uiView.onTouchEvent = onTouch
    }
}
