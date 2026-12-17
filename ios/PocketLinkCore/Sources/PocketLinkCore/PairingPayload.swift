import Foundation

public struct PairedDevice: Codable, Identifiable, Equatable, Sendable {
    public let id: String            // deviceId (32 hex)
    public let name: String
    public let signalingUrl: String  // https://... (no trailing slash)
    public let pairSecretB64Url: String
    public let accessPasscode: String
    public let addedAt: Date

    public init(
        id: String,
        name: String,
        signalingUrl: String,
        pairSecretB64Url: String,
        accessPasscode: String = "",
        addedAt: Date = Date()
    ) {
        self.id = id
        self.name = name
        self.signalingUrl = signalingUrl
        self.pairSecretB64Url = pairSecretB64Url
        self.accessPasscode = accessPasscode
        self.addedAt = addedAt
    }

    public func deriveKeys() throws -> DerivedPairKeys {
        try PairCrypto.derivePairKeys(pairSecretB64Url: pairSecretB64Url, deviceIdHex: id)
    }
}

public enum PairingPayloadError: Error, Equatable {
    case invalidScheme
    case unsupportedVersion
    case missingParameter(String)
    case invalidDeviceId
    case invalidSecret
    case invalidSignalingUrl
}

public enum PairingPayloadParser {
    public static func parse(_ rawUri: String) throws -> PairedDevice {
        let trimmed = rawUri.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let components = URLComponents(string: trimmed),
              components.scheme?.lowercased() == "pocketlink",
              components.host?.lowercased() == "pair" else {
            throw PairingPayloadError.invalidScheme
        }

        let map = Dictionary(
            (components.queryItems ?? []).compactMap { item -> (String, String)? in
                guard let val = item.value else { return nil }
                return (item.name, val)
            },
            uniquingKeysWith: { _, latest in latest }
        )

        guard map["v"] == "1" else {
            throw PairingPayloadError.unsupportedVersion
        }
        guard let rawUrl = map["u"], !rawUrl.isEmpty else {
            throw PairingPayloadError.missingParameter("u")
        }
        let cleanUrl = rawUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let parsedBase = URL(string: cleanUrl),
              let scheme = parsedBase.scheme?.lowercased(),
              scheme == "https" || scheme == "http",
              parsedBase.host != nil else {
            throw PairingPayloadError.invalidSignalingUrl
        }

        guard let deviceId = map["d"], deviceId.count == 32,
              deviceId.allSatisfy({ $0.isHexDigit }) else {
            throw PairingPayloadError.invalidDeviceId
        }
        guard let secret = map["k"],
              let decoded = PairCrypto.base64UrlDecode(secret),
              decoded.count == 32 else {
            throw PairingPayloadError.invalidSecret
        }

        let name = (map["n"]?.isEmpty == false ? map["n"]! : "Android Phone")
        let passcode = map["p"] ?? ""

        return PairedDevice(
            id: deviceId.lowercased(),
            name: name,
            signalingUrl: cleanUrl,
            pairSecretB64Url: secret,
            accessPasscode: passcode
        )
    }
}
