import Foundation

/// State changes are based on decoded images only. Missing packets are not black frames.
public struct ReferenceFrameWindow<Thumbnail> {
    public struct Sample {
        public let thumbnail: Thumbnail
        public let date: Date
        fileprivate let time: TimeInterval
    }

    public enum Change {
        case black(Sample?)
        case live
        case expired
    }

    private var samples: [Sample] = []
    private var candidateSince: TimeInterval?
    private var expiresAt: TimeInterval?
    private var needsFirstLive = true
    public private(set) var black = false

    public init() {}

    /// Time is monotonic. Wall-clock dates only label the read-only reference.
    public mutating func observe(black dark: Bool, time: TimeInterval, date: Date,
                                 makeThumbnail: () -> Thumbnail?) -> Change? {
        prune(at: time)
        if dark == black {
            candidateSince = nil
            if black { return expire(at: time) }
            remember(at: time, date: date, makeThumbnail: makeThumbnail)
            guard needsFirstLive else { return nil }
            needsFirstLive = false
            return .live
        }

        // Do not treat a single flash, delayed callback or a decoder stall as a transition.
        guard let onset = candidateSince, (0...0.85).contains(time - onset) else {
            candidateSince = time
            return expire(at: time)
        }
        guard time - onset >= 0.12 else { return expire(at: time) }
        candidateSince = nil
        black = dark
        if dark {
            let target = onset - 1
            let nearest = samples.min { abs($0.time - target) < abs($1.time - target) }
            samples.removeAll()
            if nearest != nil { expiresAt = onset + 30 }
            return .black(nearest)
        }

        expiresAt = nil
        needsFirstLive = false
        remember(at: time, date: date, makeThumbnail: makeThumbnail)
        return .live
    }

    public mutating func expire(at time: TimeInterval) -> Change? {
        prune(at: time)
        guard let limit = expiresAt, time >= limit else { return nil }
        expiresAt = nil
        return .expired
    }

    /// Discard old orientation/codec images without unlocking a still-black session.
    public mutating func formatChanged() -> Change? {
        samples.removeAll()
        candidateSince = nil
        expiresAt = nil
        return black ? .expired : nil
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
