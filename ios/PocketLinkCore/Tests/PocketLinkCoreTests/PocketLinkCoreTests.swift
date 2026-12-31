import Foundation
import Testing
@testable import PocketLinkCore

@Test
func hkdfGoldenVectorsMatchWorkerAndAndroid() throws {
    let deviceId = "00112233445566778899aabbccddeeff"
    let secretB64Url = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"

    let keys = try PairCrypto.derivePairKeys(
        pairSecretB64Url: secretB64Url,
        deviceIdHex: deviceId
    )

    #expect(keys.roomId == "876abb16aaa46eb42b9f93f06fd15650")
    #expect(
        PairCrypto.hexEncode(keys.workerToken)
            == "aca31e5f29ba2cea43363177675da7f8a54228cd29648ce84186201068843c48"
    )
    #expect(keys.workerTokenB64Url == "rKMeXym6LOpDNjF3Z12n-KVCKM0pZIzoQYYgEGiEPEg")
    #expect(
        PairCrypto.hexEncode(keys.sigE2eeKey)
            == "d905192f04a5877e4fb4af727eebd7a79e83f701397fdc2733ef2f8725a6b507"
    )
    #expect(
        PairCrypto.hexEncode(keys.dcAuthKey)
            == "6a7b4cbf52a8f0e48cc99f3a973fd26e01f99f2ff1a3120b798dc04a21d3f587"
    )
}

@Test
func signalingAesGcmRoundTripAndAadCheck() throws {
    let keys = try PairCrypto.derivePairKeys(
        pairSecretB64Url: "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8",
        deviceIdHex: "00112233445566778899aabbccddeeff"
    )
    let plain = #"{"kind":"offer","sdp":"v=0\r\na=fingerprint:sha-256 11:22"}"#
    let enc = try PairCrypto.encryptSignaling(
        sigE2eeKey: keys.sigE2eeKey,
        roomId: keys.roomId,
        sessionId: "sess-99",
        plaintextUtf8: plain
    )
    let dec = try PairCrypto.decryptSignaling(
        sigE2eeKey: keys.sigE2eeKey,
        roomId: keys.roomId,
        sessionId: "sess-99",
        ivB64Url: enc.ivB64Url,
        ctB64Url: enc.ctB64Url
    )
    #expect(dec == plain)

    #expect(throws: Error.self) {
        try PairCrypto.decryptSignaling(
            sigE2eeKey: keys.sigE2eeKey,
            roomId: keys.roomId,
            sessionId: "tampered-session",
            ivB64Url: enc.ivB64Url,
            ctB64Url: enc.ctB64Url
        )
    }
}

@Test
func pairingUriParserExtractsFields() throws {
    let uri = "pocketlink://pair?v=1&u=https%3A%2F%2Fpl.example.workers.dev&d=00112233445566778899aabbccddeeff&k=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8&n=Redmi%20K90&p=my-pass"
    let device = try PairingPayloadParser.parse(uri)
    #expect(device.id == "00112233445566778899aabbccddeeff")
    #expect(device.name == "Redmi K90")
    #expect(device.signalingUrl == "https://pl.example.workers.dev")
    #expect(device.accessPasscode == "my-pass")
}

@Test
func multiChunkH264ReassemblyAndAnnexBToAvccConversion() {
    let reassembler = H264StreamReassembler()

    let sps: [UInt8] = [0x67, 0x42, 0xC0, 0x1F]
    let pps: [UInt8] = [0x68, 0xCE, 0x3C, 0x80]
    let idr: [UInt8] = [0x65, 0x88, 0x84, 0x21, 0xAA, 0xBB]
    var fullPayload = Data([0x00, 0x00, 0x00, 0x01])
    fullPayload.append(contentsOf: sps)
    fullPayload.append(contentsOf: [0x00, 0x00, 0x01])
    fullPayload.append(contentsOf: pps)
    fullPayload.append(contentsOf: [0x00, 0x00, 0x00, 0x01])
    fullPayload.append(contentsOf: idr)

    let mid = fullPayload.count / 2
    let part0 = fullPayload.prefix(mid)
    let part1 = fullPayload.suffix(from: mid)

    func makeChunk(idx: UInt16, total: UInt16, flags: UInt8, body: Data) -> Data {
        var d = Data()
        d.append(0x01)
        d.append(flags)
        var idxBE = idx.bigEndian
        var totBE = total.bigEndian
        var wBE = UInt16(1080).bigEndian
        var hBE = UInt16(2400).bigEndian
        var resBE = UInt16(0).bigEndian
        var fidBE = UInt32(7).bigEndian
        var ptsBE = UInt32(500).bigEndian
        withUnsafeBytes(of: &idxBE) { d.append(contentsOf: $0) }
        withUnsafeBytes(of: &totBE) { d.append(contentsOf: $0) }
        withUnsafeBytes(of: &wBE) { d.append(contentsOf: $0) }
        withUnsafeBytes(of: &hBE) { d.append(contentsOf: $0) }
        withUnsafeBytes(of: &resBE) { d.append(contentsOf: $0) }
        withUnsafeBytes(of: &fidBE) { d.append(contentsOf: $0) }
        withUnsafeBytes(of: &ptsBE) { d.append(contentsOf: $0) }
        d.append(body)
        return d
    }

    #expect(reassembler.ingestChunk(makeChunk(idx: 0, total: 2, flags: 0x06, body: part0)) == nil)
    let frame = reassembler.ingestChunk(makeChunk(idx: 1, total: 2, flags: 0x0A, body: part1))
    #expect(frame != nil)
    #expect(frame?.width == 1080)
    #expect(frame?.height == 2400)
    #expect(frame?.sps == Data(sps))
    #expect(frame?.pps == Data(pps))

    var expectedAvcc = Data([0x00, 0x00, 0x00, 0x06])
    expectedAvcc.append(contentsOf: idr)
    #expect(frame?.avccData == expectedAvcc)
}

@Test
func binaryTouchAndScrollEncoding() {
    let touch = ControlFrameEncoder.encodeTouch(
        action: .move,
        pointerId: 3,
        xNormalized: 0.5,
        yNormalized: 1.0
    )
    #expect(touch.count == 16)
    #expect(touch[0] == 0x01)
    #expect(touch[1] == 0x02)
    #expect(touch[5] == 0x03)
    #expect(touch[6] == 0x80)
    #expect(touch[7] == 0x00)
    #expect(touch[8] == 0xFF)
    #expect(touch[9] == 0xFF)
    #expect(touch[10] == 0xFF)
    #expect(touch[11] == 0xFF)

    let scroll = ControlFrameEncoder.encodeScroll(
        xNormalized: 0.5,
        yNormalized: 0.5,
        hScroll: 0.0,
        vScroll: -1.0
    )
    #expect(scroll.count == 14)
    #expect(scroll[0] == 0x02)
}

@Test
func sleepKeycodeMatchesAndroidAndEncodesJson() throws {
    #expect(AndroidKeycode.sleep.rawValue == 223)
    #expect(AndroidKeycode.wakeup.rawValue == 224)
    let raw = try #require(ControlFrameEncoder.encodeJson(["t": "sleep"]))
    let decoded = try #require(try JSONSerialization.jsonObject(with: raw) as? [String: Any])
    #expect(decoded["t"] as? String == "sleep")
}
