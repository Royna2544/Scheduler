package com.royna.sched

import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrDiagnosticsTest {
    private val month = YearMonth.of(2026, 12)
    private val unknownDay = List(31) { if (it == 9) "?" else "비" }

    @Test fun unresolvedCellUsesOriginalCoordinatesAfterRowDeletionAndNameEdit() {
        val roster = Roster(month, listOf(Person("새 이름", Role.SERVICE, unknownDay)))
        val evidence = mapOf((2 to 10) to "글자 모양 미검출")
        val finding = validateOcrRoster(roster, listOf(2), emptyMap(), emptyList(), 31, evidence).single()
        assertEquals("원본 명단 3행 · 사복 새 이름 · 10일 근무 칸 · 글자 모양 미검출", finding.text)
        assertEquals(0, finding.editRow)
        assertEquals(10, finding.day)
        val fixed = roster.copy(people = roster.people.map { it.copy(marks = List(31) { "비" }) })
        assertTrue(validateOcrRoster(fixed, listOf(2), emptyMap(), emptyList(), 31, evidence).isEmpty())
    }

    @Test fun addedRowNeverInheritsPhotoEvidenceAtTheSameIndex() {
        val roster = Roster(month, listOf(Person("추가", Role.STAFF, unknownDay)))
        val note = validateOcrRoster(roster, listOf(null), emptyMap(), emptyList(), 31,
            mapOf((0 to 10) to "원본에만 있는 값")).single().text
        assertTrue(note.contains("검토에서 추가한 행"))
        assertTrue(!note.contains("원본에만 있는 값"))
    }

    @Test fun calendarAndHeadcountsShowThePrintedAndCalculatedValues() {
        val roster = Roster(month, listOf(Person("김선우", Role.SERVICE, List(31) { "비" })))
        val findings = validateOcrRoster(roster, null, mapOf(7 to 2),
            listOf(DailyCount(10, Role.SERVICE, "★", 1)), 30, emptyMap()).map { it.text }
        assertEquals(3, findings.size)
        assertTrue(findings[0].contains("30일") && findings[0].contains("31일"))
        assertTrue(findings[1].contains("7일") && findings[1].contains("‘화’") && findings[1].contains("‘월’"))
        assertTrue(findings[2].contains("10일") && findings[2].contains("야간 사복 명단 0명 / 집계 칸 판독 1명"))
    }

    @Test fun daysWithSimilarNumbersKeepSeparateCellsAndRecheckBeforeSaving() {
        val days = setOf(1, 11, 21)
        val person = Person("가람", Role.STAFF, List(31) { if (it + 1 in days) "?" else "휴" })
        val roster = Roster(month, listOf(person))
        val headcounts = listOf(DailyCount(11, Role.STAFF, "○", 1))
        fun findings(draft: Roster) = validateOcrRoster(draft, listOf(2), emptyMap(), headcounts, 31,
            days.associate { (2 to it) to "글자 모양 미검출" }).groupBy { it.day }
        val before = findings(roster)
        assertEquals(setOf(1, 11, 21), before.keys)
        assertEquals(1, before.getValue(1).size)
        assertEquals(2, before.getValue(11).size)
        assertEquals(1, before.getValue(21).size)
        assertEquals(PhotoRef(PhotoField.COUNT, 11, role = Role.STAFF, mark = "○"),
            before.getValue(11).single { it.editRow == null }.source)
        val changed = person.copy(marks = person.marks.toMutableList().apply { this[10] = "○" })
        val after = findings(roster.copy(people = listOf(changed)))
        assertTrue(after[11].isNullOrEmpty())
        assertEquals(1, after.getValue(1).size)
        assertEquals(1, after.getValue(21).size)
    }

    @Test fun photoHeadersAndUnreadCountsFollowTheEditedCalendarAndRoster() {
        val person = Person("가람", Role.STAFF, List(31) { "휴" })
        val original = Roster(month, listOf(person))
        val notes = listOf(
            PhotoIssue("글자 없음", PhotoRef(PhotoField.DATE, 7)),
            PhotoIssue("글자 없음", PhotoRef(PhotoField.WEEKDAY, 7)),
            PhotoIssue("글자 없음", PhotoRef(PhotoField.COUNT, 17, role = Role.SERVICE, mark = "○")),
            PhotoIssue("연도 확인", PhotoRef(PhotoField.YEAR)),
            PhotoIssue("성명 확인", PhotoRef(PhotoField.NAME, sourceRow = 0)))
        val initial = photoFindings(notes, original, original, listOf(0), false).groupBy { it.day }
        assertEquals(2, initial.getValue(7).size)
        assertEquals(2, initial.getValue(null).size)
        assertTrue(initial.getValue(7).any { it.text.contains("‘월’") })
        assertTrue(initial.getValue(17).single().text.contains("0명"))
        val edited = Roster(YearMonth.of(2027, 12), listOf(person.copy(name = "나래", role = Role.SERVICE,
            marks = List(31) { "○" })))
        val corrected = photoFindings(notes, edited, original, listOf(0), true).groupBy { it.day }
        assertTrue(corrected[null].isNullOrEmpty())
        assertTrue(corrected.getValue(7).any { it.text.contains("‘화’") })
        assertTrue(corrected.getValue(17).single().text.contains("1명"))
        assertTrue(corrected[1].isNullOrEmpty())
    }
}
