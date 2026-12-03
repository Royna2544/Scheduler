import ImageIO
import PhotosUI
import SwiftUI
import UIKit

struct ImportView: View {
    let onSave: (Roster) -> Void
    @State private var selection: PhotosPickerItem?
    @State private var activePhoto: PhotoRequest?
    @State private var replacementPhoto: PhotoRequest?
    @State private var image: CGImage?
    @State private var draft: ImportDraft?
    @State private var busy = false
    @State private var error: String?
    @State private var preview = false

    init(onSave: @escaping (Roster) -> Void) {
        self.onSave = onSave
        #if DEBUG && targetEnvironment(simulator)
        let environment = ProcessInfo.processInfo.environment
        if let session = environment["SCHEDULER_UI_TEST_SESSION"], UUID(uuidString: session) != nil,
           let json = environment["SCHEDULER_UI_TEST_IMPORT_ROSTER"],
           let roster = try? JSONDecoder().decode(Roster.self, from: Data(json.utf8)) {
            _draft = State(initialValue: ImportDraft(year: roster.year, month: roster.month, people: roster.people,
                                                     observedWeekdays: [:], printedLastDay: nil, notes: []))
        }
        #endif
    }

    var body: some View {
        GuardedEditor(isDirty: draft != nil, canSave: draft.map { $0.reviewRoster.validationError == nil } ?? false,
                      message: draft?.reviewSaveMessage ?? "", onSave: saveDraft) { close in
            editor(close: close)
        }
    }

    private func saveDraft() {
        guard let roster = draft?.reviewRoster, roster.validationError == nil else { return }
        onSave(roster)
    }

    private struct PhotoRequest: Identifiable {
        let id = UUID()
        let item: PhotosPickerItem
    }

    private func editor(close: @escaping () -> Void) -> some View {
        NavigationStack {
            List {
                Section {
                    PhotosPicker(selection: $selection, matching: .images) {
                        Label(image == nil ? "근무표 사진 선택" : "다른 사진 선택", systemImage: "photo.on.rectangle")
                    }
                    if let image {
                        Button { preview = true } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                Image(decorative: image, scale: 1).resizable().scaledToFit()
                                    .frame(maxWidth: .infinity, maxHeight: 120)
                                Label("원본 확대", systemImage: "plus.magnifyingglass").font(.footnote)
                            }
                        }
                        .accessibilityLabel("근무표 원본 확대")
                    }
                    if busy {
                        HStack(spacing: 12) { ProgressView(); Text("근무표를 읽는 중…") }
                    }
                    if let error {
                        Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(.red)
                            .textSelection(.enabled)
                        if image != nil && draft == nil {
                            Button("원본을 보며 직접 입력") {
                                let month = ScheduleDomain.calendar.dateComponents([.year, .month], from: Date())
                                draft = ImportDraft(year: month.year!, month: month.month!, people: [],
                                    observedWeekdays: [:], printedLastDay: nil, notes: [])
                            }
                        }
                    }
                }
                if let editing = Binding($draft), !busy {
                    DraftReview(draft: editing, image: image, onSave: saveDraft)
                }
            }
            .navigationTitle("근무표 가져오기")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("닫기", action: close) }
            }
            .onChange(of: selection) { _, item in
                guard let item else { return }
                let request = PhotoRequest(item: item)
                if draft == nil { activePhoto = request } else { replacementPhoto = request }
                selection = nil
            }
            .task(id: activePhoto?.id) { if let activePhoto { await recognize(activePhoto.item) } }
            .alert("다른 사진을 불러올까요?", isPresented: Binding(get: { replacementPhoto != nil },
                set: { if !$0 { replacementPhoto = nil } }), presenting: replacementPhoto) { request in
                Button("계속 편집", role: .cancel) {}
                Button("현재 초안 버리고 불러오기", role: .destructive) { activePhoto = request }
            } message: { _ in Text("지금 검토 중인 근무표는 아직 저장되지 않았어요.") }
            .sheet(isPresented: $preview) {
                if let image { ImportPhotoPreview(image: image) }
            }
        }
    }

    @MainActor
    private func recognize(_ item: PhotosPickerItem) async {
        busy = true
        error = nil
        draft = nil
        image = nil
        defer { if !Task.isCancelled { busy = false } }
        do {
            guard let data = try await item.loadTransferable(type: Data.self) else { throw ImageReadError() }
            try Task.checkCancellation()
            let bitmap = try await Task.detached(priority: .userInitiated) { () throws -> CGImage in
                guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { throw ImageReadError() }
                let options: [CFString: Any] = [
                    kCGImageSourceCreateThumbnailFromImageAlways: true,
                    kCGImageSourceCreateThumbnailWithTransform: true,
                    kCGImageSourceShouldCacheImmediately: true,
                    kCGImageSourceThumbnailMaxPixelSize: 3160
                ]
                guard let cg = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
                    throw ImageReadError()
                }
                return cg
            }.value
            try Task.checkCancellation()
            image = bitmap
            let result = try await Task.detached(priority: .userInitiated) {
                try ImportRecognizer.recognize(bitmap)
            }.value
            try Task.checkCancellation()
            draft = result
        } catch {
            if !Task.isCancelled { self.error = error.localizedDescription }
        }
    }
}

