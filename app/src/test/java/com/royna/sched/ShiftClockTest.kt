package com.royna.sched

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class ShiftClockTest {
    private val profile = Prefs(myName = "테스트")

    private fun roster(month: String, vararg marks: Pair<Int, String>): Pair<YearMonth, Roster> {
        val ym = YearMonth.parse(month)
        val assignments = marks.toMap()
        val person = Person(profile.myName, Role.SERVICE, (1..ym.lengthOfMonth()).map { assignments[it] ?: "휴" })
        return ym to Roster(ym, listOf(person))
    }

    @Test fun overnightShiftKeepsItsStartDateAcrossYears() {
        val data = mapOf(roster("2026-12", 31 to "★"), roster("2027-01", 2 to "○"))
        val before = LocalDateTime.parse("2027-01-01T07:45")
        assertEquals(Slot(LocalDate.parse("2026-12-31"), Shift.NIGHT), activeSlot(before, profile))
        assertEquals("퇴근까지 45분", personalStatus(data, profile, before))
        assertEquals("1일 뒤 출근", personalStatus(data, profile, before.plusMinutes(45)))
    }

    @Test fun nightHandoverChangesCountdownAtTheExactMinute() {
        val data = mapOf(roster("2026-12", 3 to "★"))
        val midday = LocalDateTime.parse("2026-12-03T14:00")
        assertEquals("3시간 30분 뒤 출근", personalStatus(data, profile, midday))
        assertEquals("1분 뒤 출근", personalStatus(data, profile, midday.withHour(17).withMinute(29).withSecond(59)))
        assertEquals("퇴근까지 15시간", personalStatus(data, profile, midday.withHour(17).withMinute(30)))
    }

    @Test fun customTimesMoveBothTheStartAndTheEnd() {
        val custom = profile.copy(dayStart = LocalTime.of(7, 15), nightStart = LocalTime.of(18, 45))
        val data = mapOf(roster("2026-12", 3 to "○"))
        val date = LocalDate.parse("2026-12-03")
        assertEquals("15분 뒤 출근", personalStatus(data, custom, date.atTime(7, 0)))
        assertEquals("퇴근까지 1분", personalStatus(data, custom, date.atTime(18, 44)))
        assertEquals(Shift.NIGHT, activeSlot(date.atTime(18, 45), custom).shift)
    }

    @Test fun unknownDayPreventsPredictingPastMissingData() {
        val data = mapOf(roster("2026-12", 3 to "비", 4 to "?", 5 to "○"))
        assertEquals("오늘은 비번", personalStatus(data, profile, LocalDateTime.parse("2026-12-03T12:00")))
    }
}
