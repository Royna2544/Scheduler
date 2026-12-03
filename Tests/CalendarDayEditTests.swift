import XCTest
@testable import Scheduler

final class CalendarDayEditTests: XCTestCase {
    private func month() -> Roster {
        Roster(year: 2028, month: 2, people: [
            Person(name: "직원A", role: .staff, marks: Array(repeating: "○", count: 29)),
            Person(name: "사복B", role: .service, marks: Array(repeating: "비", count: 29))
        ])
    }

    func testLeapDayEditsAllRolesAndPreservesOtherDaysAfterReload() throws {
        let date = try XCTUnwrap(ScheduleDomain.calendar.date(from: DateComponents(year: 2028, month: 2, day: 29)))
        let roster = month()
        var edit = try XCTUnwrap(CalendarDayEdit(date: date, roster: roster))
        XCTAssertFalse(edit.hasChanges)
        XCTAssertEqual(edit.marks["직원A"], "주간")
        edit.marks["직원A"] = "야간"
        edit.marks["사복B"] = " 특별교육 "
        XCTAssertTrue(edit.hasChanges)
        var latest = roster
        latest.people[0].marks[27] = "연차"
        latest.people.reverse()
        let revised = try edit.applying(to: latest)
        XCTAssertEqual(revised.people.map(\.name), ["사복B", "직원A"])
        XCTAssertEqual(revised.people.map { $0.marks[28] }, ["특별교육", "★"])
        XCTAssertEqual(revised.people.map { $0.marks[27] }, ["비", "연차"])
        let id = "Scheduler.tests.day." + UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: id))
        defer { defaults.removePersistentDomain(forName: id) }
        XCTAssertTrue(ScheduleStore(defaults: defaults).save(revised))
        XCTAssertEqual(ScheduleStore(defaults: defaults).rosters["2028-02"], revised)
    }

    func testRevertedEditAndUnchangedRowsSurviveConcurrentUpdates() throws {
        let february = month()
        let date = try XCTUnwrap(ScheduleDomain.calendar.date(from: DateComponents(year: 2028, month: 2, day: 7)))
        var edit = try XCTUnwrap(CalendarDayEdit(date: date, roster: february))
        edit.marks["직원A"] = "보상"
        edit.marks["직원A"] = "주간"
        XCTAssertFalse(edit.hasChanges)
        var latest = february
        latest.people[0].marks[6] = "출장"
        edit.marks["사복B"] = "휴무"
        XCTAssertEqual(try edit.applying(to: latest).people.map { $0.marks[6] }, ["출장", "휴"])
        edit.marks["직원A"] = "야간"
        XCTAssertThrowsError(try edit.applying(to: latest))
        let march = try XCTUnwrap(ScheduleDomain.calendar.date(from: DateComponents(year: 2028, month: 3, day: 7)))
        XCTAssertNil(CalendarDayEdit(date: march, roster: february))
    }
}
