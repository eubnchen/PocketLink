package com.pocketlink.host.controller

/**
 * Pure ordering and default-home-device resolution logic mirroring iOS `DeviceOrdering`.
 */
object DeviceOrderManager {

    fun centerIndex(count: Int): Int = if (count <= 0) 0 else count / 2

    fun moveByDelta(ids: List<String>, id: String, delta: Int): List<String> {
        if (delta == 0) return ids
        val from = ids.indexOf(id)
        if (from < 0) return ids
        val target = (from + delta).coerceIn(0, ids.lastIndex)
        return move(ids, from, target)
    }

    fun move(ids: List<String>, fromIndex: Int, toIndex: Int): List<String> {
        if (fromIndex !in ids.indices) return ids
        val clampedTo = toIndex.coerceIn(0, ids.lastIndex)
        if (fromIndex == clampedTo) return ids
        val copy = ids.toMutableList()
        val item = copy.removeAt(fromIndex)
        copy.add(clampedTo, item)
        return copy
    }

    fun moveToCenter(ids: List<String>, id: String): List<String> {
        if (ids.size < 3) return ids
        val from = ids.indexOf(id)
        if (from < 0) return ids
        return move(ids, from, centerIndex(ids.size))
    }

    fun sanitizeDefaultDeviceId(ids: List<String>, defaultDeviceId: String?): String? {
        if (defaultDeviceId.isNullOrBlank()) return null
        return if (ids.contains(defaultDeviceId)) defaultDeviceId else null
    }

    fun resolveInitialIndex(ids: List<String>, defaultDeviceId: String?): Int {
        if (ids.isEmpty()) return 0
        if (!defaultDeviceId.isNullOrBlank()) {
            val idx = ids.indexOf(defaultDeviceId)
            if (idx >= 0) return idx
        }
        return 0
    }

    fun resolveActiveIndexAfterOrderChange(
        newIds: List<String>,
        currentDeviceId: String?,
        fallbackIndex: Int
    ): Int {
        if (newIds.isEmpty()) return 0
        if (!currentDeviceId.isNullOrBlank()) {
            val idx = newIds.indexOf(currentDeviceId)
            if (idx >= 0) return idx
        }
        return fallbackIndex.coerceIn(0, newIds.lastIndex)
    }

    fun positionLabel(index: Int, count: Int, isEn: Boolean): String? {
        if (count < 2 || index !in 0 until count) return null
        if (count == 2) {
            return if (index == 0) {
                if (isEn) "Left" else "左侧"
            } else {
                if (isEn) "Right" else "右侧"
            }
        }
        if (count % 2 == 1 && index == count / 2) {
            return if (isEn) "Center" else "正中"
        }
        if (index == 0) return if (isEn) "Left" else "最左"
        if (index == count - 1) return if (isEn) "Right" else "最右"
        return null
    }
}
