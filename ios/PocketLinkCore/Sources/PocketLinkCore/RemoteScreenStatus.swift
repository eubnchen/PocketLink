/// An absent lockState denotes an older host. Explicit unknown states fail closed.
public struct RemoteScreenStatus: Equatable, Sendable {
    public enum Lock: String, Sendable {
        case open, showing, unknown
        case authenticationRequired = "auth_required"
    }

    public private(set) var lock: Lock? = nil
    public private(set) var waitingForPicture = true
    public private(set) var black = false

    public init() {}

    public var acceptsInput: Bool {
        (lock == nil || lock == .open) && !waitingForPicture && !black
    }

    /// A locked or resynchronizing device should never get the protected-app dialog.
    public var showsBlackScreenControls: Bool {
        black && !waitingForPicture && (lock == nil || lock == .open)
    }

    public var canRequestDismissal: Bool {
        lock == .showing && !black
    }

    /// A heartbeat may precede the first fresh frame of the unlocked screen.
    @discardableResult
    public mutating func updateLock(_ value: String?) -> Bool {
        guard let value else { return false }
        let previous = lock
        lock = Lock(rawValue: value) ?? .unknown
        if let previous, previous != .open, lock == .open {
            waitingForPicture = true
            return true
        }
        return false
    }

    public mutating func receivedKeyframe() {
        waitingForPicture = false
    }

    public mutating func setBlack(_ value: Bool) {
        black = value
    }
}
