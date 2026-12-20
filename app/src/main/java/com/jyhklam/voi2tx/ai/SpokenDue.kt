package com.jyhklam.voi2tx.ai

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Turns a due date as it was said in a meeting ("Friday", "明天", "15 Jan") into a date, counted
 * from the meeting's date. Anything vague ("next week", "soon") gives null and stays as words.
 */
object SpokenDue {
    private val weekdays = mapOf(
        "monday" to DayOfWeek.MONDAY, "mon" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY, "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY, "wed" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY, "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY, "thurs" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY, "fri" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY, "sat" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY, "sun" to DayOfWeek.SUNDAY,
    )
    private val chineseDays = mapOf(
        '一' to DayOfWeek.MONDAY, '二' to DayOfWeek.TUESDAY, '三' to DayOfWeek.WEDNESDAY, '四' to DayOfWeek.THURSDAY,
        '五' to DayOfWeek.FRIDAY, '六' to DayOfWeek.SATURDAY, '日' to DayOfWeek.SUNDAY, '天' to DayOfWeek.SUNDAY,
    )
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    fun parse(said: String, meetingDate: LocalDate): LocalDate? {
        var s = said.trim().lowercase(Locale.ROOT).trimEnd('.', '!', '?', '。')
        if (s.isEmpty()) return null
        listOf("by ", "on ", "before ", "due ").forEach { p -> if (s.startsWith(p)) s = s.removePrefix(p).trim() }

        when (s) {
            "today", "今天", "今日" -> return meetingDate
            "tomorrow", "明天", "明日" -> return meetingDate.plusDays(1)
            "the day after tomorrow", "day after tomorrow", "后天" -> return meetingDate.plusDays(2)
        }

        // English weekdays: "friday", "this friday", "next friday".
        Regex("^(this |next )?([a-z]+)$").find(s)?.let { m ->
            weekdays[m.groupValues[2]]?.let { day -> return weekday(meetingDate, day, next = m.groupValues[1] == "next ") }
        }
        // Chinese weekdays: 周五, 星期五, 礼拜天, 下周五, 这周五, 本周五.
        Regex("^(下|这|本)?(?:个)?(周|星期|礼拜)([一二三四五六日天])$").find(s)?.let { m ->
            return weekday(meetingDate, chineseDays.getValue(m.groupValues[3][0]), next = m.groupValues[1] == "下")
        }

        Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$").find(s)?.let { m ->
            return date(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }
        Regex("^(\\d{1,2})月(\\d{1,2})[日号]$").find(s)?.let { m -> return dayMonth(meetingDate, m.groupValues[2].toInt(), m.groupValues[1].toInt()) }
        Regex("^(\\d{1,2})/(\\d{1,2})$").find(s)?.let { m -> return dayMonth(meetingDate, m.groupValues[1].toInt(), m.groupValues[2].toInt()) }
        Regex("^(\\d{1,2})(?:st|nd|rd|th)? (?:of )?([a-z]+)$").find(s)?.let { m ->
            month(m.groupValues[2])?.let { return dayMonth(meetingDate, m.groupValues[1].toInt(), it) }
        }
        Regex("^([a-z]+) (\\d{1,2})(?:st|nd|rd|th)?$").find(s)?.let { m ->
            month(m.groupValues[1])?.let { return dayMonth(meetingDate, m.groupValues[2].toInt(), it) }
        }
        return null
    }

    /** The first such day after the meeting; "next" adds a week. */
    private fun weekday(from: LocalDate, day: DayOfWeek, next: Boolean): LocalDate {
        val first = from.with(TemporalAdjusters.next(day))
        return if (next) first.plusWeeks(1) else first
    }

    private fun month(name: String): Int? = if (name.length < 3) null else months.indexOfFirst { name.startsWith(it) && it.startsWith(name.take(3)) }.takeIf { it >= 0 }?.plus(1)

    /** That day this year, or next year if it has already passed by the meeting date. */
    private fun dayMonth(from: LocalDate, day: Int, month: Int): LocalDate? {
        val d = date(from.year, month, day) ?: return null
        return if (d.isBefore(from)) date(from.year + 1, month, day) else d
    }

    private fun date(y: Int, m: Int, d: Int): LocalDate? = try {
        LocalDate.of(y, m, d)
    } catch (_: DateTimeException) {
        null
    }
}
