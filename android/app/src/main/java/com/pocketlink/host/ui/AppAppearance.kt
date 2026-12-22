package com.pocketlink.host.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import java.util.Locale

internal enum class AppThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    fun label(isEn: Boolean): String = when (this) {
        SYSTEM -> if (isEn) "System" else "跟随系统"
        LIGHT -> if (isEn) "Light" else "浅色"
        DARK -> if (isEn) "Dark" else "深色"
    }

    companion object {
        fun fromKey(raw: String?): AppThemeMode =
            entries.firstOrNull { it.key == raw } ?: SYSTEM
    }
}

internal enum class AppLanguageMode(val key: String) {
    SYSTEM("system"),
    ZH("zh"),
    EN("en");

    fun resolvesToEnglish(): Boolean = when (this) {
        ZH -> false
        EN -> true
        SYSTEM -> !Locale.getDefault().language.lowercase(Locale.ROOT).startsWith("zh")
    }

    fun label(isEn: Boolean): String = when (this) {
        SYSTEM -> if (isEn) "System" else "跟随系统"
        ZH -> "简体中文"
        EN -> "English"
    }

    companion object {
        fun fromKey(raw: String?): AppLanguageMode =
            entries.firstOrNull { it.key == raw } ?: SYSTEM
    }
}

internal val LocalAppEnglish = compositionLocalOf { false }
internal val LocalIsDarkTheme = compositionLocalOf { false }

@Composable
internal fun tr(zh: String, en: String): String =
    if (LocalAppEnglish.current) en else zh

internal fun formatLocalizedDuration(seconds: Long, isEn: Boolean): String {
    val safe = seconds.coerceAtLeast(0L)
    if (safe == 0L) return if (isEn) "0 min" else "0 分钟"
    if (safe < 60L) return if (isEn) "<1 min" else "不足 1 分钟"
    val hours = safe / 3600L
    val mins = (safe % 3600L) / 60L
    return if (hours > 0L) {
        if (mins > 0L) {
            if (isEn) "${hours}h ${mins}m" else "${hours} 小时 ${mins} 分钟"
        } else {
            if (isEn) "${hours}h" else "${hours} 小时"
        }
    } else {
        if (isEn) "$mins min" else "$mins 分钟"
    }
}
