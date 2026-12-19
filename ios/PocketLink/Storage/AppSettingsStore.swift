import Foundation
import SwiftUI

enum RemoteHudStyle: String, CaseIterable, Identifiable {
    case floatingBall = "floating_ball"
    case bottomBar = "bottom_bar"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .floatingBall: return "悬浮圆点（推荐，不遮挡画面）"
        case .bottomBar: return "底部快捷栏"
        }
    }
}

enum BiometricMode: String, CaseIterable {
    case whenLocked = "仅安卓要求解锁时"
    case always = "每次连接前"
    case manual = "不自动验证"
}

@MainActor
final class AppSettingsStore: ObservableObject {
    @AppStorage("pl_default_quality_idx") var defaultQualityIndex: Int = 1 {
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

    @AppStorage("pl_require_biometrics") private(set) var requireBiometrics: Bool = false {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_lock_check_enabled") private var checkAndroidLock: Bool = true {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_wake_after_biometrics") var wakeAfterBiometrics: Bool = false {
        didSet { objectWillChange.send() }
    }
    @AppStorage("pl_frame_reference") var enableFrameReference: Bool = false {
        didSet { objectWillChange.send() }
    }

    var biometricMode: BiometricMode {
        // Keep any explicit app-wide privacy lock until its owner authorizes a change.
        if requireBiometrics { return .always }
        return checkAndroidLock ? .whenLocked : .manual
    }

    func setBiometricMode(_ mode: BiometricMode) async -> Bool {
        guard mode != biometricMode else { return true }
        if mode == .always || requireBiometrics {
            let verified = await ControlAccess.verify(reason: "确认将远控身份验证改为「\(mode.rawValue)」")
            guard verified, !Task.isCancelled else { return false }
        }
        guard !Task.isCancelled else { return false }
        if mode != .always { wakeAfterBiometrics = false }
        checkAndroidLock = mode == .whenLocked
        requireBiometrics = mode == .always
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
}
