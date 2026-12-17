import CryptoKit
import Foundation

public struct DerivedPairKeys: Equatable, Sendable {
    public let roomId: String
    public let workerToken: Data
    public let workerTokenB64Url: String
    public let sigE2eeKey: Data
    public let dcAuthKey: Data
}

public struct E2eeEnvelopePayload: Equatable, Sendable {
    public let ivB64Url: String
    public let ctB64Url: String
}

public enum PairCryptoError: Error, Equatable {
    case invalidBase64Url
    case invalidSecretLength
    case invalidIvLength
    case invalidCiphertext
    case utf8DecodingFailed
}

public enum PairCrypto {
    public static func base64UrlEncode(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    public static func base64UrlDecode(_ string: String) -> Data? {
        guard !string.isEmpty else { return nil }
        var s = string
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let rem = s.count % 4
        if rem > 0 {
            s += String(repeating: "=", count: 4 - rem)
        }
        return Data(base64Encoded: s)
    }

    public static func hexEncode(_ data: Data) -> String {
        data.map { String(format: "%02x", $0) }.joined()
    }

    public static func randomBytes(_ count: Int) -> Data {
        var bytes = [UInt8](repeating: 0, count: count)
        for i in 0..<count {
            bytes[i] = UInt8.random(in: 0...255)
        }
        return Data(bytes)
    }

    public static func randomHex(_ byteCount: Int) -> String {
        hexEncode(randomBytes(byteCount))
    }

    public static func hmacSha256(key: Data, message: Data) -> Data {
        let symKey = SymmetricKey(data: key)
        let code = HMAC<SHA256>.authenticationCode(for: message, using: symKey)
        return Data(code)
    }

    public static func constantTimeEquals(_ a: Data, _ b: Data) -> Bool {
        guard a.count == b.count else { return false }
        var diff: UInt8 = 0
        for (x, y) in zip(a, b) {
            diff |= (x ^ y)
        }
        return diff == 0
    }

    /// Single-block RFC 5869 HKDF-SHA256 (32-byte output).
    /// Bit-for-bit identical to signaling-worker (TypeScript) and Android (Kotlin).
    public static func hkdfDerive32(ikm: Data, saltUtf8: String, infoUtf8: String) -> Data {
        let salt = Data(saltUtf8.utf8)
        let prk = hmacSha256(key: salt, message: ikm)
        var expandInput = Data(infoUtf8.utf8)
        expandInput.append(0x01)
        return hmacSha256(key: prk, message: expandInput)
    }

    public static func derivePairKeys(
        pairSecretB64Url: String,
        deviceIdHex: String
    ) throws -> DerivedPairKeys {
        guard let ikm = base64UrlDecode(pairSecretB64Url) else {
            throw PairCryptoError.invalidBase64Url
        }
        guard ikm.count == 32 else {
            throw PairCryptoError.invalidSecretLength
        }

        let roomRaw = hkdfDerive32(ikm: ikm, saltUtf8: deviceIdHex, infoUtf8: "pl:v1:room-id")
        let workerToken = hkdfDerive32(ikm: ikm, saltUtf8: deviceIdHex, infoUtf8: "pl:v1:worker-auth")
        let sigE2eeKey = hkdfDerive32(ikm: ikm, saltUtf8: deviceIdHex, infoUtf8: "pl:v1:sig-e2ee")
        let dcAuthKey = hkdfDerive32(ikm: ikm, saltUtf8: deviceIdHex, infoUtf8: "pl:v1:dc-auth")

        return DerivedPairKeys(
            roomId: hexEncode(roomRaw.prefix(16)),
            workerToken: workerToken,
            workerTokenB64Url: base64UrlEncode(workerToken),
            sigE2eeKey: sigE2eeKey,
            dcAuthKey: dcAuthKey
        )
    }

    public static func signWorkerRequest(
        workerToken: Data,
        action: String,
        roomId: String,
        role: String,
        tsSec: Int64,
        nonce: String
    ) -> String {
        let payload = Data("\(action)|\(roomId)|\(role)|\(tsSec)|\(nonce)".utf8)
        return base64UrlEncode(hmacSha256(key: workerToken, message: payload))
    }

    public static func encryptSignaling(
        sigE2eeKey: Data,
        roomId: String,
        sessionId: String,
        plaintextUtf8: String
    ) throws -> E2eeEnvelopePayload {
        let key = SymmetricKey(data: sigE2eeKey)
        let nonce = AES.GCM.Nonce()
        let aad = Data("\(roomId)|\(sessionId)".utf8)
        let sealed = try AES.GCM.seal(
            Data(plaintextUtf8.utf8),
            using: key,
            nonce: nonce,
            authenticating: aad
        )
        var ctWithTag = Data()
        ctWithTag.append(sealed.ciphertext)
        ctWithTag.append(sealed.tag)
        return E2eeEnvelopePayload(
            ivB64Url: base64UrlEncode(Data(nonce)),
            ctB64Url: base64UrlEncode(ctWithTag)
        )
    }

    public static func decryptSignaling(
        sigE2eeKey: Data,
        roomId: String,
        sessionId: String,
        ivB64Url: String,
        ctB64Url: String
    ) throws -> String {
        guard let iv = base64UrlDecode(ivB64Url), iv.count == 12 else {
            throw PairCryptoError.invalidIvLength
        }
        guard let ctWithTag = base64UrlDecode(ctB64Url), ctWithTag.count >= 16 else {
            throw PairCryptoError.invalidCiphertext
        }
        let ctLen = ctWithTag.count - 16
        let ciphertext = ctWithTag.prefix(ctLen)
        let tag = ctWithTag.suffix(16)
        let box = try AES.GCM.SealedBox(
            nonce: try AES.GCM.Nonce(data: iv),
            ciphertext: ciphertext,
            tag: tag
        )
        let key = SymmetricKey(data: sigE2eeKey)
        let aad = Data("\(roomId)|\(sessionId)".utf8)
        let plain = try AES.GCM.open(box, using: key, authenticating: aad)
        guard let text = String(data: plain, encoding: .utf8) else {
            throw PairCryptoError.utf8DecodingFailed
        }
        return text
    }

    public static func computeDcAuthMac(
        dcAuthKey: Data,
        firstNonce: String,
        secondNonce: String
    ) -> String {
        let mac = hmacSha256(key: dcAuthKey, message: Data("\(firstNonce)|\(secondNonce)".utf8))
        return base64UrlEncode(mac)
    }
}
