import SwiftUI

@main
struct SchedulerApp: App {
    @StateObject private var store = ScheduleStore()

    var body: some Scene {
        WindowGroup { SchedulerRoot(store: store) }
    }
}

private enum Screen: String, Identifiable {
    case settings, photo
    var id: Self { self }
}

private struct RefreshState: Equatable {
    var profile: Profile
    var rosters: [String: Roster]
    var active: Bool
}

private struct SchedulerRoot: View {
    @ObservedObject var store: ScheduleStore
    @Environment(\.scenePhase) private var phase
    @State private var screen: Screen?
    @State private var syncMessage: String?

    var body: some View {
        let state = RefreshState(profile: store.profile, rosters: store.rosters, active: phase == .active)
        HomeView(store: store, onImport: { screen = .photo }, onSettings: { screen = .settings })
            .sheet(item: $screen) { selection in
                switch selection {
                case .settings: SettingsView(store: store)
                case .photo: RosterImportSheet(store: store)
                }
            }
            .task(id: state) {
                guard state.active else { return }
                let message = await Integrations.shared.refresh(rosters: state.rosters, profile: state.profile)
                if !Task.isCancelled { syncMessage = message }
            }
            .alert("출근 일정", isPresented: Binding(get: { syncMessage != nil && screen == nil },
                set: { if !$0 { syncMessage = nil } })) {
                Button("확인") { syncMessage = nil }
            } message: { Text(syncMessage ?? "") }
    }
}

private struct RosterImportSheet: View {
    @ObservedObject var store: ScheduleStore
    @Environment(\.dismiss) private var dismiss
    @State private var replacing: Roster?
    @State private var error: String?

    var body: some View {
        ImportView { roster in
            if let existing = store.rosters[roster.key], existing != roster {
                replacing = roster
            } else {
                save(roster)
            }
        }
        .alert("기존 근무표를 바꿀까요?", isPresented: Binding(get: { replacing != nil },
            set: { if !$0 { replacing = nil } }), presenting: replacing) { roster in
            Button("취소", role: .cancel) { }
            Button("교체", role: .destructive) { save(roster) }
        } message: { roster in Text("\(roster.year)년 \(roster.month)월에 저장된 근무표가 새 내용으로 바뀌어요.") }
        .alert("저장할 수 없어요", isPresented: Binding(get: { error != nil },
            set: { if !$0 { error = nil } })) { Button("확인") { error = nil } }
            message: { Text(error ?? "") }
    }

    private func save(_ roster: Roster) {
        if store.save(roster) { dismiss() } else { error = store.errorMessage ?? "근무표를 다시 확인해 주세요." }
    }
}
