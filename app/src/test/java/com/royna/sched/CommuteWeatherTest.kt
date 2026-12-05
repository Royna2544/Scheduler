package com.royna.sched

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommuteWeatherTest {
    private val prefs = Prefs(myName = "김민준", dayStart = LocalTime.of(8, 0), nightStart = LocalTime.of(18, 15))
    private fun roster(month: String, vararg shifts: Pair<Int, String>): Pair<YearMonth, Roster> {
        val ym = YearMonth.parse(month)
        val marks = shifts.toMap()
        return ym to Roster(ym, listOf(Person(prefs.myName, Role.STAFF, (1..ym.lengthOfMonth()).map { marks[it] ?: "비" })))
    }
    private fun time(value: String) = LocalDateTime.parse(value)

    @Test fun beforeNightShiftUsesItsStartAndNextMorningEnd() {
        val data = mapOf(roster("2026-12", 31 to "★"))
        assertEquals(listOf(Commute("다음 출근", time("2026-12-31T18:15")), Commute("퇴근", time("2027-01-01T08:00"))),
            commuteTimes(data, prefs, time("2026-12-31T12:00")))
    }

    @Test fun activeNightEndsTodayAndUsesNextActualAssignmentForDeparture() {
        val data = mapOf(roster("2026-12", 31 to "★"), roster("2027-01", 1 to "보상", 3 to "○"))
        assertEquals(listOf(Commute("퇴근", time("2027-01-01T08:00")), Commute("다음 출근", time("2027-01-03T08:00"))),
            commuteTimes(data, prefs, time("2027-01-01T02:00")))
        assertEquals(listOf(Commute("다음 출근", time("2027-01-03T08:00")), Commute("퇴근", time("2027-01-03T18:15"))),
            commuteTimes(data, prefs, time("2027-01-01T08:00")))
    }

    @Test fun missingRosterAndUnknownDutyDoNotInventAnUpcomingStart() {
        val data = mapOf(roster("2026-12", 30 to "○", 31 to "?"))
        assertEquals(listOf(Commute("퇴근", time("2026-12-30T18:15"))), commuteTimes(data, prefs, time("2026-12-30T10:00")))
        assertTrue(commuteTimes(data, prefs.copy(myName = ""), time("2026-12-30T10:00")).isEmpty())
        assertTrue(commuteTimes(emptyMap(), prefs, time("2026-12-30T10:00")).isEmpty())
    }

    @Test fun samplesHourEndingAtOrAfterCommuteIncludingMidnight() {
        val seoul = ZoneId.of("Asia/Seoul")
        fun utc(value: String) = time(value).atZone(seoul).toInstant()
        assertEquals(utc("2026-12-05T09:00"), forecastHour(utc("2026-12-05T08:30")))
        assertEquals(utc("2026-12-05T08:00"), forecastHour(utc("2026-12-05T08:00")))
        assertEquals(utc("2027-01-01T00:00"), forecastHour(utc("2026-12-31T23:30")))
        assertEquals("내일 8시", commuteTimeLabel(time("2027-01-01T08:00"), time("2026-12-31T12:00").toLocalDate()))
    }

    @Test fun preservesReportedZeroAndHandlesMissingWeatherFields() {
        assertEquals("맑음  6°C  ☂️ 0%", WeatherHour(0, 5.6, 0).summary())
        assertEquals("비  -1°C  강수확률 미제공", WeatherHour(63, -1.1, null).summary())
        assertEquals("예보 미제공", WeatherHour(null, null, null).summary())
    }

    @Test fun forecastWindowAndOfflineCacheHaveExplicitEndTimes() {
        val fetched = Instant.parse("2026-12-05T03:00:00Z")
        val forecast = HourlyForecast(fetched, emptyMap())
        assertTrue(forecast.usable(fetched, forecastFreshness))
        assertFalse(forecast.usable(fetched.plus(Duration.ofHours(1)), forecastFreshness))
        assertTrue(forecast.usable(fetched.plus(Duration.ofHours(23)), forecastMaxAge))
        assertFalse(forecast.usable(fetched.plus(Duration.ofHours(24)), forecastMaxAge))
        assertTrue(inForecastWindow(Instant.parse("2026-12-20T23:00:00Z"), fetched))
        assertFalse(inForecastWindow(Instant.parse("2026-12-21T00:00:00Z"), fetched))
    }
}
