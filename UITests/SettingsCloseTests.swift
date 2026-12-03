import XCTest

final class SettingsCloseTests: XCTestCase {
    @MainActor
    func testContinueEditingThenDiscardKeepsSavedName() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launch()
        let name = openSettings(app)
        let saved = text(in: name)
        append("7", to: name)
        let edited = text(in: name)
        XCTAssertEqual(edited, saved + "7")

        closeSettings(app)
        let prompt = savePrompt(app)
        prompt.buttons["계속 편집"].tap()
        XCTAssertEqual(text(in: name), edited)
        closeSettings(app)
        savePrompt(app).buttons["저장하지 않고 닫기"].tap()
        waitUntilClosed(app)

        XCTAssertEqual(text(in: openSettings(app)), saved)
        closeSettings(app)
        waitUntilClosed(app)
    }

    @MainActor
    func testRevertingAnEditClosesWithoutAsking() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launch()
        let name = openSettings(app)
        let saved = text(in: name)
        append("9", to: name)
        XCTAssertEqual(text(in: name), saved + "9")
        name.typeText(XCUIKeyboardKey.delete.rawValue)
        XCTAssertEqual(text(in: name), saved)
        closeSettings(app)
        waitUntilClosed(app)
        XCTAssertFalse(app.alerts["저장할까요?"].exists)
    }

    @MainActor
    func testPullingDownDirtySettingsAsksAndSavePersistsOnRelaunch() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launch()
        let name = openSettings(app)
        let saved = text(in: name)
        append("8", to: name)
        XCTAssertEqual(text(in: name), saved + "8")

        // Drag the top of the native sheet, clear of the scrollable form and the keyboard.
        let bar = app.navigationBars["설정"]
        let origin = bar.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.12))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.82))
        origin.press(forDuration: 0.05, thenDragTo: end)
        savePrompt(app).buttons["저장"].tap()
        waitUntilClosed(app)

        app.terminate()
        app.launch()
        let restored = openSettings(app)
        XCTAssertEqual(text(in: restored), saved + "8")
        append(XCUIKeyboardKey.delete.rawValue, to: restored)
        XCTAssertEqual(text(in: restored), saved)
        app.navigationBars["설정"].buttons["저장"].tap()
        waitUntilClosed(app)
    }

    @MainActor
    private func openSettings(_ app: XCUIApplication) -> XCUIElement {
        let open = app.buttons["설정"]
        XCTAssertTrue(open.waitForExistence(timeout: 10))
        open.tap()
        let name = app.textFields["내 이름"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        return name
    }

    @MainActor
    private func append(_ value: String, to field: XCUIElement) {
        field.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        field.typeText(value)
    }

    @MainActor
    private func text(in field: XCUIElement) -> String {
        let value = field.value as? String ?? ""
        return value == field.placeholderValue ? "" : value
    }

    @MainActor
    private func closeSettings(_ app: XCUIApplication) { app.navigationBars["설정"].buttons["닫기"].tap() }

    @MainActor
    private func savePrompt(_ app: XCUIApplication) -> XCUIElement {
        let prompt = app.alerts["저장할까요?"]
        XCTAssertTrue(prompt.waitForExistence(timeout: 5))
        for title in ["저장", "저장하지 않고 닫기", "계속 편집"] { XCTAssertTrue(prompt.buttons[title].exists) }
        return prompt
    }

    @MainActor
    private func waitUntilClosed(_ app: XCUIApplication) {
        let gone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"),
                                             object: app.navigationBars["설정"])
        XCTAssertEqual(XCTWaiter.wait(for: [gone], timeout: 5), .completed)
    }
}
