import Combine
import Foundation

final class ScheduleStore: ObservableObject {
    @Published private(set) var rosters: [String: Roster]
    @Published private(set) var profile: Profile
    @Published private(set) var errorMessage: String?

    private let defaults: UserDefaults
    private static let profileKey = "scheduler.v1.profile"
    private static let rosterPrefix = "scheduler.v1.roster."
    private static let forecastKey = "scheduler.v1.forecast"

    convenience init() {
        #if DEBUG && targetEnvironment(simulator)
        let environment = ProcessInfo.processInfo.environment
        if let key = environment["SCHEDULER_UI_TEST_SESSION"], let session = UUID(uuidString: key),
           let suite = UserDefaults(suiteName: "com.royna.sched.uitests." + session.uuidString) {
            self.init(defaults: suite)
            if rosters.isEmpty, let json = environment["SCHEDULER_UI_TEST_ROSTER"] {
                let data = Data(json.utf8)
                let decoder = JSONDecoder()
                if let months = try? decoder.decode([Roster].self, from: data) {
                    for roster in months { save(roster) }
                } else if let roster = try? decoder.decode(Roster.self, from: data) {
                    save(roster)
                }
            }
            return
        }
        #endif
        self.init(defaults: .standard)
    }

    init(defaults: UserDefaults) {
        self.defaults = defaults
        let decoder = JSONDecoder()
        var restored: [String: Roster] = [:]
        for (key, value) in defaults.dictionaryRepresentation() where key.hasPrefix(Self.rosterPrefix) {
            if let bytes = value as? Data, let roster = try? decoder.decode(Roster.self, from: bytes),
               roster.validationError == nil, key == Self.rosterPrefix + roster.key {
                restored[roster.key] = roster
            }
        }
        rosters = restored
        let saved = defaults.data(forKey: Self.profileKey).flatMap { try? decoder.decode(Profile.self, from: $0) }
        profile = saved.flatMap { Self.validTimes($0) ? $0 : nil } ?? Profile()
    }

    private static func validTimes(_ profile: Profile) -> Bool {
        profile.dayStart >= 0 && profile.dayStart < profile.nightStart && profile.nightStart < 1440
    }

    func cachedForecast(for location: WeatherLocation) -> CachedForecast? {
        guard let data = defaults.data(forKey: Self.forecastKey),
              let forecast = try? JSONDecoder().decode(CachedForecast.self, from: data),
              forecast.location == location else { return nil }
        return forecast
    }

    func remember(_ forecast: CachedForecast) {
        guard forecast.location == profile.weatherLocation,
              let data = try? JSONEncoder().encode(forecast) else { return }
        defaults.set(data, forKey: Self.forecastKey)
    }

    @discardableResult
    func save(_ value: Roster) -> Bool {
        if let validationError = value.validationError {
            errorMessage = validationError
            return false
        }
        var roster = value
        for index in roster.people.indices {
            roster.people[index].name = roster.people[index].name.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        do {
            defaults.set(try JSONEncoder().encode(roster), forKey: Self.rosterPrefix + roster.key)
            rosters[roster.key] = roster
            errorMessage = nil
            return true
        } catch {
            errorMessage = "근무표를 저장할 수 없어요."
            return false
        }
    }

    @discardableResult
    func save(_ value: Profile) -> Bool {
        guard Self.validTimes(value) else {
            errorMessage = "주간 시작이 야간 시작보다 빨라야 해요."
            return false
        }
        var revised = value
        revised.myName = revised.myName.trimmingCharacters(in: .whitespacesAndNewlines)
        do {
            defaults.set(try JSONEncoder().encode(revised), forKey: Self.profileKey)
            if revised.weatherLocation != profile.weatherLocation { defaults.removeObject(forKey: Self.forecastKey) }
            profile = revised
            errorMessage = nil
            return true
        } catch {
            errorMessage = "설정을 저장할 수 없어요."
            return false
        }
    }
}
