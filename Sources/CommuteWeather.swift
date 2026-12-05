import Foundation

struct CommuteTimes: Equatable {
    let nextStart: Date?
    let end: Date?

    static func label(for date: Date, relativeTo now: Date) -> String {
        let calendar = ScheduleDomain.calendar
        let parts = calendar.dateComponents([.month, .day, .hour, .minute], from: date)
        let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: now),
                                          to: calendar.startOfDay(for: date)).day
        let day = days == 0 ? "오늘" : days == 1 ? "내일" : "\(parts.month!)월 \(parts.day!)일"
        let minute = parts.minute == 0 ? "" : " \(parts.minute!)분"
        return "\(day) \(parts.hour!)시\(minute)"
    }
}

struct HourlyForecast: Codable {
    let time: [Int]
    let temperature: [Double?]
    let weatherCode: [Int?]
    let precipitation: [Int?]

    enum CodingKeys: String, CodingKey {
        case time, temperature = "temperature_2m", weatherCode = "weather_code"
        case precipitation = "precipitation_probability"
    }

    func summary(at date: Date) -> String? {
        // The precipitation probability at 09:00 covers the hour ending at 09:00.
        let hour = Int(ceil(date.timeIntervalSince1970 / 3600)) * 3600
        guard let index = time.firstIndex(of: hour) else { return nil }
        let condition = weatherCode.indices.contains(index) ? weatherCode[index].flatMap(Self.condition) : nil
        let degrees = temperature.indices.contains(index) ? temperature[index].map { "\(Int($0.rounded()))°C" } : nil
        let rain = precipitation.indices.contains(index) ? precipitation[index] : nil
        if condition == nil && degrees == nil && rain == nil { return nil }
        return [condition ?? "날씨 정보 없음", degrees ?? "기온 정보 없음",
                rain.map { "☂️ \($0)%" } ?? "강수확률 정보 없음"].joined(separator: " ")
    }

    private static func condition(_ code: Int) -> String? {
        switch code {
        case 0: return "맑음"
        case 1: return "대체로 맑음"
        case 2: return "구름 조금"
        case 3: return "흐림"
        case 45, 48: return "안개"
        case 51, 53, 55: return "이슬비"
        case 56, 57: return "어는 이슬비"
        case 61, 63: return "비"
        case 65: return "강한 비"
        case 66, 67: return "어는 비"
        case 71, 73, 77: return "눈"
        case 75: return "강한 눈"
        case 80, 81: return "소나기"
        case 82: return "강한 소나기"
        case 85, 86: return "소낙눈"
        case 95: return "뇌우"
        case 96, 99: return "우박 동반 뇌우"
        default: return nil
        }
    }
}

struct CachedForecast: Codable {
    let location: WeatherLocation
    let fetchedAt: Date
    let hourly: HourlyForecast

    func isUsable(at now: Date, maxAge: TimeInterval) -> Bool {
        let age = now.timeIntervalSince(fetchedAt)
        return age >= 0 && age < maxAge
    }
}

enum CommuteWeather {
    static let refreshInterval: TimeInterval = 3600
    static let offlineMaxAge: TimeInterval = 24 * 3600
    private static let forecastDays = 16

    static func isWithinForecastPeriod(_ date: Date, at now: Date) -> Bool {
        // The request uses UTC, so the provider's 16 forecast days start at UTC midnight today.
        let epochDay = floor(now.timeIntervalSince1970 / 86400)
        let end = (epochDay + Double(forecastDays)) * 86400
        return date >= now && ceil(date.timeIntervalSince1970 / 3600) * 3600 < end
    }

    static func fetch(for location: WeatherLocation) async throws -> CachedForecast {
        #if DEBUG && targetEnvironment(simulator)
        let environment = ProcessInfo.processInfo.environment
        if let session = environment["SCHEDULER_UI_TEST_SESSION"], UUID(uuidString: session) != nil,
           let json = environment["SCHEDULER_UI_TEST_FORECAST"] {
            return try decode(Data(json.utf8), for: location)
        }
        #endif
        var parts = URLComponents(string: "https://api.open-meteo.com/v1/forecast")!
        parts.queryItems = [
            URLQueryItem(name: "latitude", value: String(location.latitude)),
            URLQueryItem(name: "longitude", value: String(location.longitude)),
            URLQueryItem(name: "hourly", value: "weather_code,temperature_2m,precipitation_probability"),
            URLQueryItem(name: "forecast_days", value: String(forecastDays)),
            URLQueryItem(name: "timezone", value: "GMT"),
            URLQueryItem(name: "temperature_unit", value: "celsius"),
            URLQueryItem(name: "timeformat", value: "unixtime")
        ]
        var request = URLRequest(url: parts.url!)
        request.timeoutInterval = 15
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }
        return try decode(data, for: location)
    }

    private static func decode(_ data: Data, for location: WeatherLocation) throws -> CachedForecast {
        struct Response: Decodable { let hourly: HourlyForecast }
        let hourly = try JSONDecoder().decode(Response.self, from: data).hourly
        guard !hourly.time.isEmpty else { throw URLError(.cannotParseResponse) }
        return CachedForecast(location: location, fetchedAt: .now, hourly: hourly)
    }
}
