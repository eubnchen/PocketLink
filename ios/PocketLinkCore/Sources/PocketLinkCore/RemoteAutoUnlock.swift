import Foundation

public struct RemoteUnlockBanner: Equatable, Sendable {
    public let title: String
    public let message: String
    public let isError: Bool
    public let showManualWake: Bool

    public init(title: String, message: String, isError: Bool, showManualWake: Bool) {
        self.title = title
        self.message = message
        self.isError = isError
        self.showManualWake = showManualWake
    }
}

/// Coordinates a single Face ID-authorized remote unlock attempt per user-initiated session.
/// Never triggers when Android is already unlocked, never repeats automatically across reconnects,
/// and halts immediately on failure to prevent lock-screen lockouts.
public struct RemoteAutoUnlock: Equatable, Sendable {
    public private(set) var hostReady: Bool = false
    public private(set) var attemptedInSession: Bool = false
    public private(set) var activeRequestId: String? = nil
    public private(set) var inProgress: Bool = false
    public private(set) var banner: RemoteUnlockBanner? = nil

    public init() {}

    public mutating func resetForNewSession() {
        self = RemoteAutoUnlock()
    }

    public mutating func resetForReconnect() {
        activeRequestId = nil
        inProgress = false
        // Preserve attemptedInSession across automatic transport retries.
    }

    public mutating func updateHostReady(_ ready: Bool?) {
        if let ready { hostReady = ready }
    }

    public func shouldOfferFaceId(lock: RemoteScreenStatus.Lock?) -> Bool {
        guard !attemptedInSession, !inProgress else { return false }
        switch lock {
        case .some(.showing):
            return true
        case .some(.authenticationRequired):
            return hostReady
        case .some(.open), .some(.unknown), .none:
            return false
        }
    }

    @discardableResult
    public mutating func beginRequest(id: String) -> Bool {
        guard !attemptedInSession, !inProgress, !id.isEmpty else { return false }
        attemptedInSession = true
        inProgress = true
        activeRequestId = id
        banner = nil
        return true
    }

    @discardableResult
    public mutating func handleResult(request: String, status: String, detail: String = "") -> Bool {
        guard activeRequestId == request else { return false }
        activeRequestId = nil
        inProgress = false
        switch status {
        case "unlocked", "already_unlocked":
            banner = nil
        case "pin_rejected":
            let message = detail.hasPrefix("stealth_")
                ? "息屏解锁未通过，可能是机型熄屏时拦截了锁屏触控。可在安卓「设置 → 自动解锁」关闭「解锁时熄灭本机屏幕」恢复常规亮屏解锁，或核对密码。"
                : "已保存的锁屏密码未通过校验。为避免锁机，尝试一次后已自动停止，请在安卓端更新密码。"
            banner = RemoteUnlockBanner(
                title: "自动解锁未成功",
                message: message,
                isError: true,
                showManualWake: true
            )
        case "blocked_overlay":
            banner = RemoteUnlockBanner(
                title: "自动解锁已暂停",
                message: "检测到安卓端存在防误触或来电遮挡，已停止自动输入。",
                isError: true,
                showManualWake: true
            )
        case "blocked_sim_pin":
            banner = RemoteUnlockBanner(
                title: "自动解锁已暂停",
                message: "检测到 SIM 卡锁屏，为安全起见未执行自动输入。",
                isError: true,
                showManualWake: false
            )
        case "blocked_window":
            banner = RemoteUnlockBanner(
                title: "自动解锁已暂停",
                message: "当前前台不是系统锁屏界面，已自动停止避免误操作。",
                isError: true,
                showManualWake: true
            )
        case "reboot_locked":
            banner = RemoteUnlockBanner(
                title: "需先在安卓本机解锁一次",
                message: "安卓手机重启后须先在本机手动解锁一次，之后即可恢复面容 ID 自动解锁。",
                isError: true,
                showManualWake: false
            )
        case "not_configured":
            banner = RemoteUnlockBanner(
                title: "安卓端尚未开启自动解锁",
                message: "请在安卓 PocketLink「设置 → 自动解锁」中存入本机锁屏密码。",
                isError: false,
                showManualWake: true
            )
        case "already_attempted":
            banner = RemoteUnlockBanner(
                title: "自动解锁已停止",
                message: "本次连接已尝试过一次，为避免锁机不会重复输入。",
                isError: true,
                showManualWake: true
            )
        default:
            let message: String
            if detail.contains("adb_wifi_disabled") {
                message = "被控端「无线调试」开关当前已关闭，请在安卓开发者选项重新开启无线调试后再试。"
            } else if detail.contains("adb_not_connected") || detail.contains("no_writer") {
                message = "被控端无线调试通道尚未连上，请确认安卓已开启无线调试、连接 Wi-Fi 并完成配对。"
            } else {
                message = "请查看安卓手机状态，或点击下方亮屏检查。"
            }
            banner = RemoteUnlockBanner(
                title: "未能确认是否已解锁",
                message: message,
                isError: true,
                showManualWake: true
            )
        }
        return true
    }

    public mutating func clearOnOpen() {
        activeRequestId = nil
        inProgress = false
        banner = nil
    }

    public mutating func dismissBanner() {
        banner = nil
    }
}
