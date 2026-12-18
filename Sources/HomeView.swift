import SwiftUI

private enum HomeTab: Hashable {
    case work, calendar, workers
}

struct HomeView: View {
    @ObservedObject var store: ScheduleStore
    let onImport: () -> Void
    let onSettings: () -> Void

    @State private var tab = HomeTab.work
    @State private var browsed: Slot?
    @State private var shownMonth = Date.now
    @State private var workerMonth: Date?
    @State private var workerQuery = ""
    @State private var selectedWorker: String?

    var body: some View {
        NavigationStack {
            TabView(selection: $tab) {
                TimelineView(.everyMinute) { tick in
                    workView(at: tick.date)
                }
                .safeAreaInset(edge: .bottom, spacing: 0) { HomeInfoFooter() }
                .tabItem { Label("근무", systemImage: "person.2.fill") }
                .tag(HomeTab.work)

                HomeCalendarView(store: store, shownMonth: $shownMonth,
                                 selectedDate: currentSelection.date,
                                 onDate: openDate, onToday: goToToday, onImport: onImport)
                    .safeAreaInset(edge: .bottom, spacing: 0) { HomeInfoFooter() }
                    .tabItem { Label("달력", systemImage: "calendar") }
                    .tag(HomeTab.calendar)

                WorkerScheduleView(store: store,
                                   month: Binding(get: { workerDate }, set: { workerMonth = $0 }),
                                   query: $workerQuery, selectedName: $selectedWorker, onImport: onImport)
                    .safeAreaInset(edge: .bottom, spacing: 0) { HomeInfoFooter() }
                    .tabItem { Label("근무자", systemImage: "person.text.rectangle") }
                    .tag(HomeTab.workers)
            }
            .navigationTitle("근무표")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button(action: onImport) {
                        Label("근무표 사진 가져오기", systemImage: "photo.badge.plus")
                    }
                    Button(action: onSettings) { Label("설정", systemImage: "gearshape") }
                }
            }
            .onChange(of: tab) { oldTab, newTab in
                if newTab == .workers && oldTab == .calendar { workerMonth = shownMonth }
                if newTab == .calendar {
                    shownMonth = oldTab == .workers ? workerDate : currentSelection.date
                }
            }
            .onChange(of: store.rosters) { before, after in
                if tab == .workers { return }
                let changed = after.values.filter { before[$0.key] != $0 }
                guard changed.count == 1, let roster = changed.first else { return }
                if tab == .calendar && before[roster.key] != nil && ScheduleDomain.monthKey(shownMonth) == roster.key { return }
                let live = ScheduleDomain.activeSlot(at: .now, profile: store.profile)
                if roster.key == ScheduleDomain.monthKey(live.date) { goToToday(); return }
                if let first = ScheduleDomain.calendar.date(from: DateComponents(year: roster.year, month: roster.month, day: 1)) {
                    browsed = Slot(date: first, shift: .day)
                    shownMonth = first
                    tab = .work
                }
            }
        }
    }

    private var currentSelection: Slot {
        browsed ?? ScheduleDomain.activeSlot(at: .now, profile: store.profile)
    }

    private var workerDate: Date { workerMonth ?? browsed?.date ?? .now }

    private func openDate(_ date: Date) {
        workerMonth = date
        select(Slot(date: date, shift: currentSelection.shift))
        tab = .work
    }

    private func goToToday() {
        browsed = nil
        tab = .work
    }

    private func select(_ slot: Slot) {
        let live = ScheduleDomain.activeSlot(at: .now, profile: store.profile)
        browsed = live.shift == slot.shift && ScheduleDomain.calendar.isDate(live.date, inSameDayAs: slot.date) ? nil : slot
    }

    private func workView(at now: Date) -> some View {
        let selection = browsed ?? ScheduleDomain.activeSlot(at: now, profile: store.profile)
        return ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Button { tab = .calendar } label: {
                        Label(HomeDates.dayTitle(selection.date), systemImage: "calendar")
                            .font(.headline)
                    }
                    Spacer()
                    Button("오늘", action: goToToday)
                }
                HomePersonalCard(store: store, now: now, action: store.rosters.isEmpty ? onImport : onSettings)
                if tab == .work, let location = store.profile.weatherLocation {
                    let times = ScheduleDomain.commuteTimes(rosters: store.rosters, profile: store.profile, at: now)
                    if times.nextStart != nil || times.end != nil {
                        CommuteWeatherView(store: store, location: location, times: times, now: now)
                            .id(location)
                    }
                }
                Picker("근무 시간대", selection: Binding(
                    get: { selection.shift },
                    set: { select(Slot(date: selection.date, shift: $0)) }
                )) {
                    Text("주간").tag(Shift.day)
                    Text("야간").tag(Shift.night)
                }
                .pickerStyle(.segmented)

                HomeShiftCards(store: store, selection: selection, onSelect: select)
                if store.rosters[ScheduleDomain.monthKey(selection.date)] == nil {
                    Button(action: onImport) { Label("근무표 가져오기", systemImage: "photo.badge.plus") }
                        .buttonStyle(.borderedProminent)
                        .frame(maxWidth: .infinity)
                }
            }
            .padding()
            .frame(maxWidth: 760)
            .frame(maxWidth: .infinity)
        }
    }
}

