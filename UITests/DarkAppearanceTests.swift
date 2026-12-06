import UIKit
import XCTest

final class DarkAppearanceTests: XCTestCase {
    @MainActor
    func testSystemAppearanceReachesHomeCalendarSettingsAndImportReview() throws {
        continueAfterFailure = false
        let device = XCUIDevice.shared
        let initial = device.appearance
        defer { device.appearance = initial }
        device.appearance = .light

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
        try assertAppearance(of: app, dark: false, screen: "Home-light")
        device.appearance = .dark
        app.buttons["오늘"].tap()
        try assertAppearance(of: app, dark: true, screen: "Home-dark")

        app.tabBars.buttons["달력"].tap()
        XCTAssertTrue(app.buttons["다음 달"].waitForExistence(timeout: 8))
        try assertAppearance(of: app, dark: true, screen: "Calendar-dark")

        app.buttons["설정"].tap()
        XCTAssertTrue(app.textFields["내 이름"].waitForExistence(timeout: 8))
        try assertAppearance(of: app, dark: true, screen: "Settings-dark")
        app.navigationBars["설정"].buttons["닫기"].tap()

        app.buttons["근무표 사진 가져오기"].tap()
        XCTAssertTrue(app.buttons["review-day-1"].waitForExistence(timeout: 8))
        app.buttons["다음 날"].tap()
        XCTAssertTrue(app.staticTexts["review-selected-date"].label.contains("2일"))
        try assertAppearance(of: app, dark: true, screen: "Import-review-dark")
    }

    @MainActor
    private func assertAppearance(of app: XCUIApplication, dark: Bool, screen: String,
                                  file: StaticString = #filePath, line: UInt = #line) throws {
        let screenshot = app.screenshot()
        let attachment = XCTAttachment(screenshot: screenshot)
        attachment.name = screen
        attachment.lifetime = .keepAlways
        add(attachment)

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
        XCTAssertGreaterThan(dark ? darkFraction : lightFraction, 0.70,
                             "\(screen) content surface has the wrong appearance", file: file, line: line)
        XCTAssertGreaterThan(dark ? lightFraction : darkFraction, 0.002,
                             "\(screen) lacks visible contrasting content", file: file, line: line)
    }
}
