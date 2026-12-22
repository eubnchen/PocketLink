package com.pocketlink.host.ui

import androidx.compose.foundation.Canvas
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

/** Local fallback. Nothing from the user's screen is needed to render the misty clock. */
@Composable
internal fun MistClockArt(modifier: Modifier) {
    Canvas(modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val sky = Brush.linearGradient(
            colors = listOf(Color(0xFF13264E), Color(0xFF134866), Color(0xFF0C1C32)),
            start = Offset.Zero,
            end = Offset(w, h)
        )
        val cyanGlow = Brush.radialGradient(
            colors = listOf(Color(0x8866DCFF), Color.Transparent),
            center = Offset(w * 0.78f, h * 0.20f),
            radius = maxOf(w, h) * 0.56f
        )
        val mintGlow = Brush.radialGradient(
            colors = listOf(Color(0x663AE2A8), Color.Transparent),
            center = Offset(w * 0.18f, h * 0.72f),
            radius = maxOf(w, h) * 0.52f
        )
        val waves = (0..2).map { layer ->
            val shift = layer.toFloat()
            val path = Path().apply {
                moveTo(-8f, h)
                lineTo(-8f, h * (0.58f + shift * 0.11f))
                cubicTo(
                    w * 0.32f, h * (0.42f + shift * 0.10f),
                    w * 0.68f, h * (0.72f + shift * 0.08f),
                    w + 8f, h * (0.48f + shift * 0.13f)
                )
                lineTo(w + 8f, h)
                close()
            }
            val brush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.17f - layer * 0.03f),
                    Color.Black.copy(alpha = 0.28f + layer * 0.10f)
                ),
                startY = h * 0.44f,
                endY = h
            )
            path to brush
        }
        val shade = Brush.verticalGradient(
            colors = listOf(Color.Transparent, Color(0x96070D19)),
            startY = h * 0.48f,
            endY = h
        )
        onDrawBehind {
            drawRect(sky)
            drawRect(cyanGlow)
            drawRect(mintGlow)
            waves.forEach { (path, brush) -> drawPath(path, brush) }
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
