import XCTest
import CoreGraphics
@testable import Scheduler

final class ImportTests: XCTestCase {
    func testHeaderWarningsLocateUnexpectedBlankAndNonNumericCells() {
        XCTAssertTrue(ImportRecognizer.dateHeaderIssues(["1", "2", "3", "4"]).isEmpty)
        let issues = ImportRecognizer.dateHeaderIssues(["1", "12", "", "A"])
        XCTAssertEqual(Set(issues.keys), [2, 3, 4])
        XCTAssertEqual(issues[2], ["상단 날짜 번호 행 · 2열(예상 2일): ‘12’"])
        XCTAssertEqual(issues[3], ["상단 날짜 번호 행 · 3열(예상 3일): 글자 없음"])
        XCTAssertEqual(issues[4], ["상단 날짜 번호 행 · 4열(예상 4일): ‘A’"])
    }

    func testDayIssuesStayWithTheirSourceCellAndUpdateAfterEdits() {
        var marks = Array(repeating: "휴", count: 31)
        marks[0] = "?"
        marks[10] = "?"
        var draft = ImportDraft(year: 2026, month: 12,
            people: [Person(name: "직원 A", role: .staff, marks: marks)], observedWeekdays: [1: "금"],
            printedLastDay: 31, notes: ["연도 원문 재확인"],
            counts: [ImportCount(day: 11, role: .staff, mark: "★", value: 1)],
            unreadMarks: ["직원 A": [1: "11", 11: "1"]], photoNotesByDay: [
                11: ["날짜 11열에서 ‘1’ 판독", "상단 요일 행 판독 없음", "하단 집계 숫자 미확인"]
            ])
        let before = draft.validation
        XCTAssertEqual(before.common, ["연도 원문 재확인"])
        XCTAssertEqual(before.byDay[1]?.count, 2)
        XCTAssertEqual(before.byDay[11]?.count, 5)
        XCTAssertNil(before.byDay[2])
        draft.people[0].marks[10] = "★"
        XCTAssertEqual(draft.validation.byDay[11], draft.photoNotesByDay[11])
        XCTAssertEqual(draft.validation.byDay[1], before.byDay[1])
        draft.month = 5 // May 1, 2026 is Friday; the weekday finding resolves.
        XCTAssertEqual(draft.validation.byDay[1]?.count, 1)
    }

    func testSwitchingToShorterMonthKeepsPrintedExtraColumnsInCommon() {
        var draft = ImportDraft(year: 2024, month: 2, people: [], observedWeekdays: [:], printedLastDay: 29,
            notes: [], photoNotesByDay: [29: ["사진 29열 숫자 판독 없음"]])
        XCTAssertEqual(draft.validation.byDay[29], ["사진 29열 숫자 판독 없음"])
        draft.year = 2025
        XCTAssertTrue(draft.validation.common.contains("사진 29열 숫자 판독 없음"))
        XCTAssertNil(draft.validation.byDay[29])
        draft.year = 2024
        XCTAssertTrue(draft.validation.common.isEmpty)
        XCTAssertEqual(draft.validation.byDay[29]?.count, 1)
    }

    func testReviewLocatesMarksAndComparesBothWeekdayAndStaffCount() {
        var marks = Array(repeating: "휴", count: 31)
        marks[1] = "?"
        var draft = ImportDraft(year: 2026, month: 12,
            people: [Person(name: "직원 A", role: .staff, marks: marks)], observedWeekdays: [1: "금"],
            printedLastDay: 31, notes: [], counts: [ImportCount(day: 2, role: .staff, mark: "○", value: 1)],
            unreadMarks: ["직원 A": [2: "$"]])
        XCTAssertTrue(draft.warnings.contains { $0.contains("1행 직원 A") && $0.contains("2일 ‘$’") })
        XCTAssertTrue(draft.warnings.contains { $0.contains("1일 사진 ‘금’, 달력 ‘화’") })
        XCTAssertTrue(draft.warnings.contains { $0.contains("2일 열") && $0.contains("직원 주간 · 집계표 1명, 근무자 표 0명") })
        draft.people[0].marks[1] = "○"
        XCTAssertFalse(draft.warnings.contains { $0.contains("미확인 근무") || $0.contains("집계표") })
    }