enum HomeDates {
    static let weekdays = ["일", "월", "화", "수", "목", "금", "토"]

    static func dayTitle(_ date: Date) -> String {
        let parts = ScheduleDomain.calendar.dateComponents([.month, .day, .weekday], from: date)
        return "\(parts.month ?? 1)월 \(parts.day ?? 1)일 (\(weekdays[(parts.weekday ?? 1) - 1]))"
    }

    static func slotTitle(_ slot: Slot) -> String {
        "\(ScheduleDomain.calendar.component(.day, from: slot.date))일 \(slot.shift.label)"
    }
}

extension Shift {
    func homeInk(in scheme: ColorScheme) -> Color {
        switch (self, scheme) {
        case (.day, .dark): return Color(red: 1.00, green: 0.81, blue: 0.44)
        case (.day, _): return Color(red: 0.51, green: 0.32, blue: 0.00)
        case (.night, .dark): return Color(red: 0.81, green: 0.76, blue: 1.00)
        case (.night, _): return Color(red: 0.36, green: 0.30, blue: 0.59)
        }
    }
}

private struct HomePersonalCard: View {
    @ObservedObject var store: ScheduleStore
    let now: Date
    let action: () -> Void
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let label = ScheduleDomain.personalLabel(rosters: store.rosters, profile: store.profile, at: now)
        let status = ScheduleDomain.personalStatus(rosters: store.rosters, profile: store.profile, at: now)
        let next = ScheduleDomain.nextShiftDetail(rosters: store.rosters, profile: store.profile, at: now)
        let shift: Shift? = label.contains("야간") ? .night : label.contains("주간") ? .day : nil
        return Button(action: action) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 7) {
                    Text(label).font(.subheadline.weight(.semibold))
                    Text(status).font(.title2.bold()).monospacedDigit()
                    if let next { Text(next).font(.footnote).foregroundStyle(.secondary) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if let shift {
                    Image(systemName: shift == .day ? "sun.max.fill" : "moon.stars.fill")
                        .font(.title2)
                        .foregroundStyle(shift.homeInk(in: colorScheme))
                        .accessibilityHidden(true)
                }
            }
            .padding(18)
            .foregroundStyle(.primary)
            .background((shift == .day ? Color.orange : shift == .night ? Color.indigo : Color.secondary).opacity(0.13),
                        in: RoundedRectangle(cornerRadius: 20))
        }
        .buttonStyle(.plain)
    }
}

