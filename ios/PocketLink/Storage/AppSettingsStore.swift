import Foundation
import SwiftUI

enum AppThemeMode: String, CaseIterable, Identifiable {
    case system = "system"
    case light = "light"
    case dark = "dark"

    var id: String { rawValue }

    var colorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }

    func title(en: Bool) -> String {
        switch self {
        case .system: return en ? "System" : "跟随系统"
        case .light: return en ? "Light" : "浅色"
        case .dark: return en ? "Dark" : "深色"
        }
    }

    var symbol: String {
        switch self {
        case .system: return "circle.lefthalf.filled"
        case .light: return "sun.max.fill"
        case .dark: return "moon.fill"
        }
    }
}

enum AppLanguageMode: String, CaseIterable, Identifiable {
    case system = "system"
    case zh = "zh"
    case en = "en"

    var id: String { rawValue }

    var resolvesToEnglish: Bool {
        switch self {
        case .zh: return false
        case .en: return true
        case .system:
            let preferred = Locale.preferredLanguages.first?.lowercased() ?? "zh"
            return !preferred.hasPrefix("zh")
        }
    }

    func title(en: Bool) -> String {
        switch self {
        case .system: return en ? "System" : "跟随系统"
        case .zh: return "简体中文"
        case .en: return "English"
        }
    }
}

enum RemoteHudStyle: String, CaseIterable, Identifiable {
    case floatingBall = "floating_ball"
    case fullTouch = "full_touch"
    case bottomBar = "bottom_bar"

    var id: String { rawValue }

    func displayName(en: Bool) -> String {
        switch self {
        case .floatingBall:
            return en ? "Floating Home Button (Recommended)" : "悬浮 Home 键（推荐，不遮挡画面）"
        case .fullTouch:
            return en ? "Full-Screen Gestures (No Home Button)" : "全触屏手势模式（无 Home 键）"
        case .bottomBar:
            return en ? "Bottom Control Bar" : "底部快捷栏"
        }
    }

    var symbol: String {
        switch self {
        case .floatingBall: return "circle.circle"
        case .fullTouch: return "hand.draw"
        case .bottomBar: return "dock.rectangle"
        }
    }
}

enum FloatingBallAppearance: String, CaseIterable, Identifiable {
    case liquidOrb = "liquid_orb"
    case edgePill = "edge_pill"

    var id: String { rawValue }

    func title(en: Bool) -> String {
        switch self {
        case .liquidOrb: return en ? "Liquid Glass Orb" : "液态玻璃球"
        case .edgePill: return en ? "Edge Glass Bar" : "极简侧边玻璃条"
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
    @AppStorage("pl_theme_mode") var themeModeRaw: String = AppThemeMode.system.rawValue {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_language_mode") var languageModeRaw: String = AppLanguageMode.system.rawValue {
        didSet { objectWillChange.send() }
    }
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
        let reason = isEnglish
            ? "Confirm disabling legacy pre-connect verification and switching to lock-screen-only verification"
            : "确认关闭旧版连接前验证，改为仅在安卓锁屏时验证"
        let accepted = await ControlAccess.verify(reason: reason)
        guard accepted, !Task.isCancelled else { return false }
        checkAndroidLock = true
        legacyWake = false
        needsProtectionReview = false
        return true
    }

    var themeMode: AppThemeMode {
        get { AppThemeMode(rawValue: themeModeRaw) ?? .system }
        set { themeModeRaw = newValue.rawValue }
    }

    var languageMode: AppLanguageMode {
        get { AppLanguageMode(rawValue: languageModeRaw) ?? .system }
        set { languageModeRaw = newValue.rawValue }
    }

    var isEnglish: Bool {
        languageMode.resolvesToEnglish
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
