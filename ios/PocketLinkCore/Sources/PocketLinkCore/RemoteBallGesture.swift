import CoreGraphics
import Foundation

/// One touch has one intent. Movement before the hold deadline cancels
/// repositioning, even if a slow pull pauses before reaching the menu threshold.
public struct RemoteBallGesture {
    public static let holdDuration: TimeInterval = 0.4
    public static let doubleTapInterval: TimeInterval = 0.28

    public enum Action: Equatable {
        case none, tap, menu, beginMove, drag(CGSize), drop(CGSize)
    }

    private enum Phase { case pending, pulling, moving, ended }
    private var phase: Phase = .pending
    private let pullDistance: CGFloat

    public init(headroom: CGFloat) {
        // Leave enough room for a pull even when the dock is at the top.
        pullDistance = min(24, max(12, headroom * 0.5))
    }

    /// Called by the stationary hold timer. This cannot take over an active pull.
    public mutating func hold() -> Action {
        guard phase == .pending else { return .none }
        phase = .moving
        return .beginMove
    }

    /// Translation always refers to the original touch point in window coordinates.
    public mutating func update(_ delta: CGSize, ended: Bool = false) -> Action {
        defer { if ended { phase = .ended } }
        switch phase {
        case .ended: return .none
        case .moving: return ended ? .drop(delta) : .drag(delta)
        case .pending:
            // Ignore natural finger jitter, but commit to a pull before a slow
            // gesture can be taken over by the long-press timer.
            if hypot(delta.width, delta.height) < 7 { return ended ? .tap : .none }
            phase = .pulling
        case .pulling: break
        }

        let up = -delta.height
        if up >= pullDistance, up >= abs(delta.width) {
            phase = .ended
            return .menu
        }
        return .none
    }
}
