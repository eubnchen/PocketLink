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
    background = Color(0xFFEEF3F9), onBackground = Color(0xFF101622),
    surface = Color(0xEAFFFFFF), onSurface = Color(0xFF101622),
    surfaceContainerHigh = Color(0xF5FFFFFF),
    surfaceVariant = Color(0xD4E5EEF8), onSurfaceVariant = Color(0xFF4F5D73),
    outline = Color(0xFF7B8AA3), outlineVariant = Color(0xA6FFFFFF)
)

private val LiquidDark = darkColorScheme(
    primary = Color(0xFF3BE3A8), onPrimary = Color(0xFF052419),
    secondary = Color(0xFF34D89B), onSecondary = Color(0xFF062519),
    secondaryContainer = Color(0xFF143C30), onSecondaryContainer = Color(0xFFC8FBE6),
    tertiary = Color(0xFFFFB24D), error = Color(0xFFFF6678),
    background = Color(0xFF080C15), onBackground = Color(0xFFF2F6FF),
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
                val baseGrad = Brush.linearGradient(
                    colors = if (night) {
                        listOf(Color(0xFF070B14), Color(0xFF0C1220), Color(0xFF070A13))
                    } else {
                        listOf(Color(0xFFEEF3F9), Color(0xFFE8EFF7), Color(0xFFF1F5FA))
                    },
                    start = Offset.Zero,
                    end = Offset(w, h)
                )
                val skyBloom = Brush.radialGradient(
                    colors = listOf(
                        (if (night) Color(0xFF2B88EB) else Color(0xFF88D0FA))
                            .copy(alpha = if (night) 0.24f else 0.36f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.14f, h * 0.16f),
                    radius = w * 0.90f
                )
                val violetBloom = Brush.radialGradient(
                    colors = listOf(
                        (if (night) Color(0xFF745CE6) else Color(0xFFB7ADF5))
                            .copy(alpha = if (night) 0.22f else 0.30f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.88f, h * 0.38f),
                    radius = w * 0.86f
                )
                val mintBloom = Brush.radialGradient(
                    colors = listOf(
                        (if (night) Color(0xFF22AE8E) else Color(0xFF84E0CC))
                            .copy(alpha = if (night) 0.18f else 0.26f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.30f, h * 0.82f),
                    radius = w * 0.84f
                )
                onDrawBehind {
                    drawRect(baseGrad)
                    drawRect(skyBloom)
                    drawRect(violetBloom)
                    drawRect(mintBloom)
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
