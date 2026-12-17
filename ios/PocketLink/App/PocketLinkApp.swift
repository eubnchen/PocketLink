import SwiftUI

@main
struct PocketLinkApp: App {
    @StateObject private var deviceStore = PairedDeviceStore()

    var body: some Scene {
        WindowGroup {
            DeviceListView(store: deviceStore)
        }
    }
}
