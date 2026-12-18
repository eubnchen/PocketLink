package com.pocketlink.host

import com.pocketlink.host.service.ControlUsage
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ControlUsageTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun end(date: String) = ZonedDateTime.parse(date).toInstant().toEpochMilli()

    @Test fun splitAtMidnightAndCarryWeekAcrossMonths() {
        val usage = ControlUsage()
        usage.record(end("2026-12-01T00:00:08+08:00"), 20000, zone)
        val (periods, week) = usage.read(LocalDate.parse("2026-12-01"))
        assertEquals(listOf(8L, 20L, 8L, 20L), periods)
        assertEquals(listOf(12L, 8L, 0L, 0L, 0L, 0L, 0L), week)
    }

    @Test fun mondayResetsWeekAndKeepsShortSessions() {
        val usage = ControlUsage()
        val time = end("2026-12-07T00:00:01+08:00")
        usage.record(time, 1500, zone)
        usage.record(time + 500, 500, zone)
        usage.record(time, -200, zone)
        assertEquals(listOf(1L, 1L, 2L, 2L), usage.read(LocalDate.parse("2026-12-07")).first)
    }

    @Test fun lifetimeSurvivesPruningAndDaylightSaving() {
        val usage = ControlUsage()
        val ny = ZoneId.of("America/New_York")
        usage.record(end("2026-03-09T00:00:00-04:00"), 23L * 3600 * 1000, ny)
        assertEquals(82800L, usage.read(LocalDate.parse("2026-03-08")).first.first())
        usage.record(end("2026-12-07T12:00:00+08:00"), 2000, zone)
        assertEquals(1, usage.daily.size)
        assertEquals(listOf(2L, 2L, 2L, 82802L), usage.read(LocalDate.parse("2026-12-07")).first)
    }
}
