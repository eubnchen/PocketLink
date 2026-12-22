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

    @AppStorage("pl_seen_floating_gestures_v4") private var seenHint = false
    @AppStorage("pl_ball_trailing") private var trailing = true
    @AppStorage("pl_ball_height_fraction") private var heightFraction = 0.62
    @State private var showHint = false
    @State private var translation = CGSize.zero
    @State private var moving = false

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
                        beganMoving: {
                            showHint = false
                            moving = true
                            feedback()
                        },
                        moved: { delta in
                            translation = delta
                        },
                        finished: { result in
                            moving = false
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
                        Text("单击回桌面 · 双击多任务\n上拉打开菜单 · 长按后拖动")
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
                .overlay(
                    Circle().fill(
                        LinearGradient(
                            colors: [
                                Color.white.opacity(0.30),
                                Color.black.opacity(0.22),
                                Color.white.opacity(0.10)
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                    )
                )
                .overlay(
                    Circle().strokeBorder(
                        LinearGradient(
                            colors: [
                                Color.white.opacity(0.86),
                                DashboardInk.cyan.opacity(0.34),
                                Color.white.opacity(0.26)
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1.25
                    )
                )
                .overlay {
                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [.white.opacity(0.42), .white.opacity(0.10)],
                                center: .topLeading,
                                startRadius: 2,
                                endRadius: 14
                            )
                        )
                        .frame(width: 26, height: 26)
                    Circle()
                        .fill(
                            LinearGradient(
                                colors: [.white, Color(white: 0.90)],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )
                        .frame(width: 16, height: 16)
                        .shadow(color: .white.opacity(0.45), radius: 3)
                }
                .frame(width: 44, height: 44)
                .shadow(color: .black.opacity(0.38), radius: 10, y: 4)
            if hasNotifications {
                Circle()
                    .fill(DashboardInk.coral)
                    .frame(width: 10, height: 10)
                    .overlay(Circle().strokeBorder(.white, lineWidth: 1.25))
                    .shadow(color: DashboardInk.coral.opacity(0.6), radius: 4)
                    .offset(x: -1, y: 1)
            }
        }
        .scaleEffect(moving ? 1.15 : 1)
        .opacity(moving ? 1 : 0.90)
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
    let beganMoving: () -> Void
    let moved: (CGSize) -> Void
    let finished: (BallResult) -> Void

    func makeUIView(context: Context) -> Surface {
        let surface = Surface()
        surface.control = self
        return surface
    }

    func updateUIView(_ view: Surface, context: Context) {
        view.control = self
    }

    static func dismantleUIView(_ view: Surface, coordinator: Void) {
        view.reset()
        view.control = nil
    }

    // Only this 48pt view owns the touch, including the part of a pull that
    // leaves its bounds. No recognizer on the full-screen Android touch surface.
    @MainActor
    final class Surface: UIView {
        var control: BallGestures?
        private var gesture: RemoteBallGesture?
        private var origin = CGPoint.zero
        private var holding: Task<Void, Never>?
        private var singleTap: Task<Void, Never>?
        private var secondTap = false

        override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
            guard let touch = touches.first, let control, let window else { return }
            origin = touch.location(in: window)
            gesture = RemoteBallGesture(headroom: min(control.headroom, origin.y))
            secondTap = singleTap != nil
            singleTap?.cancel()
            singleTap = nil
            holding?.cancel()
            holding = Task { @MainActor [weak self] in
                do { try await Task.sleep(for: .seconds(RemoteBallGesture.holdDuration)) }
                catch { return }
                guard let self, self.window != nil, self.gesture?.hold() == .beginMove else { return }
                self.control?.beganMoving()
            }
        }

        override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
            update(touches, ended: false)
        }

        override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
            holding?.cancel()
            holding = nil
            update(touches, ended: true)
            gesture = nil
        }

        override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
            reset()
            control?.finished(.cancelled)
        }

        func reset() {
            holding?.cancel()
            holding = nil
            singleTap?.cancel()
            singleTap = nil
            secondTap = false
            gesture = nil
        }

        private func update(_ touches: Set<UITouch>, ended: Bool) {
            guard let touch = touches.first, let window else { return }
            let point = touch.location(in: window)
            let delta = CGSize(width: point.x - origin.x, height: point.y - origin.y)
            guard let action = gesture?.update(delta, ended: ended) else { return }
            switch action {
            case .none, .beginMove: break
            case .menu:
                reset()
                control?.finished(.menu)
            case .drag(let offset): control?.moved(offset)
            case .drop(let offset): control?.finished(.move(offset))
            case .tap:
                if secondTap {
                    control?.recents()
                } else {
                    singleTap = Task { @MainActor [weak self] in
                        do { try await Task.sleep(for: .seconds(RemoteBallGesture.doubleTapInterval)) }
                        catch { return }
                        guard let self else { return }
                        self.singleTap = nil
                        if self.window != nil { self.control?.home() }
                    }
                }
            }
        }
    }
}
