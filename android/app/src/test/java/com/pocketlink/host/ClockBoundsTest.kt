package com.pocketlink.host

import com.pocketlink.host.service.ClockBounds
import com.pocketlink.host.service.ClockBounds.Box
import com.pocketlink.host.service.ClockBounds.Line
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class ClockBoundsTest {
    private val time = LocalDateTime.parse("2026-12-19T09:41")
    private val date = Line("12月19日 星期六", Box(150, 60, 340, 90))
    private val hour = Line("09：41", Box(125, 100, 365, 195))
    private fun crop(vararg lines: Line) = ClockBounds.select(lines.toList(), 500, 390, time)

    @Test fun isolatesClockWithoutNotifications() {
        val alert = Line("其他文字", Box(10, 260, 490, 288))
        val selected = requireNotNull(crop(date, hour, alert))
        assertFalse(selected.intersects(alert.box))
        assertTrue(selected.top < date.box.top && selected.bottom > hour.box.bottom)
    }

    @Test fun rejectsMissingMismatchedOrOverlappingText() {
        assertNull(crop(hour))
        assertNull(crop(date))
        assertNull(crop(hour, Line("12月18日", date.box)))
        assertNull(crop(date, Line("11:01", hour.box)))
        assertNull(crop(date, Line("09:41", Box(0, 0, 44, 12))))
        assertNull(crop(date, hour, Line("其他文字", Box(121, 95, 154, 104))))
        assertNull(crop(date, Line("09:41 其他", hour.box)))
    }

    @Test fun acceptsStackedDigitsAndDateBelowClock() {
        assertNotNull(crop(Line("09", Box(150, 40, 320, 120)),
            Line("41", Box(150, 130, 320, 215)), Line("12/19", Box(160, 240, 310, 265))))
    }
}
