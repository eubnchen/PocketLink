package com.pocketlink.host.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val LiquidLight = lightColorScheme(
    primary = Color(0xFF0E8F64), onPrimary = Color.White,
    secondary = Color(0xFF14B87A), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD5F7E8), onSecondaryContainer = Color(0xFF09422C),
    tertiary = Color(0xFFD97706), error = Color(0xFFE0314B),
    background = Color(0xFFE9EEF4), onBackground = Color(0xFF101622),
    surface = Color(0xE8FFFFFF), onSurface = Color(0xFF101622),
    surfaceContainerHigh = Color(0xF4FFFFFF),
    surfaceVariant = Color(0xD4E3ECF6), onSurfaceVariant = Color(0xFF4F5D73),
    outline = Color(0xFF7B8AA3), outlineVariant = Color(0xA6FFFFFF)
)

private val LiquidDark = darkColorScheme(
    primary = Color(0xFF3BE3A8), onPrimary = Color(0xFF052419),
    secondary = Color(0xFF34D89B), onSecondary = Color(0xFF062519),
    secondaryContainer = Color(0xFF143C30), onSecondaryContainer = Color(0xFFC8FBE6),
    tertiary = Color(0xFFFFB24D), error = Color(0xFFFF6678),
    background = Color(0xFF080B12), onBackground = Color(0xFFF2F6FF),
    surface = Color(0xD4141C2C), onSurface = Color(0xFFF2F6FF),
    surfaceContainerHigh = Color(0xE61A2438),
    surfaceVariant = Color(0xC21E2A40), onSurfaceVariant = Color(0xFFA2B1C8),
    outline = Color(0xFF5D6E8A), outlineVariant = Color(0x45FFFFFF)
)

@Composable
@Suppress("DEPRECATION")
internal fun PocketTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val night = when (themeMode) {
        AppThemeMode.SYSTEM -> systemDark
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }
    val scheme = if (night) LiquidDark else LiquidLight
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = scheme.background.toArgb()
            window.navigationBarColor = scheme.background.toArgb()
        }
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }
    MaterialTheme(colorScheme = scheme) {
        Box(
            Modifier.fillMaxSize().background(scheme.background).drawWithCache {
                val w = size.width
                val h = size.height
                val baseColor = if (night) Color(0xFF080B12) else Color(0xFFE9EEF4)
                val upperSpine = Brush.radialGradient(
                    colors = if (night) {
                        listOf(
                            Color(0xFF38A8F2).copy(alpha = 0.36f),
                            Color(0xFF7458F2).copy(alpha = 0.20f),
                            Color.Transparent
                        )
                    } else {
                        listOf(
                            Color(0xFF0D1421).copy(alpha = 0.62f),
                            Color(0xFF173854).copy(alpha = 0.38f),
                            Color.Transparent
                        )
                    },
                    center = Offset(w * 0.48f, h * 0.26f),
                    radius = w * 0.62f
                )
                val lowerSpine = Brush.radialGradient(
                    colors = if (night) {
                        listOf(
                            Color(0xFF22D4A0).copy(alpha = 0.28f),
                            Color(0xFFE86CA0).copy(alpha = 0.16f),
                            Color.Transparent
                        )
                    } else {
                        listOf(
                            Color(0xFF0A111C).copy(alpha = 0.66f),
                            Color(0xFF2284A8).copy(alpha = 0.32f),
                            Color.Transparent
                        )
                    },
                    center = Offset(w * 0.52f, h * 0.66f),
                    radius = w * 0.64f
                )
                val leftCyanGlow = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF44C4EA).copy(alpha = if (night) 0.18f else 0.36f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.22f, h * 0.44f),
                    radius = w * 0.52f
                )
                val rightVioletGlow = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFA07EE6).copy(alpha = if (night) 0.18f else 0.26f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.80f, h * 0.40f),
                    radius = w * 0.48f
                )
                onDrawBehind {
                    drawRect(baseColor)
                    drawRect(upperSpine)
                    drawRect(lowerSpine)
                    drawRect(leftCyanGlow)
                    drawRect(rightVioletGlow)
                }
            }
        ) {
            CompositionLocalProvider(
                LocalContentColor provides scheme.onBackground,
                LocalIsDarkTheme provides night
            ) {
                content()
            }
        }
    }
}
