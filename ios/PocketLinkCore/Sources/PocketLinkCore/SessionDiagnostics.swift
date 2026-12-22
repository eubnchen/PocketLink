import Foundation

public struct SessionDiagnosticEvent: Equatable, Sendable {
    public let elapsedMs: Int
    public let label: String

    public init(elapsedMs: Int, label: String) {
        self.elapsedMs = elapsedMs
        self.label = label
    }
}

/// Privacy-safe session diagnostics: relative timestamps, counters, and allowlisted codes only.
/// Never stores secrets, tokens, IP addresses, PINs, clipboard contents, or raw shell text.
public struct SessionDiagnostics: Equatable, Sendable {
    public static let maxEvents = 28

    public private(set) var startedAt: TimeInterval?
    public var route: ConnectionPath = .unknown
    public var backend: String = ""
    public var hostStage: String = "waiting"
    public var hostDetail: String = ""
    public var hostFramesSent: Int = 0
    public var hostKeyframesSent: Int = 0
    public var chunksReceived: Int = 0
    public var framesAssembled: Int = 0
    public var keyframesAssembled: Int = 0
    public var framesRendered: Int = 0
    public var displayStatus: String = "idle"
    public var lastDisplayError: String = ""
    public var monitorStatus: String = "idle"
    public var lockState: String = "unknown"
    public var screenOn: Bool?
    public var waitingForPicture: Bool = true
    public var black: Bool = false
    public var autoUnlockHostReady: Bool?
    public var lockCheckEnabled: Bool = true
    public var lastUnlockStatus: String = ""
    public private(set) var events: [SessionDiagnosticEvent] = []

    public init() {}

    public mutating func reset(at uptime: TimeInterval) {
        self = SessionDiagnostics()
        startedAt = uptime
        record("connect", at: uptime)
    }

    public mutating func record(_ label: String, at uptime: TimeInterval) {
        let base = startedAt ?? uptime
        if startedAt == nil { startedAt = base }
        let elapsed = max(0, Int(((uptime - base) * 1000).rounded()))
        let clean = String(label.prefix(64))
        events.append(SessionDiagnosticEvent(elapsedMs: elapsed, label: clean))
        if events.count > Self.maxEvents {
            events.removeFirst(events.count - Self.maxEvents)
        }
    }

    /// Keep only compact allowlisted diagnostic tokens (ASCII alphanumerics, `_`, `-`, `:`, `.`).
    public static func sanitizeToken(_ raw: String?) -> String {
        guard let raw, !raw.isEmpty else { return "" }
        var out = ""
        out.reserveCapacity(min(raw.utf8.count, 40))
        for byte in raw.utf8 {
            let isDigit = byte >= 48 && byte <= 57
            let isUpper = byte >= 65 && byte <= 90
            let isLower = byte >= 97 && byte <= 122
            let isPunct = byte == 95 || byte == 45 || byte == 58 || byte == 46
            if isDigit || isUpper || isLower || isPunct {
                out.append(Character(UnicodeScalar(byte)))
                if out.count >= 40 { break }
            }
        }
        return out
    }

    public func formattedSummary(appVersion: String) -> String {
        let powerText: String
        switch screenOn {
        case true?: powerText = "on"
        case false?: powerText = "off"
        case nil: powerText = "unknown"
        }
        let hostReadyText: String
        switch autoUnlockHostReady {
        case true?: hostReadyText = "是"
        case false?: hostReadyText = "否"
        case nil: hostReadyText = "未知"
        }
        let unlockSummary = lastUnlockStatus.isEmpty
            ? "未触发 (安卓就绪=\(hostReadyText), 锁屏验证=\(lockCheckEnabled ? "开" : "关"))"
            : "\(lastUnlockStatus) (安卓就绪=\(hostReadyText))"
        var lines: [String] = [
            "PocketLink 诊断摘要 v\(appVersion)",
            "路由: \(route.rawValue) | 后端: \(backend.isEmpty ? "unknown" : backend) | 阶段: \(hostStage)\(hostDetail.isEmpty ? "" : " (\(hostDetail))")",
            "锁屏: \(lockState) | 屏幕: \(powerText) | 等首帧: \(waitingForPicture ? "是" : "否") | 黑帧保护: \(black ? "是" : "否")",
            "自动解锁: \(unlockSummary)",
            "安卓发送: frames=\(hostFramesSent), keyframes=\(hostKeyframesSent)",
            "iPhone 接收: chunks=\(chunksReceived), assembled=\(framesAssembled), idr=\(keyframesAssembled), rendered=\(framesRendered)",
            "渲染器: \(displayStatus)\(lastDisplayError.isEmpty ? "" : " [\(lastDisplayError)]") | 旁路检测: \(monitorStatus)",
            "关键时间线:"
        ]
        if events.isEmpty {
            lines.append("  (无事件)")
        } else {
            for event in events {
                lines.append("  +\(event.elapsedMs)ms \(event.label)")
            }
        }
        return lines.joined(separator: "\n")
    }
}
