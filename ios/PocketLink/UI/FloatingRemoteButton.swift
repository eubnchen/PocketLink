import PocketLinkCore
import SwiftUI
import UIKit

/// The available space tracks the typing bar, keyboard and orientation. Store the
/// dock as a fraction so showing the keyboard never overwrites the chosen position.
struct FloatingRemoteButton: View {
    let connected: Bool
    let hasNotifications: Bool
    let haptics: Bool
    let appearance: FloatingBallAppearance
    let home: () -> Void
    let recents: () -> Void
    let menu: () -> Void

    @AppStorage("pl_seen_floating_gestures_v4") private var seenHint = false
    @AppStorage("pl_ball_trailing") private var trailing = true
    @AppStorage("pl_ball_height_fraction") private var heightFraction = 0.62
    @Environment(\.appEnglish) private var isEn
    @State private var showHint = false
    @State private var translation = CGSize.zero
    @State private var moving = false
    @State private var touching = false
    @State private var resting = false
    @State private var pullProgress: CGFloat = 0
    @State private var idleTask: Task<Void, Never>?

    private var edgeTuckOffset: CGFloat {
        guard resting && !touching && !moving && !showHint else { return 0 }
        let tuck: CGFloat = appearance == .liquidOrb ? 10 : 4
        return trailing ? tuck : -tuck
    }

