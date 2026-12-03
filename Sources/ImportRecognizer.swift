import Foundation
import CoreGraphics
import CoreImage
import Vision

struct ImportCount {
    let day: Int
    let role: PersonRole
    let mark: String
    let value: Int
}

private func reading(_ text: String) -> String {
    let clean = text.split(whereSeparator: { $0.isWhitespace }).joined(separator: " ")
    return clean.isEmpty ? "글자 없음" : "‘" + String(clean.prefix(60)) + (clean.count > 60 ? "…’" : "’")
}

struct ImportReviewValidation {
    var common: [String]
    var byDay: [Int: [String]]

    var all: [String] {
        common + byDay.keys.sorted().flatMap { byDay[$0] ?? [] }
    }
}

struct ImportDraft {
    var year: Int
    var month: Int
    var people: [Person]
    var observedWeekdays: [Int: String]
    var printedLastDay: Int?
    var notes: [String]
    var counts: [ImportCount] = []
    var unreadMarks: [String: [Int: String]] = [:]
    var dateColumnCount: Int?

    var photoNotesByDay: [Int: [String]] = [:]

    var warnings: [String] { validation.all }

    var validation: ImportReviewValidation {
        var result = ImportReviewValidation(common: notes, byDay: [:])
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 0)!
        guard (1...9999).contains(year), (1...12).contains(month),
              let first = cal.date(from: DateComponents(year: year, month: month, day: 1)),
              let days = cal.range(of: .day, in: .month, for: first) else {
            result.common.append("연월을 확인해 주세요.")
            return result
        }
        if let columns = dateColumnCount, columns != days.count {
            result.common.append("상단 날짜 행 · 사진 격자는 \(columns)칸, 선택한 \(String(year))년 \(month)월은 \(days.count)일까지예요.")
        } else if let last = printedLastDay, last != days.count {
            result.common.append("상단 날짜 행 마지막 열 · 판독 숫자는 \(last), 선택한 \(String(year))년 \(month)월은 \(days.count)일까지예요.")
        }

        // A corrected month may be shorter than the printed grid. Such columns
        // have no selectable date; keep their original findings visible in Common.
        for day in photoNotesByDay.keys.sorted() {
            let messages = photoNotesByDay[day] ?? []
            if days.contains(day) { result.byDay[day] = messages }
            else { result.common.append(contentsOf: messages) }
        }
        let weekdays = ["일", "월", "화", "수", "목", "금", "토"]
        let start = cal.component(.weekday, from: first) - 1
        for day in observedWeekdays.keys.sorted() {
            let actual = observedWeekdays[day] ?? ""
            guard days.contains(day) else {
                result.common.append("상단 요일 행 · \(day)일 \(reading(actual)) (선택한 달에 없는 날짜)")
                continue
            }
            let expected = weekdays[(start + day - 1) % 7]
            if actual != expected {
                result.byDay[day, default: []].append("상단 요일 행 · \(day)일 사진 \(reading(actual)), 달력 ‘\(expected)’")
            }
        }
        for (row, person) in people.enumerated() {
            for day in days where day > person.marks.count || person.marks[day - 1].isEmpty || person.marks[day - 1] == "?" {
                let raw = unreadMarks[person.name]?[day] ?? ""
                let value = raw.isEmpty ? "" : " " + reading(raw)
                result.byDay[day, default: []].append("근무자 \(row + 1)행 \(person.name) · 미확인 근무: \(day)일\(value)")
            }
        }
        for expected in counts where days.contains(expected.day) {
            let day = expected.day
            let actual = people.filter { person in
                person.role == expected.role && person.marks.count >= day && person.marks[day - 1] == expected.mark
            }.count
            if actual != expected.value {
                let group = expected.role == .staff ? "직원" : "사복"
                let duty = expected.mark == "○" ? "주간" : "야간"
                result.byDay[day, default: []].append("하단 근무인원 \(day)일 열 · \(group) \(duty) · 집계표 \(expected.value)명, 근무자 표 \(actual)명")
            }
        }
        return result
    }
}

enum ImportRecognizer {
    enum Failure: LocalizedError {
        case grid(ImportGrid.Evidence)
        case stage(String, String)
        var errorDescription: String? {
            switch self {
            case .grid(let evidence): return evidence.description
            case .stage(let field, let reason): return "\(field) · \(reason)"
            }
        }
    }

