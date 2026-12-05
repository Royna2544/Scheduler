import Foundation

enum PersonRole: String, Codable, CaseIterable, Hashable {
    case staff, service
}

struct Person: Codable, Equatable, Identifiable {
    var name: String
    var role: PersonRole
    var marks: [String]

    var id: String { name }

    func displayName(in profile: Profile) -> String {
        guard role == .staff, let alias = profile.aliases[name]?.trimmingCharacters(in: .whitespacesAndNewlines),
              !alias.isEmpty, alias != name else { return name }
        return "\(alias) (\(name))"
    }

    func mark(on date: Date) -> String? {
        let index = ScheduleDomain.calendar.component(.day, from: date) - 1
        return marks.indices.contains(index) ? marks[index] : nil
    }
}

struct Roster: Codable, Equatable, Identifiable {
    var year: Int
    var month: Int
    var people: [Person]

    var key: String { String(format: "%04d-%02d", year, month) }
    var id: String { key }

    var validationError: String? {
        let calendar = ScheduleDomain.calendar
        guard (1...9999).contains(year), (1...12).contains(month),
              let first = calendar.date(from: DateComponents(year: year, month: month, day: 1)),
              let days = calendar.range(of: .day, in: .month, for: first) else {
            return "연도와 월을 확인해 주세요."
        }
        guard !people.isEmpty else { return "근무자가 한 명 이상 필요해요." }
        let names = people.map { $0.name.trimmingCharacters(in: .whitespacesAndNewlines) }
        guard !names.contains(""), people.allSatisfy({ $0.marks.count == days.count }) else {
            return "이름과 월별 날짜 수를 확인해 주세요."
        }
        return Set(names).count == names.count ? nil : "이름이 같은 행을 구분해 주세요."
    }
}

struct Profile: Codable, Equatable {
    var myName = ""
    var aliases: [String: String] = [:]
    var dayStart = 8 * 60 + 30
    var nightStart = 17 * 60 + 30
    var dayAlarmMinutes: Int?
    var nightAlarmMinutes: Int?
    var calendarID: String?
    var titleTemplate = "[아성전자] {근무}근무"
    var weatherLocation: WeatherLocation?
}

struct WeatherLocation: Codable, Hashable {
    let latitude: Double
    let longitude: Double
}

enum Shift: String, Codable, CaseIterable, Hashable {
    case day, night

    var label: String { self == .day ? "주간" : "야간" }
    var mark: String { self == .day ? "○" : "★" }
}

struct Slot: Equatable, Hashable {
    var date: Date
    var shift: Shift

    init(date: Date, shift: Shift) {
        self.date = ScheduleDomain.calendar.startOfDay(for: date)
        self.shift = shift
    }
}