extension ImportDraft {
    var reviewRoster: Roster {
        var revised = people
        for row in revised.indices {
            revised[row].marks = people[row].marks.map {
                let mark = $0.trimmingCharacters(in: .whitespacesAndNewlines)
                return mark.isEmpty ? "?" : mark
            }
        }
        return Roster(year: year, month: month, people: revised)
    }

    var reviewSaveMessage: String {
        if let issue = reviewRoster.validationError { return issue }
        let summary = "\(String(year))년 \(month)월 · 근무자 \(people.count)명"
        let unknown = people.reduce(0) { $0 + $1.marks.filter { $0.isEmpty || $0 == "?" }.count }
        if unknown > 0 { return "\(summary)\n미확인 \(unknown)칸은 미확인 상태로 저장해요." }
        return warnings.isEmpty ? summary : "\(summary)\n검토 안내가 남아 있어요. 원본과 대조한 내용을 저장해요."
    }
}

private struct ImageReadError: LocalizedError {
    var errorDescription: String? { "사진을 열 수 없어요. 다른 사진을 선택해 주세요." }
}

private func importDayCount(year: Int, month: Int) -> Int {
    let calendar = ScheduleDomain.calendar
    guard (1...9999).contains(year), (1...12).contains(month),
          let date = calendar.date(from: DateComponents(year: year, month: month, day: 1)) else { return 0 }
    return calendar.range(of: .day, in: .month, for: date)?.count ?? 0
}

private func normalizedMarks(_ marks: [String], count: Int) -> [String] {
    Array(marks.prefix(count)) + Array(repeating: "?", count: max(0, count - marks.count))
}

private struct PersonCorrection: Identifiable {
    let id = UUID()
    var index: Int?
    var person: Person
}

private struct DraftReview: View {
    @Binding var draft: ImportDraft
    let image: CGImage?
    let onSave: () -> Void
    @State private var editMonth = false
    @State private var editPerson: PersonCorrection?
    @State private var confirmSave = false
    @State private var commonExpanded = true

    init(draft: Binding<ImportDraft>, image: CGImage?, onSave: @escaping () -> Void) {
        _draft = draft
        self.image = image
        self.onSave = onSave
    }

    private var dayCount: Int { importDayCount(year: draft.year, month: draft.month) }

