import EventKit
import SwiftUI
import UIKit
import UserNotifications

struct SettingsView: View {
    @ObservedObject var store: ScheduleStore
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var phase
    @State private var profile: Profile
    @State private var calendars: [CalendarChoice] = []
    @State private var calendarAccess: EKAuthorizationStatus = .notDetermined
    @State private var notificationAccess: UNAuthorizationStatus = .notDetermined
    @State private var permissionMessage = ""
    @State private var editAlias: StaffRow?

    init(store: ScheduleStore) {
        self.store = store
        _profile = State(initialValue: store.profile)
    }

    private struct StaffRow: Identifiable {
        let person: Person
        var id: String { person.name }
    }

    private var people: [Person] {
        var seen = Set<String>()
        return store.rosters.keys.sorted(by: >).flatMap { store.rosters[$0]?.people ?? [] }
            .filter { seen.insert($0.name).inserted }
    }

    private var staff: [StaffRow] { people.filter { $0.role == .staff }.map { StaffRow(person: $0) } }
    private var hasAlarms: Bool { profile.dayAlarmMinutes != nil || profile.nightAlarmMinutes != nil }
    private var needsName: Bool {
        (hasAlarms || profile.calendarID != nil) && profile.myName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
    private var canSave: Bool {
        !needsName && profile.dayStart < profile.nightStart &&
        (profile.calendarID == nil || !profile.titleTemplate.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("내 근무") {
                    if let current = people.first(where: { $0.name == profile.myName }),
                       current.displayName(in: profile) != profile.myName {
                        Text(current.displayName(in: profile))
                    }
                    TextField("내 이름", text: $profile.myName)
                    if !people.isEmpty {
                        Menu("근무표 명단에서 선택") {
                            ForEach(people, id: \.name) { person in
                                Button(person.displayName(in: profile)) { profile.myName = person.name }
                            }
                        }
                    }
                    if needsName { Text("내 근무 알림과 일정에 사용할 이름을 선택해 주세요.").font(.footnote) }
                }
                if !staff.isEmpty {
                    Section("직원 이름·직책") {
                        NavigationLink("표시 이름 관리") {
                            List(staff) { row in
                                Button(row.person.displayName(in: profile)) { editAlias = row }
                            }
                            .navigationTitle("직원 표시 이름")
                            .sheet(item: $editAlias) { row in
                                AliasEditor(original: row.id, alias: profile.aliases[row.id] ?? "") { value in
                                    if value.isEmpty || value == row.id { profile.aliases.removeValue(forKey: row.id) }
                                    else { profile.aliases[row.id] = value }
                                    editAlias = nil
                                }
                            }
                        }
                    }
                }
                Section("교대 시각") {
                    DatePicker("주간 시작", selection: timeBinding($profile.dayStart), displayedComponents: .hourAndMinute)
                    DatePicker("야간 시작", selection: timeBinding($profile.nightStart), displayedComponents: .hourAndMinute)
                    if profile.dayStart >= profile.nightStart {
                        Text("주간 시작은 야간 시작보다 빨라야 해요.").font(.footnote).foregroundStyle(.red)
                    }
                }
                Section("출근 알림") {
                    LeadSetting(label: "주간", lead: $profile.dayAlarmMinutes)
                    LeadSetting(label: "야간", lead: $profile.nightAlarmMinutes)
                    if hasAlarms && notificationAccess == .notDetermined {
                        Button("알림 표시 허용") { Task { await allowNotification() } }
                    } else if hasAlarms && notificationAccess == .denied {
                        Button("설정에서 알림 허용", action: systemSettings)
                    }
                }
                Section("내 캘린더") {
                    if calendarAccess == .fullAccess {
                        Picker("등록할 캘린더", selection: $profile.calendarID) {
                            Text("등록 꺼짐").tag(nil as String?)
                            if let id = profile.calendarID, !calendars.contains(where: { $0.id == id }) {
                                Text("사용할 수 없는 캘린더").tag(Optional(id))
                            }
                            ForEach(calendars) { item in
                                Text("\(item.title) (\(item.account))").tag(Optional(item.id))
                            }
                        }
                    } else {
                        Button("캘린더 접근 허용") {
                            if calendarAccess == .denied || calendarAccess == .restricted { systemSettings() }
                            else { Task { await allowCalendar() } }
                        }
                        if profile.calendarID != nil { Button("캘린더 등록 끄기") { profile.calendarID = nil } }
                    }
                    if profile.calendarID != nil {
                        TextField("일정 제목", text: $profile.titleTemplate)
                        Text("{근무}에 주간 또는 야간이 들어가요.").font(.footnote).foregroundStyle(.secondary)
                        Text(profile.titleTemplate.replacingOccurrences(of: "{근무}", with: "주간"))
                            .font(.footnote)
                    } else if store.profile.calendarID != nil {
                        Text("저장하면 앱이 등록한 근무 일정이 캘린더에서 삭제돼요.").font(.footnote)
                    }
                }
            }
            .navigationTitle("설정")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("취소") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("저장") {
                        profile.myName = profile.myName.trimmingCharacters(in: .whitespacesAndNewlines)
                        profile.titleTemplate = profile.titleTemplate.trimmingCharacters(in: .whitespacesAndNewlines)
                        if profile.titleTemplate.isEmpty { profile.titleTemplate = Profile().titleTemplate }
                        if store.save(profile) { dismiss() }
                        else { permissionMessage = store.errorMessage ?? "설정을 저장하지 못했어요." }
                    }.disabled(!canSave)
                }
            }
            .task(id: phase) { if phase == .active { await loadAccess() } }
            .alert("설정", isPresented: Binding(get: { !permissionMessage.isEmpty }, set: { if !$0 { permissionMessage = "" } })) {
                Button("확인", role: .cancel) { permissionMessage = "" }
            } message: { Text(permissionMessage) }
        }
    }

    private func timeBinding(_ value: Binding<Int>) -> Binding<Date> {
        let cal = ScheduleDomain.calendar
        return Binding(get: {
            // A fixed winter day avoids the missing local hour on a spring clock transition.
            cal.date(from: DateComponents(year: 2026, month: 1, day: 15,
                hour: value.wrappedValue / 60, minute: value.wrappedValue % 60)) ?? Date()
        }, set: { date in
            value.wrappedValue = cal.component(.hour, from: date) * 60 + cal.component(.minute, from: date)
        })
    }

    private func systemSettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
    }

    @MainActor private func loadAccess() async {
        let integrations = Integrations.shared
        notificationAccess = await integrations.notificationAccess()
        calendarAccess = integrations.calendarAccess
        calendars = integrations.writableCalendars()
    }

    @MainActor private func allowNotification() async {
        do { _ = try await Integrations.shared.requestNotifications() }
        catch { permissionMessage = error.localizedDescription }
        await loadAccess()
    }

    @MainActor private func allowCalendar() async {
        do { _ = try await Integrations.shared.requestCalendar() }
        catch { permissionMessage = error.localizedDescription }
        await loadAccess()
    }
}