    func testGridFailureReportsStageWithoutInventingCellCoordinates() throws {
        let context = try XCTUnwrap(CGContext(data: nil, width: 400, height: 200, bitsPerComponent: 8,
            bytesPerRow: 0, space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue))
        context.setFillColor(gray: 1, alpha: 1)
        context.fill(CGRect(x: 0, y: 0, width: 400, height: 200))
        var evidence = ImportGrid.Evidence()
        XCTAssertNil(ImportGrid.detect(try XCTUnwrap(context.makeImage()), evidence: &evidence))
        XCTAssertTrue(evidence.description.contains("가로 경계선 0개"))
    }

    func testCalendarChecksRecomputeAfterChangingTheYear() {
        var draft = ImportDraft(year: 2024, month: 2,
                                people: [Person(name: "직원 A", role: .staff, marks: Array(repeating: "○", count: 29))],
                                observedWeekdays: [1: "목", 29: "목"], printedLastDay: 29, notes: [])
        XCTAssertTrue(draft.warnings.isEmpty)
        draft.year = 2025
        XCTAssertTrue(draft.warnings.contains { $0.contains("28일") })
        XCTAssertTrue(draft.warnings.contains { $0.contains("요일") })
    }

    func testSpecialLabelsAndUnknownInput() {
        XCTAssertEqual(ImportRecognizer.normalizedMark("보 상"), "보상")
        XCTAssertEqual(ImportRecognizer.normalizedMark("특휴"), "특휴")
        XCTAssertEqual(ImportRecognizer.normalizedMark("○"), "○")
        XCTAssertEqual(ImportRecognizer.normalizedMark("★"), "★")
        XCTAssertEqual(ImportRecognizer.normalizedMark("!?"), "?")
    }

    func testGridAndPrintedSymbolsInTheirOriginalCells() throws {
        let w = 820, h = 185
        let ctx = try XCTUnwrap(CGContext(data: nil, width: w, height: h, bitsPerComponent: 8,
                                          bytesPerRow: 0, space: CGColorSpaceCreateDeviceGray(),
                                          bitmapInfo: CGImageAlphaInfo.none.rawValue))
        ctx.setFillColor(gray: 1, alpha: 1)
        ctx.fill(CGRect(x: 0, y: 0, width: w, height: h))
        ctx.setFillColor(gray: 0, alpha: 1)
        func fill(_ x: Int, _ top: Int, _ width: Int, _ height: Int) {
            ctx.fill(CGRect(x: x, y: h - top - height, width: width, height: height))
        }
        let left = 8, divider = 45, start = 113, step = 20, end = start + 31 * step
        for y in [40, 60, 80, 100, 120, 140] { fill(left, y, end - left + 1, 1) }
        for x in [left, divider] + (0...31).map({ start + $0 * step }) { fill(x, 40, 1, 101) }
        func stamp(_ x: Int, _ y: Int, _ width: Int, _ height: Int, _ base64: String) throws {
            let bytes = Array(try XCTUnwrap(Data(base64Encoded: base64)))
            for i in 0..<(width * height) where bytes[i / 8] & (1 << (7 - i % 8)) != 0 {
                fill(x + i % width, y + i / width, 1, 1)
            }
        }
        try stamp(start + 4, 84, 12, 12, "DwMMQCQDABgBgBABQDQCMMDw")
        try stamp(start + step + 4, 85, 12, 10, "AgBgBg//P8D4H4H4EIAE")
        let grid = try XCTUnwrap(ImportGrid.detect(try XCTUnwrap(ctx.makeImage())))
        XCTAssertEqual(grid.days, 31)
        XCTAssertEqual(grid.rowCount, 3)
        XCTAssertEqual(grid.raster.glyph(grid.cell(0, 1))?.best(in: ImportFont.marks), "○")
        XCTAssertEqual(grid.raster.glyph(grid.cell(0, 2))?.best(in: ImportFont.marks), "★")
        XCTAssertNil(grid.raster.glyph(grid.cell(1, 1)))
    }
}
