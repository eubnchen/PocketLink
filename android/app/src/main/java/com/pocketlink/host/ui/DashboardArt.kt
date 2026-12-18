package com.pocketlink.host.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import kotlin.math.sin
import kotlin.random.Random

/** Local fallback. Nothing from the user's screen is needed to render the misty clock. */
@Composable
internal fun MistClockArt(modifier: Modifier) {
    val night = isSystemInDarkTheme()
    Canvas(modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val random = Random(27)
        val sky = Brush.verticalGradient(
            if (night) listOf(Color(0xFFCDD2D4), Color(0xFF768891), Color(0xFF252E35))
            else listOf(Color(0xFFE9E7DB), Color(0xFF98B2AA), Color(0xFF344D48))
        )
        val sun = Offset(.64f * w, .22f * h)
        val haze = Brush.radialGradient(
            listOf(Color(0xBFFFFFF0), Color.Transparent), sun, .45f * w
        )
        val fog = Brush.verticalGradient(
            listOf(Color.Transparent, Color(0x75D1DEDC), Color.Transparent),
            startY = h * .28f, endY = h * .63f
        )
        val shade = Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xA6101618), Color(0xED101619)),
            startY = .29f * h, endY = h
        )
        val tones = if (night) {
            listOf(0xFF94A2A9, 0xFF718089, 0xFF475863, 0xFF303D46, 0xFF19242B)
        } else {
            listOf(0xFFAFBEAF, 0xFF94ADA4, 0xFF62867C, 0xFF365548, 0xFF1F3733)
        }
        val ridges = tones.mapIndexed { layer, rgb ->
            val terrain = Path()
            val trees = Path()
            fun y(x: Float): Float {
                val u = if (layer % 2 == 0) x else 1 - x
                return h * (.42f + layer * .09f - .215f * u +
                    .038f * sin(6 * u + layer) + .014f * sin(19 * u + layer) +
                    .005f * sin(61 * u))
            }
            terrain.moveTo(0f, h)
            for (n in 0..110) {
                val t = n / 110f
                terrain.lineTo(w * t, y(t))
            }
            terrain.lineTo(w, h)
            terrain.close()
            // Evergreen silhouettes become taller, coarser and darker towards the foreground.
            repeat(82) {
                val t = random.nextFloat()
                val x = w * t
                val root = y(t) + .015f * h
                val height = (.032f + layer * .031f) * (.32f + random.nextFloat()) * h
                val radius = height * (.13f + .09f * random.nextFloat())
                trees.moveTo(x, root - height)
                for (branch in 1..5) {
                    val r = radius * branch / 5f
                    val base = root - height * (5 - branch) / 5f
                    trees.lineTo(x + r, base)
                    trees.lineTo(x + .42f * r, base - .058f * height)
                }
                trees.lineTo(x - radius, root)
                for (branch in 4 downTo 1) {
                    val r = radius * branch / 5f
                    val base = root - height * (5 - branch) / 5f
                    trees.lineTo(x - .42f * r, base + .142f * height)
                    trees.lineTo(x - r, base)
                }
                trees.close()
            }
            Triple(Color(rgb), terrain, trees)
        }
        onDrawBehind {
            drawRect(sky)
            drawRect(haze)
            drawCircle(Color(0xD7FFFDEE), .053f * w, sun)
            ridges.forEachIndexed { index, (tone, terrain, trees) ->
                drawPath(terrain, tone)
                drawPath(trees, tone)
                if (index == 2) drawRect(fog)
            }
            drawRect(shade)
        }
    }) {}
}

/** Pairing illustration only. The secret QR is never rendered outside its sheet. */
@Composable
internal fun PairedHandsets(modifier: Modifier) {
    Canvas(modifier) {
        val h = size.height
        val w = .52f * h
        fun handset(x: Float, angle: Float, back: Boolean) {
            rotate(angle, Offset(x, h / 2)) {
                val edge = Offset(x - w / 2, 0f)
                val corner = CornerRadius(.092f * h)
                drawRoundRect(Color(0x25060F11), edge + Offset(2.dp.toPx(), 3.dp.toPx()), Size(w, h), corner)
                drawRoundRect(Color(0xFF202529), edge, Size(w, h), corner)
                val r = .025f * h
                val inner = edge + Offset(r, r)
                val face = if (back) listOf(Color(0xFFEDF4EF), Color(0xFF95A39B))
                    else listOf(Color(0xFF2D4C46), Color(0xFF72DF9D), Color(0xFFE0F9D0))
                drawRoundRect(
                    Brush.linearGradient(face, inner, inner + Offset(w * .47f, h * .84f)),
                    inner, Size(w - r * 2, h - r * 2), CornerRadius(.071f * h)
                )
                if (back) {
                    repeat(2) {
                        val lens = Offset(edge.x + .105f * h, (.12f + .135f * it) * h)
                        drawCircle(Color(0xFF24282A), .06f * h, lens)
                        drawCircle(Color(0xFF668C89), .023f * h, lens - Offset(.01f * h, .01f * h))
                    }
                } else {
                    drawRoundRect(
                        Color(0xFF182121), Offset(x - .08f * h, .05f * h),
                        Size(h * .16f, h * .042f), CornerRadius(.03f * h)
                    )
                    val arrow = Path().apply {
                        moveTo(x - .098f * h, h * .34f)
                        lineTo(x + .137f * h, h * .49f)
                        lineTo(x + .039f * h, h * .505f)
                        lineTo(x + .095f * h, h * .613f)
                        lineTo(x + .025f * h, h * .65f)
                        lineTo(x - .036f * h, h * .54f)
                        lineTo(x - .105f * h, h * .605f)
                        close()
                    }
                    drawPath(arrow, Color(0xDD111918))
                    drawPath(arrow, Color(0x8AFFFFFF), style = Stroke(.7.dp.toPx()))
                }
            }
        }
        handset(center.x - .2f * h, -13f, true)
        handset(center.x + .19f * h, 9f, false)
    }
}
