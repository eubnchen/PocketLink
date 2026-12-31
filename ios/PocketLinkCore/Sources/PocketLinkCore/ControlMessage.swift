import Foundation

public enum TouchAction: UInt8, Sendable {
    case down = 0
    case up = 1
    case move = 2
    case cancel = 3
}

public enum AndroidKeycode: Int, Sendable {
    case home = 3
    case back = 4
    case volumeUp = 24
    case volumeDown = 25
    case power = 26
    case enter = 66
    case delete = 67
    case recents = 187
    case sleep = 223
    case wakeup = 224
}

public struct SyncedNotification: Codable, Identifiable, Equatable, Sendable {
    public let id: String
    public let pkg: String
    public let app: String
    public let title: String
    public let text: String
    public let ts: Int64
}

public enum ControlFrameEncoder {
    /// 16-byte compact binary touch frame matching docs/protocol.md §4.2A
    public static func encodeTouch(
        action: TouchAction,
        pointerId: Int32,
        xNormalized: Double,
        yNormalized: Double,
        pressure: Double? = nil
    ) -> Data {
        let clampedX = min(max(xNormalized, 0.0), 1.0)
        let clampedY = min(max(yNormalized, 0.0), 1.0)
        let xU16 = UInt16((clampedX * 65535.0).rounded())
        let yU16 = UInt16((clampedY * 65535.0).rounded())
        let pVal = pressure ?? (action == .up || action == .cancel ? 0.0 : 1.0)
        let pU16 = UInt16((min(max(pVal, 0.0), 1.0) * 65535.0).rounded())

        var data = Data(capacity: 16)
        data.append(0x01)
        data.append(action.rawValue)
        var pidBE = pointerId.bigEndian
        withUnsafeBytes(of: &pidBE) { data.append(contentsOf: $0) }
        var xBE = xU16.bigEndian
        withUnsafeBytes(of: &xBE) { data.append(contentsOf: $0) }
        var yBE = yU16.bigEndian
        withUnsafeBytes(of: &yBE) { data.append(contentsOf: $0) }
        var pBE = pU16.bigEndian
        withUnsafeBytes(of: &pBE) { data.append(contentsOf: $0) }
        var reserved: UInt32 = 0
        withUnsafeBytes(of: &reserved) { data.append(contentsOf: $0) }
        return data
    }

    /// 14-byte compact binary scroll frame matching docs/protocol.md §4.2B
    public static func encodeScroll(
        xNormalized: Double,
        yNormalized: Double,
        hScroll: Float,
        vScroll: Float
    ) -> Data {
        let xU16 = UInt16((min(max(xNormalized, 0.0), 1.0) * 65535.0).rounded())
        let yU16 = UInt16((min(max(yNormalized, 0.0), 1.0) * 65535.0).rounded())

        var data = Data(capacity: 14)
        data.append(0x02)
        data.append(0x00)
        var xBE = xU16.bigEndian
        withUnsafeBytes(of: &xBE) { data.append(contentsOf: $0) }
        var yBE = yU16.bigEndian
        withUnsafeBytes(of: &yBE) { data.append(contentsOf: $0) }
        var hBE = hScroll.bitPattern.bigEndian
        withUnsafeBytes(of: &hBE) { data.append(contentsOf: $0) }
        var vBE = vScroll.bitPattern.bigEndian
        withUnsafeBytes(of: &vBE) { data.append(contentsOf: $0) }
        return data
    }

    public static func encodeJson(_ dict: [String: Any]) -> Data? {
        try? JSONSerialization.data(withJSONObject: dict, options: [])
    }
}
