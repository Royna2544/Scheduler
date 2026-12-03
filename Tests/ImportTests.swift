import XCTest
import CoreGraphics
@testable import Scheduler

final class ImportTests: XCTestCase {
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
