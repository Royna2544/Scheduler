import EventKit
import Foundation
import UserNotifications

struct CalendarChoice: Identifiable {
    let id: String
    let title: String
    let account: String
}

@MainActor
final class Integrations: NSObject, UNUserNotificationCenterDelegate {
    static let shared = Integrations()

    private let events = EKEventStore()
    private let notifications = UNUserNotificationCenter.current()
    private let defaults = UserDefaults.standard
    private let alarmPrefix = "com.royna.sched.shift."
    private let monthsKey = "exportedCalendarMonths"
    private var tail: Task<String?, Never>?
    private var generation = 0

    var calendarAccess: EKAuthorizationStatus { EKEventStore.authorizationStatus(for: .event) }

    func requestCalendar() async throws -> Bool {
        try await events.requestFullAccessToEvents()
    }

    func writableCalendars() -> [CalendarChoice] {
        guard calendarAccess == .fullAccess else { return [] }
        return events.calendars(for: .event).filter(\.allowsContentModifications).map {
            CalendarChoice(id: $0.calendarIdentifier, title: $0.title, account: $0.source.title)
        }.sorted { ($0.account, $0.title) < ($1.account, $1.title) }
    }

    func notificationAccess() async -> UNAuthorizationStatus {
        let settings = await notifications.notificationSettings()
        return settings.authorizationStatus
    }

