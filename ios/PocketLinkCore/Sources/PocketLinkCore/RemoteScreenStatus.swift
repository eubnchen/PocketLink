/// An absent lockState denotes an older host. Explicit unknown states fail closed.
public struct RemoteScreenStatus: Equatable, Sendable {
    public enum Lock: String, Sendable {
        case open, showing, unknown
        case authenticationRequired = "auth_required"
    }

    public private(set) var lock: Lock? = nil
    public private(set) var screenOn: Bool?
    private var hasReportedPower = false
    public private(set) var waitingForPicture = true
    public private(set) var black = false

    public init() {}

    public var acceptsInput: Bool {
        (lock == nil || lock == .open) && (!hasReportedPower || screenOn == true) &&
            !waitingForPicture && !black
    }

    /// A locked or resynchronizing device should never get the protected-app dialog.
    public var showsBlackScreenControls: Bool {
        black && !waitingForPicture && (lock == nil || lock == .open)
    }

    /// On an awake host, wait for a visible frame from this lock transition.
    /// A sleeping host can report a real lock without producing any video.
    public var canCheckLock: Bool {
        guard lock == .authenticationRequired || lock == .showing, let screenOn else { return false }
        return !screenOn || (!waitingForPicture && !black)
    }

    /// Confirmed keyguard auth lock (from Android KeyguardManager over the authenticated
    /// control channel) allows Face ID auto-unlock even if FLAG_SECURE blanks the PIN pad.
    public var canAutoUnlock: Bool {
        guard let screenOn else { return false }
        switch lock {
        case .authenticationRequired:
            return true
        case .showing:
            return !screenOn || (!waitingForPicture && !black)
        case .open, .unknown, nil:
            return false
        }
    }

    public var canRequestDismissal: Bool {
        lock == .showing && screenOn == true && !waitingForPicture && !black
    }

    /// A heartbeat may precede the first fresh frame of the unlocked screen.
    @discardableResult
    public mutating func updateLock(_ value: String?, screenOn: Bool? = nil) -> Bool {
        let previousOn = self.screenOn
        let previous = lock
        let wasLocked = previous != nil && previous != .open
        // Android can sleep before its keyguard appears. Never re-use the
        // last visible frame on wake, even if both lock reports say "open".
        let resumed = (hasReportedPower || wasLocked) && previousOn != true && screenOn == true
        self.screenOn = screenOn
        if screenOn != nil { hasReportedPower = true }
        // Preserve legacy behavior only for fields this host has never sent.
        if value != nil || previous != nil {
            lock = value.flatMap(Lock.init(rawValue:)) ?? .unknown
        }
        let enteredSwipe = lock == .showing && (previous == .open || previous == .unknown || previous == nil)
        let newLock = (lock == .authenticationRequired || enteredSwipe) && previous != lock &&
            screenOn == true && !waitingForPicture
        if resumed || newLock || (wasLocked && lock == .open) {
            waitingForPicture = true
            return true
        }
        return false
    }

    public mutating func awaitPicture() {
        waitingForPicture = true
    }

    /// Update both flags together so a black keyframe never briefly allows input.
    public mutating func decodedPicture(black: Bool) {
        self.black = black
        waitingForPicture = false
    }
}
