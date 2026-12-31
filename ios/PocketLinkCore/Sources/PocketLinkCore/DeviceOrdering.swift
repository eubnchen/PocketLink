import Foundation

/// Pure ordering and default-home-device resolution logic shared by iOS UI and tests.
public enum DeviceOrdering {

    /// Index of the visual center slot for a carousel of `count` devices (e.g., 1 for 3 devices).
    public static func centerIndex(count: Int) -> Int {
        guard count > 0 else { return 0 }
        return count / 2
    }

    /// Moves the element matching `id` by `delta` (-1 = left/up, +1 = right/down).
    public static func moveByDelta(ids: [String], id: String, delta: Int) -> [String] {
        guard delta != 0, let from = ids.firstIndex(of: id) else { return ids }
        let target = max(0, min(ids.count - 1, from + delta))
        return move(ids: ids, fromIndex: from, toIndex: target)
    }

    /// Moves an element from `fromIndex` to `toIndex` (inclusive target index in resulting array).
    public static func move(ids: [String], fromIndex: Int, toIndex: Int) -> [String] {
        guard ids.indices.contains(fromIndex) else { return ids }
        let clampedTo = max(0, min(ids.count - 1, toIndex))
        guard fromIndex != clampedTo else { return ids }
        var copy = ids
        let item = copy.remove(at: fromIndex)
        copy.insert(item, at: clampedTo)
        return copy
    }

    /// SwiftUI `List.onMove(perform:)` compatible reorder helper.
    public static func moveOffsets(ids: [String], fromOffsets: IndexSet, toOffset: Int) -> [String] {
        guard !ids.isEmpty, !fromOffsets.isEmpty else { return ids }
        let validOffsets = fromOffsets.filter { ids.indices.contains($0) }.sorted()
        guard !validOffsets.isEmpty else { return ids }

        var copy = ids
        let moving = validOffsets.map { copy[$0] }
        let clampedDest = max(0, min(ids.count, toOffset))
        let removedBeforeDest = validOffsets.filter { $0 < clampedDest }.count
        for idx in validOffsets.reversed() {
            copy.remove(at: idx)
        }
        let insertAt = max(0, min(copy.count, clampedDest - removedBeforeDest))
        copy.insert(contentsOf: moving, at: insertAt)
        return copy
    }

    /// Moves `id` to the center slot (`count / 2`), useful for placing a primary phone in the middle.
    public static func moveToCenter(ids: [String], id: String) -> [String] {
        guard let from = ids.firstIndex(of: id), ids.count >= 3 else { return ids }
        return move(ids: ids, fromIndex: from, toIndex: centerIndex(count: ids.count))
    }

    /// Drops `defaultDeviceId` if that device is no longer present.
    public static func sanitizeDefaultDeviceId(ids: [String], defaultDeviceId: String?) -> String? {
        guard let defaultDeviceId, !defaultDeviceId.isEmpty, ids.contains(defaultDeviceId) else {
            return nil
        }
        return defaultDeviceId
    }

    /// Resolves which card index should open first on app launch.
    public static func resolveInitialIndex(ids: [String], defaultDeviceId: String?) -> Int {
        guard !ids.isEmpty else { return 0 }
        if let defaultDeviceId, let idx = ids.firstIndex(of: defaultDeviceId) {
            return idx
        }
        return 0
    }

    /// Keeps carousel focus anchored on the currently viewed device after a reorder,
    /// or clamps gracefully if that device was removed.
    public static func resolveActiveIndexAfterOrderChange(
        newIds: [String],
        currentDeviceId: String?,
        fallbackIndex: Int
    ) -> Int {
        guard !newIds.isEmpty else { return 0 }
        if let currentDeviceId, let idx = newIds.firstIndex(of: currentDeviceId) {
            return idx
        }
        return max(0, min(newIds.count - 1, fallbackIndex))
    }

    /// Returns a concise slot position hint such as "左" / "正中" / "右" when count >= 2.
    public static func positionLabel(index: Int, count: Int, en: Bool) -> String? {
        guard count >= 2, index >= 0, index < count else { return nil }
        if count == 2 {
            return index == 0 ? (en ? "Left" : "左侧") : (en ? "Right" : "右侧")
        }
        if count % 2 == 1 && index == count / 2 {
            return en ? "Center" : "正中"
        }
        if index == 0 {
            return en ? "Left" : "最左"
        }
        if index == count - 1 {
            return en ? "Right" : "最右"
        }
        return nil
    }
}
