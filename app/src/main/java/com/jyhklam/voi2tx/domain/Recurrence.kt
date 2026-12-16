package com.jyhklam.voi2tx.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * A supported subset of iCalendar RRULE (Architecture §5): DAILY, WEEKLY (optionally on given
 * days), MONTHLY (on the anchor's day, clamped to short months) and YEARLY, each with an interval.
 * Occurrences are computed in local time from a fixed anchor, so they never drift and the same
 * occurrence is never produced twice.
 */
data class RecurrenceRule(
    val frequency: Frequency,
    val interval: Int = 1,
    val byDays: Set<DayOfWeek> = emptySet(),
) {
    enum class Frequency { DAILY, WEEKLY, MONTHLY, YEARLY }

    init {
        require(interval in 1..366) { "Interval out of range" }
        require(byDays.isEmpty() || frequency == Frequency.WEEKLY) { "Days only apply to weekly rules" }
    }

    fun format(): String = buildString {
        append("FREQ=").append(frequency.name)
        if (interval != 1) append(";INTERVAL=").append(interval)
        if (byDays.isNotEmpty()) append(";BYDAY=").append(byDays.sorted().joinToString(",") { CODES.getValue(it) })
    }

    /**
     * The first occurrence strictly after [after], for a series that starts at [anchor].
     * Returns null if [end] (inclusive, local date) has passed.
     */
    fun next(anchor: LocalDateTime, after: LocalDateTime, end: LocalDate? = null): LocalDateTime? {
        val candidate = when (frequency) {
            Frequency.DAILY -> stepped(anchor, after, ChronoUnit.DAYS)
            Frequency.WEEKLY -> if (byDays.isEmpty()) stepped(anchor, after, ChronoUnit.WEEKS) else nextWeekday(anchor, after)
            Frequency.MONTHLY -> nextMonthly(anchor, after, 1)
            Frequency.YEARLY -> nextMonthly(anchor, after, 12)
        }
        return candidate?.takeIf { end == null || !it.toLocalDate().isAfter(end) }
    }

    private fun stepped(anchor: LocalDateTime, after: LocalDateTime, unit: ChronoUnit): LocalDateTime {
        if (anchor.isAfter(after)) return anchor
        val elapsed = unit.between(anchor, after)
        var steps = elapsed / interval * interval
        var candidate = anchor.plus(steps, unit)
        while (!candidate.isAfter(after)) {
            steps += interval
            candidate = anchor.plus(steps, unit)
        }
        return candidate
    }

    private fun nextWeekday(anchor: LocalDateTime, after: LocalDateTime): LocalDateTime? {
        val anchorWeek = anchor.toLocalDate().with(DayOfWeek.MONDAY)
        var day = maxOf(anchor.toLocalDate(), after.toLocalDate())
        repeat(7 * interval + 7) {
            val week = ChronoUnit.WEEKS.between(anchorWeek, day.with(DayOfWeek.MONDAY))
            val candidate = day.atTime(anchor.toLocalTime())
            if (week % interval == 0L && day.dayOfWeek in byDays && candidate.isAfter(after) && !candidate.isBefore(anchor)) return candidate
            day = day.plusDays(1)
        }
        return null
    }

    private fun nextMonthly(anchor: LocalDateTime, after: LocalDateTime, monthsPerStep: Int): LocalDateTime {
        val step = monthsPerStep * interval
        val anchorMonth = YearMonth.from(anchor)
        var n = if (anchor.isAfter(after)) 0L else maxOf(0L, ChronoUnit.MONTHS.between(anchorMonth, YearMonth.from(after)) / step)
        while (true) {
            val month = anchorMonth.plusMonths(n * step)
            // The 31st becomes the last day of shorter months, and 29 February the 28th.
            val day = minOf(anchor.dayOfMonth, month.lengthOfMonth())
            val candidate = month.atDay(day).atTime(anchor.toLocalTime())
            if (candidate.isAfter(after)) return candidate
            n++
        }
    }

    companion object {
        private val CODES = mapOf(
            DayOfWeek.MONDAY to "MO", DayOfWeek.TUESDAY to "TU", DayOfWeek.WEDNESDAY to "WE", DayOfWeek.THURSDAY to "TH",
            DayOfWeek.FRIDAY to "FR", DayOfWeek.SATURDAY to "SA", DayOfWeek.SUNDAY to "SU",
        )
        val WEEKDAYS = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

        /** Parses the subset written by [format]. Anything else is rejected rather than guessed. */
        fun parse(text: String): RecurrenceRule {
            val parts = text.split(';').filter { it.isNotBlank() }.associate {
                val (k, v) = it.split('=', limit = 2).also { kv -> require(kv.size == 2) { "Bad rule part" } }
                k.trim().uppercase() to v.trim().uppercase()
            }
            require(parts.keys.all { it in setOf("FREQ", "INTERVAL", "BYDAY") }) { "Unsupported rule" }
            val frequency = Frequency.valueOf(parts["FREQ"] ?: error("Missing FREQ"))
            val interval = parts["INTERVAL"]?.toInt() ?: 1
            val days = parts["BYDAY"]?.split(',')?.map { code ->
                CODES.entries.firstOrNull { it.value == code }?.key ?: throw IllegalArgumentException("Unknown day")
            }?.toSet().orEmpty()
            return RecurrenceRule(frequency, interval, days)
        }
    }
}

/** A local date-time in a stored zone. Gaps from daylight saving move forward, never fail. */
fun LocalDateTime.toEpochMillis(zone: String): Long = ZonedDateTime.of(this, ZoneId.of(zone)).toInstant().toEpochMilli()