    static func recognize(_ input: CGImage) throws -> ImportDraft {
        let (image, grid) = try locate(in: input)
        var notes: [String] = []
        let headingBounds = CGRect(x: 0, y: 0, width: image.width, height: grid.y[0])
        let heading: String
        do {
            heading = try image.cropping(to: headingBounds).map {
                try text(in: $0).map(\.word).joined(separator: " ")
            } ?? ""
        } catch { throw Failure.stage("날짜 격자 위 제목·연도 영역", error.localizedDescription) }
        let year = firstInt(#"(?<![0-9])((?:19|20|21)[0-9]{2})(?:\s*년)?"#, in: heading)
        let month = firstInt(#"(?<![0-9])(1[0-2]|0?[1-9])\s*월"#, in: heading)
        if year == nil || month == nil {
            let fields = [year == nil ? "연도" : nil, month == nil ? "월" : nil].compactMap { $0 }.joined(separator: "·")
            notes.append("날짜 격자 위 제목의 \(fields) 미확인 · 판독: \(reading(heading)). ‘연도와 월’에서 확인해 주세요.")
        }

        let days = Array(1...grid.days)
        let columns = try atlas(days.map { grid.header($0, 0) }, image) { "상단 날짜 행 \($0 + 1)열" }
        var photoNotes = dateHeaderIssues(columns)
        let weekdayRects = days.map { grid.header($0, 1) }
        let rawWeekdays = try atlas(weekdayRects, image) { "상단 요일 행 \($0 + 1)일 열" }
        var observed: [Int: String] = [:]
        for (i, rect) in weekdayRects.enumerated() {
            let word = grid.raster.glyph(rect)?.best(in: ImportFont.weekdays) ?? rawWeekdays[i]
            if ["월", "화", "수", "목", "금", "토", "일"].contains(word) { observed[i + 1] = word }
        }
        for day in days where observed[day] == nil {
            photoNotes[day, default: []].append("상단 요일 행 미확인 · \(day)일 \(reading(rawWeekdays[day - 1]))")
        }

        let rows = Array(0..<grid.rowCount)
        let names = try atlas(rows.map(grid.name), image) { "왼쪽 성명 열 근무자 \($0 + 1)행" }
        let roles = try atlas(rows.map(grid.role), image) { "왼쪽 순번·사복 열 근무자 \($0 + 1)행" }
        var unresolved: [CGRect] = [], positions: [(Int, Int)] = []
        var people: [Person] = []
        for r in rows {
            let word = names[r].trimmingCharacters(in: .whitespacesAndNewlines)
            if word.isEmpty { notes.append("왼쪽 성명 열 · 근무자 \(r + 1)행에서 이름을 읽지 못했어요.") }
            let roleGlyph = grid.raster.glyph(grid.role(r))
            let shape = roleGlyph?.best(in: ImportFont.roles)
            let role: PersonRole
            if shape == "사복" || roles[r].contains("사복") || roles[r].contains("사회복무") {
                role = .service
            } else {
                role = .staff
                if shape != "직원", !roles[r].contains("직원"), Int(roles[r]) == nil,
                   roleGlyph?.best(in: ImportFont.digits) == nil {
                    notes.append("왼쪽 순번·사복 열 · 근무자 \(r + 1)행 \(word), 판독: \(reading(roles[r])). 직원으로 임시 분류했어요.")
                }
            }
            var marks = [String](repeating: "?", count: grid.days)
            for d in days {
                let area = grid.cell(r, d)
                if let glyph = grid.raster.glyph(area) {
                    if let label = glyph.best(in: ImportFont.marks) { marks[d - 1] = label }
                    else { positions.append((r, d - 1)); unresolved.append(area) }
                }
            }
            people.append(Person(name: word.isEmpty ? "이름 확인 \(r + 1)" : word, role: role, marks: marks))
        }
        let fallback = try atlas(unresolved, image) { index in
            let (row, column) = positions[index]
            return "근무자 \(row + 1)행 \(people[row].name) · \(column + 1)일 열"
        }
        let nameCounts = Dictionary(grouping: people, by: \.name).mapValues(\.count)
        var unread: [String: [Int: String]] = [:]
        for (i, position) in positions.enumerated() {
            let value = normalizedMark(fallback[i])
            let name = people[position.0].name
            people[position.0].marks[position.1] = value
            if value == "?", !fallback[i].isEmpty, nameCounts[name] == 1 {
                unread[name, default: [:]][position.1 + 1] = fallback[i]
            }
        }
        let counts = try summary(in: image, grid: grid, notes: &notes, photoNotes: &photoNotes)
        let now = Calendar(identifier: .gregorian).dateComponents([.year, .month], from: Date())
        return ImportDraft(year: year ?? now.year ?? 2000, month: month ?? now.month ?? 1, people: people,
                           observedWeekdays: observed, printedLastDay: columns.last.flatMap { Int($0) },
                           notes: notes, counts: counts, unreadMarks: unread, dateColumnCount: grid.days, photoNotesByDay: photoNotes)
    }

    static func dateHeaderIssues(_ columns: [String]) -> [Int: [String]] {
        var issues: [Int: [String]] = [:]
        for (index, text) in columns.enumerated() where Int(text) != index + 1 {
            let day = index + 1
            issues[day] = ["상단 날짜 번호 행 · \(day)열(예상 \(day)일): \(reading(text))"]
        }
        return issues
    }

    static func normalizedMark(_ raw: String) -> String {
        let word = raw.filter { !$0.isWhitespace }
        switch word {
        case "○", "◯", "〇", "O", "o", "주간": return "○"
        case "★", "야간": return "★"
        case "휴", "휴무": return "휴"
        case "비", "비번": return "비"
        default:
            if (2...5).contains(word.count), word.unicodeScalars.allSatisfy({ (0xac00...0xd7a3).contains($0.value) }) {
                return word
            }
            return "?"
        }
    }

    private static func summary(in image: CGImage, grid: ImportGrid, notes: inout [String],
                                photoNotes: inout [Int: [String]]) throws -> [ImportCount] {
        let gap = max(3, (grid.y.last! - grid.y[2]) / max(1, grid.rowCount) / 2)
        var bounds: [Int] = []
        for y in grid.footer where bounds.last.map({ y - $0 > gap }) ?? true { bounds.append(y) }
        guard bounds.count >= 7 else {
            notes.append("하단 ‘근무인원’ 표 · 6개 집계 행을 나누는 가로 경계선 7개 중 \(bounds.count)개를 찾았어요. 사진 아래쪽에 집계표 끝까지 보이는지 확인해 주세요.")
            return []
        }
        let labels = (0..<6).map { grid.rect(grid.divider, bounds[$0], grid.x[0], bounds[$0 + 1]) }
        let words = try atlas(labels, image) { "하단 근무인원 표 행 제목 \($0 + 1)행" }
        let expected = ["직원", "사복", "전체", "직원", "사복", "전체"]
        let guards = labels.indices.filter {
            words[$0] == expected[$0] || grid.raster.glyph(labels[$0])?.best(in: ImportFont.roles) == expected[$0]
        }
        guard guards.count >= 3 else {
            let details = expected.indices.filter { !guards.contains($0) }.map { "\($0 + 1)행 예상 ‘\(expected[$0])’, 판독 \(reading(words[$0]))" }
            notes.append("하단 근무인원 표 왼쪽 행 제목 미확인 · " + details.joined(separator: " / "))
            return []
        }
        var entries: [ImportCount] = [], missing: [(Int, Int)] = [], rects: [CGRect] = []
        func entry(_ row: Int, _ day: Int, _ value: Int) -> ImportCount {
            ImportCount(day: day, role: row == 0 || row == 3 ? .staff : .service,
                        mark: row < 3 ? "○" : "★", value: value)
        }
        for row in [0, 1, 3, 4] { for day in 1...grid.days {
            let area = grid.rect(grid.x[day - 1], bounds[row], grid.x[day], bounds[row + 1])
            guard let glyph = grid.raster.glyph(area) else { entries.append(entry(row, day, 0)); continue }
            if let value = glyph.best(in: ImportFont.digits).flatMap(Int.init) {
                entries.append(entry(row, day, value))
            } else { missing.append((row, day)); rects.append(area) }
        } }
        func summaryRow(_ row: Int) -> String { "\(row < 3 ? "주간" : "야간") \(row == 0 || row == 3 ? "직원" : "사복")" }
        let raw = try atlas(rects, image) { i in "하단 근무인원 \(summaryRow(missing[i].0)) · \(missing[i].1)일 열" }
        for (i, word) in raw.enumerated() {
            if let value = Int(word), (0...99).contains(value) { entries.append(entry(missing[i].0, missing[i].1, value)) }
            else {
                let (row, day) = missing[i]
                photoNotes[day, default: []].append("하단 근무인원 \(summaryRow(row)) 행 · 숫자 미확인: \(day)일 \(reading(word))")
            }
        }
        return entries
    }

    private static func firstInt(_ pattern: String, in string: String) -> Int? {
        let s = string as NSString
        guard let re = try? NSRegularExpression(pattern: pattern),
              let result = re.firstMatch(in: string, range: NSRange(location: 0, length: s.length)) else { return nil }
        return Int(s.substring(with: result.range(at: 1)))
    }

    private struct Word { let word: String; let box: CGRect }
    private static func text(in image: CGImage) throws -> [Word] {
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = .accurate
        request.recognitionLanguages = ["ko-KR", "en-US"]
        request.usesLanguageCorrection = false
        request.minimumTextHeight = 0.005
        try VNImageRequestHandler(cgImage: image, options: [:]).perform([request])
        return (request.results ?? []).compactMap { observation in
            guard let candidate = observation.topCandidates(1).first else { return nil }
            return Word(word: candidate.string, box: observation.boundingBox)
        }
    }

    /// Separate narrow cells before Vision sees them. Reading an entire row tends
    /// to combine marks from adjacent dates into one text observation.
    private static func atlas(_ areas: [CGRect], _ image: CGImage, location: (Int) -> String) throws -> [String] {
        let width = 176, height = 72, perPage = 24
        var result = [String](repeating: "", count: areas.count)
        for start in stride(from: 0, to: areas.count, by: perPage) {
            let count = min(perPage, areas.count - start), h = count * height
            func source() -> String {
                count == 1 ? location(start) : "\(location(start)) ~ \(location(start + count - 1)) 판독 묶음"
            }
            guard let context = CGContext(data: nil, width: width, height: h, bitsPerComponent: 8, bytesPerRow: 0,
                                          space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else {
                throw Failure.stage(source(), "판독용 이미지를 생성하지 못했어요.")
            }
            context.setFillColor(gray: 1, alpha: 1)
            context.fill(CGRect(x: 0, y: 0, width: width, height: h))
            context.interpolationQuality = .high
            for i in 0..<count {
                let rect = areas[start + i], pad = max(1, (min(rect.width, rect.height) * 0.065).rounded())
                guard let cell = image.cropping(to: rect.insetBy(dx: pad, dy: pad)) else { continue }
                let scale = min(CGFloat(width - 12) / CGFloat(cell.width), CGFloat(height - 16) / CGFloat(cell.height))
                let w = CGFloat(cell.width) * scale, cellHeight = CGFloat(cell.height) * scale
                context.draw(cell, in: CGRect(x: (CGFloat(width) - w) / 2, y: CGFloat(h - (i + 1) * height) + (CGFloat(height) - cellHeight) / 2,
                                              width: w, height: cellHeight))
            }
            guard let page = context.makeImage() else { throw Failure.stage(source(), "판독용 이미지를 생성하지 못했어요.") }
            let words: [Word]
            do { words = try text(in: page).sorted { $0.box.minX < $1.box.minX } }
            catch { throw Failure.stage(source(), error.localizedDescription) }
            for item in words {
                let row = Int((1 - item.box.midY) * CGFloat(count))
                if (0..<count).contains(row), item.box.height * CGFloat(count) <= 1.1 {
                    result[start + row] += item.word.trimmingCharacters(in: .whitespacesAndNewlines)
                }
            }
        }
        return result
    }

    private static func locate(in image: CGImage) throws -> (CGImage, ImportGrid) {
        var evidence = ImportGrid.Evidence()
        if let grid = ImportGrid.detect(image, evidence: &evidence) { return (image, grid) }
        let request = VNDetectRectanglesRequest()
        request.maximumObservations = 5
        request.minimumAspectRatio = 0.25
        request.minimumSize = 0.35
        request.quadratureTolerance = 30
        do { try VNImageRequestHandler(cgImage: image, options: [:]).perform([request]) }
        catch { throw Failure.stage("사진의 근무표 바깥 테두리 찾기", error.localizedDescription) }
        let source = CIImage(cgImage: image)
        let context = CIContext()
        func point(_ p: CGPoint) -> CIVector {
            CIVector(x: p.x * source.extent.width, y: p.y * source.extent.height)
        }
        let rectangles = (request.results ?? []).sorted {
            $0.boundingBox.width * $0.boundingBox.height > $1.boundingBox.width * $1.boundingBox.height
        }
        for rect in rectangles {
            let flat = source.applyingFilter("CIPerspectiveCorrection", parameters: [
                "inputTopLeft": point(rect.topLeft), "inputTopRight": point(rect.topRight),
                "inputBottomLeft": point(rect.bottomLeft), "inputBottomRight": point(rect.bottomRight)
            ])
            guard flat.extent.width >= 180, flat.extent.height >= 80,
                  flat.extent.width * flat.extent.height <= 10_000_000,
                  let candidate = context.createCGImage(flat, from: flat.extent),
                  let grid = ImportGrid.detect(candidate, evidence: &evidence) else { continue }
            return (candidate, grid)
        }
        throw Failure.grid(evidence)
    }
}