    var body: some View {
        let validation = draft.validation
        Section("근무표 검토") {
            Button { editMonth = true } label: {
                HStack {
                    Text("연도와 월")
                    Spacer()
                    Text("\(String(draft.year))년 \(draft.month)월").foregroundStyle(.secondary)
                    Image(systemName: "pencil").font(.footnote)
                }
            }
        }
        if dayCount > 0 {
            ImportDayReview(draft: $draft, dayCount: dayCount, issues: validation.byDay) { index in
                editPerson = PersonCorrection(index: index, person: draft.people[index])
            }
        }
        if !validation.common.isEmpty {
            Section {
                DisclosureGroup("근무표 전체 확인 \(validation.common.count)건", isExpanded: $commonExpanded) {
                    ForEach(validation.common.indices, id: \.self) { index in
                        Label(validation.common[index], systemImage: "exclamationmark.triangle").font(.subheadline)
                            .textSelection(.enabled)
                    }
                }
            }
        }
        Section {
            Button {
                editPerson = PersonCorrection(index: nil, person: Person(name: "", role: .staff,
                    marks: Array(repeating: "?", count: dayCount)))
            } label: { Label("근무자 추가", systemImage: "person.badge.plus") }
        }
        Section {
            if let problem = draft.reviewRoster.validationError { Text(problem).font(.footnote).foregroundStyle(.red) }
            Button("근무표 적용") { confirmSave = true }
                .disabled(draft.reviewRoster.validationError != nil)
        }
        .sheet(isPresented: $editMonth) {
            ImportMonthEditor(year: draft.year, month: draft.month) { year, month in
                let count = importDayCount(year: year, month: month)
                guard count > 0 else { return }
                draft.year = year
                draft.month = month
                for index in draft.people.indices {
                    draft.people[index].marks = normalizedMarks(draft.people[index].marks, count: count)
                }
            }
        }
        .sheet(item: $editPerson) { edit in
            ImportPersonEditor(person: edit.person, image: image,
                canDelete: edit.index != nil, onDone: { person in
                    if let i = edit.index, draft.people.indices.contains(i) { draft.people[i] = person }
                    else { draft.people.append(person) }
                }, onDelete: {
                    if let i = edit.index, draft.people.indices.contains(i) { draft.people.remove(at: i) }
                })
        }
        .alert("이 근무표를 적용할까요?", isPresented: $confirmSave) {
            Button("취소", role: .cancel) {}
            Button("적용", action: onSave)
        } message: { Text(draft.reviewSaveMessage) }
    }
}

private struct ImportMonthEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State private var yearText: String
    @State private var month: Int
    let originalYear: Int
    let originalMonth: Int
    let onDone: (Int, Int) -> Void

    init(year: Int, month: Int, onDone: @escaping (Int, Int) -> Void) {
        self.originalYear = year
        self.originalMonth = month
        _yearText = State(initialValue: String(year))
        _month = State(initialValue: min(12, max(1, month)))
        self.onDone = onDone
    }

    var body: some View {
        GuardedEditor(isDirty: yearText != String(originalYear) || month != originalMonth, canSave: validYear,
                      message: validYear ? "연도와 월 변경을 검토 중인 근무표에 적용해요." : "네 자리 연도를 입력해 주세요.",
                      onSave: applyMonth) { close in
            editor(close: close)
        }
        .presentationDetents([.medium, .large])
    }

    private var validYear: Bool { yearText.count == 4 && (1...9999).contains(Int(yearText) ?? 0) }

    private func applyMonth() {
        guard validYear, let year = Int(yearText) else { return }
        onDone(year, month)
        dismiss()
    }

    private func editor(close: @escaping () -> Void) -> some View {
        NavigationStack {
            Form {
                TextField("연도", text: $yearText).keyboardType(.numberPad)
                Picker("월", selection: $month) {
                    ForEach(1...12, id: \.self) { Text("\($0)월").tag($0) }
                }
            }
            .navigationTitle("연도와 월 수정").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("취소", action: close) }
                ToolbarItem(placement: .confirmationAction) {
                    Button("적용", action: applyMonth).disabled(!validYear)
                }
            }
        }
    }
}

