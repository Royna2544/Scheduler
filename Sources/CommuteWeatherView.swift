import SwiftUI

struct CommuteWeatherView: View {
    let store: ScheduleStore
    let location: WeatherLocation
    let times: CommuteTimes
    let now: Date
    @Environment(\.scenePhase) private var phase
    @State private var forecast: CachedForecast?
    @State private var failed = false
    @State private var retry = 0

    private struct Request: Equatable {
        let refreshWindow: Int
        let enabled: Bool
        let retry: Int
    }

    var body: some View {
        let inRange = [times.end, times.nextStart].compactMap { $0 }
            .contains { CommuteWeather.isWithinForecastPeriod($0, at: now) }
        let request = Request(refreshWindow: Int(now.timeIntervalSince1970 / 900), enabled: phase == .active && inRange,
                              retry: retry)
        VStack(alignment: .leading, spacing: 8) {
            if let start = times.nextStart { row("다음 출근", date: start) }
            if let end = times.end { row("퇴근", date: end) }
            HStack {
                if let forecast, failed, forecast.isUsable(at: now, maxAge: CommuteWeather.offlineMaxAge) {
                    Text("저장된 예보 · " + CommuteTimes.label(for: forecast.fetchedAt, relativeTo: now))
                }
                if failed && inRange { Button("다시 시도") { retry += 1 } }
                Spacer()
                Link("Open-Meteo", destination: URL(string: "https://open-meteo.com/")!)
            }
            .font(.caption)
            .foregroundStyle(.secondary)
        }
        .padding(14)
        .background(Color.secondary.opacity(0.08), in: RoundedRectangle(cornerRadius: 16))
        .task(id: request) { if request.enabled { await load() } }
    }

    private func row(_ label: String, date: Date) -> some View {
        let time = CommuteTimes.label(for: date, relativeTo: now)
        let weather = summary(at: date)
        return ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) {
                Text(label).bold()
                Text(time)
                Text(weather).foregroundStyle(.secondary)
            }
            VStack(alignment: .leading, spacing: 2) {
                HStack {
                    Text(label).bold()
                    Text(time)
                }
                Text(weather).foregroundStyle(.secondary)
            }
        }
        .font(.subheadline)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: "\(label), \(time), \(weather)"))
    }

    private func summary(at date: Date) -> String {
        guard CommuteWeather.isWithinForecastPeriod(date, at: now) else { return "예보 제공 기간 밖" }
        if let forecast, forecast.isUsable(at: .now, maxAge: CommuteWeather.offlineMaxAge) {
            return forecast.hourly.summary(at: date) ?? "이 시간의 예보 없음"
        }
        return failed ? "예보를 불러오지 못했어요" : "예보 불러오는 중…"
    }

    @MainActor private func load() async {
        let cached = store.cachedForecast(for: location)
        let instant = Date.now
        forecast = cached.flatMap { $0.isUsable(at: instant, maxAge: CommuteWeather.offlineMaxAge) ? $0 : nil }
        failed = false
        if let cached, cached.isUsable(at: instant, maxAge: CommuteWeather.refreshInterval) { return }
        do {
            let latest = try await CommuteWeather.fetch(for: location)
            try Task.checkCancellation()
            store.remember(latest)
            forecast = latest
        } catch {
            if !Task.isCancelled { failed = true }
        }
    }
}