    var body: some View {
        GeometryReader { geo in
            let dock = FloatingDock(trailing: trailing, yFraction: CGFloat(heightFraction))
            let center = dock.center(in: geo.size, offset: translation)
            let rest = dock.center(in: geo.size, offset: .zero)

            controlVisual
                .frame(width: 52, height: 56)
                .overlay(alignment: .top) {
                    if pullProgress > 0.08 && !moving {
                        pullArcIndicator
                            .offset(y: -24 - pullProgress * 10)
                            .transition(.opacity.combined(with: .scale(scale: 0.85)))
                            .allowsHitTesting(false)
                    }
                }
                .overlay {
                    // Keep all recognizers on the small target so touches elsewhere,
                    // including Android's edge-back gestures, reach TouchOverlayView.
                    BallGestures(
                        home: { navigate(home) },
                        recents: { navigate(recents) },
                        headroom: rest.y,
                        touchActive: { active in
                            touching = active
                            if active {
                                wakeNow()
                            } else {
                                withAnimation(.spring(response: 0.28, dampingFraction: 0.80)) {
                                    pullProgress = 0
                                }
                                scheduleIdleRest()
                            }
                        },
                        pullChanged: { progress in
                            pullProgress = progress
                        },
                        beganMoving: {
                            showHint = false
                            moving = true
                            pullProgress = 0
                            wakeNow()
                            feedback(.medium)
                        },
                        moved: { delta in
                            translation = delta
                        },
                        finished: { result in
                            moving = false
                            touching = false
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.80)) {
                                pullProgress = 0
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
                            scheduleIdleRest()
                        }
                    )
                }
                .overlay(alignment: trailing ? .trailing : .leading) {
                    if showHint {
                        Text(L("单击回桌面 · 双击多任务\n上拉打开菜单 · 长按后拖动",
                               "Tap: Home · Double-tap: Recents\nPull up: Panel · Hold & drag: Move", en: isEn))
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.white)
                            .multilineTextAlignment(.leading)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(.black.opacity(0.82), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 14, style: .continuous)
                                    .strokeBorder(.white.opacity(0.22), lineWidth: 0.8)
                            )
                            .frame(width: max(0, min(240, geo.size.width - 68)),
                                   alignment: trailing ? .trailing : .leading)
                            .fixedSize(horizontal: false, vertical: true)
                            .offset(x: trailing ? -58 : 58)
                            .allowsHitTesting(false)
                            .accessibilityHidden(true)
                    }
                }
                .offset(x: edgeTuckOffset)
                .animation(.spring(response: 0.36, dampingFraction: 0.84), value: resting)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("悬浮 Home 键")
                .accessibilityAddTraits(.isButton)
                .accessibilityHint("返回安卓桌面，更多操作可选择多任务和远控面板")
                .accessibilityAction { navigate(home) }
                .accessibilityAction(named: "多任务") { navigate(recents) }
                .accessibilityAction(named: "远控面板") { openMenu() }
                .position(center)
        }
        .task(id: connected) {
            if connected {
                scheduleIdleRest()
            } else {
                idleTask?.cancel()
                resting = false
            }
            showHint = connected && !seenHint
            guard showHint else { return }
            do {
                try await Task.sleep(for: .seconds(6))
                seenHint = true
                showHint = false
                scheduleIdleRest()
            } catch {}
        }
        .onDisappear {
            idleTask?.cancel()
            idleTask = nil
        }
    }

    @ViewBuilder
    private var controlVisual: some View {
        switch appearance {
        case .liquidOrb:
            liquidOrbVisual
        case .edgePill:
            edgePillVisual
        }
    }

    private var liquidOrbVisual: some View {
        ZStack {
            // Instant luminous wake halo on finger touch (concentric with orb)
            Circle()
                .strokeBorder(
                    LinearGradient(
                        colors: [.white.opacity(0.85), DashboardInk.cyan.opacity(0.65)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 1.5
                )
                .frame(width: 44, height: 44)
                .scaleEffect(touching || moving ? 1.28 : 0.90)
                .opacity(touching || moving ? 0.58 : 0.0)
                .animation(.spring(response: 0.28, dampingFraction: 0.72), value: touching)
                .animation(.spring(response: 0.28, dampingFraction: 0.72), value: moving)

            Circle()
                .fill(.ultraThinMaterial)
                .overlay(
                    Circle().fill(
                        LinearGradient(
                            colors: [
                                Color.white.opacity(touching || moving ? 0.42 : 0.28),
                                Color.black.opacity(0.24),
                                Color.white.opacity(0.12)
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
                                Color.white.opacity(touching || moving ? 0.96 : 0.82),
                                DashboardInk.cyan.opacity(touching || moving ? 0.56 : 0.30),
                                Color.white.opacity(0.28)
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: touching || moving ? 1.5 : 1.15
                    )
                )
                .overlay {
                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [.white.opacity(0.46), .white.opacity(0.10)],
                                center: .topLeading,
                                startRadius: 2,
                                endRadius: 15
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
                        .frame(width: touching ? 18 : 15, height: touching ? 18 : 15)
                        .shadow(color: .white.opacity(0.60), radius: touching ? 6 : 3)
                }
                .overlay(alignment: .topTrailing) {
                    if hasNotifications {
                        Circle()
                            .fill(DashboardInk.coral)
                            .frame(width: 10, height: 10)
                            .overlay(Circle().strokeBorder(.white, lineWidth: 1.25))
                            .shadow(color: DashboardInk.coral.opacity(0.6), radius: 4)
                            .offset(x: -1, y: 1)
                    }
                }
                .frame(width: 44, height: 44)
                .shadow(color: .black.opacity(resting ? 0.22 : 0.40), radius: resting ? 6 : 12, y: 4)
        }
        .scaleEffect(moving ? 1.16 : (touching ? 1.07 : (resting ? 0.94 : 1.0)))
        .opacity(moving || touching ? 1.0 : (resting ? 0.42 : 0.92))
        .animation(.spring(response: 0.26, dampingFraction: 0.78), value: touching)
        .animation(.spring(response: 0.26, dampingFraction: 0.78), value: moving)
    }

    private var edgePillVisual: some View {
        ZStack(alignment: trailing ? .trailing : .leading) {
            HStack(spacing: 0) {
                if trailing { Spacer(minLength: 0) }
                ZStack(alignment: .top) {
                    Capsule()
                        .fill(.ultraThinMaterial)
                        .overlay(
                            Capsule().fill(
                                LinearGradient(
                                    colors: [
                                        Color.white.opacity(touching || moving ? 0.50 : 0.32),
                                        Color.black.opacity(0.24),
                                        DashboardInk.cyan.opacity(touching || moving ? 0.28 : 0.10)
                                    ],
                                    startPoint: .top,
                                    endPoint: .bottom
                                )
                            )
                        )
                        .overlay(
                            Capsule().strokeBorder(
                                LinearGradient(
                                    colors: [.white.opacity(0.90), .white.opacity(0.28)],
                                    startPoint: .top,
                                    endPoint: .bottom
                                ),
                                lineWidth: 1
                            )
                        )
                        .overlay {
                            Capsule()
                                .fill(Color.white.opacity(touching || moving ? 0.96 : 0.80))
                                .frame(width: 3.5, height: touching || moving ? 26 : 20)
                                .shadow(color: .white.opacity(0.55), radius: 4)
                        }
                        .frame(width: touching || moving ? 16 : 12, height: touching || moving ? 54 : 48)
                        .shadow(color: .black.opacity(resting ? 0.20 : 0.38), radius: 8, y: 3)

                    if hasNotifications {
                        Circle()
                            .fill(DashboardInk.coral)
                            .frame(width: 8, height: 8)
                            .overlay(Circle().strokeBorder(.white, lineWidth: 1))
                            .offset(y: -4)
                    }
                }
                .padding(trailing ? .trailing : .leading, 6)
                if !trailing { Spacer(minLength: 0) }
            }
        }
        .scaleEffect(moving ? 1.12 : (touching ? 1.05 : 1.0))
        .opacity(moving || touching ? 1.0 : (resting ? 0.44 : 0.90))
        .animation(.spring(response: 0.26, dampingFraction: 0.78), value: touching)
        .animation(.spring(response: 0.26, dampingFraction: 0.78), value: moving)
    }

    private var pullArcIndicator: some View {
        Image(systemName: "chevron.compact.up")
            .font(.system(size: 16, weight: .bold))
            .foregroundStyle(.white.opacity(0.55 + Double(pullProgress) * 0.45))
            .padding(.horizontal, 9)
            .padding(.vertical, 4)
            .background(.ultraThinMaterial, in: Capsule())
            .overlay(Capsule().strokeBorder(.white.opacity(0.45), lineWidth: 0.8))
            .shadow(color: DashboardInk.cyan.opacity(Double(pullProgress) * 0.55), radius: 8)
    }

    private func wakeNow() {
        idleTask?.cancel()
        idleTask = nil
        if resting {
            withAnimation(.spring(response: 0.28, dampingFraction: 0.78)) {
                resting = false
            }
        }
    }

    private func scheduleIdleRest() {
        idleTask?.cancel()
        guard connected, !moving, !touching, !showHint else {
            resting = false
            return
        }
        idleTask = Task { @MainActor in
            do { try await Task.sleep(for: .milliseconds(2500)) } catch { return }
            guard !Task.isCancelled, connected, !moving, !touching, !showHint else { return }
            withAnimation(.easeInOut(duration: 0.42)) {
                resting = true
            }
        }
    }

    private func openMenu() {
        showHint = false
        seenHint = true
        wakeNow()
        feedback(.light)
        menu()
    }

    private func navigate(_ action: () -> Void) {
        guard connected else { return }
        showHint = false
        wakeNow()
        feedback(.light)
        action()
        scheduleIdleRest()
    }

    private func feedback(_ style: UIImpactFeedbackGenerator.FeedbackStyle = .light) {
        if haptics { UIImpactFeedbackGenerator(style: style).impactOccurred() }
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
    let touchActive: (Bool) -> Void
    let pullChanged: (CGFloat) -> Void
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

    // Only this small target owns the touch, including the part of a pull that
    // leaves its bounds. No recognizer on the full-screen Android touch surface.
    @MainActor
    final class Surface: UIView {
        var control: BallGestures?
        private var gesture: RemoteBallGesture?
        private var origin = CGPoint.zero
        private var pullThreshold: CGFloat = 24
        private var holding: Task<Void, Never>?
        private var singleTap: Task<Void, Never>?
        private var secondTap = false

        override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
            guard let touch = touches.first, let control, let window else { return }
            origin = touch.location(in: window)
            let room = min(control.headroom, origin.y)
            pullThreshold = min(24, max(12, room * 0.5))
            gesture = RemoteBallGesture(headroom: room)
            control.touchActive(true)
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
            control?.touchActive(false)
        }

        override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
            reset()
            control?.touchActive(false)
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
            case .none:
                if !ended && delta.height < -6 && (-delta.height) >= abs(delta.width) {
                    let progress = min(1, max(0, (-delta.height - 6) / max(10, pullThreshold)))
                    control?.pullChanged(progress)
                } else if ended {
                    control?.pullChanged(0)
                }
            case .beginMove:
                control?.pullChanged(0)
            case .menu:
                reset()
                control?.pullChanged(0)
                control?.finished(.menu)
            case .drag(let offset):
                control?.moved(offset)
            case .drop(let offset):
                control?.finished(.move(offset))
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
