import Combine
import Foundation
import PocketLinkCore

enum DevicePresenceState: Equatable {
    case checking
    case online
    case offline
}

/// Passively tracks whether paired Android hosts are connected to the signaling room.
/// Never sends `session_request` and immediately disconnects before an active remote session starts
/// so WebRtcController's own signaling socket is never displaced.
@MainActor
final class DevicePresenceStore: ObservableObject {
    @Published private(set) var states: [String: DevicePresenceState] = [:]

    private var watchers: [String: PresenceWatcher] = [:]
    private var active = false

    func state(for deviceId: String) -> DevicePresenceState {
        states[deviceId] ?? .checking
    }

    func sync(devices: [PairedDevice], active: Bool) {
        self.active = active
        guard active else {
            stopAllWatchers()
            return
        }

        let validIds = Set(devices.map(\.id))
        for id in Array(watchers.keys) where !validIds.contains(id) {
            watchers.removeValue(forKey: id)?.stop()
            states.removeValue(forKey: id)
        }

        for device in devices {
            let fingerprint = Self.fingerprint(for: device)
            if let existing = watchers[device.id] {
                if existing.fingerprint == fingerprint {
                    if !existing.isRunning {
                        existing.start()
                    }
                    continue
                }
                existing.stop()
            }

            if states[device.id] == nil {
                states[device.id] = .checking
            }
            let watcher = PresenceWatcher(device: device, fingerprint: fingerprint) { [weak self] newState in
                guard let self else { return }
                self.states[device.id] = newState
            }
            watchers[device.id] = watcher
            watcher.start()
        }
    }

    func suspend() {
        active = false
        stopAllWatchers()
    }

    func markOnline(_ deviceId: String) {
        states[deviceId] = .online
    }

    private func stopAllWatchers() {
        for watcher in watchers.values {
            watcher.stop()
        }
        watchers.removeAll()
    }

    private static func fingerprint(for device: PairedDevice) -> String {
        "\(device.signalingUrl)|\(device.pairSecretB64Url)|\(device.accessPasscode)"
    }
}

@MainActor
private final class PresenceWatcher: SignalingClientDelegate {
    let device: PairedDevice
    let fingerprint: String
    private let onState: (DevicePresenceState) -> Void

    private var client: SignalingClient?
    private var retryTask: Task<Void, Never>?
    private var retryAttempt = 0
    private(set) var isRunning = false
    private var receivedPeerState = false

    init(
        device: PairedDevice,
        fingerprint: String,
        onState: @escaping (DevicePresenceState) -> Void
    ) {
        self.device = device
        self.fingerprint = fingerprint
        self.onState = onState
    }

    func start() {
        stop()
        isRunning = true
        receivedPeerState = false
        retryAttempt = 0
        connectNow()
    }

    func stop() {
        isRunning = false
        retryTask?.cancel()
        retryTask = nil
        client?.delegate = nil
        client?.disconnect()
        client = nil
    }

    private func connectNow() {
        guard isRunning else { return }
        do {
            let keys = try device.deriveKeys()
            let signaling = SignalingClient(device: device, keys: keys)
            signaling.delegate = self
            client = signaling
            signaling.connect()
        } catch {
            isRunning = false
            onState(.offline)
        }
    }

    func signalingDidOpen() {
        retryAttempt = 0
    }

    func signalingDidUpdatePeerState(hostOnline: Bool, clientOnline: Bool) {
        guard isRunning else { return }
        receivedPeerState = true
        retryAttempt = 0
        onState(hostOnline ? .online : .offline)
    }

    func signalingDidReceiveSessionReady(sessionId: String, deviceName: String) {}
    func signalingDidReceiveDecrypted(sessionId: String, payload: [String: Any]) {}

    func signalingDidReceiveError(code: String, message: String) {
        guard isRunning else { return }
        if !receivedPeerState {
            onState(.offline)
        }
    }

    func signalingDidClose(reason: String, retryable: Bool) {
        client?.delegate = nil
        client = nil
        guard isRunning else { return }
        if !retryable {
            isRunning = false
            onState(.offline)
            return
        }
        if !receivedPeerState {
            onState(.offline)
        }
        let delays: [Int] = [3, 8, 18, 30]
        let delaySec = delays[min(retryAttempt, delays.count - 1)]
        retryAttempt += 1
        retryTask?.cancel()
        retryTask = Task { @MainActor [weak self] in
            do { try await Task.sleep(for: .seconds(delaySec)) } catch { return }
            guard let self, self.isRunning else { return }
            self.connectNow()
        }
    }
}
