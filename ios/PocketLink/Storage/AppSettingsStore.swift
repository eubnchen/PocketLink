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
