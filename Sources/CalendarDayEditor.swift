import SwiftUI

struct CalendarDayEdit: Identifiable {
    let date: Date
    let source: Roster
    var marks: [String: String]
    private let dayIndex: Int
    var id: Date { date }

    static let choices = ["○", "★", "비", "휴", "연차", "출장", "보상", "특휴", "독휴", "?"]

    init?(date: Date, roster: Roster) {
        guard ScheduleDomain.monthKey(date) == roster.key, roster.validationError == nil else { return nil }
        self.date = ScheduleDomain.calendar.startOfDay(for: date)
        source = roster
        let index = ScheduleDomain.calendar.component(.day, from: date) - 1
        dayIndex = index
        marks = Dictionary(uniqueKeysWithValues: roster.people.map {
            ($0.name, ScheduleDomain.markLabel($0.marks[index]))
        })
    }

    private func changedMark(for person: Person) -> String? {
        let original = person.marks[dayIndex]
        guard let value = marks[person.name]?.trimmingCharacters(in: .whitespacesAndNewlines),
              value != ScheduleDomain.markLabel(original) else { return nil }
        let mark = Self.choices.first { ScheduleDomain.markLabel($0) == value } ?? (value.isEmpty ? "?" : value)
        return mark == original ? nil : mark
    }

    var hasChanges: Bool { source.people.contains { changedMark(for: $0) != nil } }

    enum Issue: LocalizedError {
        case missingRoster, changedRow(String)
        var errorDescription: String? {
            switch self {
            case .missingRoster: return "이 달의 근무표를 다시 열어 주세요."
            case .changedRow(let name): return "\(name) 행이 편집 중에 변경됐어요. 달력에서 최신 근무표를 다시 열어 주세요."
            }
        }
    }

    func applying(to current: Roster) throws -> Roster {
        guard current.key == source.key, current.validationError == nil else { throw Issue.missingRoster }
        var result = current
        let rows = Dictionary(uniqueKeysWithValues: current.people.indices.map { (current.people[$0].name, $0) })
        for person in source.people {
            guard let mark = changedMark(for: person) else { continue }
            guard let row = rows[person.name] else { throw Issue.changedRow(person.name) }
            let latest = current.people[row].marks[dayIndex]
            guard latest == person.marks[dayIndex] || latest == mark else { throw Issue.changedRow(person.name) }
            result.people[row].marks[dayIndex] = mark
        }
        return result
    }
}

struct CalendarDayEditor: View {
    @ObservedObject var store: ScheduleStore
    @Environment(\.dismiss) private var dismiss
    @State private var draft: CalendarDayEdit
    @State private var error: String?

    init(draft: CalendarDayEdit, store: ScheduleStore) {
        _draft = State(initialValue: draft)
        self.store = store
    }

    var body: some View {
        GuardedEditor(isDirty: draft.hasChanges, message: "\(HomeDates.dayTitle(draft.date)) 근무 변경을 저장할 수 있어요.",
                      onSave: save) { close in
            NavigationStack {
                Form {
                    ForEach(PersonRole.allCases, id: \.self) { role in
                        Section(role == .staff ? "직원" : "사복") {
                            let people = draft.source.people.filter { $0.role == role }
                            if people.isEmpty { Text("없음").foregroundStyle(.secondary) }
                            ForEach(people) { person in personRow(person) }
                        }
                    }
                }
                .navigationTitle("\(HomeDates.dayTitle(draft.date)) 근무 수정")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("닫기", action: close) }
                    ToolbarItem(placement: .confirmationAction) { Button("저장", action: save).disabled(!draft.hasChanges) }
                }
                .alert("저장할 수 없어요", isPresented: Binding(get: { error != nil },
                    set: { if !$0 { error = nil } })) { Button("확인", role: .cancel) {} } message: { Text(error ?? "") }
            }
        }
    }

    private func personRow(_ person: Person) -> some View {
        let value = Binding<String>(get: { draft.marks[person.name] ?? "" }, set: { draft.marks[person.name] = $0 })
        return VStack(alignment: .leading, spacing: 5) {
            Text(person.displayName(in: store.profile)).font(.subheadline.weight(.semibold))
            HStack {
                TextField("근무명 직접 입력", text: value)
                    .autocorrectionDisabled()
                    .accessibilityLabel("\(person.name) 근무")
                DutyChoiceButton(label: "\(person.name) 근무 선택", value: value)
            }
        }
    }

    private func save() {
        guard let current = store.rosters[draft.source.key] else {
            error = CalendarDayEdit.Issue.missingRoster.localizedDescription
            return
        }
        do {
            let revised = try draft.applying(to: current)
            if store.save(revised) { dismiss() }
            else { error = store.errorMessage ?? "근무표를 저장하지 못했어요." }
        } catch { self.error = error.localizedDescription }
    }
}

struct DutyChoiceButton: View {
    let label: String
    @Binding var value: String
    @State private var showing = false

    var body: some View {
        Button { showing = true } label: {
            Image(systemName: "chevron.up.chevron.down").frame(minWidth: 44, minHeight: 36)
        }
        .buttonStyle(.borderless)
        .accessibilityLabel(label)
        .sheet(isPresented: $showing) {
            NavigationStack {
                List(CalendarDayEdit.choices, id: \.self) { mark in
                    let title = ScheduleDomain.markLabel(mark)
                    Button {
                        value = title
                        showing = false
                    } label: {
                        HStack {
                            Text(title)
                            Spacer()
                            if value == title { Image(systemName: "checkmark").accessibilityHidden(true) }
                        }
                        .contentShape(Rectangle())
                    }
                    .accessibilityIdentifier("duty-option-\(title)")
                }
                .navigationTitle(label)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("취소") { showing = false } }
                }
            }
        }
    }
}
