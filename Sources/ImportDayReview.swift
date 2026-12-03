import SwiftUI

struct ImportDayReview: View {
    @Binding var draft: ImportDraft
    let dayCount: Int
    let issues: [Int: [String]]
    let editPerson: (Int) -> Void
    @State private var selected = 1
    @FocusState private var editingRow: Int?

    private var day: Int { min(max(1, selected), dayCount) }
    private var messages: [String] { issues[day] ?? [] }

    var body: some View {
        Section("검토할 날짜") {
            VStack(spacing: 10) {
                HStack {
                    Button { selected = day - 1 } label: {
                        Image(systemName: "chevron.left").frame(width: 44, height: 38)
                    }
                    .disabled(day <= 1)
                    .accessibilityLabel("이전 날")
                    Spacer()
                    Text(dateLabel).font(.headline).accessibilityIdentifier("review-selected-date")
                    Spacer()
                    Button { selected = day + 1 } label: {
                        Image(systemName: "chevron.right").frame(width: 44, height: 38)
                    }
                    .disabled(day >= dayCount)
                    .accessibilityLabel("다음 날")
                }
                .buttonStyle(.borderless)
                ScrollViewReader { reader in
                    ScrollView(.horizontal) {
                        HStack(spacing: 6) {
                            ForEach(1...dayCount, id: \.self) { number in
                                let count = issues[number]?.count ?? 0
                                Button { selected = number } label: {
                                    VStack(spacing: 3) {
                                        Text("\(number)일").font(.subheadline.weight(.semibold))
                                        if count > 0 {
                                            Text("확인 \(count)").font(.caption2)
                                                .foregroundStyle(.orange)
                                        }
                                    }
                                    .padding(.horizontal, 5)
                                    .frame(minWidth: 46, minHeight: 46)
                                    .background(number == day ? Color.accentColor.opacity(0.16) : Color.secondary.opacity(0.09),
                                                in: RoundedRectangle(cornerRadius: 9))
                                }
                                .buttonStyle(.plain)
                                .accessibilityIdentifier("review-day-\(number)")
                                .accessibilityLabel("\(number)일, 확인할 항목 \(count)건")
                                .accessibilityAddTraits(number == day ? .isSelected : [])
                                .id(number)
                            }
                        }
                    }
                    .scrollIndicators(.hidden)
                    .accessibilityIdentifier("review-date-strip")
                    .onChange(of: day, initial: true) { _, value in reader.scrollTo(value, anchor: .center) }
                }
            }
            .onChange(of: dayCount) { _, count in selected = min(selected, count) }
            .onChange(of: day) { _, _ in editingRow = nil }
        }

        Section("\(day)일 확인할 항목 \(messages.count)건") {
            if messages.isEmpty {
                Text("이 날짜에서 발견된 문제가 없어요.")
                    .font(.subheadline).foregroundStyle(.secondary)
                    .accessibilityIdentifier("review-day-clear")
            } else {
                ForEach(messages.indices, id: \.self) { index in
                    Label(messages[index], systemImage: "exclamationmark.triangle")
                        .font(.subheadline).textSelection(.enabled)
                        .accessibilityIdentifier("review-issue-\(day)-\(index)")
                }
            }
        }

        ForEach(PersonRole.allCases, id: \.self) { role in
            let indices = draft.people.indices.filter { draft.people[$0].role == role }
            if !indices.isEmpty {
                Section(role == .staff ? "\(day)일 직원" : "\(day)일 사복") {
                    ForEach(indices, id: \.self) { row in personRow(row) }
                }
            }
        }
    }

    private var dateLabel: String {
        let parts = DateComponents(year: draft.year, month: draft.month, day: day)
        guard let date = ScheduleDomain.calendar.date(from: parts) else { return "\(day)일" }
        return HomeDates.dayTitle(date)
    }

    private func personRow(_ row: Int) -> some View {
        let person = draft.people[row]
        let name = person.name.isEmpty ? "이름 미확인" : person.name
        let column = day - 1
        let value = Binding<String>(get: {
            guard draft.people.indices.contains(row), draft.people[row].marks.indices.contains(column) else { return "" }
            return ScheduleDomain.markLabel(draft.people[row].marks[column])
        }, set: { input in
            guard draft.people.indices.contains(row) else { return }
            let missing = column + 1 - draft.people[row].marks.count
            if missing > 0 { draft.people[row].marks += Array(repeating: "?", count: missing) }
            draft.people[row].marks[column] = CalendarDayEdit.choices.first { ScheduleDomain.markLabel($0) == input } ?? input
        })
        return VStack(alignment: .leading, spacing: 6) {
            Button { editPerson(row) } label: {
                Label(name, systemImage: "pencil").font(.subheadline.weight(.semibold))
            }
            .buttonStyle(.borderless)
            .accessibilityLabel("\(name) 근무자 정보 수정")
            HStack {
                TextField("근무명 직접 입력", text: value)
                    .focused($editingRow, equals: row)
                    .autocorrectionDisabled()
                    .accessibilityLabel("\(name) \(day)일 근무")
                    .accessibilityIdentifier("review-mark-\(row)-\(day)")
                Menu {
                    ForEach(CalendarDayEdit.choices, id: \.self) { mark in
                        Button(ScheduleDomain.markLabel(mark)) { value.wrappedValue = ScheduleDomain.markLabel(mark) }
                    }
                } label: { Image(systemName: "chevron.up.chevron.down").frame(minWidth: 44, minHeight: 32) }
                .buttonStyle(.borderless)
                .accessibilityLabel("\(name) \(day)일 근무 선택")
                .accessibilityIdentifier("review-menu-\(row)-\(day)")
            }
        }
    }
}
