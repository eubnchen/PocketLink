import SwiftUI

private struct AppEnglishKey: EnvironmentKey {
    static let defaultValue: Bool = false
}

extension EnvironmentValues {
    var appEnglish: Bool {
        get { self[AppEnglishKey.self] }
        set { self[AppEnglishKey.self] = newValue }
    }
}

/// Concise real-time bilingual helper so toggling language in Settings updates every view immediately.
@inline(__always)
func L(_ zh: String, _ en: String, en isEn: Bool) -> String {
    isEn ? en : zh
}
