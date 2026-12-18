import XCTest
@testable import Scheduler

final class WorkerScheduleTests: XCTestCase {
    private let profile = Profile(myName: "나")

    private func person(_ name: String, _ marks: [Int: String], role: PersonRole = .staff) -> Person {
        Person(name: name, role: role, marks: (1...31).map { marks[$0] ?? "비" })
    }

    private func results(_ roster: Roster, for people: [Person], adjacent: [Roster] = [],
                         profile: Profile? = nil) -> [WorkerDay] {
        let months = Dictionary(uniqueKeysWithValues: ([roster] + adjacent).map { ($0.key, $0) })
        return WorkerSchedule.days(in: roster, people: people, rosters: months, profile: profile ?? self.profile)
    }

    func testInitialDayUsesTheLocalDateOnlyInTheMatchingYearAndMonth() throws {
        let february = Roster(year: 2028, month: 2, people: [])
        let calendar = ScheduleDomain.calendar
        func localMidnight(_ year: Int, _ month: Int, _ day: Int) throws -> Date {
            try XCTUnwrap(calendar.date(from: DateComponents(year: year, month: month, day: day)))
        }
        XCTAssertEqual(WorkerSchedule.initialDay(in: february, today: try localMidnight(2028, 2, 1)), 1)
        XCTAssertEqual(WorkerSchedule.initialDay(in: february, today: try localMidnight(2028, 2, 29)), 29)
        XCTAssertEqual(WorkerSchedule.initialDay(in: february, today: try localMidnight(2027, 2, 28)), 1)
        XCTAssertEqual(WorkerSchedule.initialDay(in: february, today: try localMidnight(2028, 3, 15)), 1)
    }

    func testSearchMatchesVisibleAliasesOrOriginalNamesIgnoringCaseAndSpaces() {
        let staff = person("Kim Min Su", [:]), service = person("김민지", [:], role: .service)
        let roster = Roster(year: 2026, month: 12, people: [staff, service])
        var p = profile
        p.aliases = [staff.name: "김 민수", service.name: "숨긴 별명"]
        func search(_ query: String) -> [Person] { WorkerSchedule.matches(in: roster, profile: p, query: query) }
        XCTAssertEqual(search(" \t\n"), [staff, service])
        XCTAssertEqual(search("M i N"), [staff])
        XCTAssertEqual(search("김 민"), [staff, service])
        XCTAssertEqual(search("숨긴"), [])
    }

    func testSearchExcludesOnlyTheConfiguredOriginalNameAndReactsToProfileChanges() {
        let me = person("김민", [:]), coworker = person("김민수", [:])
        let namesakeAlias = person("이서준", [:])
        let roster = Roster(year: 2026, month: 12, people: [me, coworker, namesakeAlias])
        var p = Profile(myName: " 김민 ", aliases: [me.name: "팀장", namesakeAlias.name: "김민"])
        func search(_ query: String) -> [Person] { WorkerSchedule.matches(in: roster, profile: p, query: query) }
        XCTAssertEqual(search(""), [coworker, namesakeAlias])
        XCTAssertEqual(search("팀장"), [])
        XCTAssertEqual(search("김 민"), [coworker, namesakeAlias])
        let onlyMe = Roster(year: 2026, month: 12, people: [me])
        XCTAssertTrue(WorkerSchedule.matches(in: onlyMe, profile: p, query: "").isEmpty)
        XCTAssertTrue(results(onlyMe, for: onlyMe.people, profile: p).isEmpty)
        p.myName = coworker.name
        XCTAssertEqual(search("김민"), [me, namesakeAlias])
        p.myName = ""
        XCTAssertEqual(search(""), roster.people)
    }

    func testEveryDateAndMarkIsRepresentedInCalendarOrder() {
        let worker = person("김민수", [1: "★", 2: "○", 3: "휴", 4: "연차", 5: "?", 6: " \t", 7: "교육"])
        let other = person("김민지", [:], role: .service)
        let february = Roster(year: 2028, month: 2, people: [worker, other].map {
            Person(name: $0.name, role: $0.role, marks: Array($0.marks.prefix(29)))
        })
        let days = results(february, for: february.people)
        XCTAssertEqual(days.map { ScheduleDomain.calendar.component(.day, from: $0.date) }, Array(1...29))
        XCTAssertTrue(days.allSatisfy { $0.rows.map(\.id) == [worker.name, other.name] })
        XCTAssertEqual(days.prefix(8).map { $0.rows[0].label }, ["야간", "주간", "휴무", "연차", "미확인", "미확인", "교육", "비번"])
        XCTAssertTrue(results(february, for: []).isEmpty)
    }

    func testOnlyAdjacentShiftsProduceHandoversIncludingBothDirections() {
        let me = person("나", [1: "○", 2: "○", 3: "★", 4: "★", 5: "○"])
        let worker = person("김민수", [1: "★", 2: "○", 4: "○", 5: "○", 7: "★"])
        let roster = Roster(year: 2026, month: 12, people: [me, worker])
        let days = results(roster, for: [worker, me])
        XCTAssertEqual(days[0].rows[0].relations, ["내 주간 후 교대", "다음 날 내 주간과 교대"])
        XCTAssertEqual(days[1].rows[0].relations, ["함께 근무"])
        XCTAssertTrue(days[2].rows[0].relations.isEmpty) // Target is off.
        XCTAssertEqual(days[3].rows[0].relations, ["전날 내 야간 후 교대", "내 야간과 교대"])
        XCTAssertEqual(days[4].rows[0].relations, ["함께 근무", "전날 내 야간 후 교대"])
        XCTAssertTrue(days[6].rows[0].relations.isEmpty)
        XCTAssertTrue(days.allSatisfy { $0.rows.map(\.id) == [worker.name] })
        for p in [Profile(), Profile(myName: "없는 이름")] {
            XCTAssertTrue(results(roster, for: [worker], profile: p).allSatisfy { $0.rows[0].relations.isEmpty })
        }
    }

    func testHandoverUsesAdjacentYearRosterWhenAvailable() {
        let worker = person("김민수", [1: "○", 31: "★"])
        let december = Roster(year: 2026, month: 12, people: [worker, person("나", [31: "★"])])
        let january = Roster(year: 2027, month: 1, people: [worker, person("나", [1: "○"])])
        XCTAssertEqual(results(december, for: [worker], adjacent: [january])[30].rows[0].relations,
                       ["함께 근무", "다음 날 내 주간과 교대"])
        XCTAssertEqual(results(january, for: [worker], adjacent: [december])[0].rows[0].relations,
                       ["함께 근무", "전날 내 야간 후 교대"])
        XCTAssertEqual(results(january, for: [worker])[0].rows[0].relations, ["함께 근무"])
        let noLocalRow = Roster(year: 2027, month: 1, people: [worker])
        XCTAssertEqual(results(noLocalRow, for: [worker], adjacent: [december])[0].rows[0].relations,
                       ["전날 내 야간 후 교대"])
    }
}
