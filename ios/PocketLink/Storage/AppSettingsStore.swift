import Foundation
import SwiftUI

enum RemoteHudStyle: String, CaseIterable, Identifiable {
    case floatingBall = "floating_ball"
    case bottomBar = "bottom_bar"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .floatingBall: return "悬浮 Home 键（推荐，不遮挡画面）"
        case .bottomBar: return "底部快捷栏"
        }
    }
}

enum FloatingBallAppearance: String, CaseIterable, Identifiable {
    case liquidOrb = "liquid_orb"
    case edgePill = "edge_pill"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .liquidOrb: return "液态玻璃球"
        case .edgePill: return "极简侧边玻璃条"
        }
    }

    var symbol: String {
        switch self {
        case .liquidOrb: return "circle.circle"
        case .edgePill: return "capsule.portrait"
        }
    }
}

@MainActor
final class AppSettingsStore: ObservableObject {
    @AppStorage("pl_default_quality_idx") var defaultQualityIndex: Int = 1 {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_adaptive_video") var adaptiveVideo: Bool = true {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_auto_copy_clipboard") var autoCopyRemoteClipboard: Bool = false {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_haptics_enabled") var hapticFeedbackEnabled: Bool = true {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_keep_screen_awake") var keepScreenAwake: Bool = true {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_hud_style") var hudStyleRaw: String = RemoteHudStyle.floatingBall.rawValue {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_ball_appearance") var ballAppearanceRaw: String = FloatingBallAppearance.liquidOrb.rawValue {
        didSet { objectWillChange.send() }
    }

    // An opt-in lock from earlier versions may only be retired by its owner.
    @AppStorage("pl_require_biometrics") private(set) var needsProtectionReview: Bool = false {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_lock_check_enabled") var checkAndroidLock: Bool = true {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_wake_after_biometrics") private var legacyWake: Bool = false {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_frame_reference") var enableFrameReference: Bool = false {
        didSet { objectWillChange.send() }
    }

    /// Only the explicit Settings action may invoke this. Connecting never does.
    func switchToLockCheck() async -> Bool {
        guard needsProtectionReview else { return true }
        let accepted = await ControlAccess.verify(reason: "确认关闭旧版连接前验证，改为仅在安卓锁屏时验证")
        guard accepted, !Task.isCancelled else { return false }
        checkAndroidLock = true
        legacyWake = false
        needsProtectionReview = false
        return true
    }

    var defaultQuality: VideoQualityPreset {
        let presets = VideoQualityPreset.presets
        guard defaultQualityIndex >= 0 && defaultQualityIndex < presets.count else {
            return .defaultPreset
        }
        return presets[defaultQualityIndex]
    }

    var hudStyle: RemoteHudStyle {
        get { RemoteHudStyle(rawValue: hudStyleRaw) ?? .floatingBall }
        set { hudStyleRaw = newValue.rawValue }
    }

    var ballAppearance: FloatingBallAppearance {
        get { FloatingBallAppearance(rawValue: ballAppearanceRaw) ?? .liquidOrb }
        set { ballAppearanceRaw = newValue.rawValue }
    }
}
