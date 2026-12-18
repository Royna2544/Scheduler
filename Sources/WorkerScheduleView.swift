import SwiftUI

struct WorkerScheduleView: View {
    @ObservedObject var store: ScheduleStore
    @Binding var month: Date
    @Binding var query: String
    @Binding var selectedName: String?
    let onImport: () -> Void
    @FocusState private var searching: Bool

    private var monthKey: String { ScheduleDomain.monthKey(month) }
    private var hasQuery: Bool { query.contains { !$0.isWhitespace } }

    var body: some View {
        let roster = store.rosters[monthKey]
        let matches = roster.map { WorkerSchedule.matches(in: $0, profile: store.profile, query: query) } ?? []
        let people = selectedName.map { name in matches.filter { $0.name == name } } ?? (hasQuery ? matches : [])
        VStack(alignment: .leading, spacing: 10) {
            monthControls
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass").foregroundStyle(.secondary).accessibilityHidden(true)
                TextField("이름 또는 별명 검색", text: Binding(get: { query }, set: { query = $0; selectedName = nil }))
                    .focused($searching)
                    .autocorrectionDisabled()
                    .textInputAutocapitalization(.never)
                    .submitLabel(.search)
                    .onSubmit { searching = false }
                    .accessibilityIdentifier("worker-search")
                if !query.isEmpty {
                    Button { query = ""; selectedName = nil } label: {
                        Image(systemName: "xmark.circle.fill").frame(minWidth: 44, minHeight: 44)
                    }
                    .foregroundStyle(.secondary)
                    .accessibilityLabel("검색어 지우기")
                    .accessibilityIdentifier("worker-clear")
                }
            }
            .padding(.horizontal, 12)
            .frame(minHeight: 44)
            .background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 10))

            if !matches.isEmpty && selectedName == nil {
                ScrollView(.horizontal) {
                    LazyHStack(spacing: 8) {
                        ForEach(matches) { person in
                            Button(person.displayName(in: store.profile)) {
                                query = person.name
                                selectedName = person.name
                                searching = false
                            }
                            .buttonStyle(.bordered)
                            .accessibilityIdentifier("worker-suggestion-\(person.name)")
                        }
                    }
                    .padding(.vertical, 2)
                }
                .fixedSize(horizontal: false, vertical: true)
            }

            if let roster, !people.isEmpty {
                workerList(roster, people: people)
            } else {
                if roster == nil {
                    Text("이 달의 근무표가 없어요").foregroundStyle(.secondary)
                    Button("근무표 가져오기", action: onImport).buttonStyle(.bordered)
                } else if let roster, roster.people.allSatisfy({ WorkerSchedule.isSelf($0.name, profile: store.profile) }) {
                    Text("이 달에는 나 외에 등록된 근무자가 없어요.").foregroundStyle(.secondary)
                } else {
                    Text(hasQuery ? "이 달에 일치하는 근무자가 없어요." : "조회할 근무자를 선택하세요.")
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
            }
        }
        .padding(.horizontal, 14)
        .padding(.top, 8)
        .frame(maxWidth: 760)
        .frame(maxWidth: .infinity)
        .onChange(of: store.profile.myName, initial: true) { _, _ in
            if let name = selectedName, WorkerSchedule.isSelf(name, profile: store.profile) {
                selectedName = nil
                query = ""
            }
        }
    }

    private struct ResultSelection: Equatable {
        let month: String
        let query: String
        let worker: String?
    }

    private func workerList(_ roster: Roster, people: [Person]) -> some View {
        let days = WorkerSchedule.days(in: roster, people: people, rosters: store.rosters, profile: store.profile)
        let offset = WorkerSchedule.initialDay(in: roster) - 1
        let selection = ResultSelection(month: roster.key, query: query, worker: selectedName)
        let target = "initial-worker-day"
        return GeometryReader { viewport in
            ScrollViewReader { reader in
                ScrollView {
                    VStack(spacing: 0) {
                        if offset > 0 {
                            LazyVStack(spacing: 0) { rows(days.prefix(offset), monthKey: roster.key) }
                        }
                        LazyVStack(spacing: 0) { rows(days.dropFirst(offset), monthKey: roster.key) }
                            // Let the target reach the top even if today is the last day of the month.
                            .frame(minHeight: viewport.size.height, alignment: .top)
                            .id(target)
                    }
                }
                .accessibilityIdentifier("worker-results")
                .scrollDismissesKeyboard(.interactively)
                .onChange(of: selection, initial: true) { _, _ in reader.scrollTo(target, anchor: .top) }
            }
        }
    }

    private func rows(_ days: ArraySlice<WorkerDay>, monthKey: String) -> some View {
        ForEach(days) { day in
            let parts = ScheduleDomain.calendar.dateComponents([.day, .weekday], from: day.date)
            let dateLabel = "\(parts.day!)일 (\(HomeDates.weekdays[parts.weekday! - 1]))"
            ForEach(day.rows) { row in
                WorkerDutyRow(dateLabel: dateLabel, row: row, profile: store.profile)
                    .accessibilityIdentifier("worker-row-\(monthKey)-\(parts.day!)-\(row.person.name)")
                Divider()
            }
        }
    }

    private var monthControls: some View {
        let keys = store.rosters.keys.sorted()
        let previous = keys.last { $0 < monthKey }
        let next = keys.first { $0 > monthKey }
        let components = ScheduleDomain.calendar.dateComponents([.year, .month], from: month)
        return HStack(spacing: 8) {
            Menu {
                ForEach(keys.reversed(), id: \.self) { key in
                    if let roster = store.rosters[key] {
                        Button { show(roster) } label: {
                            Text(verbatim: "\(roster.year)년 \(roster.month)월")
                        }
                    }
                }
            } label: {
                HStack {
                    Text(verbatim: "\(components.year!)년 \(components.month!)월").font(.title2.bold())
                    Image(systemName: "chevron.down").font(.caption)
                }
            }
            .disabled(keys.isEmpty)
            .accessibilityIdentifier("worker-month")
            Spacer()
            monthArrow(previous, previous: true)
            monthArrow(next, previous: false)
        }
    }

    private func monthArrow(_ key: String?, previous: Bool) -> some View {
        Button {
            if let key, let roster = store.rosters[key] { show(roster) }
        } label: {
            Image(systemName: previous ? "chevron.left" : "chevron.right").frame(minWidth: 44, minHeight: 44)
        }
        .disabled(key == nil)
        .accessibilityLabel(previous ? "이전 등록 월" : "다음 등록 월")
    }

    private func show(_ roster: Roster) {
        if let first = ScheduleDomain.calendar.date(from: DateComponents(year: roster.year, month: roster.month, day: 1)) {
            month = first
            searching = false
        }
    }
}

private struct WorkerDutyRow: View {
    let dateLabel: String
    let row: WorkerDuty
    let profile: Profile
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dynamicTypeSize) private var textSize
    @ScaledMetric(relativeTo: .subheadline) private var dateWidth: CGFloat = 66

    var body: some View {
        let layout = textSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 3))
            : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 10))
        layout {
            Text(dateLabel).monospacedDigit().foregroundStyle(.secondary)
                .frame(minWidth: dateWidth, alignment: .leading)
            Text(row.person.displayName(in: profile))
                .fontWeight(.medium)
                .frame(maxWidth: .infinity, alignment: .leading)
            VStack(alignment: textSize.isAccessibilitySize ? .leading : .trailing, spacing: 2) {
                Text(row.label)
                    .fontWeight(.semibold)
                    .foregroundStyle(row.shift?.homeInk(in: scheme) ?? Color.primary)
                ForEach(row.relations, id: \.self) { relation in
                    Text(relation).font(.caption).foregroundStyle(.secondary)
                }
            }
            .multilineTextAlignment(textSize.isAccessibilitySize ? .leading : .trailing)
        }
        .font(.subheadline)
        .padding(.vertical, 7)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}
