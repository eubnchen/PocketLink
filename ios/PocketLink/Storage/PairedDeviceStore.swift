import Foundation
import PocketLinkCore
import Security

@MainActor
final class PairedDeviceStore: ObservableObject {
    @Published private(set) var devices: [PairedDevice] = []
    @Published private(set) var defaultDeviceId: String?

    private let service = "com.pocketlink.ios.paired-devices"
    private let account = "devices_v1"
    private let defaultDeviceKey = "pl_default_home_device_id"

    init() {
        load()
    }

    var defaultDeviceIndex: Int {
        DeviceOrdering.resolveInitialIndex(
            ids: devices.map(\.id),
            defaultDeviceId: defaultDeviceId
        )
    }

    func isDefaultHome(id: String) -> Bool {
        defaultDeviceId == id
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
            defaultDeviceId = nil
            return
        }
        if let decoded = try? JSONDecoder().decode([PairedDevice].self, from: data) {
            devices = decoded
            let savedDefault = UserDefaults.standard.string(forKey: defaultDeviceKey)
            let cleanDefault = DeviceOrdering.sanitizeDefaultDeviceId(
                ids: decoded.map(\.id),
                defaultDeviceId: savedDefault
            )
            defaultDeviceId = cleanDefault
            if savedDefault != cleanDefault {
                saveDefaultDeviceId(cleanDefault)
            }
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
        move(id: id, delta: -1)
    }

    func moveDown(id: String) {
        move(id: id, delta: 1)
    }

    func move(id: String, delta: Int) {
        let currentIds = devices.map(\.id)
        let reorderedIds = DeviceOrdering.moveByDelta(ids: currentIds, id: id, delta: delta)
        applyOrder(reorderedIds)
    }

    func move(fromOffsets: IndexSet, toOffset: Int) {
        let currentIds = devices.map(\.id)
        let reorderedIds = DeviceOrdering.moveOffsets(ids: currentIds, fromOffsets: fromOffsets, toOffset: toOffset)
        applyOrder(reorderedIds)
    }

    func moveToCenter(id: String) {
        let currentIds = devices.map(\.id)
        let reorderedIds = DeviceOrdering.moveToCenter(ids: currentIds, id: id)
        applyOrder(reorderedIds)
    }

    func setDefaultDevice(id: String?) {
        let clean = DeviceOrdering.sanitizeDefaultDeviceId(ids: devices.map(\.id), defaultDeviceId: id)
        defaultDeviceId = clean
        saveDefaultDeviceId(clean)
    }

    func toggleDefaultDevice(id: String) {
        if defaultDeviceId == id {
            setDefaultDevice(id: nil)
        } else {
            setDefaultDevice(id: id)
        }
    }

    func remove(id: String) {
        DashboardStore.shared.remove(id)
        devices.removeAll { $0.id == id }
        let cleanDefault = DeviceOrdering.sanitizeDefaultDeviceId(
            ids: devices.map(\.id),
            defaultDeviceId: defaultDeviceId
        )
        if cleanDefault != defaultDeviceId {
            defaultDeviceId = cleanDefault
            saveDefaultDeviceId(cleanDefault)
        }
        save()
    }

    private func applyOrder(_ orderedIds: [String]) {
        guard orderedIds != devices.map(\.id) else { return }
        let byId = Dictionary(uniqueKeysWithValues: devices.map { ($0.id, $0) })
        let next = orderedIds.compactMap { byId[$0] }
        guard next.count == devices.count else { return }
        devices = next
        save()
    }

    private func saveDefaultDeviceId(_ id: String?) {
        if let id {
            UserDefaults.standard.set(id, forKey: defaultDeviceKey)
        } else {
            UserDefaults.standard.removeObject(forKey: defaultDeviceKey)
        }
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
