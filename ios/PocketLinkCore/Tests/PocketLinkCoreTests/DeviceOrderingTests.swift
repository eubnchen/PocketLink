import Foundation
import Testing
@testable import PocketLinkCore

@Suite("DeviceOrdering")
struct DeviceOrderingTests {

    @Test("moves device left, right, and to center without losing items")
    func moveOperations() {
        let ids = ["k90", "gt6", "backup"]
        #expect(DeviceOrdering.moveByDelta(ids: ids, id: "gt6", delta: -1) == ["gt6", "k90", "backup"])
        #expect(DeviceOrdering.moveByDelta(ids: ids, id: "gt6", delta: 1) == ["k90", "backup", "gt6"])
        #expect(DeviceOrdering.moveByDelta(ids: ids, id: "k90", delta: -1) == ids)
        #expect(DeviceOrdering.moveByDelta(ids: ids, id: "backup", delta: 1) == ids)

        let placedMiddle = DeviceOrdering.moveToCenter(ids: ["gt6", "k90", "backup"], id: "gt6")
        #expect(placedMiddle == ["k90", "gt6", "backup"])
    }

    @Test("SwiftUI onMove offsets reorder matches expected order")
    func moveOffsets() {
        let ids = ["a", "b", "c", "d"]
        // Dragging item 0 ("a") after item 2 ("c") passes toOffset = 3
        #expect(DeviceOrdering.moveOffsets(ids: ids, fromOffsets: IndexSet(integer: 0), toOffset: 3) == ["b", "c", "a", "d"])
        // Dragging item 2 ("c") to top passes toOffset = 0
        #expect(DeviceOrdering.moveOffsets(ids: ids, fromOffsets: IndexSet(integer: 2), toOffset: 0) == ["c", "a", "b", "d"])
        // Dragging item 0 ("a") to middle of 3 devices passes toOffset = 2
        #expect(DeviceOrdering.moveOffsets(ids: ["gt6", "k90", "s24"], fromOffsets: IndexSet(integer: 0), toOffset: 2) == ["k90", "gt6", "s24"])
    }

    @Test("default home device opens directly at middle slot when pinned")
    func defaultHomeResolution() {
        let ids = ["k90", "gt6", "backup"]
        #expect(DeviceOrdering.resolveInitialIndex(ids: ids, defaultDeviceId: nil) == 0)
        #expect(DeviceOrdering.resolveInitialIndex(ids: ids, defaultDeviceId: "gt6") == 1)
        #expect(DeviceOrdering.resolveInitialIndex(ids: ids, defaultDeviceId: "missing") == 0)
        #expect(DeviceOrdering.sanitizeDefaultDeviceId(ids: ids, defaultDeviceId: "gt6") == "gt6")
        #expect(DeviceOrdering.sanitizeDefaultDeviceId(ids: ids, defaultDeviceId: "removed") == nil)
    }

    @Test("carousel focus follows currently viewed device across reorders and handles removal")
    func activeFocusFollowsDevice() {
        let reordered = ["k90", "gt6", "backup"]
        #expect(
            DeviceOrdering.resolveActiveIndexAfterOrderChange(
                newIds: reordered,
                currentDeviceId: "gt6",
                fallbackIndex: 0
            ) == 1
        )
        #expect(
            DeviceOrdering.resolveActiveIndexAfterOrderChange(
                newIds: ["k90", "backup"],
                currentDeviceId: "gt6",
                fallbackIndex: 2
            ) == 1
        )
        #expect(
            DeviceOrdering.resolveActiveIndexAfterOrderChange(
                newIds: [],
                currentDeviceId: "gt6",
                fallbackIndex: 1
            ) == 0
        )
    }

    @Test("position labels clearly mark center slot for 3-device layouts")
    func positionLabels() {
        #expect(DeviceOrdering.positionLabel(index: 0, count: 1, en: false) == nil)
        #expect(DeviceOrdering.positionLabel(index: 0, count: 2, en: false) == "左侧")
        #expect(DeviceOrdering.positionLabel(index: 1, count: 2, en: false) == "右侧")
        #expect(DeviceOrdering.positionLabel(index: 0, count: 3, en: false) == "最左")
        #expect(DeviceOrdering.positionLabel(index: 1, count: 3, en: false) == "正中")
        #expect(DeviceOrdering.positionLabel(index: 2, count: 3, en: false) == "最右")
        #expect(DeviceOrdering.positionLabel(index: 1, count: 3, en: true) == "Center")
    }
}
