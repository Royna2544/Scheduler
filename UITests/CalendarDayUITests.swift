import XCTest

final class CalendarDayUITests: XCTestCase {
    @MainActor
    func testTapOpensShiftAndHoldEditsAllRolesForOnlyThatDay() throws {
        continueAfterFailure = false
        let app = XCUIApplication()
        let calendar = Calendar(identifier: .gregorian)
        let now = Date()
        // Before the morning shift, Home initially displays the preceding night's date.
        let time = calendar.dateComponents([.hour, .minute], from: now)
        let beforeDay = (time.hour ?? 0) * 60 + (time.minute ?? 0) < 510
        let initial = beforeDay ? try XCTUnwrap(calendar.date(byAdding: .day, value: -1, to: now)) : now
        let parts = calendar.dateComponents([.year, .month], from: initial)
        let year = try XCTUnwrap(parts.year)
        let month = try XCTUnwrap(parts.month)
        let count = try XCTUnwrap(calendar.range(of: .day, in: .month, for: initial)).count
        let key = String(format: "%04d-%02d", year, month)
        let data: [String: Any] = ["year": year, "month": month, "people": [
            ["name": "StaffA", "role": "staff", "marks": Array(repeating: "○", count: count)],
            ["name": "사복B", "role": "service", "marks": Array(repeating: "비", count: count)]
        ]]
        app.launchEnvironment["SCHEDULER_UI_TEST_SESSION"] = UUID().uuidString
        app.launchEnvironment["SCHEDULER_UI_TEST_ROSTER"] = String(decoding: try JSONSerialization.data(withJSONObject: data), as: UTF8.self)
        app.launch()
        app.buttons["설정"].tap()
        let ownName = app.textFields["내 이름"]
        XCTAssertTrue(ownName.waitForExistence(timeout: 5))
        ownName.tap()
        ownName.typeText("StaffA")
        XCTAssertEqual(ownName.value as? String, "StaffA")
        let settings = app.navigationBars["설정"]
        settings.buttons["저장"].tap()
        let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: settings)
        XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 5), .completed)
        let calendarTab = app.tabBars.buttons["달력"]
        XCTAssertTrue(calendarTab.waitForExistence(timeout: 5))
        calendarTab.tap()

        let cell = app.buttons["calendar-day-\(key)-15"]
        XCTAssertTrue(cell.waitForExistence(timeout: 5))
        XCTAssertTrue(cell.label.contains("주간"))
        cell.tap()
        XCTAssertTrue(app.tabBars.buttons["근무"].isSelected)
        calendarTab.tap()
        XCTAssertTrue(cell.waitForExistence(timeout: 5))
        cell.press(forDuration: 0.85)
        let staffMark = app.textFields["StaffA 근무"]
        let serviceMark = app.textFields["사복B 근무"]
        XCTAssertTrue(staffMark.waitForExistence(timeout: 5))
        XCTAssertTrue(serviceMark.exists)
        app.buttons["StaffA 근무 선택"].tap()
        app.buttons["duty-option-야간"].tap()
        app.buttons["사복B 근무 선택"].tap()
        app.buttons["duty-option-출장"].tap()
        app.buttons["닫기"].tap()
        let prompt = app.alerts["저장할까요?"]
        XCTAssertTrue(prompt.waitForExistence(timeout: 5))
        prompt.buttons["계속 편집"].tap()
        XCTAssertEqual(staffMark.value as? String, "야간")
        XCTAssertEqual(serviceMark.value as? String, "출장")
        app.navigationBars.buttons["저장"].tap()
        XCTAssertTrue(cell.waitForExistence(timeout: 5))
        XCTAssertTrue(calendarTab.isSelected)
        XCTAssertTrue(cell.label.contains("야간"))
        XCTAssertTrue(app.buttons["calendar-day-\(key)-14"].label.contains("주간"))

        app.terminate()
        app.launchEnvironment.removeValue(forKey: "SCHEDULER_UI_TEST_ROSTER")
        app.launch()
        calendarTab.tap()
        XCTAssertTrue(cell.waitForExistence(timeout: 5))
        cell.press(forDuration: 0.85)
        XCTAssertTrue(serviceMark.waitForExistence(timeout: 5))
        XCTAssertEqual(staffMark.value as? String, "야간")
        XCTAssertEqual(serviceMark.value as? String, "출장")
    }
}