private struct HomeShiftCards: View {
    @ObservedObject var store: ScheduleStore
    let selection: Slot
    let onSelect: (Slot) -> Void
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        let previous = ScheduleDomain.adjacent(selection, by: -1)
        let next = ScheduleDomain.adjacent(selection, by: 1)
        return Group {
            if textSize.isAccessibilitySize {
                VStack(spacing: 8) {
                    rosterCard
                    HStack { adjacentCard(previous, previous: true); adjacentCard(next, previous: false) }
                }
            } else {
                HStack(alignment: .top, spacing: 6) {
                    adjacentCard(previous, previous: true)
                    rosterCard.layoutPriority(1)
                    adjacentCard(next, previous: false)
                }
            }
        }
        .frame(maxWidth: .infinity)
        .contentShape(Rectangle())
        .simultaneousGesture(DragGesture(minimumDistance: 30).onEnded { gesture in
            let horizontal = gesture.translation.width
            if abs(horizontal) > 38 && abs(horizontal) > abs(gesture.translation.height) * 1.4 {
                onSelect(horizontal < 0 ? next : previous)
            }
        })
    }

    private func assigned(_ slot: Slot) -> [Person]? {
        store.rosters[ScheduleDomain.monthKey(slot.date)]?.people.filter { $0.mark(on: slot.date) == slot.shift.mark }
    }

    private func adjacentCard(_ slot: Slot, previous: Bool) -> some View {
        let label = previous ? "전 근무자" : "다음 근무자"
        let count = assigned(slot).map { "\($0.count)명" } ?? "미등록"
        return Button { onSelect(slot) } label: {
            VStack(spacing: 6) {
                Image(systemName: previous ? "chevron.left" : "chevron.right")
                    .font(.headline).accessibilityHidden(true)
                Text(label).font(.caption.bold())
                Text(HomeDates.slotTitle(slot)).font(.caption)
                Text(count).font(.caption).foregroundStyle(.secondary)
            }
            .multilineTextAlignment(.center)
            .frame(minWidth: 56, maxWidth: textSize.isAccessibilitySize ? .infinity : 82, minHeight: 102)
            .padding(.vertical, 8)
            .background(Color.secondary.opacity(0.09), in: RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(label), \(HomeDates.slotTitle(slot)), \(count)")
    }

    private var rosterCard: some View {
        VStack(alignment: .leading, spacing: 12) {
            Label(HomeDates.slotTitle(selection), systemImage: selection.shift == .day ? "sun.max.fill" : "moon.stars.fill")
                .font(.headline)
            if let people = assigned(selection) {
                names(people.filter { $0.role == .staff }, title: "직원")
                Divider()
                names(people.filter { $0.role == .service }, title: "사복")
            } else {
                Text("이 달의 근무표가 없어요").font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background((selection.shift == .day ? Color.orange : Color.indigo).opacity(0.12),
                    in: RoundedRectangle(cornerRadius: 16))
    }

    private func names(_ people: [Person], title: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.caption).foregroundStyle(.secondary)
            if people.isEmpty { Text("없음").font(.subheadline) }
            ForEach(people.indices, id: \.self) { index in
                let person = people[index]
                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Text(person.displayName(in: store.profile)).font(.subheadline.weight(.semibold))
                    if person.name == store.profile.myName {
                        Text("나").font(.caption2.bold()).padding(.horizontal, 4)
                            .background(.thinMaterial, in: Capsule())
                    }
                }
                .accessibilityElement(children: .combine)
            }
        }
    }
}

private struct HomeInfoFooter: View {
    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "info.circle").accessibilityHidden(true)
            Text("사진 인식에 오류가 있을 수 있어요. 중요한 일정은 원본 근무표에서 다시 확인해 주세요.")
                .multilineTextAlignment(.center)
        }
        .font(.caption)
        .foregroundStyle(.secondary)
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity)
        .background(.bar)
    }
}
