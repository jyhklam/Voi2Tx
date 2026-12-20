package com.jyhklam.voi2tx.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class SpokenDueTest {
    // A Monday.
    private val meeting = LocalDate.of(2026, 12, 21)
    private fun d(s: String) = SpokenDue.parse(s, meeting)

    @Test fun tomorrow() = assertEquals(LocalDate.of(2026, 12, 22), d("tomorrow"))
    @Test fun tomorrowInChinese() = assertEquals(LocalDate.of(2026, 12, 22), d("明天"))
    @Test fun todayAndDayAfter() {
        assertEquals(meeting, d("Today"))
        assertEquals(LocalDate.of(2026, 12, 23), d("后天"))
        assertEquals(LocalDate.of(2026, 12, 23), d("the day after tomorrow"))
    }
    @Test fun aWeekdayIsTheNextOne() {
        assertEquals(LocalDate.of(2026, 12, 25), d("Friday"))
        assertEquals(LocalDate.of(2026, 12, 25), d("by Fri"))
        assertEquals(LocalDate.of(2026, 12, 28), d("on Monday"))
    }
    @Test fun nextWeekday() = assertEquals(LocalDate.of(2027, 1, 1), d("next Friday"))
    @Test fun chineseWeekday() {
        assertEquals(LocalDate.of(2026, 12, 25), d("周五"))
        assertEquals(LocalDate.of(2026, 12, 27), d("星期日"))
        assertEquals(LocalDate.of(2026, 12, 27), d("礼拜天"))
    }
    @Test fun writtenDates() {
        assertEquals(LocalDate.of(2027, 1, 15), d("15 Jan"))
        assertEquals(LocalDate.of(2027, 1, 15), d("Jan 15"))
        assertEquals(LocalDate.of(2027, 1, 15), d("15 January"))
        assertEquals(LocalDate.of(2027, 1, 15), d("1月15日"))
        assertEquals(LocalDate.of(2027, 3, 2), d("2027-03-02"))
        assertEquals(LocalDate.of(2026, 12, 30), d("30/12"))
        assertEquals(LocalDate.of(2027, 1, 15), d("15/1"))
    }
    @Test fun vagueIsNull() {
        assertNull(d("next week"))
        assertNull(d("soon"))
        assertNull(d(""))
        assertNull(d("31 Feb"))
    }
}
