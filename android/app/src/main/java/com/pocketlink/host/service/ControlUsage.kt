package com.pocketlink.host.service

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Milliseconds are kept across short sessions. Only recent dates are needed for the two calendars. */
internal class ControlUsage(
    val daily: MutableMap<LocalDate, Long> = mutableMapOf(),
    var totalMs: Long = 0
) {
    fun record(endEpochMs: Long, elapsedMs: Long, zone: ZoneId) {
        if (elapsedMs <= 0) return
        var cursor = endEpochMs - elapsedMs
        while (cursor < endEpochMs) {
            val day = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate()
            val midnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = minOf(midnight, endEpochMs)
            daily[day] = (daily[day] ?: 0L) + end - cursor
            cursor = end
        }
        totalMs += elapsedMs
        val cutoff = Instant.ofEpochMilli(endEpochMs).atZone(zone).toLocalDate().minusDays(40)
        daily.keys.removeAll { it < cutoff }
    }

    fun read(today: LocalDate): Pair<List<Long>, List<Long>> {
        val monday = today.minusDays(today.dayOfWeek.value - 1L)
        val days = List(7) { monday.plusDays(it.toLong()) }
        val week = days.map { if (it <= today) daily[it] ?: 0L else 0L }
        val month = daily.filterKeys { it in today.withDayOfMonth(1)..today }.values.sum()
        val periods = listOf(daily[today] ?: 0L, week.sum(), month, totalMs)
        return periods.map { it / 1000L } to week.map { it / 1000L }
    }
}
