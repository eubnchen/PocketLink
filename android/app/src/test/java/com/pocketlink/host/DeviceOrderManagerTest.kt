package com.pocketlink.host

import com.pocketlink.host.controller.DeviceOrderManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceOrderManagerTest {

    @Test
    fun moveOperationsPreserveItemsAndPlaceCenter() {
        val ids = listOf("k90", "gt6", "backup")
        assertEquals(listOf("gt6", "k90", "backup"), DeviceOrderManager.moveByDelta(ids, "gt6", -1))
        assertEquals(listOf("k90", "backup", "gt6"), DeviceOrderManager.moveByDelta(ids, "gt6", 1))
        assertEquals(ids, DeviceOrderManager.moveByDelta(ids, "k90", -1))
        assertEquals(ids, DeviceOrderManager.moveByDelta(ids, "backup", 1))
        assertEquals(
            listOf("k90", "gt6", "backup"),
            DeviceOrderManager.moveToCenter(listOf("gt6", "k90", "backup"), "gt6")
        )
    }

    @Test
    fun defaultHomeDeviceResolvesToMiddleSlot() {
        val ids = listOf("k90", "gt6", "backup")
        assertEquals(0, DeviceOrderManager.resolveInitialIndex(ids, null))
        assertEquals(1, DeviceOrderManager.resolveInitialIndex(ids, "gt6"))
        assertEquals(0, DeviceOrderManager.resolveInitialIndex(ids, "missing"))
        assertEquals("gt6", DeviceOrderManager.sanitizeDefaultDeviceId(ids, "gt6"))
        assertNull(DeviceOrderManager.sanitizeDefaultDeviceId(ids, "removed"))
    }

    @Test
    fun focusFollowsCurrentDeviceAcrossReordersAndClampsOnDelete() {
        assertEquals(
            1,
            DeviceOrderManager.resolveActiveIndexAfterOrderChange(
                newIds = listOf("k90", "gt6", "backup"),
                currentDeviceId = "gt6",
                fallbackIndex = 0
            )
        )
        assertEquals(
            1,
            DeviceOrderManager.resolveActiveIndexAfterOrderChange(
                newIds = listOf("k90", "backup"),
                currentDeviceId = "gt6",
                fallbackIndex = 2
            )
        )
        assertEquals(
            0,
            DeviceOrderManager.resolveActiveIndexAfterOrderChange(
                newIds = emptyList(),
                currentDeviceId = "gt6",
                fallbackIndex = 1
            )
        )
    }

    @Test
    fun positionLabelsMatchThreeCardCarousel() {
        assertNull(DeviceOrderManager.positionLabel(0, 1, false))
        assertEquals("左侧", DeviceOrderManager.positionLabel(0, 2, false))
        assertEquals("右侧", DeviceOrderManager.positionLabel(1, 2, false))
        assertEquals("最左", DeviceOrderManager.positionLabel(0, 3, false))
        assertEquals("正中", DeviceOrderManager.positionLabel(1, 3, false))
        assertEquals("最右", DeviceOrderManager.positionLabel(2, 3, false))
        assertEquals("Center", DeviceOrderManager.positionLabel(1, 3, true))
    }
}
