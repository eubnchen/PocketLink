package com.pocketlink.host

import com.pocketlink.host.activation.ActivationManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoStartHintTest {

    @Test
    fun realmeAndColorOsShowExplicitSettingsAppsAutoStartPathAndBatteryNote() {
        assertTrue(ActivationManager.isOplusBrand("realme", "realme"))
        assertTrue(ActivationManager.isOplusBrand("OPPO", "OnePlus"))
        assertFalse(ActivationManager.isOplusBrand("Xiaomi", "Redmi"))

        val zh = ActivationManager.brandAutoStartHint("realme", "realme", isEn = false)
        assertTrue(zh.contains("设置 → 应用 → 自启动"))
        assertTrue(zh.contains("PocketLink"))
        assertTrue(zh.contains("耗电"))

        val en = ActivationManager.brandAutoStartHint("realme", "realme", isEn = true)
        assertTrue(en.contains("Settings → Apps → Auto launch"))
        assertTrue(en.contains("battery"))

        val toast = ActivationManager.brandAutoStartFallbackToast("realme", "realme", isEn = false)
        assertTrue(toast.contains("设置 → 应用 → 自启动"))
    }

    @Test
    fun xiaomiAndGenericHintsRemainActionable() {
        assertTrue(ActivationManager.isXiaomiBrand("Xiaomi", "Redmi"))
        val miZh = ActivationManager.brandAutoStartHint("Xiaomi", "Redmi", isEn = false)
        assertTrue(miZh.contains("自启动"))

        val genericZh = ActivationManager.brandAutoStartHint("Google", "Pixel", isEn = false)
        assertTrue(genericZh.contains("realme"))
        assertTrue(genericZh.contains("设置 → 应用 → 自启动"))
    }
}
