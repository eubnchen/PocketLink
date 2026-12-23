import Foundation

public struct DashboardPacket: Codable, Sendable {
    public struct App: Codable, Sendable, Hashable {
        public let name: String
        public let count: Int
    }
    public let t: String
    public let durationSec: [Int]
    public let weekSec: [Int]
    public let notificationAccess: Bool
    public var notifications: [App]
    public let battery: Int
    public let timeZone: String
    public let captureEnabled: Bool
    public let capturedAtMs: Int64
    public var clock: Data?

    public static func decode(_ data: Data) -> Self? {
        guard data.count <= 64000, let item = try? JSONDecoder().decode(Self.self, from: data),
              item.isValid else { return nil }
        return item
    }

    public var isValid: Bool {
        t == "dashboard" && durationSec.count == 4 && weekSec.count == 7 &&
            durationSec.allSatisfy { (0...31_557_600_000).contains($0) } &&
            weekSec.allSatisfy { (0...172800).contains($0) } &&
            (-1...100).contains(battery) && timeZone.utf8.count <= 128 &&
            notifications.count <= 20 && (notificationAccess || notifications.isEmpty) &&
            notifications.allSatisfy { !$0.name.isEmpty && $0.name.count <= 50 && (1...1_000_000).contains($0.count) } &&
            capturedAtMs >= 0 && capturedAtMs <= 253402300799000 &&
            (captureEnabled || capturedAtMs == 0) && (clock == nil || capturedAtMs > 0) &&
            (clock?.count ?? 0) <= 24 * 1024
    }
}
