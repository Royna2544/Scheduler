import Foundation
import XCTest
@testable import Scheduler

final class DomainTests: XCTestCase {
    private let profile = Profile(myName: "테스트")

    private func date(_ year: Int, _ month: Int, _ day: Int, _ hour: Int = 0, _ minute: Int = 0) -> Date {
        ScheduleDomain.calendar.date(from: DateComponents(year: year, month: month, day: day,
                                                           hour: hour, minute: minute))!
    }

    private func roster(_ year: Int, _ month: Int, marks: [Int: String]) -> Roster {
        let days = ScheduleDomain.calendar.range(of: .day, in: .month, for: date(year, month, 1))!
        let person = Person(name: profile.myName, role: .staff, marks: days.map { marks[$0] ?? "비" })
        return Roster(year: year, month: month, people: [person])
    }

    func testActiveSlotUsesConfiguredLocalBoundaries() {
        var custom = profile
        custom.dayStart = 9 * 60
        custom.nightStart = 18 * 60
        let day = Slot(date: date(2026, 12, 1), shift: .day)
        XCTAssertEqual(ScheduleDomain.activeSlot(at: date(2026, 12, 1, 8, 59), profile: custom),
                       Slot(date: date(2026, 11, 30), shift: .night))
        XCTAssertEqual(ScheduleDomain.activeSlot(at: date(2026, 12, 1, 9), profile: custom), day)
        XCTAssertEqual(ScheduleDomain.activeSlot(at: date(2026, 12, 1, 18), profile: custom),
                       ScheduleDomain.adjacent(day, by: 1))
    }

    func testTomorrowUnder24HoursAndHoliday() {
        let r = roster(2026, 12, marks: [3: "보상", 4: "○"])
        let rosters = [r.key: r]
        let now = date(2026, 12, 3, 22)
        XCTAssertEqual(ScheduleDomain.personalLabel(rosters: rosters, profile: profile, at: now),
                       "내 근무 · 오늘 보상")
        XCTAssertEqual(ScheduleDomain.personalStatus(rosters: rosters, profile: profile, at: now),
                       "10시간 30분 뒤 출근")
        XCTAssertEqual(ScheduleDomain.nextShiftDetail(rosters: rosters, profile: profile, at: now),
                       "다음 근무: 12월 4일 (금) 주간 · 1일 남음")
    }

    func testPreviousNightAndNextDayAcrossYearBoundary() {
        let december = roster(2026, 12, marks: [31: "★"])
        let january = roster(2027, 1, marks: [2: "○"])
        let all = [december.key: december, january.key: january]
        let beforeDawn = date(2027, 1, 1, 2)
        XCTAssertEqual(ScheduleDomain.personalLabel(rosters: all, profile: profile, at: beforeDawn),
                       "내 근무 · 야간")
        XCTAssertEqual(ScheduleDomain.personalStatus(rosters: all, profile: profile, at: beforeDawn),
                       "퇴근까지 6시간 30분")
        XCTAssertEqual(ScheduleDomain.nextShiftDetail(rosters: all, profile: profile, at: beforeDawn),
                       "다음 근무: 1월 2일 (토) 주간 · 1일 남음")
    }

    func testTodaysNextShiftAndUnknownCellDoNotPredictALaterDate() {
        let r = roster(2026, 12, marks: [3: "★", 4: "?", 5: "○"])
        let all = [r.key: r]
        XCTAssertNil(ScheduleDomain.nextShiftDetail(rosters: all, profile: profile, at: date(2026, 12, 3, 8, 30)))
        XCTAssertNil(ScheduleDomain.nextPersonalSlot(rosters: all, profile: profile, at: date(2026, 12, 3, 18)))
    }

    func testAliasesAndMonthValidation() {
        var custom = profile
        custom.aliases = ["소장": " 예시 "]
        let staff = Person(name: "소장", role: .staff, marks: [])
        let service = Person(name: "소장", role: .service, marks: [])
        XCTAssertEqual(staff.displayName(in: custom), "예시 (소장)")
        XCTAssertEqual(service.displayName(in: custom), "소장")
        custom.aliases["소장"] = "소장"
        XCTAssertEqual(staff.displayName(in: custom), "소장")
        let leap = roster(2028, 2, marks: [29: "연차"])
        XCTAssertNil(leap.validationError)
        var invalid = leap
        invalid.year = 2027
        XCTAssertNotNil(invalid.validationError)
    }

    #if canImport(Combine)
    func testSavingReplacesOnlyThatMonthAndRestoresSettings() throws {
        let suite = "SchedulerTests-" + UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let original = ScheduleStore(defaults: defaults)
        let october = roster(2026, 10, marks: [3: "○"])
        let november = roster(2026, 11, marks: [4: "★"])
        let corrected = roster(2026, 10, marks: [3: "보상"])
        XCTAssertTrue(original.save(october))
        XCTAssertTrue(original.save(november))
        XCTAssertTrue(original.save(corrected))
        XCTAssertTrue(original.save(profile))
        var invalid = corrected
        invalid.people.append(invalid.people[0])
        XCTAssertFalse(original.save(invalid))
        let loaded = ScheduleStore(defaults: defaults)
        XCTAssertEqual(loaded.profile, profile)
        XCTAssertEqual(loaded.rosters, [corrected.key: corrected, november.key: november])
    }
    #endif
}
