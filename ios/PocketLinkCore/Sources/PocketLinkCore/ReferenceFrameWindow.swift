import Foundation

/// A few bright outliers in an otherwise black video frame must not restore control.
/// Assumes the video-range Y plane (black = 16) and ignores narrow system edges.
public enum FrameLuminance {
    @inlinable
    public static func isBlack(width: Int, height: Int, threshold: UInt8 = 21, sample: (Int, Int) -> UInt8) -> Bool? {
        guard (64...4096).contains(width), (64...4096).contains(height) else { return nil }
        // This grid samples roughly 4,300 pixels. Stop early on ordinary content.
        var outliers = 0
        let rows = stride(from: height / 20, to: height - height / 20, by: max(1, height / 80))
        let columns = stride(from: width / 30, to: width - width / 30, by: max(1, width / 64))
        for row in rows {
            for x in columns where sample(x, row) > threshold {
                outliers += 1
                if outliers > 4 { return false }
            }
        }
        return true
    }
}

/// Input safety uses every decoded frame. Keeping an optional reference image
/// is independent and disabled by default.
public struct ReferenceFrameWindow<Thumbnail> {
    public struct Sample {
        public let thumbnail: Thumbnail
        public let date: Date
        fileprivate let time: TimeInterval
    }

    public enum Change {
        case black(Sample?)
        case recovering
        case live
        case expired
        case interrupted
    }

    private let retainReference: Bool
    private var samples: [Sample] = []
    private var expiresAt: TimeInterval?
    private var needsFirstLive = true
    public private(set) var recoveryStarted: TimeInterval?
    public private(set) var black: Bool

    public init(retainReference: Bool = false, initiallyBlack: Bool = false) {
        self.retainReference = retainReference
        self.black = initiallyBlack
    }

    /// A static protected window may send only one frame. Pause immediately.
    /// Debounce recovery only, so a single bright flash cannot re-enable touches.
    public mutating func observe(black dark: Bool, time: TimeInterval, date: Date,
                                 makeThumbnail: () -> Thumbnail?) -> Change? {
        prune(at: time)
        if dark {
            recoveryStarted = nil
            if black && !needsFirstLive { return expire(at: time) }
            needsFirstLive = false
            black = true
            let target = time - 1
            let nearest = samples.min { abs($0.time - target) < abs($1.time - target) }
            samples.removeAll()
            if nearest != nil { expiresAt = time + 30 }
            return .black(nearest)
        }

        if black {
            guard let start = recoveryStarted, (0...1.5).contains(time - start) else {
                recoveryStarted = time
                return .recovering
            }
            guard time - start >= 0.12 else { return expire(at: time) }
            recoveryStarted = nil
            expiresAt = nil
            black = false
            needsFirstLive = true
        }
        if retainReference { remember(at: time, date: date, makeThumbnail: makeThumbnail) }
        guard needsFirstLive else { return nil }
        needsFirstLive = false
        return .live
    }

    public mutating func expire(at time: TimeInterval) -> Change? {
        prune(at: time)
        guard let limit = expiresAt, time >= limit else { return nil }
        expiresAt = nil
        return .expired
    }

    /// Discard stale images and require a newly decoded picture before resuming.
    public mutating func formatChanged() -> Change? {
        let report = !needsFirstLive || recoveryStarted != nil
        samples.removeAll()
        recoveryStarted = nil
        expiresAt = nil
        needsFirstLive = true
        return report ? .interrupted : nil
    }

    private mutating func remember(at time: TimeInterval, date: Date, makeThumbnail: () -> Thumbnail?) {
        if let last = samples.last, time - last.time < 0.24 { return }
        guard let image = makeThumbnail() else { return }
        samples.append(Sample(thumbnail: image, date: date, time: time))
        if samples.count > 8 { samples.removeFirst() }
    }

    private mutating func prune(at time: TimeInterval) {
        samples.removeAll { !(0...2).contains(time - $0.time) }
    }
}
