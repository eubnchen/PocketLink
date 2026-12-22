import SwiftUI

@main
struct PocketLinkApp: App {
    @StateObject private var deviceStore = PairedDeviceStore()
    @StateObject private var settingsStore = AppSettingsStore()

    var body: some Scene {
        WindowGroup {
            DeviceListView(store: deviceStore, settings: settingsStore)
                .preferredColorScheme(settingsStore.themeMode.colorScheme)
                .environment(\.appEnglish, settingsStore.isEnglish)
        }
    }
}
