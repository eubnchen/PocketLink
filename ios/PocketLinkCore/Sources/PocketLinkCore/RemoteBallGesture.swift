import Foundation

/// The same pan moves the dock or opens the menu. Classify only on release
/// so the user can still place the button by slowing down or changing direction.
public enum RemoteBallGesture {
    public static func opensMenu(
        translation: CGSize,
        velocity: CGPoint,
        elapsed: TimeInterval,
        headroom: CGFloat
    ) -> Bool {
        // At the top of a landscape screen there may be less than a full
        // button's worth of space for a flick.
        let threshold = min(42, max(18, headroom * 0.65))
        let up = -translation.height
        guard elapsed >= 0, elapsed <= 0.40,
              up >= threshold, up >= abs(translation.width) * 1.6,
              velocity.y < 0, -velocity.y >= abs(velocity.x)
        else { return false }

        // A short, brisk stroke may decelerate just before the finger lifts.
        return -velocity.y >= 240 || (elapsed <= 0.22 && up >= 330 * CGFloat(elapsed))
    }
}
