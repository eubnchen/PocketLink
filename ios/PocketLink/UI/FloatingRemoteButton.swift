import PocketLinkCore
import SwiftUI
import UIKit

/// The available space tracks the typing bar, keyboard and orientation. Store the
/// dock as a fraction so showing the keyboard never overwrites the chosen position.
struct FloatingRemoteButton: View {
    let connected: Bool
    let hasNotifications: Bool
    let haptics: Bool
    let home: () -> Void
    let recents: () -> Void
    let menu: () -> Void

    @AppStorage("pl_seen_floating_gestures_v3") private var seenHint = false
    @AppStorage("pl_ball_trailing") private var trailing = true
    @AppStorage("pl_ball_height_fraction") private var heightFraction = 0.62
    @State private var showHint = false
    @State private var translation = CGSize.zero

    var body: some View {
        GeometryReader { geo in
            let dock = FloatingDock(trailing: trailing, yFraction: CGFloat(heightFraction))
            let center = dock.center(in: geo.size, offset: translation)
            let rest = dock.center(in: geo.size, offset: .zero)
            ball
                .frame(width: 48, height: 48)
                .overlay {
                    // Keep all recognizers on the small target so touches elsewhere,
                    // including Android's edge-back gestures, reach TouchOverlayView.
                    BallGestures(
                        home: { navigate(home) },
                        recents: { navigate(recents) },
                        headroom: rest.y,
                        moved: { delta in
                            showHint = false
                            translation = delta
                        },
                        finished: { result in
                            withAnimation(.spring(response: 0.26, dampingFraction: 0.82)) {
                                if case .move(let delta) = result {
                                    let target = dock.center(in: geo.size, offset: delta)
                                    trailing = target.x >= geo.size.width / 2
                                    if geo.size.height > 56 {
                                        heightFraction = Double((target.y - 28) / (geo.size.height - 56))
                                    }
                                }
                                translation = .zero
                            }
                            if case .menu = result { openMenu() }
                        }
                    )
                }
                .overlay(alignment: trailing ? .trailing : .leading) {
                    if showHint {
                        Text("单击回桌面 · 双击多任务\n直接拖动 · 快速上滑打开菜单")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.white)
                            .multilineTextAlignment(.leading)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(.black.opacity(0.82), in: RoundedRectangle(cornerRadius: 14))
                            .frame(width: max(0, min(240, geo.size.width - 68)),
                                   alignment: trailing ? .trailing : .leading)
                            .fixedSize(horizontal: false, vertical: true)
                            .offset(x: trailing ? -58 : 58)
                            .allowsHitTesting(false)
                            .accessibilityHidden(true)
                    }
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("悬浮圆点")
                .accessibilityAddTraits(.isButton)
                .accessibilityHint("返回安卓桌面，更多操作可选择多任务和远控面板")
                .accessibilityAction { navigate(home) }
                .accessibilityAction(named: "多任务") { navigate(recents) }
                .accessibilityAction(named: "远控面板") { openMenu() }
                .position(center)
        }
        .task(id: connected) {
            showHint = connected && !seenHint
            guard showHint else { return }
            do {
                try await Task.sleep(for: .seconds(6))
                seenHint = true
                showHint = false
            } catch { }
        }
    }

    private var ball: some View {
        ZStack(alignment: .topTrailing) {
            Circle()
                .fill(.ultraThinMaterial)
                .overlay(Circle().fill(.black.opacity(0.35)))
                .overlay(Circle().strokeBorder(.white.opacity(0.42), lineWidth: 1))
                .overlay {
                    Circle().fill(.white.opacity(0.28)).frame(width: 25, height: 25)
                    Circle().fill(.white.opacity(0.94)).frame(width: 17, height: 17)
                }
                .frame(width: 42, height: 42)
                .shadow(color: .black.opacity(0.32), radius: 5, y: 2)
            if hasNotifications {
                Circle().fill(.red).frame(width: 10, height: 10)
                    .overlay(Circle().strokeBorder(.white, lineWidth: 1))
                    .offset(x: -1, y: 1)
            }
        }
        .opacity(translation == .zero ? 0.87 : 1)
    }

    private func openMenu() {
        showHint = false
        seenHint = true
        feedback()
        menu()
    }

    private func navigate(_ action: () -> Void) {
        guard connected else { return }
        showHint = false
        feedback()
        action()
    }

    private func feedback() {
        if haptics { UIImpactFeedbackGenerator(style: .light).impactOccurred() }
    }
}

private struct FloatingDock {
    let trailing: Bool
    let yFraction: CGFloat

    func center(in size: CGSize, offset: CGSize) -> CGPoint {
        let xInset = min(24, size.width / 2)
        let yInset = min(28, size.height / 2)
        let x = trailing ? size.width - xInset : xInset
        let y = yInset + yFraction * (size.height - 2 * yInset)
        return CGPoint(
            x: min(max(x + offset.width, xInset), size.width - xInset),
            y: min(max(y + offset.height, yInset), size.height - yInset)
        )
    }
}

private enum BallResult {
    case cancelled, menu, move(CGSize)
}

private struct BallGestures: UIViewRepresentable {
    let home: () -> Void
    let recents: () -> Void
    let headroom: CGFloat
    let moved: (CGSize) -> Void
    let finished: (BallResult) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        let target = context.coordinator
        let tap = UITapGestureRecognizer(target: target, action: #selector(Coordinator.singleTap))
        let double = UITapGestureRecognizer(target: target, action: #selector(Coordinator.doubleTap))
        double.numberOfTapsRequired = 2
        let pan = UIPanGestureRecognizer(target: target, action: #selector(Coordinator.pan(_:)))
        pan.maximumNumberOfTouches = 1
        tap.require(toFail: double)
        tap.require(toFail: pan)
        double.require(toFail: pan)
        view.addGestureRecognizer(tap)
        view.addGestureRecognizer(double)
        view.addGestureRecognizer(pan)
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {
        context.coordinator.control = self
    }

    @MainActor
    final class Coordinator: NSObject {
        var control: BallGestures
        private var started: TimeInterval = 0

        init(_ control: BallGestures) { self.control = control }

        @objc func singleTap() { control.home() }
        @objc func doubleTap() { control.recents() }

        @objc func pan(_ sender: UIPanGestureRecognizer) {
            // The button itself moves under the finger. Use a fixed coordinate space.
            let window = sender.view?.window
            let point = sender.translation(in: window)
            let delta = CGSize(width: point.x, height: point.y)
            switch sender.state {
            case .began:
                started = ProcessInfo.processInfo.systemUptime
                control.moved(delta)
            case .changed:
                control.moved(delta)
            case .ended:
                let open = RemoteBallGesture.opensMenu(
                    translation: delta,
                    velocity: sender.velocity(in: window),
                    elapsed: ProcessInfo.processInfo.systemUptime - started,
                    headroom: control.headroom
                )
                control.finished(open ? .menu : .move(delta))
            case .cancelled, .failed:
                control.finished(.cancelled)
            default: break
            }
        }
    }
}