    func requestNotifications() async throws -> Bool {
        try await notifications.requestAuthorization(options: [.alert, .sound])
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .list, .sound])
    }

    // Permission prompts belong to Settings. Saves and foreground refreshes run in submission order.
    func refresh(rosters: [String: Roster], profile: Profile) async -> String? {
        notifications.delegate = self
        generation += 1
        let current = generation
        let previous = tail
        let task = Task<String?, Never> { @MainActor in
            _ = await previous?.value
            let shifts = self.workShifts(rosters, profile: profile)
            var messages: [String] = []
            do { try await self.syncNotifications(shifts) }
            catch { messages.append("출근 알림을 예약하지 못했어요. \(error.localizedDescription)") }
            do { try self.syncCalendar(shifts, calendarID: profile.calendarID) }
            catch { messages.append("캘린더를 갱신하지 못했어요. \(error.localizedDescription)") }
            return messages.isEmpty ? nil : messages.joined(separator: "\n")
        }
        tail = task
        let result = await task.value
        if generation == current { tail = nil }
        return result
    }

    private struct WorkShift {
        let key: String
        let month: String
        let shift: Shift
        let start: Date
        let end: Date
        let title: String
        let lead: Int?

        var reminder: Date? {
            guard let lead, lead >= 0 else { return nil }
            return start.addingTimeInterval(-Double(lead) * 60)
        }
        var notificationTitle: String {
            guard let lead, lead > 0 else { return "지금 \(shift.label) 출근" }
            var parts: [String] = []
            if lead >= 60 { parts.append("\(lead / 60)시간") }
            if lead % 60 > 0 { parts.append("\(lead % 60)분") }
            return "\(parts.joined(separator: " ")) 뒤 \(shift.label) 출근"
        }
    }

    private func workShifts(_ rosters: [String: Roster], profile: Profile) -> [WorkShift] {
        guard !profile.myName.isEmpty else { return [] }
        let cal = ScheduleDomain.calendar
        var result: [WorkShift] = []
        for roster in rosters.values {
            let matches = roster.people.filter { $0.name == profile.myName }
            guard matches.count == 1, let person = matches.first,
                  let first = cal.date(from: DateComponents(year: roster.year, month: roster.month, day: 1)),
                  let days = cal.range(of: .day, in: .month, for: first) else { continue }
            for (index, mark) in person.marks.prefix(days.count).enumerated() {
                let shift: Shift
                switch mark {
                case Shift.day.mark: shift = .day
                case Shift.night.mark: shift = .night
                default: continue
                }
                guard let date = cal.date(byAdding: .day, value: index, to: first) else { continue }
                let slot = Slot(date: date, shift: shift)
                result.append(WorkShift(key: String(format: "%@-%02d", roster.key, index + 1),
                    month: roster.key, shift: shift, start: ScheduleDomain.start(of: slot, profile: profile),
                    end: ScheduleDomain.end(of: slot, profile: profile),
                    title: profile.titleTemplate.replacingOccurrences(of: "{근무}", with: shift.label),
                    lead: shift == .day ? profile.dayAlarmMinutes : profile.nightAlarmMinutes))
            }
        }
        return result
    }

    private func syncNotifications(_ shifts: [WorkShift]) async throws {
        let pending = await notifications.pendingNotificationRequests()
        let ours = pending.filter { $0.identifier.hasPrefix(alarmPrefix) }
        let existing = Dictionary(uniqueKeysWithValues: ours.map { ($0.identifier, $0) })
        let now = Date()
        let permission = await notificationAccess()
        let enabled = permission == .authorized || permission == .provisional || permission == .ephemeral
        let candidates: [(WorkShift, Date)] = enabled ? shifts.compactMap { entry -> (WorkShift, Date)? in
            guard let trigger = entry.reminder, trigger > now else { return nil }
            return (entry, trigger)
        }.sorted { $0.1 < $1.1 } : []
        // iOS accepts up to 64 pending local requests. Refill the earliest ones on each app activation.
        let desired = candidates.prefix(max(0, 64 - (pending.count - ours.count)))
        let ids = Set(desired.map { alarmPrefix + $0.0.key })
        let obsolete = existing.keys.filter { !ids.contains($0) }
        if !obsolete.isEmpty { notifications.removePendingNotificationRequests(withIdentifiers: obsolete) }
        for (shift, trigger) in desired {
            let id = alarmPrefix + shift.key
            if let prior = existing[id], prior.content.title == shift.notificationTitle,
               let alarm = prior.trigger as? UNCalendarNotificationTrigger,
               let oldDate = alarm.nextTriggerDate(), abs(oldDate.timeIntervalSince(trigger)) < 1 { continue }
            let content = UNMutableNotificationContent()
            content.title = shift.notificationTitle
            content.sound = .default
            var parts = ScheduleDomain.calendar.dateComponents([.year, .month, .day, .hour, .minute, .second], from: trigger)
            parts.calendar = ScheduleDomain.calendar
            let alarm = UNCalendarNotificationTrigger(dateMatching: parts, repeats: false)
            try await notifications.add(UNNotificationRequest(identifier: id, content: content, trigger: alarm))
        }
    }

    private var eventPrefix: String {
        let key = "calendarExportNamespace"
        if let id = defaults.string(forKey: key) { return "scheduler-shift://\(id)/" }
        let id = UUID().uuidString.lowercased()
        defaults.set(id, forKey: key)
        return "scheduler-shift://\(id)/"
    }

    private func syncCalendar(_ shifts: [WorkShift], calendarID: String?) throws {
        let previous = Set(defaults.stringArray(forKey: monthsKey) ?? [])
        guard calendarID != nil || !previous.isEmpty else { return }
        guard calendarAccess == .fullAccess else { throw SyncError.calendarAccess }
        let destination = calendarID.flatMap { events.calendar(withIdentifier: $0) }
        if calendarID != nil && destination?.allowsContentModifications != true { throw SyncError.missingCalendar }
        let wanted = destination == nil ? [] : shifts
        let wantedMonths = Set(wanted.map(\.month))
        let months = previous.union(wantedMonths)
        let prefix = eventPrefix
        let keys = Set(wanted.map(\.key))
        var existing: [String: [EKEvent]] = [:]
        var seen: Set<String> = []
        let cal = ScheduleDomain.calendar
        for month in months {
            let fields = month.split(separator: "-").compactMap { Int($0) }
            guard fields.count == 2,
                  let first = cal.date(from: DateComponents(year: fields[0], month: fields[1], day: 1)),
                  let next = cal.date(byAdding: .month, value: 1, to: first),
                  let lower = cal.date(byAdding: .day, value: -1, to: first),
                  let upper = cal.date(byAdding: .day, value: 1, to: next) else { continue }
            let predicate = events.predicateForEvents(withStart: lower, end: upper, calendars: nil)
            for event in events.events(matching: predicate) {
                guard let url = event.url?.absoluteString, url.hasPrefix(prefix),
                      seen.insert(event.calendarItemIdentifier).inserted else { continue }
                existing[String(url.dropFirst(prefix.count)), default: []].append(event)
            }
        }
        // Keep the old and new ranges until the EventKit transaction has committed, including across a crash.
        defaults.set(Array(months), forKey: monthsKey)
        do {
            if let destination {
                for shift in wanted {
                    let matches = existing[shift.key] ?? []
                    let keeper = matches.first { $0.calendar.calendarIdentifier == destination.calendarIdentifier }
                    for event in matches where event !== keeper { try events.remove(event, span: .thisEvent, commit: false) }
                    if let keeper, keeper.title == shift.title, keeper.startDate == shift.start,
                       keeper.endDate == shift.end, !keeper.isAllDay { continue }
                    let event = keeper ?? EKEvent(eventStore: events)
                    event.calendar = destination
                    event.title = shift.title
                    event.isAllDay = false
                    event.startDate = shift.start
                    event.endDate = shift.end
                    event.url = URL(string: prefix + shift.key)
                    try events.save(event, span: .thisEvent, commit: false)
                }
            }
            for (key, matches) in existing where !keys.contains(key) {
                for event in matches { try events.remove(event, span: .thisEvent, commit: false) }
            }
            try events.commit()
        } catch {
            events.reset()
            throw error
        }
        defaults.set(Array(wantedMonths), forKey: monthsKey)
    }

    private enum SyncError: LocalizedError {
        case calendarAccess, missingCalendar

        var errorDescription: String? {
            switch self {
            case .calendarAccess: return "설정에서 캘린더 전체 접근을 허용해 주세요."
            case .missingCalendar: return "설정에서 쓸 수 있는 캘린더를 다시 선택해 주세요."
            }
        }
    }
}
