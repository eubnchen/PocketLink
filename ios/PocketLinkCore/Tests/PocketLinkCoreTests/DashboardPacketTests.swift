import Foundation
import Testing
@testable import PocketLinkCore

struct DashboardPacketTests {
    private var valid: [String: Any] {
        ["t": "dashboard", "durationSec": [125, 156, 600, 4200],
         "weekSec": [31, 125, 0, 0, 0, 0, 0], "notificationAccess": true,
         "notifications": [["name": "示例", "count": 2]], "battery": 70,
         "timeZone": "Asia/Shanghai", "captureEnabled": false, "capturedAtMs": 0]
    }

    private func decode(_ overrides: [String: Any]) throws -> DashboardPacket? {
        let dict = valid.merging(overrides) { _, new in new }
        return DashboardPacket.decode(try JSONSerialization.data(withJSONObject: dict))
    }

    @Test func readsCountsAndCachedClockReference() throws {
        let data = try #require(try decode([:]))
        #expect(data.durationSec[1] == 156)
        #expect(data.notifications.first?.count == 2)
        let reference = try #require(try decode(["captureEnabled": true, "capturedAtMs": 1760000000000]))
        #expect(reference.clock == nil)
    }

    @Test func rejectsMalformedOrUnexpectedPayloads() throws {
        let invalid: [[String: Any]] = [
            ["durationSec": [1]], ["weekSec": [-1, 2, 3, 4, 5, 6, 7]],
            ["notificationAccess": false], ["battery": 111], ["capturedAtMs": 1],
            ["clock": "YQ=="], ["t": "clip_sync"],
            ["captureEnabled": true, "capturedAtMs": 1,
             "clock": Data(repeating: 0x41, count: 25000).base64EncodedString()]
        ]
        for fields in invalid {
            let item = try decode(fields)
            #expect(item == nil)
        }
    }
}
