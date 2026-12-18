import XCTest

final class WorkerScheduleUITests: XCTestCase {
    @MainActor
    func testCurrentMonthOpensAtTodaysFirstMatchAndEarlierDatesStayScrollable() throws {
        continueAfterFailure = false
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .autoupdatingCurrent
        let now = Date()
        let first = try XCTUnwrap(calendar.dateInterval(of: .month, for: now)).start
        let previous = try XCTUnwrap(calendar.date(byAdding: .month, value: -1, to: first))
        let onlySelfMonth = try XCTUnwrap(calendar.date(byAdding: .month, value: -2, to: first))
        let today = calendar.component(.day, from: now)
        func key(_ date: Date) -> String {
            String(format: "%04d-%02d", calendar.component(.year, from: date), calendar.component(.month, from: date))
        }
        let months: [[String: Any]] = try [first, previous, onlySelfMonth].map { date in
            let count = try XCTUnwrap(calendar.range(of: .day, in: .month, for: date)).count
            let names = date == onlySelfMonth ? ["Min A"] : ["Min A", "Min B"]
            let people = names.map {
                ["name": $0, "role": "staff", "marks": Array(repeating: "○", count: count)] as [String: Any]
            }
            return ["year": calendar.component(.year, from: date), "month": calendar.component(.month, from: date),
                    "people": people]
        }
        let app = XCUIApplication()
        app.launchEnvironment["SCHEDULER_UI_TEST_SESSION"] = UUID().uuidString
        app.launchEnvironment["SCHEDULER_UI_TEST_ROSTER"] =
            String(decoding: try JSONSerialization.data(withJSONObject: months), as: UTF8.self)
        app.launch()
        app.tabBars.buttons["근무자"].tap()

        let search = app.textFields["worker-search"]
        search.tap()
        search.typeText("Min\n")
        let list = app.scrollViews["worker-results"]
        let firstMatch = row(app, "\(key(first))-\(today)-Min A")
        assertAtTop(firstMatch, of: list)
        if today > 1 {
            list.swipeDown()
            XCTAssertFalse(isAtTop(firstMatch, of: list))
        }
        app.buttons["worker-suggestion-Min B"].tap()
        let selected = row(app, "\(key(first))-\(today)-Min B")
        assertAtTop(selected, of: list)
        if today > 1 { list.swipeDown() } else { list.swipeUp() }
        XCTAssertFalse(isAtTop(selected, of: list))
        app.buttons["설정"].tap()
        let name = app.textFields["내 이름"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        name.tap()
        name.typeText("Min A")
        let settings = app.navigationBars["설정"]
        settings.buttons["저장"].tap()
        let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: settings)
        XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 5), .completed)
        XCTAssertFalse(isAtTop(selected, of: list))

        app.buttons["이전 등록 월"].tap()
        assertAtTop(row(app, "\(key(previous))-1-Min B"), of: list)
        app.buttons["다음 등록 월"].tap()
        assertAtTop(selected, of: list)
        app.buttons["worker-clear"].tap()
        XCTAssertTrue(app.buttons["worker-suggestion-Min B"].exists)
        XCTAssertFalse(app.buttons["worker-suggestion-Min A"].exists)
        app.buttons["이전 등록 월"].tap()
        app.buttons["이전 등록 월"].tap()
        XCTAssertTrue(app.staticTexts["이 달에는 나 외에 등록된 근무자가 없어요."].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["worker-suggestion-Min A"].exists)
    }

    @MainActor
    private func isAtTop(_ row: XCUIElement, of list: XCUIElement) -> Bool {
        row.exists && row.isHittable && abs(row.frame.minY - list.frame.minY) <= 8
    }

    @MainActor
    private func assertAtTop(_ row: XCUIElement, of list: XCUIElement,
                             file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(row.waitForExistence(timeout: 5), file: file, line: line)
        XCTAssertTrue(isAtTop(row, of: list), "row \(row.frame), scroll viewport \(list.frame)", file: file, line: line)
    }

    @MainActor
    func testSearchSelectionAndMonthSurviveTabChangesAndReflectProfile() throws {
        continueAfterFailure = false
        let app = XCUIApplication()
        let months = [fixture(year: 2030, month: 12), fixture(year: 2031, month: 1)]
        app.launchEnvironment["SCHEDULER_UI_TEST_SESSION"] = UUID().uuidString
        app.launchEnvironment["SCHEDULER_UI_TEST_ROSTER"] =
            String(decoding: try JSONSerialization.data(withJSONObject: months), as: UTF8.self)
        app.launch()

        let workers = app.tabBars.buttons["근무자"]
        workers.tap()
        app.buttons["worker-month"].tap()
        app.buttons["2030년 12월"].tap()
        let first = app.buttons["worker-suggestion-Min A"]
        XCTAssertTrue(first.waitForExistence(timeout: 5))
        let search = app.textFields["worker-search"]
        search.tap()
        search.typeText("m i n")
        let dayOne = row(app, "2030-12-1-Min A")
        XCTAssertTrue(dayOne.waitForExistence(timeout: 5))
        XCTAssertTrue(row(app, "2030-12-1-Min B").exists)
        first.tap()
        XCTAssertEqual(search.value as? String, "Min A")
        XCTAssertFalse(row(app, "2030-12-1-Min B").exists)
        XCTAssertTrue(dayOne.label.contains("야간"))
        XCTAssertFalse(dayOne.label.contains("교대"))
        XCTAssertTrue(row(app, "2030-12-2-Min A").label.contains("휴무"))
        XCTAssertTrue(row(app, "2030-12-3-Min A").label.contains("미확인"))

        app.buttons["설정"].tap()
        let name = app.textFields["내 이름"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        name.tap()
        name.typeText("MyName")
        app.navigationBars["설정"].buttons["저장"].tap()
        XCTAssertTrue(dayOne.waitForExistence(timeout: 5))
        XCTAssertTrue(dayOne.label.contains("내 주간 후 교대"))
        XCTAssertTrue(dayOne.label.contains("다음 날 내 주간과 교대"))

        app.buttons["다음 등록 월"].tap()
        let january = row(app, "2031-01-1-Min A")
        XCTAssertTrue(january.waitForExistence(timeout: 5))
        XCTAssertTrue(january.label.contains("전날 내 야간 후 교대"))
        XCTAssertTrue(january.label.contains("함께 근무"))
        app.tabBars.buttons["근무"].tap()
        workers.tap()
        XCTAssertTrue(january.waitForExistence(timeout: 5))
        XCTAssertEqual(search.value as? String, "Min A")
        app.buttons["worker-clear"].tap()
        app.buttons["worker-suggestion-Min B"].tap()
        let serviceDay = row(app, "2031-01-1-Min B")
        XCTAssertTrue(serviceDay.waitForExistence(timeout: 5))

        app.tabBars.buttons["달력"].tap()
        let cell = app.buttons["calendar-day-2031-01-1"]
        XCTAssertTrue(cell.waitForExistence(timeout: 5))
        cell.press(forDuration: 0.85)
        app.buttons["Min B 근무 선택"].tap()
        app.buttons["duty-option-연차"].tap()
        app.navigationBars.buttons["저장"].tap()
        workers.tap()
        XCTAssertTrue(serviceDay.waitForExistence(timeout: 5))
        XCTAssertTrue(serviceDay.label.contains("연차"))
        XCTAssertFalse(serviceDay.label.contains("함께 근무"))
        XCTAssertFalse(serviceDay.label.contains("교대"))
    }

    @MainActor
    private func row(_ app: XCUIApplication, _ id: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: "worker-row-\(id)").firstMatch
    }

    private func fixture(year: Int, month: Int) -> [String: Any] {
        var mine = Array(repeating: "비", count: 31)
        mine[0] = "○"
        mine[1] = "○"
        mine[30] = "★"
        var target = Array(repeating: "비", count: 31)
        target[0] = month == 12 ? "★" : "○"
        target[1] = "휴"
        target[2] = "?"
        let people: [[String: Any]] = [
            ["name": "MyName", "role": "staff", "marks": mine],
            ["name": "Min A", "role": "staff", "marks": target],
            ["name": "Min B", "role": "service", "marks": target]
        ]
        return ["year": year, "month": month, "people": people]
    }
}
