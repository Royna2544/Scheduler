import XCTest

final class CommuteWeatherUITests: XCTestCase {
    @MainActor
    func testSelectingWorksiteShowsOvernightForecastOnlyOnHome() throws {
        continueAfterFailure = false
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .autoupdatingCurrent
        let today = calendar.startOfDay(for: Date())
        let night = try XCTUnwrap(calendar.date(byAdding: .day, value: 1, to: today))
        let morning = try XCTUnwrap(calendar.date(byAdding: .day, value: 1, to: night))
        let shiftStart = try XCTUnwrap(calendar.date(bySettingHour: 17, minute: 30, second: 0, of: night))
        let finish = try XCTUnwrap(calendar.date(bySettingHour: 8, minute: 30, second: 0, of: morning))
        let reportHours = [shiftStart, finish].map { Int(ceil($0.timeIntervalSince1970 / 3600)) * 3600 }
        let hourly: [String: Any] = [
            "time": reportHours,
            "weather_code": [61, 0], "temperature_2m": [12, 6], "precipitation_probability": [85, 0]
        ]
        let app = XCUIApplication()
        app.launchEnvironment["SCHEDULER_UI_TEST_SESSION"] = UUID().uuidString
        app.launchEnvironment["SCHEDULER_UI_TEST_ROSTER"] = try json(rosters(from: today, night: night, calendar: calendar))
        app.launchEnvironment["SCHEDULER_UI_TEST_FORECAST"] = try json(["hourly": hourly])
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
        XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 10), .completed)
        app.buttons["설정"].tap()
        XCTAssertTrue(settings.waitForExistence(timeout: 5))
        let chooseLocation = app.buttons["worksite-picker"]
        for _ in 0..<6 {
            if chooseLocation.exists && chooseLocation.isHittable { break }
            app.swipeUp()
        }
        XCTAssertTrue(chooseLocation.exists && chooseLocation.isHittable)
        chooseLocation.tap()
        let apply = app.navigationBars["근무지 선택"].buttons["적용"]
        XCTAssertTrue(apply.waitForExistence(timeout: 5))
        XCTAssertFalse(apply.isEnabled)
        app.buttons["지도 중심을 근무지로 선택"].tap()
        XCTAssertTrue(apply.isEnabled)
        apply.tap()
        XCTAssertTrue(settings.buttons["저장"].waitForExistence(timeout: 5))
        settings.buttons["저장"].tap()

        let start = forecast("다음 출근", time: dayLabel(night, calendar: calendar) + " 17시 30분",
                             summary: "비 12°C ☂️ 85%", app: app)
        let end = forecast("퇴근", time: dayLabel(morning, calendar: calendar) + " 8시 30분",
                           summary: "맑음 6°C ☂️ 0%", app: app)
        XCTAssertTrue(start.waitForExistence(timeout: 10))
        XCTAssertTrue(end.waitForExistence(timeout: 5))
        app.tabBars.buttons["달력"].tap()
        XCTAssertFalse(start.exists)
        XCTAssertFalse(end.exists)

        app.terminate()
        app.launchEnvironment.removeValue(forKey: "SCHEDULER_UI_TEST_ROSTER")
        // A relaunch must restore the saved location and the fresh forecast from the same suite.
        app.launchEnvironment["SCHEDULER_UI_TEST_FORECAST"] = "{}"
        app.launch()
        XCTAssertTrue(start.waitForExistence(timeout: 10))
        XCTAssertTrue(end.waitForExistence(timeout: 5))
    }

    private func rosters(from today: Date, night: Date, calendar: Calendar) throws -> [[String: Any]] {
        let months = try Set([today, night].map { try XCTUnwrap(calendar.dateInterval(of: .month, for: $0)).start })
        return try months.map { first in
            let days = try XCTUnwrap(calendar.range(of: .day, in: .month, for: first))
            var marks = Array(repeating: "비", count: days.count)
            if calendar.isDate(night, equalTo: first, toGranularity: .month) {
                marks[calendar.component(.day, from: night) - 1] = "★"
            }
            let person: [String: Any] = ["name": "StaffA", "role": "staff", "marks": marks]
            return ["year": calendar.component(.year, from: first), "month": calendar.component(.month, from: first),
                    "people": [person]]
        }
    }

    private func json(_ object: Any) throws -> String {
        String(decoding: try JSONSerialization.data(withJSONObject: object), as: UTF8.self)
    }

    private func dayLabel(_ day: Date, calendar: Calendar) -> String {
        if calendar.isDateInToday(day) { return "오늘" }
        if calendar.isDateInTomorrow(day) { return "내일" }
        return "\(calendar.component(.month, from: day))월 \(calendar.component(.day, from: day))일"
    }

    @MainActor
    private func forecast(_ title: String, time: String, summary: String, app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(
            format: "label BEGINSWITH %@ AND label CONTAINS %@ AND label CONTAINS %@", title, time, summary
        )).firstMatch
    }
}
