import UIKit
import XCTest

final class DarkAppearanceTests: XCTestCase {
    @MainActor
    func testDarkHomeCalendarSettingsAndImportReview() async throws {
        continueAfterFailure = false
        let device = XCUIDevice.shared
        let initial = device.appearance
        defer { device.appearance = initial }
        device.appearance = .dark
        XCTAssertEqual(device.appearance, .dark, "The simulator must be in dark mode before launching Scheduler")

        let app = XCUIApplication()
        let calendar = Calendar(identifier: .gregorian)
        let now = Date()
        let days = try XCTUnwrap(calendar.range(of: .day, in: .month, for: now)).count
        var marks = Array(repeating: "○", count: days)
        marks[1] = "?"
        let roster: [String: Any] = ["year": calendar.component(.year, from: now),
                                     "month": calendar.component(.month, from: now),
                                     "people": [["name": "직원A", "role": "staff", "marks": marks]]]
        let fixture = String(decoding: try JSONSerialization.data(withJSONObject: roster), as: UTF8.self)
        app.launchEnvironment["SCHEDULER_UI_TEST_SESSION"] = UUID().uuidString
        app.launchEnvironment["SCHEDULER_UI_TEST_ROSTER"] = fixture
        app.launchEnvironment["SCHEDULER_UI_TEST_IMPORT_ROSTER"] = fixture
        app.launch()

        XCTAssertTrue(app.buttons["오늘"].waitForExistence(timeout: 8))
        try await assertDarkScreen("Home-dark")

        app.tabBars.buttons["근무자"].tap()
        let suggestion = app.buttons["worker-suggestion-직원A"]
        XCTAssertTrue(suggestion.waitForExistence(timeout: 8))
        suggestion.tap()
        try await assertDarkScreen("Workers-dark")

        app.tabBars.buttons["달력"].tap()
        XCTAssertTrue(app.buttons["다음 달"].waitForExistence(timeout: 8))
        try await assertDarkScreen("Calendar-dark")

        app.buttons["설정"].tap()
        XCTAssertTrue(app.textFields["내 이름"].waitForExistence(timeout: 8))
        try await assertDarkScreen("Settings-dark")
        app.navigationBars["설정"].buttons["닫기"].tap()

        app.buttons["근무표 사진 가져오기"].tap()
        XCTAssertTrue(app.buttons["review-day-1"].waitForExistence(timeout: 8))
        app.buttons["다음 날"].tap()
        XCTAssertTrue(app.staticTexts["review-selected-date"].label.contains("2일"))
        try await assertDarkScreen("Import-review-dark")
    }

    @MainActor
    private func assertDarkScreen(_ screen: String, file: StaticString = #filePath, line: UInt = #line) async throws {
        let deadline = ContinuousClock.now + .seconds(8)
        var screenshot: XCUIScreenshot
        var fractions: (dark: Double, light: Double)
        repeat {
            screenshot = XCUIScreen.main.screenshot()
            fractions = try coverage(of: screenshot, file: file, line: line)
            if fractions.dark > 0.70 && fractions.light > 0.002 { break }
            if ContinuousClock.now < deadline { try await Task.sleep(for: .milliseconds(250)) }
        } while ContinuousClock.now < deadline

        let attachment = XCTAttachment(screenshot: screenshot)
        attachment.name = screen
        attachment.lifetime = .keepAlways
        add(attachment)
        XCTAssertGreaterThan(fractions.dark, 0.70, "\(screen) dark surface coverage", file: file, line: line)
        XCTAssertGreaterThan(fractions.light, 0.002, "\(screen) contrasting content coverage", file: file, line: line)
    }

    @MainActor
    private func coverage(of screenshot: XCUIScreenshot, file: StaticString, line: UInt) throws -> (Double, Double) {
        let image = try XCTUnwrap(screenshot.image.cgImage, file: file, line: line)
        // Inspect the content area, excluding the status bar, sheet chrome and tab bar.
        let bounds = CGRect(x: 0, y: 0, width: CGFloat(image.width), height: CGFloat(image.height))
        let area = bounds.insetBy(dx: bounds.width * 0.06, dy: bounds.height * 0.16)
        let content = try XCTUnwrap(image.cropping(to: area.integral), file: file, line: line)
        let width = 160, height = 240
        var pixels = [UInt8](repeating: 0, count: width * height)
        try pixels.withUnsafeMutableBytes { buffer in
            let context = try XCTUnwrap(CGContext(data: buffer.baseAddress, width: width, height: height,
                bitsPerComponent: 8, bytesPerRow: width, space: CGColorSpaceCreateDeviceGray(),
                bitmapInfo: CGImageAlphaInfo.none.rawValue), file: file, line: line)
            context.interpolationQuality = .none
            context.draw(content, in: CGRect(x: 0, y: 0, width: CGFloat(width), height: CGFloat(height)))
        }
        let darkFraction = Double(pixels.filter { $0 < 100 }.count) / Double(pixels.count)
        let lightFraction = Double(pixels.filter { $0 > 170 }.count) / Double(pixels.count)
        return (darkFraction, lightFraction)
    }
}
