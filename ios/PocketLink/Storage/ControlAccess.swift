import Foundation
import LocalAuthentication

/// A fresh biometric challenge on this controller. It says nothing about the Android keyguard.
@MainActor
final class ControlAccess {
    private static var verifying = false

    static let name: String = {
        let context = LAContext()
        _ = context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil)
        switch context.biometryType {
        case .faceID: return "面容 ID"
        case .touchID: return "触控 ID"
        default: return "生物识别"
        }
    }()

    static func verify(reason: String) async -> Bool {
        guard !Task.isCancelled, !verifying, !reason.isEmpty else { return false }
        verifying = true
        let context = LAContext()
        context.localizedFallbackTitle = ""
        context.localizedCancelTitle = "取消"
        context.touchIDAuthenticationAllowableReuseDuration = 0
        defer {
            context.invalidate()
            verifying = false
        }

        let policy = LAPolicy.deviceOwnerAuthenticationWithBiometrics
        guard context.canEvaluatePolicy(policy, error: nil) else { return false }
        return await withTaskCancellationHandler {
            guard !Task.isCancelled else { return false }
            let accepted = try? await context.evaluatePolicy(policy, localizedReason: reason)
            return accepted == true && !Task.isCancelled
        } onCancel: {
            context.invalidate()
        }
    }
}
