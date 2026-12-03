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

struct ImportDraft {
    var year: Int
    var month: Int
    var people: [Person]
    var observedWeekdays: [Int: String]
    var printedLastDay: Int?
    var notes: [String]
    var counts: [ImportCount] = []

    var warnings: [String] {
        var result = notes
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 0)!
        guard (1...9999).contains(year), (1...12).contains(month),
              let first = cal.date(from: DateComponents(year: year, month: month, day: 1)),
              let n = cal.range(of: .day, in: .month, for: first)?.count else { return result + ["연월을 확인해 주세요."] }
        if let last = printedLastDay, last != n {
            result.append("사진은 \(last)일까지이고 선택한 달은 \(n)일까지예요.")
        }
        let weekdays = ["일", "월", "화", "수", "목", "금", "토"]
        let start = cal.component(.weekday, from: first) - 1
        let wrong = observedWeekdays.keys.sorted().filter { day in
            !(1...n).contains(day) || weekdays[(start + day - 1) % 7] != observedWeekdays[day]
        }
        if !wrong.isEmpty {
            result.append("사진과 달력의 요일이 다른 날 · " + wrong.map { "\($0)일" }.joined(separator: ", "))
        }
        let missing = people.reduce(0) { total, person in
            total + (0..<n).filter { i in
                i >= person.marks.count || person.marks[i].isEmpty || person.marks[i] == "?"
            }.count
        }
        if missing > 0 { result.append("판독 확인이 필요한 근무 칸 · \(missing)개") }
        let mismatched = counts.filter { c in
            (1...n).contains(c.day) && people.filter {
                $0.role == c.role && $0.marks.count >= c.day && $0.marks[c.day - 1] == c.mark
            }.count != c.value
        }
        for day in Set(mismatched.map(\.day)).sorted() {
            let lines = mismatched.filter { $0.day == day }.map {
                let group = $0.role == .staff ? "직원" : "사복"
                let duty = $0.mark == "○" ? "주간" : "야간"
                return "\(group) \(duty) 표 \($0.value)명"
            }
            result.append("\(day)일 인원 확인 · " + lines.joined(separator: ", "))
        }
        return result
    }
}

enum ImportRecognizer {
    enum Failure: LocalizedError {
        case grid, image
        var errorDescription: String? {
            switch self {
            case .grid: return "날짜 격자를 찾을 수 없어요. 제목과 근무표 전체가 정면으로 보이는 사진을 선택해 주세요."
            case .image: return "사진을 읽을 수 없어요."
            }
        }
    }