private struct AliasEditor: View {
    @Environment(\.dismiss) private var dismiss
    let original: String
    @State private var value: String
    let save: (String) -> Void

    init(original: String, alias: String, save: @escaping (String) -> Void) {
        self.original = original
        _value = State(initialValue: alias)
        self.save = save
    }

    var body: some View {
        NavigationStack {
            Form {
                LabeledContent("근무표 원문", value: original)
                TextField("표시할 이름 또는 직책", text: $value)
            }
            .navigationTitle("표시 이름 편집")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("취소") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("적용") { save(value.trimmingCharacters(in: .whitespacesAndNewlines)) }
                }
            }
        }
    }
}

private struct LeadSetting: View {
    let label: String
    @Binding var lead: Int?
    @State private var editing = false
    @State private var hours = ""
    @State private var minutes = ""

    private var total: Int? {
        let limit = Int(Int32.max)
        guard let h = Int(hours.isEmpty ? "0" : hours), (0...(limit / 60)).contains(h),
              let m = Int(minutes.isEmpty ? "0" : minutes), (0...59).contains(m) else { return nil }
        let value = h * 60 + m
        return value <= limit ? value : nil
    }

    private var formatted: String {
        guard let lead, lead != 0 else { return "출근 시각" }
        let h = lead / 60, m = lead % 60
        let parts = [(h, "시간"), (m, "분")].filter { $0.0 > 0 }.map { "\($0.0)\($0.1)" }
        return parts.joined(separator: " ") + " 전"
    }

    private func edit() {
        hours = String((lead ?? 60) / 60)
        minutes = String((lead ?? 60) % 60)
        editing = true
    }

    var body: some View {
        Toggle(label, isOn: Binding(get: { lead != nil }, set: { on in
            if on { edit() } else { lead = nil }
        })).alert("\(label) 출근 알림", isPresented: $editing) {
            TextField("시간 전", text: $hours).keyboardType(.numberPad)
            TextField("분 전", text: $minutes).keyboardType(.numberPad)
            Button("취소", role: .cancel) {}
            Button("적용") { if let total { lead = total } }.disabled(total == nil)
        }
        if lead != nil { Button("\(label) · \(formatted)") { edit() } }
    }
}
