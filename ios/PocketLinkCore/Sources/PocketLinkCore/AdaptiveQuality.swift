import Foundation

/// The user's selected preset is always the ceiling. Only real, regularly spaced
/// telemetry samples count. Lock-state probes and old counters cannot fill a window.
public struct AdaptiveQuality: Sendable {
    public private(set) var ceiling: Int
    public private(set) var level: Int
    private var bad = 0
    private var good = 0
    private var previousDrops: Int?
    private var lastSample: TimeInterval?
    private var allowRaiseAt: TimeInterval = 0

    public init(ceiling: Int) {
        self.ceiling = max(0, ceiling)
        self.level = self.ceiling
    }

    public mutating func resetSamples() {
        bad = 0
        good = 0
        previousDrops = nil
        lastSample = nil
    }

    /// A failed high-resolution start should not be retried at the same bitrate.
    @discardableResult
    public mutating func lowerForStartup(at time: TimeInterval) -> Int? {
        guard level > 0 else { return nil }
        level = level >= 2 ? 1 : 0
        allowRaiseAt = time + 90
        resetSamples()
        return level
    }

    public mutating func observe(rtt: Int, dropped: Int, at time: TimeInterval) -> Int? {
        guard rtt >= 0, dropped >= 0 else { return nil }
        if let lastSample {
            guard time - lastSample >= 2.5 else { return nil }
            if time - lastSample > 7 { resetSamples() }
        }
        lastSample = time
        let delta = previousDrops.map { dropped >= $0 ? dropped - $0 : 0 } ?? 0
        previousDrops = dropped
        bad = rtt >= 380 || delta >= 8 ? bad + 1 : 0
        good = rtt <= 170 && delta == 0 ? good + 1 : 0
        if bad >= 3 && level > 0 {
            level -= 1
            allowRaiseAt = time + 45
        } else if good >= 15 && level < ceiling && time >= allowRaiseAt {
            level += 1
        } else {
            return nil
        }
        resetSamples()
        return level
    }
}
