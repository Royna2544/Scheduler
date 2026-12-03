package com.royna.sched

import java.time.LocalDateTime
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextShiftDetailTest {
    private val prefs = Prefs(myName = "테스트")

    private fun month(value: String, vararg assignments: Pair<Int, String>): Pair<YearMonth, Roster> {
        val month = YearMonth.parse(value)
        val marks = assignments.toMap()
        val person = Person(prefs.myName, Role.STAFF, (1..month.lengthOfMonth()).map { marks[it] ?: "휴" })
        return month to Roster(month, listOf(person))
    }

    @Test fun showsNextShiftDuringWorkAndOnDaysOff() {
        for (today in listOf("○", "휴", "비")) {
            val data = mapOf(month("2026-12", 3 to today, 5 to "○"))
            assertEquals("다음 근무: 12월 5일 (토) 주간 · 2일 남음",
                nextShiftDetail(data, prefs, LocalDateTime.parse("2026-12-03T14:00")))
        }
    }

    @Test fun suppressesAnyNextShiftThatStartsToday() {
        val data = mapOf(month("2026-12", 2 to "★", 3 to "★", 5 to "○"))
        for (time in listOf("02:00", "14:00")) {
            assertNull(nextShiftDetail(data, prefs, LocalDateTime.parse("2026-12-03T$time")))
        }
    }

    @Test fun countUsesCalendarDaysEvenLessThan24HoursAhead() {
        val data = mapOf(month("2026-12", 4 to "★"))
        assertEquals("다음 근무: 12월 4일 (금) 야간 · 1일 남음",
            nextShiftDetail(data, prefs, LocalDateTime.parse("2026-12-03T23:40")))
    }

    @Test fun countsFromCurrentDateAcrossNewYearAndNightDuty() {
        val data = mapOf(month("2026-12", 31 to "★"), month("2027-01", 2 to "○"))
        assertEquals("다음 근무: 1월 2일 (토) 주간 · 2일 남음",
            nextShiftDetail(data, prefs, LocalDateTime.parse("2026-12-31T20:00")))
        assertEquals("다음 근무: 1월 2일 (토) 주간 · 1일 남음",
            nextShiftDetail(data, prefs, LocalDateTime.parse("2027-01-01T06:00")))
    }

    @Test fun suppressesDetailsWhenAssignmentsOrIdentityAreMissing() {
        val now = LocalDateTime.parse("2026-12-03T12:00")
        val data = mapOf(month("2026-12", 4 to "?", 5 to "★"))
        assertNull(nextShiftDetail(data, prefs, now))
        assertNull(nextShiftDetail(emptyMap(), prefs, now))
        assertNull(nextShiftDetail(data, prefs.copy(myName = "다른 이름"), now))
        assertNull(nextShiftDetail(data, prefs.copy(myName = ""), now))
        val gap = mapOf(month("2026-12"), month("2027-02", 1 to "○"))
        assertNull(nextShiftDetail(gap, prefs, LocalDateTime.parse("2026-12-31T17:30")))
    }
}