    static func recognize(_ input: CGImage) throws -> ImportDraft {
        let (image, grid) = try locate(in: input)
        var notes: [String] = []
        let headingBounds = CGRect(x: 0, y: 0, width: image.width, height: grid.y[0])
        let heading = try image.cropping(to: headingBounds).map {
            try text(in: $0).map(\.word).joined(separator: " ")
        } ?? ""
        let year = firstInt(#"(?<![0-9])((?:19|20|21)[0-9]{2})(?:\s*년)?"#, in: heading)
        let month = firstInt(#"(?<![0-9])(1[0-2]|0?[1-9])\s*월"#, in: heading)
        if year == nil { notes.append("사진에서 연도를 확인하지 못했어요. 연도를 직접 확인해 주세요.") }
        if month == nil { notes.append("사진에서 월을 확인하지 못했어요. 월을 직접 확인해 주세요.") }

        let days = Array(1...grid.days)
        let columns = try atlas(days.map { grid.header($0, 0) }, image)
        let wrongColumns = days.filter { d in Int(columns[d - 1]).map { $0 != d } ?? false }
        if !wrongColumns.isEmpty {
            notes.append("날짜 번호를 확인해 주세요 · " + wrongColumns.map { "\($0)일" }.joined(separator: ", "))
        }
        if Int(columns.last ?? "") != grid.days { notes.append("사진에서 마지막 날짜 숫자를 확인해 주세요.") }
        let weekdayRects = days.map { grid.header($0, 1) }
        let rawWeekdays = try atlas(weekdayRects, image)
        var observed: [Int: String] = [:]
        for (i, rect) in weekdayRects.enumerated() {
            let word = grid.raster.glyph(rect)?.best(in: ImportFont.weekdays) ?? rawWeekdays[i]
            if ["월", "화", "수", "목", "금", "토", "일"].contains(word) { observed[i + 1] = word }
        }
        if observed.count < grid.days {
            notes.append("사진에서 요일 \(observed.count)/\(grid.days)개를 확인했어요. 연월을 확인해 주세요.")
        }

        let rows = Array(0..<grid.rowCount)
        let names = try atlas(rows.map(grid.name), image)
        let roles = try atlas(rows.map(grid.role), image)
        var unresolved: [CGRect] = [], positions: [(Int, Int)] = []
        var people: [Person] = []
        for r in rows {
            let word = names[r].trimmingCharacters(in: .whitespacesAndNewlines)
            if word.isEmpty { notes.append("\(r + 1)번째 행 이름을 확인해 주세요.") }
            let roleGlyph = grid.raster.glyph(grid.role(r))
            let shape = roleGlyph?.best(in: ImportFont.roles)
            let role: PersonRole
            if shape == "사복" || roles[r].contains("사복") || roles[r].contains("사회복무") {
                role = .service
            } else {
                role = .staff
                if shape != "직원", !roles[r].contains("직원"), Int(roles[r]) == nil,
                   roleGlyph?.best(in: ImportFont.digits) == nil {
                    notes.append("\(r + 1)번째 행의 직원·사복 구분을 확인해 주세요.")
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
        let fallback = try atlas(unresolved, image)
        for (i, position) in positions.enumerated() {
            people[position.0].marks[position.1] = normalizedMark(fallback[i])
        }
        let counts = try summary(in: image, grid: grid)
        if counts.isEmpty { notes.append("하단 근무인원 집계를 읽지 못했어요.") }
        else if counts.count < 4 * days.count { notes.append("하단 집계 \(4 * days.count)칸 중 \(counts.count)칸을 읽었어요.") }
        let now = Calendar(identifier: .gregorian).dateComponents([.year, .month], from: Date())
        return ImportDraft(year: year ?? now.year ?? 2000, month: month ?? now.month ?? 1, people: people,
                           observedWeekdays: observed, printedLastDay: grid.days, notes: notes, counts: counts)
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

    private static func summary(in image: CGImage, grid: ImportGrid) throws -> [ImportCount] {
        let gap = max(3, (grid.y.last! - grid.y[2]) / max(1, grid.rowCount) / 2)
        var bounds: [Int] = []
        for y in grid.footer where bounds.last.map({ y - $0 > gap }) ?? true { bounds.append(y) }
        guard bounds.count >= 7 else { return [] }
        let labels = (0..<6).map { grid.rect(grid.divider, bounds[$0], grid.x[0], bounds[$0 + 1]) }
        let words = try atlas(labels, image)
        let expected = ["직원", "사복", "전체", "직원", "사복", "전체"]
        let guards = labels.indices.filter {
            words[$0] == expected[$0] || grid.raster.glyph(labels[$0])?.best(in: ImportFont.roles) == expected[$0]
        }
        guard guards.count >= 3 else { return [] }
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
        for (i, word) in try atlas(rects, image).enumerated() {
            if let value = Int(word), (0...99).contains(value) { entries.append(entry(missing[i].0, missing[i].1, value)) }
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
    private static func atlas(_ areas: [CGRect], _ image: CGImage) throws -> [String] {
        let width = 176, height = 72, perPage = 24
        var result = [String](repeating: "", count: areas.count)
        for start in stride(from: 0, to: areas.count, by: perPage) {
            let count = min(perPage, areas.count - start), h = count * height
            guard let context = CGContext(data: nil, width: width, height: h, bitsPerComponent: 8, bytesPerRow: 0,
                                          space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else {
                throw Failure.image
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
            guard let page = context.makeImage() else { throw Failure.image }
            let words = try text(in: page).sorted { $0.box.minX < $1.box.minX }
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
        if let grid = ImportGrid.detect(image) { return (image, grid) }
        let request = VNDetectRectanglesRequest()
        request.maximumObservations = 5
        request.minimumAspectRatio = 0.25
        request.minimumSize = 0.35
        request.quadratureTolerance = 30
        try VNImageRequestHandler(cgImage: image, options: [:]).perform([request])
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
                  let grid = ImportGrid.detect(candidate) else { continue }
            return (candidate, grid)
        }
        throw Failure.grid
    }
}
