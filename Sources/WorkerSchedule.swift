import Foundation

struct WorkerDay: Identifiable {
    let date: Date
    let rows: [WorkerDuty]
    var id: Date { date }
}

struct WorkerDuty: Identifiable {
    let person: Person
    let label: String
    let shift: Shift?
    let relations: [String]
    var id: String { person.name }
}

enum WorkerSchedule {
    static func isSelf(_ name: String, profile: Profile) -> Bool {
        let me = profile.myName.trimmingCharacters(in: .whitespacesAndNewlines)
        return !me.isEmpty && name == me
    }

    static func initialDay(in roster: Roster, today: Date = .now) -> Int {
        let date = ScheduleDomain.calendar.dateComponents([.year, .month, .day], from: today)
        guard date.year == roster.year, date.month == roster.month else { return 1 }
        return date.day ?? 1
    }

    static func matches(in roster: Roster, profile: Profile, query: String) -> [Person] {
        func searchable(_ value: String) -> String {
            value.filter { !$0.isWhitespace }.folding(options: .caseInsensitive, locale: Locale(identifier: "ko_KR"))
        }
        let needle = searchable(query)
        return roster.people.filter { person in
            guard !isSelf(person.name, profile: profile) else { return false }
            return needle.isEmpty || searchable(person.displayName(in: profile)).contains(needle)
        }
    }

    static func days(in roster: Roster, people: [Person], rosters: [String: Roster], profile: Profile) -> [WorkerDay] {
        let calendar = ScheduleDomain.calendar
        let coworkers = people.filter { !isSelf($0.name, profile: profile) }
        guard !coworkers.isEmpty,
              let first = calendar.date(from: DateComponents(year: roster.year, month: roster.month, day: 1)),
              let range = calendar.range(of: .day, in: .month, for: first) else { return [] }

        let me = profile.myName.trimmingCharacters(in: .whitespacesAndNewlines)
        let myRow = roster.people.first { $0.name == me }
        func works(_ slot: Slot) -> Bool {
            let key = ScheduleDomain.monthKey(slot.date)
            let row = key == roster.key ? myRow : rosters[key]?.people.first { $0.name == me }
            return row?.mark(on: slot.date)?.trimmingCharacters(in: .whitespacesAndNewlines) == slot.shift.mark
        }
        func relations(for slot: Slot) -> [String] {
            guard !me.isEmpty else { return [] }
            var labels: [String] = []
            if works(slot) { labels.append("함께 근무") }
            if works(ScheduleDomain.adjacent(slot, by: -1)) {
                labels.append(slot.shift == .day ? "전날 내 야간 후 교대" : "내 주간 후 교대")
            }
            if works(ScheduleDomain.adjacent(slot, by: 1)) {
                labels.append(slot.shift == .day ? "내 야간과 교대" : "다음 날 내 주간과 교대")
            }
            return labels
        }
        return range.compactMap { day in
            guard let date = calendar.date(byAdding: .day, value: day - 1, to: first) else { return nil }
            let dayRelations = relations(for: Slot(date: date, shift: .day))
            let nightRelations = relations(for: Slot(date: date, shift: .night))
            let rows = coworkers.map { person in
                let mark = (person.mark(on: date) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let shift = Shift.allCases.first { $0.mark == mark }
                let labels: [String]
                if let shift {
                    labels = shift == .day ? dayRelations : nightRelations
                } else {
                    labels = []
                }
                return WorkerDuty(person: person, label: ScheduleDomain.markLabel(mark.isEmpty ? "?" : mark),
                                  shift: shift, relations: labels)
            }
            return WorkerDay(date: date, rows: rows)
        }
    }
}
