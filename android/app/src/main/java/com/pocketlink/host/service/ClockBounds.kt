package com.pocketlink.host.service

import java.time.LocalDateTime

/** Text is inspected in memory only. An ambiguous region must never become a saved thumbnail. */
internal object ClockBounds {
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val w get() = right - left
        val h get() = bottom - top
        fun intersects(b: Box) = left < b.right && b.left < right && top < b.bottom && b.top < bottom
        fun union(b: Box) = Box(minOf(left, b.left), minOf(top, b.top), maxOf(right, b.right), maxOf(bottom, b.bottom))
    }
    class Line(val text: String, val box: Box) {
        val clean = text.replace(Regex("\\s+"), "").replace('：', ':')
    }
    private val clock = Regex("""(?i)(?:上午|下午|am|pm)?(\d{1,2}):(\d{2})(?::\d{2})?(?:am|pm|上午|下午)?""")
    private val calendar = Regex("""(?:(\d{4})[年./-])?(\d{1,2})[月./-](\d{1,2})日?(?:(?:星期|周|礼拜)[一二三四五六日天])?(?:[·,，]?(?:农历)?[正冬腊闰初廿三十零一二四五六七八九月]{2,10})?""")
    private val weekday = Regex("""(?:星期|周|礼拜)[一二三四五六日天]""")

    fun select(lines: List<Line>, width: Int, height: Int, time: LocalDateTime): Box? {
        if (width < 100 || height < 50 || lines.size > 60) return null
        val valid = lines.filter {
            it.box.left >= 0 && it.box.top >= 0 && it.box.right <= width && it.box.bottom <= height &&
                it.box.w > 0 && it.box.h > 0
        }
        val times = listOf(time, time.minusMinutes(1))
        val clocks = valid.filter { l ->
            val m = clock.matchEntire(l.clean) ?: return@filter false
            val hour = m.groupValues[1].toInt()
            l.box.h >= width * 0.055 && l.box.w >= width * 0.16 && times.any {
                (hour == it.hour || hour == (it.hour + 11) % 12 + 1) && m.groupValues[2].toInt() == it.minute
            }
        }
        val clockLines = when (clocks.size) {
            1 -> clocks
            0 -> {
                val digits = valid.filter { it.box.h >= width * 0.09 && it.clean.matches(Regex("""\d{2}""")) }
                val pairs = digits.flatMap { a -> digits.map { b -> a to b } }.filter { (a, b) ->
                    b.box.top >= a.box.bottom && b.box.top - a.box.bottom < a.box.h &&
                        kotlin.math.abs(a.box.left - b.box.left) < width / 10 &&
                        times.any { a.clean.toInt() == it.hour && b.clean.toInt() == it.minute }
                }
                val pair = pairs.singleOrNull() ?: return null
                listOf(pair.first, pair.second)
            }
            else -> return null
        }
        val clockBox = clockLines.map { it.box }.reduce(Box::union)
        val date = valid.filter { line ->
            val parts = calendar.matchEntire(line.clean)?.groupValues ?: return@filter false
            parts[2].toInt() == time.monthValue && parts[3].toInt() == time.dayOfMonth &&
                (parts[1].isEmpty() || parts[1].toInt() == time.year) &&
                line.box.bottom >= clockBox.top - width / 6 && line.box.top <= clockBox.bottom + width / 6
        }.singleOrNull() ?: return null
        val allowed = clockLines + date + valid.filter {
            weekday.matches(it.clean) && kotlin.math.abs(it.box.top - date.box.top) <= date.box.h
        }
        val content = allowed.map { it.box }.reduce(Box::union)
        val pad = (width / 30).coerceAtLeast(2)
        val crop = Box(maxOf(0, content.left - pad), maxOf(0, content.top - pad),
            minOf(width, content.right + pad), minOf(height, content.bottom + pad))
        if (crop.w < 64 || crop.h < 40 || crop.w > crop.h * 5 || crop.h > crop.w * 3) return null
        if (valid.any { it !in allowed && it.box.intersects(crop) }) return null
        return crop
    }
}
