import XCTest

final class ImportDayReviewUITests: XCTestCase {
    @MainActor
    func testDateScrollFiltersIssuesAndCorrectionsUpdateEachDay() throws {
        continueAfterFailure = false
        let app = XCUIApplication()
        let calendar = Calendar(identifier: .gregorian)
        let now = Date()
        let parts = calendar.dateComponents([.year, .month], from: now)
        let year = try XCTUnwrap(parts.year)
        let month = try XCTUnwrap(parts.month)
        let count = try XCTUnwrap(calendar.range(of: .day, in: .month, for: now)).count
        var staff = Array(repeating: "○", count: count)
        var service = Array(repeating: "비", count: count)
        staff[1] = "?"
        service[count - 1] = "?"
        let roster: [String: Any] = ["year": year, "month": month, "people": [
            ["name": "직원A", "role": "staff", "marks": staff],
            ["name": "사복B", "role": "service", "marks": service]
        ]]
        app.launchEnvironment["SCHEDULER_UI_TEST_SESSION"] = UUID().uuidString
        app.launchEnvironment["SCHEDULER_UI_TEST_IMPORT_ROSTER"] = String(decoding: try JSONSerialization.data(withJSONObject: roster), as: UTF8.self)
        app.launch()
        app.buttons["근무표 사진 가져오기"].tap()
        let first = app.buttons["review-day-1"]
        XCTAssertTrue(first.waitForExistence(timeout: 5))
        XCTAssertTrue(first.label.contains("0건"))
        let second = app.buttons["review-day-2"]
        XCTAssertTrue(second.label.contains("1건"))
        app.buttons["다음 날"].tap()
        XCTAssertTrue(app.staticTexts["review-selected-date"].label.contains("2일"))
        let secondIssue = app.descendants(matching: .any).matching(identifier: "review-issue-2-0").firstMatch
        XCTAssertTrue(secondIssue.waitForExistence(timeout: 5))
        XCTAssertTrue(secondIssue.label.contains("직원A"))
        let staffMenu = app.buttons["review-menu-0-2"]
        reveal(staffMenu, in: app, scrollDownPage: true)
        XCTAssertEqual(app.textFields["review-mark-0-2"].value as? String, "미확인")
        staffMenu.tap()
        app.buttons["duty-option-야간"].tap()
        reveal(second, in: app, scrollDownPage: false)
        XCTAssertTrue(second.label.contains("0건"))
        app.buttons["이전 날"].tap()
        XCTAssertTrue(app.staticTexts["review-selected-date"].label.contains("1일"))

        let last = app.buttons["review-day-\(count)"]
        let origin = app.coordinate(withNormalizedOffset: .zero)
        let y = first.frame.midY - app.frame.minY
        let right = origin.withOffset(CGVector(dx: app.frame.width * 0.82, dy: y))
        let left = origin.withOffset(CGVector(dx: app.frame.width * 0.18, dy: y))
        for _ in 0..<10 {
            if last.exists && last.isHittable { break }
            right.press(forDuration: 0.05, thenDragTo: left)
        }
        XCTAssertTrue(last.isHittable)
        XCTAssertTrue(last.label.contains("1건"))
        last.tap()
        let lastIssue = app.descendants(matching: .any).matching(identifier: "review-issue-\(count)-0").firstMatch
        XCTAssertTrue(lastIssue.waitForExistence(timeout: 5))
        XCTAssertTrue(lastIssue.label.contains("사복B"))
        XCTAssertFalse(secondIssue.exists)
        let serviceMenu = app.buttons["review-menu-1-\(count)"]
        reveal(serviceMenu, in: app, scrollDownPage: true)
        XCTAssertEqual(app.textFields["review-mark-1-\(count)"].value as? String, "미확인")
        serviceMenu.tap()
        app.buttons["duty-option-출장"].tap()
        let apply = app.buttons["근무표 적용"]
        reveal(apply, in: app, scrollDownPage: true)
        apply.tap()
        let prompt = app.alerts["이 근무표를 적용할까요?"]
        XCTAssertTrue(prompt.waitForExistence(timeout: 5))
        prompt.buttons["적용"].tap()

        let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: app.navigationBars["근무표 가져오기"])
        XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 5), .completed)
        let calendarTab = app.tabBars.buttons["달력"]
        XCTAssertTrue(calendarTab.waitForExistence(timeout: 5))
        calendarTab.tap()
        let key = String(format: "%04d-%02d", year, month)
        let cell = app.buttons["calendar-day-\(key)-2"]
        XCTAssertTrue(cell.waitForExistence(timeout: 5))
        cell.press(forDuration: 0.85)
        XCTAssertTrue(app.textFields["직원A 근무"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.textFields["직원A 근무"].value as? String, "야간")
    }

    @MainActor
    private func reveal(_ element: XCUIElement, in app: XCUIApplication, scrollDownPage: Bool) {
        for _ in 0..<8 {
            if element.exists && element.isHittable { return }
            if scrollDownPage { app.swipeUp() } else { app.swipeDown() }
        }
        XCTAssertTrue(element.isHittable)
    }
}
