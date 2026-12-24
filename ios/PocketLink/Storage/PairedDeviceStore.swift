import Foundation
import PocketLinkCore
import Security

@MainActor
final class PairedDeviceStore: ObservableObject {
    @Published private(set) var devices: [PairedDevice] = []

    private let service = "com.pocketlink.ios.paired-devices"
    private let account = "devices_v1"

    init() {
        load()
    }

    func load() {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else {
            devices = []
            return
        }
        if let decoded = try? JSONDecoder().decode([PairedDevice].self, from: data) {
            devices = decoded
            DashboardStore.shared.load(decoded.map { $0.id })
        }
    }

    func upsert(_ device: PairedDevice) {
        if let idx = devices.firstIndex(where: { $0.id == device.id }) {
            if devices[idx].pairSecretB64Url != device.pairSecretB64Url {
                DashboardStore.shared.remove(device.id)
            }
            devices[idx] = device
        } else {
            devices.insert(device, at: 0)
        }
        save()
    }

    func moveUp(id: String) {
        guard let idx = devices.firstIndex(where: { $0.id == id }), idx > 0 else { return }
        devices.swapAt(idx, idx - 1)
        save()
    }

    func moveDown(id: String) {
        guard let idx = devices.firstIndex(where: { $0.id == id }), idx < devices.count - 1 else { return }
        devices.swapAt(idx, idx + 1)
        save()
    }

    func remove(id: String) {
        DashboardStore.shared.remove(id)
        devices.removeAll { $0.id == id }
        save()
    }

    func rename(id: String, newName: String) {
        let trimmed = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let idx = devices.firstIndex(where: { $0.id == id }) else { return }
        let old = devices[idx]
        devices[idx] = PairedDevice(
            id: old.id,
            name: trimmed,
            signalingUrl: old.signalingUrl,
            pairSecretB64Url: old.pairSecretB64Url,
            accessPasscode: old.accessPasscode,
            addedAt: old.addedAt
        )
        save()
    }

    private func save() {
        guard let data = try? JSONEncoder().encode(devices) else { return }
        let baseQuery: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(baseQuery as CFDictionary)

        var addQuery = baseQuery
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(addQuery as CFDictionary, nil)
    }
}
