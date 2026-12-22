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
    surface = Color(0xE0FFFFFF), onSurface = Color(0xFF101622),
    surfaceContainerHigh = Color(0xF2FFFFFF),
    surfaceVariant = Color(0xCCE3ECF6), onSurfaceVariant = Color(0xFF4F5D73),
    outline = Color(0xFF7B8AA3), outlineVariant = Color(0x99FFFFFF)
)

private val LiquidDark = darkColorScheme(
    primary = Color(0xFF3BE3A8), onPrimary = Color(0xFF052419),
    secondary = Color(0xFF34D89B), onSecondary = Color(0xFF062519),
    secondaryContainer = Color(0xFF143C30), onSecondaryContainer = Color(0xFFC8FBE6),
    tertiary = Color(0xFFFFB24D), error = Color(0xFFFF6678),
    background = Color(0xFF080B12), onBackground = Color(0xFFF2F6FF),
    surface = Color(0xCC131B2B), onSurface = Color(0xFFF2F6FF),
    surfaceContainerHigh = Color(0xE01A2438),
    surfaceVariant = Color(0xB81E2A40), onSurfaceVariant = Color(0xFFA2B1C8),
    outline = Color(0xFF5D6E8A), outlineVariant = Color(0x40FFFFFF)
)

@Composable
@Suppress("DEPRECATION")
internal fun PocketTheme(content: @Composable () -> Unit) {
    val night = isSystemInDarkTheme()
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
                        listOf(Color(0xFF080B12), Color(0xFF0D1422), Color(0xFF080B12))
                    } else {
                        listOf(Color(0xFFE9EEF4), Color(0xFFE4ECF4), Color(0xFFEDF2F7))
                    },
                    start = Offset.Zero,
                    end = Offset(w, h)
                )
                val cyanBloom = Brush.radialGradient(
                    colors = listOf(
                        (if (night) Color(0xFF38A4F2) else Color(0xFF34B8DC))
                            .copy(alpha = if (night) 0.28f else 0.28f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.36f, h * 0.24f),
                    radius = w * 0.86f
                )
                val indigoBloom = Brush.radialGradient(
                    colors = listOf(
                        (if (night) Color(0xFF7058F5) else Color(0xFF7E6CD4))
                            .copy(alpha = if (night) 0.22f else 0.20f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.78f, h * 0.42f),
                    radius = w * 0.82f
                )
                val mintBloom = Brush.radialGradient(
                    colors = listOf(
                        (if (night) Color(0xFF22D4A0) else Color(0xFF18364A))
                            .copy(alpha = if (night) 0.20f else 0.14f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.48f, h * 0.68f),
                    radius = w * 0.88f
                )
                onDrawBehind {
                    drawRect(baseGrad)
                    drawRect(cyanBloom)
                    drawRect(indigoBloom)
                    drawRect(mintBloom)
                }
            }
        ) {
            CompositionLocalProvider(LocalContentColor provides scheme.onBackground) { content() }
        }
    }
}
