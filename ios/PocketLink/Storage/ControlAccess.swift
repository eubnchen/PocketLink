import Foundation
import LocalAuthentication

/// A fresh biometric challenge on this controller. It says nothing about the Android keyguard.
@MainActor
final class ControlAccess {
    private static var verifying = false

    static func localizedName(en: Bool) -> String {
        let context = LAContext()
        _ = context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil)
        switch context.biometryType {
        case .faceID: return en ? "Face ID" : "面容 ID"
        case .touchID: return en ? "Touch ID" : "触控 ID"
        default: return en ? "Biometrics" : "生物识别"
        }
    }

    static let name: String = {
        localizedName(en: false)
    }()

    static func verify(reason: String) async -> Bool {
        let outcome = await verifyDetailed(reason: reason)
        return outcome.accepted
    }

    static func verifyDetailed(reason: String) async -> (accepted: Bool, errorCode: String?) {
        guard !Task.isCancelled else { return (false, "task_cancelled") }
        guard !verifying else { return (false, "busy") }
        guard !reason.isEmpty else { return (false, "empty_reason") }
        verifying = true
        defer { verifying = false }

        let bioResult = await evaluate(policy: .deviceOwnerAuthenticationWithBiometrics, reason: reason)
        if bioResult.accepted { return bioResult }
        // Fall back to device passcode only when biometrics is temporarily locked out or unavailable.
        if bioResult.errorCode == "biometryLockout" || bioResult.errorCode == "biometryNotAvailable" {
            return await evaluate(policy: .deviceOwnerAuthentication, reason: reason)
        }
        return bioResult
    }

    private static func evaluate(policy: LAPolicy, reason: String) async -> (accepted: Bool, errorCode: String?) {
        let context = LAContext()
        context.localizedFallbackTitle = ""
        context.localizedCancelTitle = "取消"
        context.touchIDAuthenticationAllowableReuseDuration = 0
        defer { context.invalidate() }

        var checkError: NSError?
        guard context.canEvaluatePolicy(policy, error: &checkError) else {
            return (false, errorToken(checkError) ?? "unavailable")
        }
        return await withTaskCancellationHandler {
            guard !Task.isCancelled else { return (false, "task_cancelled") }
            do {
                let accepted = try await context.evaluatePolicy(policy, localizedReason: reason)
                if accepted && !Task.isCancelled {
                    return (true, nil)
                }
                return (false, Task.isCancelled ? "task_cancelled" : "rejected")
            } catch {
                return (false, errorToken(error as NSError) ?? "error")
            }
        } onCancel: {
            context.invalidate()
        }
    }

    private static func errorToken(_ error: NSError?) -> String? {
        guard let error else { return nil }
        guard error.domain == LAError.errorDomain, let code = LAError.Code(rawValue: error.code) else {
            return "err_\(error.code)"
        }
        switch code {
        case .authenticationFailed: return "authFailed"
        case .userCancel: return "userCancel"
        case .userFallback: return "userFallback"
        case .systemCancel: return "systemCancel"
        case .passcodeNotSet: return "passcodeNotSet"
        case .biometryNotAvailable: return "biometryNotAvailable"
        case .biometryNotEnrolled: return "biometryNotEnrolled"
        case .biometryLockout: return "biometryLockout"
        case .appCancel: return "appCancel"
        case .invalidContext: return "invalidContext"
        case .notInteractive: return "notInteractive"
        default: return "la_\(error.code)"
        }
    }
}
