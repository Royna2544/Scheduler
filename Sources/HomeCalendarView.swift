import SwiftUI

struct HomeCalendarView: View {
    static let selectedDayFill = Color.accentColor.opacity(0.13)

    @ObservedObject var store: ScheduleStore
    @Binding var shownMonth: Date
    let selectedDate: Date
    let onDate: (Date) -> Void
    let onToday: () -> Void
    let onImport: () -> Void
    @Environment(\.colorScheme) private var colorScheme
    @State private var editingDay: CalendarDayEdit?

    private let columns = Array(repeating: GridItem(.flexible(minimum: 0), spacing: 2), count: 7)
    private var calendar: Calendar { ScheduleDomain.calendar }
    private var yearNumber: Int { calendar.component(.year, from: shownMonth) }
    private var monthNumber: Int { calendar.component(.month, from: shownMonth) }
    private var monthStart: Date { calendar.dateInterval(of: .month, for: shownMonth)?.start ?? shownMonth }
    private var roster: Roster? { store.rosters[ScheduleDomain.monthKey(shownMonth)] }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text(verbatim: monthName(monthNumber)).font(.title2.bold())
                    Spacer()
                    Button("오늘", action: onToday)
                    arrow(previous: true)
                    arrow(previous: false)
                }
                monthSelector
                calendarGrid
                if roster == nil {
                    VStack(spacing: 8) {
                        Text("이 달의 근무표가 없어요").font(.subheadline).foregroundStyle(.secondary)
                        Button("근무표 가져오기", action: onImport).buttonStyle(.bordered)
                    }
                    .frame(maxWidth: .infinity)
                } else {
                    Text("날짜를 길게 누르면 그날의 근무를 수정할 수 있어요.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .frame(maxWidth: 760)
            .frame(maxWidth: .infinity)
        }
        .sheet(item: $editingDay) { draft in CalendarDayEditor(draft: draft, store: store) }
    }

    private func monthName(_ number: Int) -> String { "\(yearNumber)년 \(number)월" }

    private func arrow(previous: Bool) -> some View {
        Button {
            if let next = calendar.date(byAdding: .month, value: previous ? -1 : 1, to: monthStart) {
                shownMonth = next
            }
        } label: {
            Image(systemName: previous ? "chevron.left" : "chevron.right")
                .font(.headline)
                .frame(minWidth: 40, minHeight: 44)
        }
        .accessibilityLabel(previous ? "이전 달" : "다음 달")
        .disabled(previous ? (yearNumber == 1 && monthNumber == 1) : (yearNumber == 9999 && monthNumber == 12))
    }

    private var monthSelector: some View {
        ScrollViewReader { reader in
            ScrollView(.horizontal) {
                HStack(spacing: 7) {
                    ForEach(1...12, id: \.self) { number in
                        if let date = calendar.date(from: DateComponents(year: yearNumber, month: number, day: 1)) {
                            let selected = number == monthNumber
                            let available = store.rosters[ScheduleDomain.monthKey(date)] != nil
                            Button { shownMonth = date } label: {
                                VStack(spacing: 3) {
                                    Text(verbatim: monthName(number)).font(.subheadline.weight(.semibold))
                                    Text(available ? "등록됨" : "미등록").font(.caption2)
                                }
                                .foregroundStyle(selected ? Color.accentColor : Color.primary)
                                .padding(.horizontal, 12)
                                .frame(minHeight: 46)
                                .background(selected ? Color.accentColor.opacity(0.14) : Color.secondary.opacity(0.06),
                                            in: RoundedRectangle(cornerRadius: 10))
                                .overlay {
                                    RoundedRectangle(cornerRadius: 10)
                                        .strokeBorder(selected ? Color.accentColor : Color.secondary.opacity(0.25))
                                }
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(selected ? .isSelected : [])
                            .id(number)
                        }
                    }
                }
            }
            .scrollIndicators(.hidden)
            .onChange(of: monthNumber, initial: true) { _, newMonth in
                reader.scrollTo(newMonth, anchor: .center)
            }
        }
    }

    private var calendarGrid: some View {
        let blankCount = calendar.component(.weekday, from: monthStart) - 1
        let days = calendar.range(of: .day, in: .month, for: monthStart)?.count ?? 0
        let person = roster?.people.first { $0.name == store.profile.myName }
        return LazyVGrid(columns: columns, spacing: 4) {
            ForEach(HomeDates.weekdays.indices, id: \.self) { index in
                Text(HomeDates.weekdays[index]).font(.caption.weight(.semibold))
                    .foregroundStyle(index == 0 ? Color.red : Color.secondary)
                    .frame(maxWidth: .infinity)
                    .padding(.bottom, 2)
            }
            ForEach(0..<(blankCount + days), id: \.self) { index in
                if index < blankCount {
                    Color.clear.frame(height: 1).accessibilityHidden(true)
                } else if let date = calendar.date(byAdding: .day, value: index - blankCount, to: monthStart) {
                    dayCell(date: date, number: index - blankCount + 1,
                            mark: person?.mark(on: date) ?? "", sunday: index.isMultiple(of: 7))
                }
            }
        }
    }

    @ViewBuilder
    private func dayCell(date: Date, number: Int, mark: String, sunday: Bool) -> some View {
        let selected = calendar.isDate(date, inSameDayAs: selectedDate)
        let today = calendar.isDateInToday(date)
        let label = ScheduleDomain.markLabel(mark)
        let color = Shift.allCases.first { $0.mark == mark }?.homeInk(in: colorScheme) ?? .secondary
        let button = Button { onDate(date) } label: {
            VStack(spacing: 3) {
                Text(verbatim: String(number)).font(.body.weight(.medium))
                    .foregroundStyle(sunday ? Color.red : Color.primary)
                if !label.isEmpty {
                    Text(label).font(.caption2.weight(.medium)).foregroundStyle(color)
                        .multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true)
                }
            }
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .top)
            .padding(.vertical, 5)
            .background(selected ? Self.selectedDayFill : .clear, in: RoundedRectangle(cornerRadius: 9))
            .overlay {
                if today { RoundedRectangle(cornerRadius: 9).strokeBorder(Color.accentColor) }
            }
            .contentShape(Rectangle())
        }
        .accessibilityLabel("\(HomeDates.dayTitle(date)) \(label)")
        .accessibilityIdentifier("calendar-day-\(ScheduleDomain.monthKey(date))-\(number)")
        .accessibilityAddTraits(selected ? .isSelected : [])
        if let roster {
            let edit = { editingDay = CalendarDayEdit(date: date, roster: roster) }
            button.buttonStyle(CalendarDayButtonStyle(onHold: edit))
                .accessibilityAction(named: Text("이날 근무 수정"), edit)
        } else {
            button.buttonStyle(.plain)
        }
    }

}

private struct CalendarDayButtonStyle: PrimitiveButtonStyle {
    let onHold: () -> Void

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .gesture(LongPressGesture(minimumDuration: 0.5, maximumDistance: 12)
                .exclusively(before: TapGesture())
                .onEnded { result in
                    switch result {
                    case .first: onHold()
                    case .second: configuration.trigger()
                    }
                })
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { configuration.trigger() }
    }
}