enum ScheduleDomain {
    static var calendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .autoupdatingCurrent
        return calendar
    }

    static func monthKey(_ date: Date) -> String {
        let components = calendar.dateComponents([.year, .month], from: date)
        return String(format: "%04d-%02d", components.year!, components.month!)
    }

    static func activeSlot(at now: Date, profile: Profile) -> Slot {
        let today = Slot(date: now, shift: .day)
        if now < start(of: today, profile: profile) { return adjacent(today, by: -1) }
        let night = Slot(date: now, shift: .night)
        return now < start(of: night, profile: profile) ? today : night
    }

    static func adjacent(_ slot: Slot, by count: Int) -> Slot {
        let index = count + (slot.shift == .night ? 1 : 0)
        // Swift division rounds toward zero. Night before day zero belongs to the preceding date.
        let dayOffset = index / 2 - (index % 2 < 0 ? 1 : 0)
        let date = calendar.date(byAdding: .day, value: dayOffset, to: slot.date)!
        return Slot(date: date, shift: index.isMultiple(of: 2) ? .day : .night)
    }

    static func start(of slot: Slot, profile: Profile) -> Date {
        let minutes = slot.shift == .day ? profile.dayStart : profile.nightStart
        return calendar.date(bySettingHour: minutes / 60, minute: minutes % 60, second: 0, of: slot.date)!
    }

    static func end(of slot: Slot, profile: Profile) -> Date {
        start(of: adjacent(slot, by: 1), profile: profile)
    }

    static func markLabel(_ mark: String) -> String {
        switch mark {
        case "○": return "주간"
        case "★": return "야간"
        case "비": return "비번"
        case "휴": return "휴무"
        case "?": return "미확인"
        default: return mark
        }
    }

    private static func myMark(_ date: Date, _ rosters: [String: Roster], _ profile: Profile) -> String? {
        rosters[monthKey(date)]?.people.first { $0.name == profile.myName }?.mark(on: date)
    }

    static func nextPersonalSlot(rosters: [String: Roster], profile: Profile, at now: Date) -> Slot? {
        guard !profile.myName.isEmpty else { return nil }
        var slot = adjacent(activeSlot(at: now, profile: profile), by: 1)
        while let mark = myMark(slot.date, rosters, profile),
              !mark.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, mark != "?" {
            if mark == slot.shift.mark { return slot }
            slot = adjacent(slot, by: 1)
        }
        return nil
    }

    static func commuteTimes(rosters: [String: Roster], profile: Profile, at now: Date) -> CommuteTimes {
        let next = nextPersonalSlot(rosters: rosters, profile: profile, at: now)
        let active = activeSlot(at: now, profile: profile)
        let working = !profile.myName.isEmpty && myMark(active.date, rosters, profile) == active.shift.mark
        let ending = working ? active : next
        return CommuteTimes(nextStart: next.map { start(of: $0, profile: profile) },
                            end: ending.map { end(of: $0, profile: profile) })
    }

    static func personalLabel(rosters: [String: Roster], profile: Profile, at now: Date) -> String {
        let slot = activeSlot(at: now, profile: profile)
        if myMark(slot.date, rosters, profile) == slot.shift.mark { return "내 근무 · " + slot.shift.label }
        if let mark = myMark(now, rosters, profile), !["", "○", "★", "?"].contains(mark) {
            return "내 근무 · 오늘 " + markLabel(mark)
        }
        guard let next = nextPersonalSlot(rosters: rosters, profile: profile, at: now) else { return "내 근무" }
        return "내 근무 · " + next.shift.label
    }

    static func personalStatus(rosters: [String: Roster], profile: Profile, at now: Date) -> String {
        guard !rosters.isEmpty else { return "근무표를 가져와 주세요" }
        guard !profile.myName.isEmpty else { return "내 이름을 선택해 주세요" }
        let slot = activeSlot(at: now, profile: profile)
        if myMark(slot.date, rosters, profile) == slot.shift.mark {
            return "퇴근까지 " + remaining(from: now, to: end(of: slot, profile: profile))
        }
        if let next = nextPersonalSlot(rosters: rosters, profile: profile, at: now) {
            return remaining(from: now, to: start(of: next, profile: profile)) + " 뒤 출근"
        }
        guard let mark = myMark(now, rosters, profile) else { return "내 근무표가 없어요" }
        switch mark {
        case "", "?": return "근무표 확인 필요"
        case "○", "★": return "예정된 근무가 없어요"
        default: return "오늘은 " + markLabel(mark)
        }
    }

    static func nextShiftDetail(rosters: [String: Roster], profile: Profile, at now: Date) -> String? {
        guard let next = nextPersonalSlot(rosters: rosters, profile: profile, at: now),
              let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: now), to: next.date).day,
              days > 0 else { return nil }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "ko_KR")
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
        formatter.dateFormat = "M월 d일 (E)"
        return "다음 근무: \(formatter.string(from: next.date)) \(next.shift.label) · \(days)일 남음"
    }

    private static func remaining(from now: Date, to end: Date) -> String {
        let total = max(0, Int(ceil(end.timeIntervalSince(now) / 60)))
        let days = total / 1440, hours = total % 1440 / 60, minutes = total % 60
        var parts: [String] = []
        if days > 0 { parts.append("\(days)일") }
        if hours > 0 { parts.append("\(hours)시간") }
        if days == 0 && minutes > 0 { parts.append("\(minutes)분") }
        return parts.isEmpty ? "0분" : parts.joined(separator: " ")
    }
}
