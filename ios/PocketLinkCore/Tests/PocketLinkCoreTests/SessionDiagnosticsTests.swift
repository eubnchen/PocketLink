import Foundation
import PocketLinkCore
import Testing

struct SessionDiagnosticsTests {
    @Test func recordsRelativeTimestampsAndCapsHistory() {
        var diag = SessionDiagnostics()
        diag.reset(at: 100.0)
        for idx in 1...40 {
            diag.record("step_\(idx)", at: 100.0 + Double(idx) * 0.05)
        }
        #expect(diag.events.count == SessionDiagnostics.maxEvents)
        #expect(diag.events.last?.label == "step_40")
        #expect(diag.events.last?.elapsedMs == 2000)
    }

    @Test func sanitizesUntrustedTokensAndFormatsSummary() {
        #expect(SessionDiagnostics.sanitizeToken("adb_open_timeout") == "adb_open_timeout")
        #expect(SessionDiagnostics.sanitizeToken("vt_err:-12909") == "vt_err:-12909")
        #expect(SessionDiagnostics.sanitizeToken("/data/secret pass\n123") == "datasecretpass123")
        #expect(SessionDiagnostics.sanitizeToken(nil) == "")

        var diag = SessionDiagnostics()
        diag.reset(at: 50.0)
        diag.route = .direct
        diag.backend = "wireless_adb"
        diag.hostStage = "sending"
        diag.hostFramesSent = 12
        diag.hostKeyframesSent = 2
        diag.chunksReceived = 24
        diag.framesAssembled = 12
        diag.keyframesAssembled = 2
        diag.framesRendered = 12
        diag.displayStatus = "rendering"
        diag.monitorStatus = "ok"
        diag.lockState = "open"
        diag.screenOn = true
        diag.waitingForPicture = false
        diag.autoUnlockHostReady = true
        diag.lockCheckEnabled = true
        diag.record("first_frame 1080x2400 idr", at: 50.42)

        let summary = diag.formattedSummary(appVersion: "1.4.2")
        #expect(summary.contains("v1.4.2"))
        #expect(summary.contains("wireless_adb"))
        #expect(summary.contains("rendered=12"))
        #expect(summary.contains("安卓就绪=是"))
        #expect(summary.contains("+420ms first_frame 1080x2400 idr"))
    }

    @Test func fullRangeLuminanceThresholdHandlesZeroBlackAndDimContent() {
        let pureBlack = FrameLuminance.isBlack(width: 320, height: 640, threshold: 8) { _, _ in 0 }
        let dimVisible = FrameLuminance.isBlack(width: 320, height: 640, threshold: 8) { _, _ in 18 }
        #expect(pureBlack == true)
        #expect(dimVisible == false)
    }
}
