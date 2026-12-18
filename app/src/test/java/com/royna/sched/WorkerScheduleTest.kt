package com.royna.sched

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkerScheduleTest {
    private val december = YearMonth.of(2026, 12)
    private val january = december.plusMonths(1)
    private val prefs = Prefs(myName = "나", titles = mapOf("김민수" to "Min 팀장", "김지은" to "숨김"))

    private fun worker(name: String, vararg duties: Pair<Int, String>, role: Role = Role.STAFF): Person {
        val marks = MutableList(31) { "휴" }
        duties.forEach { (day, mark) -> marks[day - 1] = mark }
        return Person(name, role, marks)
    }

    @Test fun searchesNamesAndVisibleAliasesAndKeepsRosterOrder() {
        val first = worker("김민수")
        val second = worker("김지은", role = Role.SERVICE)
        val roster = Roster(december, listOf(first, second, worker("나")))
        assertEquals(listOf(first, second), roster.matchingWorkers("  ", prefs))
        assertEquals(listOf(first, second), roster.matchingWorkers("김", prefs))
        assertEquals(listOf(first), roster.matchingWorkers(" 민 수 ", prefs))
        assertEquals(listOf(first), roster.matchingWorkers("mIN팀", prefs))
        assertEquals("Min 팀장 (김민수)", first.displayName(prefs))
        assertTrue(roster.matchingWorkers("숨김", prefs).isEmpty())
    }

    @Test fun hidesMyOriginalNameAndAliasFromSuggestionsSearchAndSavedSelections() {
        val me = worker("김민수")
        val coworker = worker("김민수현")
        val roster = Roster(december, listOf(me, coworker))
        val profile = prefs.copy(myName = me.name)
        assertEquals(listOf(coworker), roster.matchingWorkers("", profile))
        assertEquals(listOf(coworker), roster.matchingWorkers("김민수", profile))
        assertTrue(roster.matchingWorkers("Min 팀장", profile).isEmpty())
        assertTrue(roster.matchingWorkers("김민수", profile, chosenName = me.name).isEmpty())
        assertTrue(Roster(december, listOf(me)).matchingWorkers("", profile).isEmpty())
        assertEquals(roster.people, roster.matchingWorkers("", Prefs()))
    }

    @Test fun opensAtFirstCoworkerTodayOnlyForTheCurrentYearAndMonth() {
        val today = december.atDay(18)
        assertEquals(17, december.workerStartIndex(today, 1))
        assertEquals(51, december.workerStartIndex(today, 3))
        assertEquals(0, december.minusYears(1).workerStartIndex(today, 3))
        assertEquals(0, january.workerStartIndex(today, 3))
        assertEquals(0, december.workerStartIndex(december.atDay(1), 2))
        val leapMonth = YearMonth.of(2028, 2)
        assertEquals(56, leapMonth.workerStartIndex(leapMonth.atEndOfMonth(), 2))
    }

    @Test fun reportsCoworkersAndBothDirectionsOfHandover() {
        val me = worker("나", 1 to "○", 2 to "★", 3 to "★", 4 to "○", 5 to "○")
        val other = worker("김민수", 1 to "○", 2 to "○", 3 to "○", 4 to "★", 5 to "주간")
        val rosters = mapOf(december to Roster(december, listOf(me, other)))
        fun relations(day: Int) = rosters.workerRelations(december.atDay(day), other, prefs)
        assertEquals(listOf("함께 근무"), relations(1))
        assertEquals(listOf("내 야간과 교대"), relations(2))
        assertEquals(listOf("전날 내 야간 후 교대", "내 야간과 교대"), relations(3))
        assertEquals(listOf("내 주간 후 교대", "다음 날 내 주간과 교대"), relations(4))
        assertEquals(listOf("함께 근무"), relations(5))
    }

    @Test fun checksAdjacentShiftsAcrossTheYearBoundaryButNeverSkipsAnUnknownMonth() {
        val other = worker("김민수", 31 to "★", 1 to "○")
        val yearEnd = december to Roster(december, listOf(worker("나", 31 to "★"), other))
        val newYear = january to Roster(january, listOf(worker("나", 1 to "○"), other))
        val rosters = mapOf(yearEnd, newYear)
        assertEquals(listOf("함께 근무", "다음 날 내 주간과 교대"),
            rosters.workerRelations(december.atEndOfMonth(), other, prefs))
        assertEquals(listOf("함께 근무", "전날 내 야간 후 교대"),
            rosters.workerRelations(january.atDay(1), other, prefs))
        assertEquals(listOf("함께 근무"), mapOf(yearEnd).workerRelations(december.atEndOfMonth(), other, prefs))
    }

    @Test fun omitsRelationsForSelfLeaveUnknownMarksAndMissingProfile() {
        val me = worker("나", 1 to "★", 2 to "○", 3 to "연차")
        val other = worker("김민수", 1 to "○", 3 to "★")
        val rosters = mapOf(december to Roster(december, listOf(me, other)))
        val date = LocalDate.of(2026, 12, 1)
        assertTrue(rosters.workerRelations(date, me, prefs).isEmpty())
        assertTrue(rosters.workerRelations(date, other, Prefs()).isEmpty())
        assertTrue(rosters.workerRelations(date, other, Prefs(myName = "없음")).isEmpty())
        assertTrue(rosters.workerRelations(december.atDay(3), other, prefs).isEmpty())
        for (mark in listOf("비", "휴", "연차", "출장", "?", "")) {
            assertTrue(rosters.workerRelations(date, worker("김민수", 1 to mark), prefs).isEmpty())
        }
    }
}
