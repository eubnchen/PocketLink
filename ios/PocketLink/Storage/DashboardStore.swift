import Foundation
import UIKit
import ImageIO
import PocketLinkCore

typealias DashboardApp = DashboardPacket.App

struct RemoteDashboard {
    let durationSec: [Int]
    let weekSec: [Int]
    let notifications: [DashboardApp]
    let notificationAccess: Bool
    let battery: Int?
    let clockImage: UIImage?
    let capturedAt: Date?
    let updatedAt: Date
    let timeZone: TimeZone
    let captureEnabled: Bool

    fileprivate init(_ saved: SavedDashboard, reusing previous: UIImage? = nil) {
        let packet = saved.packet
        durationSec = packet.durationSec
        weekSec = packet.weekSec
        notifications = packet.notifications
        notificationAccess = packet.notificationAccess
        battery = packet.battery >= 0 ? packet.battery : nil
        captureEnabled = packet.captureEnabled
        let image = previous ?? packet.clock.flatMap(Self.thumbnail)
        clockImage = image
        capturedAt = image == nil ? nil : Date(timeIntervalSince1970: Double(packet.capturedAtMs) / 1000)
        updatedAt = saved.updatedAt
        timeZone = TimeZone(identifier: packet.timeZone) ?? .current
    }

    // Decode a bounded thumbnail. The remote device must not be able to allocate an arbitrary image.
    private static func thumbnail(_ data: Data) -> UIImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              CGImageSourceGetCount(source) == 1,
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let w = props[kCGImagePropertyPixelWidth] as? Int, (1...480).contains(w),
              let h = props[kCGImagePropertyPixelHeight] as? Int, (1...480).contains(h),
              let cgImage = CGImageSourceCreateImageAtIndex(source, 0, nil) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}

private struct SavedDashboard: Codable {
    var packet: DashboardPacket
    let updatedAt: Date
}

/// Only aggregate counts and an opt-in clock crop are cached. Never persist notification text.
@MainActor
final class DashboardStore: ObservableObject {
    static let shared = DashboardStore()
    @Published private var snapshots: [String: RemoteDashboard] = [:]
    private var records: [String: SavedDashboard] = [:]
    private var lastWrite: [String: Date] = [:]
    private let directory = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("PocketLinkDashboard", isDirectory: true)

    private func file(for id: String) -> URL? {
        guard id.utf8.count == 32, id.allSatisfy({ $0.isHexDigit }) else { return nil }
        return directory.appendingPathComponent(id + ".json")
    }

    func load(_ ids: [String]) {
        for id in ids where snapshots[id] == nil {
            guard let url = file(for: id),
                  let data = try? Data(contentsOf: url), data.count <= 64000,
                  let item = try? JSONDecoder().decode(SavedDashboard.self, from: data),
                  item.packet.isValid else { continue }
            records[id] = item
            snapshots[id] = RemoteDashboard(item)
        }
    }

    func snapshot(for id: String) -> RemoteDashboard? { snapshots[id] }

    func knownClock(for id: String) -> Int64 {
        guard snapshots[id]?.clockImage != nil else { return 0 }
        return records[id]?.packet.capturedAtMs ?? 0
    }

    func receive(_ data: Data, for id: String) {
        guard file(for: id) != nil, var packet = DashboardPacket.decode(data) else { return }
        let old = records[id]?.packet
        let reuse = packet.clock == nil && packet.captureEnabled && packet.capturedAtMs > 0 &&
            packet.capturedAtMs == old?.capturedAtMs
        if reuse { packet.clock = old?.clock }
        let item = SavedDashboard(packet: packet, updatedAt: Date())
        records[id] = item
        snapshots[id] = RemoteDashboard(item, reusing: reuse ? snapshots[id]?.clockImage : nil)
        if old?.capturedAtMs != packet.capturedAtMs || old?.notificationAccess != packet.notificationAccess ||
            old?.captureEnabled != packet.captureEnabled || Date().timeIntervalSince(lastWrite[id] ?? .distantPast) >= 30 {
            flush(id)
        }
    }

    func flush(_ id: String) {
        guard let item = records[id], let url = file(for: id),
              let data = try? JSONEncoder().encode(item) else { return }
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try data.write(to: url, options: [.atomic, .completeFileProtection])
            lastWrite[id] = Date()
        } catch {
            // A missing cache is preferable to keeping a stale private thumbnail.
            try? FileManager.default.removeItem(at: url)
        }
    }

    func clearNotifications(for id: String) {
        guard var item = records[id] else { return }
        item.packet.notifications = []
        records[id] = item
        snapshots[id] = RemoteDashboard(item, reusing: snapshots[id]?.clockImage)
        flush(id)
    }

    func remove(_ id: String) {
        records[id] = nil
        snapshots[id] = nil
        lastWrite[id] = nil
        if let url = file(for: id) { try? FileManager.default.removeItem(at: url) }
    }
}