private struct ImportPersonEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State var person: Person
    let original: Person
    let image: CGImage?
    let canDelete: Bool
    let onDone: (Person) -> Void
    let onDelete: () -> Void
    @State private var onlyUnknown = false
    @State private var confirmDelete = false
    @State private var preview = false
    @FocusState private var editingDay: Int?
    private let choices = ["○", "★", "비", "휴", "연차", "출장", "보상", "독휴", "특휴", "?"]

    init(person: Person, image: CGImage?, canDelete: Bool,
         onDone: @escaping (Person) -> Void, onDelete: @escaping () -> Void) {
        _person = State(initialValue: person)
        original = person
        self.image = image
        self.canDelete = canDelete
        self.onDone = onDone
        self.onDelete = onDelete
    }

    var body: some View {
        GuardedEditor(isDirty: normalizedPerson(person) != normalizedPerson(original), canSave: !normalizedPerson(person).name.isEmpty,
                      message: normalizedPerson(person).name.isEmpty ? "근무자 이름을 입력해 주세요." : "수정한 행을 검토 중인 근무표에 적용해요.",
                      onSave: applyPerson) { close in
            editor(close: close)
        }
    }

    private func normalizedPerson(_ person: Person) -> Person {
        var edited = person
        edited.name = person.name.trimmingCharacters(in: .whitespacesAndNewlines)
        edited.marks = person.marks.map {
            let trimmed = $0.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty ? "?" : trimmed
        }
        return edited
    }

    private func applyPerson() {
        let revised = normalizedPerson(person)
        guard !revised.name.isEmpty else { return }
        onDone(revised)
        dismiss()
    }

    private func editor(close: @escaping () -> Void) -> some View {
        NavigationStack {
            Form {
                Section("근무자") {
                    TextField("이름", text: $person.name)
                    Picker("구분", selection: $person.role) {
                        Text("직원").tag(PersonRole.staff)
                        Text("사복").tag(PersonRole.service)
                    }.pickerStyle(.segmented)
                    if image != nil {
                        Button { preview = true } label: { Label("원본 확대", systemImage: "plus.magnifyingglass") }
                    }
                }
                Section("날짜별 근무") {
                    Toggle("미확인 칸만 보기", isOn: $onlyUnknown)
                    ForEach(person.marks.indices, id: \.self) { day in
                        if !onlyUnknown || editingDay == day || person.marks[day].isEmpty || person.marks[day] == "?" {
                            HStack {
                                Text("\(day + 1)일").monospacedDigit()
                                Spacer()
                                TextField("미확인", text: Binding(get: { ScheduleDomain.markLabel(person.marks[day]) },
                                    set: { value in person.marks[day] = choices.first { ScheduleDomain.markLabel($0) == value } ?? value }))
                                    .multilineTextAlignment(.trailing)
                                    .focused($editingDay, equals: day)
                                    .accessibilityLabel("\(day + 1)일 근무")
                                Menu {
                                    ForEach(choices, id: \.self) { mark in
                                        Button(ScheduleDomain.markLabel(mark)) { person.marks[day] = mark }
                                    }
                                } label: { Image(systemName: "chevron.up.chevron.down") }
                                .accessibilityLabel("\(day + 1)일 근무 선택")
                            }
                        }
                    }
                }
                if canDelete {
                    Section { Button("근무자 삭제", role: .destructive) { confirmDelete = true } }
                }
            }
            .navigationTitle("근무자 수정").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("취소", action: close) }
                ToolbarItem(placement: .confirmationAction) {
                    Button("완료", action: applyPerson).disabled(normalizedPerson(person).name.isEmpty)
                }
            }
            .alert("이 근무자 행을 삭제할까요?", isPresented: $confirmDelete) {
                Button("취소", role: .cancel) {}
                Button("삭제", role: .destructive) { onDelete(); dismiss() }
            }
            .sheet(isPresented: $preview) { if let image { ImportPhotoPreview(image: image) } }
        }
    }
}

private struct ImportPhotoPreview: View {
    let image: CGImage
    @State private var magnification: CGFloat = 1
    @GestureState private var pinch: CGFloat = 1
    @Environment(\.dismiss) private var dismiss

    init(image: CGImage) { self.image = image }

    var body: some View {
        NavigationStack {
            GeometryReader { proxy in
                let ratio = min(proxy.size.width / CGFloat(image.width), proxy.size.height / CGFloat(image.height))
                let scale = ratio * min(8, max(1, magnification * pinch))
                ScrollView([.horizontal, .vertical]) {
                    Image(decorative: image, scale: 1)
                        .resizable().frame(width: CGFloat(image.width) * scale, height: CGFloat(image.height) * scale)
                        .frame(minWidth: proxy.size.width, minHeight: proxy.size.height)
                        .onTapGesture(count: 2) { magnification = magnification == 1 ? 3 : 1 }
                }.simultaneousGesture(MagnificationGesture()
                    .updating($pinch) { value, state, _ in state = value }
                    .onEnded { magnification = min(8, max(1, magnification * $0)) })
            }
            .navigationTitle("원본 근무표").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("닫기") { dismiss() } } }
        }
    }
}
