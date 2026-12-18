import SwiftUI
import UIKit

/// Lives in the flexible space above the typing bar, so the iOS keyboard,
/// rotation and input bar all resize the same area without changing the dock.
struct FloatingRemoteButton: View {
    let connected: Bool
    let hasNotifications: Bool
    let haptics: Bool
    let home: () -> Void
    let recents: () -> Void
    let menu: () -> Void

    @AppStorage("pl_seen_floating_gestures_v2") private var seenHint = false
    @State private var showHint = false
    @State private var dock = FloatingDock()
    @State private var translation = CGSize.zero
    @State private var phase = HoldPhase.idle
    @State private var progress: CGFloat = 0

    var body: some View {
        GeometryReader { geo in
            let center = dock.center(in: geo.size, offset: translation)
            ZStack(alignment: .topTrailing) {
                Circle()
                    .fill(.ultraThinMaterial)
                    .overlay(Circle().stroke(.white.opacity(0.35), lineWidth: 1))
                    .overlay {
                        if phase == .moving {
                            Image(systemName: "arrow.up.and.down.and.arrow.left.and.right")
                                .font(.headline)
                                .foregroundStyle(.cyan)
                        } else {
                            Circle().fill(.white.opacity(0.9)).frame(width: 18, height: 18)
                        }
                    }
                    .shadow(color: .black.opacity(0.45), radius: 6, y: 2)
                if hasNotifications {
                    Circle().fill(.red).frame(width: 10, height: 10)
                        .offset(x: -2, y: 2)
                }
            }
            .frame(width: 48, height: 48)
            .overlay {
                if phase != .idle {
                    Circle()
                        .trim(from: 0, to: phase == .moving ? 1 : progress)
                        .stroke(phase == .menuReady ? Color.green : Color.cyan,
                                style: StrokeStyle(lineWidth: 3, lineCap: .round))
                        .rotationEffect(.degrees(-90))
                }
            }
            .overlay {
                // Keep recognizers on the 48 pt target, not the full-screen position wrapper.
                BallGestures(
                    home: { navigate(home) },
                    recents: { navigate(recents) },
                    phaseChanged: updatePhase,
                    moved: { translation = $0 },
                    finished: { result in
                        phase = .idle
                        progress = 0
                        if case .move(let delta) = result {
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
                                dock.move(in: geo.size, offset: delta)
                                translation = .zero
                            }
                        } else {
                            translation = .zero
                            if case .menu = result { menu() }
                        }
                    }
                )
            }
            .overlay(alignment: dock.trailing ? .trailing : .leading) {
                if let hint {
                    Text(hint)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.leading)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(.black.opacity(0.8), in: RoundedRectangle(cornerRadius: 12))
                        .frame(width: max(0, min(240, geo.size.width - 68)),
                               alignment: dock.trailing ? .trailing : .leading)
                        .fixedSize(horizontal: true, vertical: true)
                        .offset(x: dock.trailing ? -58 : 58)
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
            .accessibilityAction(named: "远控面板") { menu() }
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

    private var hint: String? {
        switch phase {
        case .idle:
            return showHint ? "单击回桌面 · 双击多任务\n按住 3 秒打开菜单，5 秒拖动" : nil
        case .pressing: return "按住 3 秒打开菜单，5 秒拖动"
        case .menuReady: return "松开打开菜单，继续按住可拖动"
        case .moving: return nil
        }
    }

    private func updatePhase(_ next: HoldPhase) {
        phase = next
        showHint = false
        switch next {
        case .pressing:
            withAnimation(.linear(duration: HoldPhase.untilMenu)) { progress = 1 }
        case .menuReady:
            feedback()
            withAnimation(.linear(duration: HoldPhase.untilMove)) { progress = 0 }
        case .moving:
            feedback()
        case .idle: break
        }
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
    var trailing = true
    var yFraction: CGFloat = 0.62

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

    mutating func move(in size: CGSize, offset: CGSize) {
        let point = center(in: size, offset: offset)
        trailing = point.x >= size.width / 2
        if size.height > 56 {
            yFraction = (point.y - 28) / (size.height - 56)
        }
    }
}

private enum HoldPhase {
    case idle, pressing, menuReady, moving

    static let touchDelay = 0.35
    static let menuDelay = 3.0
    static let moveDelay = 5.0
    static let untilMenu = menuDelay - touchDelay
    static let untilMove = moveDelay - menuDelay
}
private enum HoldResult {
    case cancelled, menu, move(CGSize)

    static func released(after elapsed: TimeInterval, offset: CGSize?) -> Self {
        if let offset { return .move(offset) }
        return (HoldPhase.menuDelay..<HoldPhase.moveDelay).contains(elapsed) ? .menu : .cancelled
    }
}

private struct BallGestures: UIViewRepresentable {
    let home: () -> Void
    let recents: () -> Void
    let phaseChanged: (HoldPhase) -> Void
    let moved: (CGSize) -> Void
    let finished: (HoldResult) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        let target = context.coordinator
        let tap = UITapGestureRecognizer(target: target, action: #selector(Coordinator.singleTap))
        let double = UITapGestureRecognizer(target: target, action: #selector(Coordinator.doubleTap))
        double.numberOfTapsRequired = 2
        let hold = UILongPressGestureRecognizer(target: target, action: #selector(Coordinator.hold(_:)))
        hold.minimumPressDuration = HoldPhase.touchDelay
        hold.allowableMovement = 20
        tap.require(toFail: double)
        tap.require(toFail: hold)
        double.require(toFail: hold)
        view.addGestureRecognizer(tap)
        view.addGestureRecognizer(double)
        view.addGestureRecognizer(hold)
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {
        context.coordinator.control = self
    }

    static func dismantleUIView(_ view: UIView, coordinator: Coordinator) {
        coordinator.timer?.cancel()
    }

    @MainActor
    final class Coordinator: NSObject {
        var control: BallGestures
        var timer: Task<Void, Never>?
        private var dragOrigin: CGPoint?
        private var started: TimeInterval = 0

        init(_ control: BallGestures) { self.control = control }

        @objc func singleTap() { control.home() }
        @objc func doubleTap() { control.recents() }

        @objc func hold(_ sender: UILongPressGestureRecognizer) {
            let now = ProcessInfo.processInfo.systemUptime
            switch sender.state {
            case .began:
                started = now - sender.minimumPressDuration
                dragOrigin = nil
                control.phaseChanged(.pressing)
                timer = Task { [weak self, weak sender] in
                    do {
                        try await Task.sleep(for: .seconds(HoldPhase.untilMenu))
                        self?.control.phaseChanged(.menuReady)
                        try await Task.sleep(for: .seconds(HoldPhase.untilMove))
                        guard let sender else { return }
                        self?.dragOrigin = sender.location(in: nil)
                        self?.control.phaseChanged(.moving)
                    } catch { }
                }
            case .changed:
                if let delta = offset(of: sender) { control.moved(delta) }
            case .ended:
                timer?.cancel()
                control.finished(.released(after: now - started, offset: offset(of: sender)))
            case .cancelled, .failed:
                timer?.cancel()
                control.finished(.cancelled)
            default: break
            }
        }

        private func offset(of sender: UILongPressGestureRecognizer) -> CGSize? {
            guard let origin = dragOrigin else { return nil }
            let point = sender.location(in: nil)
            return CGSize(width: point.x - origin.x, height: point.y - origin.y)
        }
    }
}
