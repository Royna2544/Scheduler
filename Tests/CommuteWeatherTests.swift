import XCTest
@testable import Scheduler

final class CommuteWeatherTests: XCTestCase {
    private let profile = Profile(myName: "본인", dayStart: 8 * 60 + 5, nightStart: 17 * 60 + 20)
    private let site = WeatherLocation(latitude: 37.57, longitude: 126.98)

    private func date(_ year: Int, _ month: Int, _ day: Int, _ hour: Int, _ minute: Int = 0) -> Date {
        ScheduleDomain.calendar.date(from: DateComponents(year: year, month: month, day: day,
                                                           hour: hour, minute: minute))!
    }

    private func rosters() -> [String: Roster] {
        var december = Array(repeating: "비", count: 31)
        december[29] = "연차"
        december[30] = "★"
        var january = Array(repeating: "비", count: 31)
        january[1] = "○"
        return [
            "2026-12": Roster(year: 2026, month: 12, people: [Person(name: "본인", role: .service, marks: december)]),
            "2027-01": Roster(year: 2027, month: 1, people: [Person(name: "본인", role: .service, marks: january)])
        ]
    }

    func testNextNightEndsNextYearAtConfiguredDayStart() {
        let times = ScheduleDomain.commuteTimes(rosters: rosters(), profile: profile, at: date(2026, 12, 30, 9))
        XCTAssertEqual(times.nextStart, date(2026, 12, 31, 17, 20))
        XCTAssertEqual(times.end, date(2027, 1, 1, 8, 5))
    }

    func testActiveNightShowsItsEndAndFollowingPersonalStart() {
        let times = ScheduleDomain.commuteTimes(rosters: rosters(), profile: profile, at: date(2027, 1, 1, 2))
        XCTAssertEqual(times.nextStart, date(2027, 1, 2, 8, 5))
        XCTAssertEqual(times.end, date(2027, 1, 1, 8, 5))
        let incomplete = ["2026-12": rosters()["2026-12"]!]
        let last = ScheduleDomain.commuteTimes(rosters: incomplete, profile: profile, at: date(2026, 12, 31, 17, 20))
        XCTAssertNil(last.nextStart)
        XCTAssertEqual(last.end, date(2027, 1, 1, 8, 5))
        XCTAssertEqual(ScheduleDomain.commuteTimes(rosters: incomplete, profile: Profile(), at: date(2026, 12, 31, 18)),
                       CommuteTimes(nextStart: nil, end: nil))
    }

    func testRelativeDateShowsExactConfiguredMinutes() {
        let today = date(2026, 12, 31, 19)
        XCTAssertEqual(CommuteTimes.label(for: date(2027, 1, 1, 8, 5), relativeTo: today), "내일 8시 5분")
        XCTAssertEqual(CommuteTimes.label(for: date(2027, 1, 2, 17), relativeTo: today), "1월 2일 17시")
    }

    func testHourlyDecodingAndPrecedingHourSelection() throws {
        let payload = #"{"time":[28800,32400,36000],"weather_code":[0,61,null],"temperature_2m":[6.1,5.2,null],"precipitation_probability":[0,72,null]}"#
        let hourly = try JSONDecoder().decode(HourlyForecast.self, from: Data(payload.utf8))
        XCTAssertEqual(hourly.summary(at: Date(timeIntervalSince1970: 8 * 3600)), "맑음 6°C ☂️ 0%")
        XCTAssertEqual(hourly.summary(at: Date(timeIntervalSince1970: 8.5 * 3600)), "비 5°C ☂️ 72%")
        XCTAssertNil(hourly.summary(at: Date(timeIntervalSince1970: 10 * 3600)))
        XCTAssertNil(hourly.summary(at: Date(timeIntervalSince1970: 11 * 3600)))
        let partial = HourlyForecast(time: [0], temperature: [-2.8], weatherCode: [71], precipitation: [])
        XCTAssertEqual(partial.summary(at: Date(timeIntervalSince1970: 0)), "눈 -3°C 강수확률 정보 없음")
    }

    func testForecastHorizonDoesNotExtrapolate() {
        let now = Date(timeIntervalSince1970: 1_000)
        let finalHour = Date(timeIntervalSince1970: 16 * 86400 - 3600)
        XCTAssertTrue(CommuteWeather.isWithinForecastPeriod(finalHour, at: now))
        XCTAssertFalse(CommuteWeather.isWithinForecastPeriod(finalHour.addingTimeInterval(60), at: now))
    }

    func testExistingProfilesAndCoordinateBoundCache() throws {
        let legacy = #"{"myName":"본인","aliases":{},"dayStart":485,"nightStart":1040,"titleTemplate":"근무"}"#
        let previous = try JSONDecoder().decode(Profile.self, from: Data(legacy.utf8))
        XCTAssertEqual(previous.myName, "본인")
        XCTAssertNil(previous.weatherLocation)

        let suite = "forecast-tests-" + UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let store = ScheduleStore(defaults: defaults)
        var changed = previous
        changed.weatherLocation = site
        XCTAssertTrue(changed.hasSettingsChanges(from: previous))
        XCTAssertTrue(store.save(changed))
        let hourly = HourlyForecast(time: [0], temperature: [6], weatherCode: [0], precipitation: [0])
        let cache = CachedForecast(location: site, fetchedAt: .now, hourly: hourly)
        XCTAssertFalse(cache.isUsable(at: cache.fetchedAt.addingTimeInterval(86400), maxAge: CommuteWeather.offlineMaxAge))
        store.remember(cache)
        let restored = ScheduleStore(defaults: defaults)
        XCTAssertEqual(restored.profile.weatherLocation, site)
        XCTAssertNotNil(restored.cachedForecast(for: site))
        changed.weatherLocation = nil
        XCTAssertTrue(restored.save(changed))
        restored.remember(cache)
        XCTAssertNil(restored.cachedForecast(for: site))
    }
}
