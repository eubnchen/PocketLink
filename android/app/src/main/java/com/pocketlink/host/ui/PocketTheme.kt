package com.pocketlink.host.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val Paper = lightColorScheme(
    primary = Color(0xFF222624), onPrimary = Color.White,
    secondary = Color(0xFF126A54), onSecondary = Color.White,
    secondaryContainer = Color(0xFFCEEFDC), onSecondaryContainer = Color(0xFF13452F),
    tertiary = Color(0xFF935000), error = Color(0xFFB02D31),
    background = Color(0xFFE9EAE6), onBackground = Color(0xFF1C211E),
    surface = Color(0xFFFCFCFA), onSurface = Color(0xFF1C211E),
    surfaceContainerHigh = Color(0xFFFAFAF7),
    surfaceVariant = Color(0xFFE2E5E1), onSurfaceVariant = Color(0xFF545C58),
    outline = Color(0xFF7B817E), outlineVariant = Color(0xFFD7DAD5)
)

private val Graphite = darkColorScheme(
    primary = Color(0xFF92E9AE), onPrimary = Color(0xFF102D18),
    secondary = Color(0xFF89DFC5), onSecondary = Color(0xFF153729),
    secondaryContainer = Color(0xFF214C37), onSecondaryContainer = Color(0xFFCAF7D6),
    tertiary = Color(0xFFFFBC68), error = Color(0xFFFF9A93),
    background = Color(0xFF141516), onBackground = Color(0xFFF3F4F4),
    surface = Color(0xFF242627), onSurface = Color(0xFFF3F4F4),
    surfaceContainerHigh = Color(0xFF2D3031),
    surfaceVariant = Color(0xFF35393B), onSurfaceVariant = Color(0xFFB6BDBB),
    outline = Color(0xFF818984), outlineVariant = Color(0xFF3F4243)
)

@Composable
@Suppress("DEPRECATION")
internal fun PocketTheme(content: @Composable () -> Unit) {
    val night = isSystemInDarkTheme()
    val scheme = if (night) Graphite else Paper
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
        val hairline = scheme.onBackground.copy(alpha = if (night) .058f else .055f)
        // Cache the contours independently of the live timer, notifications and battery.
        Box(
            Modifier.fillMaxSize().background(scheme.background).drawWithCache {
                val w = size.width
                val h = size.height
                val contour = Path()
                for (i in -6..31) {
                    val k = i * .045f
                    contour.moveTo(-.1f * w, h * (k - .04f))
                    contour.cubicTo(
                        w * (.67f - k * .46f), h * (k - .17f),
                        w * (.46f - k * .51f), h * (k + .18f),
                        w * (.81f - k * .09f), h * (k + .19f)
                    )
                    contour.cubicTo(
                        w * (.94f + k * .15f), h * (k + .2f),
                        w * (1.01f + k * .05f), h * (k + .12f),
                        w * 1.12f, h * (k + .07f)
                    )
                }
                val light = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = if (night) .06f else .6f), Color.Transparent),
                    center = Offset(.2f * w, 0f), radius = .84f * h
                )
                val line = Stroke(.75.dp.toPx())
                onDrawBehind {
                    drawRect(light)
                    drawPath(contour, hairline, style = line)
                }
            }
        ) {
            CompositionLocalProvider(LocalContentColor provides scheme.onBackground) { content() }
        }
    }
}
