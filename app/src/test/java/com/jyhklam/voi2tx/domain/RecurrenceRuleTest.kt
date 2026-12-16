package com.jyhklam.voi2tx.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

class RecurrenceRuleTest {
    private fun t(s: String) = LocalDateTime.parse(s)

    @Test
    fun dailyStepsFromAnchorWithoutDrift() {
        val rule = RecurrenceRule(RecurrenceRule.Frequency.DAILY)
        val anchor = t("2026-12-01T09:00")
        assertEquals(t("2026-12-01T09:00"), rule.next(anchor, t("2026-11-30T23:00")))
        assertEquals(t("2026-12-02T09:00"), rule.next(anchor, t("2026-12-01T09:00")))
        assertEquals(t("2026-12-17T09:00"), rule.next(anchor, t("2026-12-16T10:30")))
    }

    @Test
    fun everyThirdDay() {
        val rule = RecurrenceRule(RecurrenceRule.Frequency.DAILY, interval = 3)
        assertEquals(t("2026-12-07T08:00"), rule.next(t("2026-12-01T08:00"), t("2026-12-05T00:00")))
    }

    @Test
    fun weekdaysSkipTheWeekend() {
        val rule = RecurrenceRule(RecurrenceRule.Frequency.WEEKLY, byDays = RecurrenceRule.WEEKDAYS)
        // 2026-12-18 is a Friday.
        assertEquals(t("2026-12-21T07:30"), rule.next(t("2026-12-01T07:30"), t("2026-12-18T08:00")))
    }

    @Test
    fun everyOtherWeekOnTuesdayAndThursday() {
        val rule = RecurrenceRule(RecurrenceRule.Frequency.WEEKLY, interval = 2, byDays = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY))
        val anchor = t("2026-12-01T18:00") // Tuesday
        assertEquals(t("2026-12-03T18:00"), rule.next(anchor, t("2026-12-01T18:00")))
        assertEquals(t("2026-12-15T18:00"), rule.next(anchor, t("2026-12-03T18:00")))
    }

    @Test
    fun monthlyOnThe31stClampsToShortMonthsAndComesBack() {
        val rule = RecurrenceRule(RecurrenceRule.Frequency.MONTHLY)
        val anchor = t("2027-01-31T10:00")
        assertEquals(t("2027-02-28T10:00"), rule.next(anchor, t("2027-01-31T10:00")))
        assertEquals(t("2027-03-31T10:00"), rule.next(anchor, t("2027-02-28T10:00")))
    }

    @Test
    fun yearlyOnLeapDay() {
        val rule = RecurrenceRule(RecurrenceRule.Frequency.YEARLY)
        assertEquals(t("2029-02-28T12:00"), rule.next(t("2028-02-29T12:00"), t("2028-03-01T00:00")))
    }

    @Test
    fun endDateStopsTheSeries() {
        val rule = RecurrenceRule(RecurrenceRule.Frequency.DAILY)
        assertNull(rule.next(t("2026-12-01T09:00"), t("2026-12-05T10:00"), end = LocalDate.parse("2026-12-05")))
    }

    @Test
    fun formatAndParseRoundTrip() {
        val rule = RecurrenceRule(RecurrenceRule.Frequency.WEEKLY, interval = 2, byDays = setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY))
        assertEquals("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,FR", rule.format())
        assertEquals(rule, RecurrenceRule.parse(rule.format()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun unsupportedRulesAreRejected() {
        RecurrenceRule.parse("FREQ=DAILY;BYHOUR=9")
    }

    @Test
    fun daylightSavingGapMovesForward() {
        // 2027-03-14 02:30 does not exist in New York; it becomes 03:30 EDT.
        val millis = t("2027-03-14T02:30").toEpochMillis("America/New_York")
        assertEquals(t("2027-03-14T03:30").toEpochMillis("America/New_York"), millis)
    }
}
