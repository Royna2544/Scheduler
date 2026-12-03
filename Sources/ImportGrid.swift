import Foundation
import CoreGraphics

/// Coordinates use the top-left pixel convention of CGImage.cropping(to:).
struct ImportGrid {
    let x: [Int]
    let y: [Int]
    let left: Int
    let divider: Int
    let footer: [Int]
    let raster: ImportRaster
    var days: Int { min(31, x.count - 1) }
    var rowCount: Int { y.count - 3 }

    func header(_ day: Int, _ line: Int) -> CGRect {
        rect(x[day - 1], y[line], x[day], y[line + 1])
    }
    func cell(_ row: Int, _ day: Int) -> CGRect { header(day, row + 2) }
    func name(_ row: Int) -> CGRect { rect(divider, y[row + 2], x[0], y[row + 3]) }
    func role(_ row: Int) -> CGRect { rect(left, y[row + 2], divider, y[row + 3]) }
    func rect(_ l: Int, _ t: Int, _ r: Int, _ b: Int) -> CGRect {
        CGRect(x: l, y: t, width: r - l, height: b - t)
    }

    struct Evidence {
        var readPixels = false
        var horizontalLines = 0
        var verticalLines = 0
        var adjacentDates = 0

        var description: String {
            if !readPixels { return "표의 격자를 찾기 전, 사진을 명암 이미지로 변환하지 못했어요." }
            if horizontalLines < 5 {
                return "근무표 본문 · 가로 경계선 \(horizontalLines)개를 찾았어요. 상단 날짜·요일 행부터 근무자 행까지 가로선이 이어지는 사진을 선택해 주세요."
            }
            if verticalLines < 30 {
                return "상단 날짜·요일 행과 첫 근무자 행 · 세로 경계선이 한 구간에서 최대 \(verticalLines)개 보였어요. 왼쪽 성명부터 마지막 날짜 열까지 포함해 주세요."
            }
            if adjacentDates < 28 {
                return "상단 날짜 행 · 일정한 간격으로 연속된 날짜 칸을 최대 \(adjacentDates)개 찾았어요. 1일부터 월말까지 28~31개 날짜 칸이 보이는지 확인해 주세요."
            }
            return "근무자 행 · 상단 날짜 칸 \(adjacentDates)개를 찾았지만, 그 아래 근무자 표의 가로·세로 경계가 이어지는 구간을 구분하지 못했어요."
        }
    }

    static func detect(_ image: CGImage) -> ImportGrid? {
        var evidence = Evidence()
        return detect(image, evidence: &evidence)
    }

    static func detect(_ image: CGImage, evidence: inout Evidence) -> ImportGrid? {
        guard let raster = ImportRaster(image) else { return nil }
        evidence.readPixels = true
        let w = raster.width, h = raster.height
        let step = max(1, w / 1200)
        var densities = [Int](repeating: 0, count: h)
        for y in 0..<h {
            for x in stride(from: 0, to: w, by: step) where raster.dark(x, y) { densities[y] += 1 }
        }
        guard let peak = densities.max(), peak * step > w * 3 / 10 else { return nil }
        let lines = centers(h) { densities[$0] * 100 > peak * 62 }
        evidence.horizontalLines = max(evidence.horizontalLines, lines.count)
        guard lines.count >= 5 else { return nil }
        let spacing = max(4, w / 480)
        for index in 0..<(lines.count - 3) {
            let top = lines[index], bottom = lines[index + 3]
            guard bottom - top >= 3 * spacing, bottom - top < h / 2 else { continue }
            func support(_ x: Int, _ a: Int, _ b: Int) -> Int {
                var hits = 0
                for y in (a+1)..<b where raster.dark(x, y) { hits += 1 }
                return 100 * hits / max(1, b - a - 1)
            }
            let vertical = centers(w) { support($0, top, bottom) > 80 }
            evidence.verticalLines = max(evidence.verticalLines, vertical.count)
            guard vertical.count >= 30 else { continue }
            for start in 1..<(vertical.count - 28) {
                let pitch = Double(vertical[start + 28] - vertical[start]) / 28
                guard pitch >= 5, pitch * 28 > Double(w) * 0.31 else { continue }
                var end = start
                while end + 1 < vertical.count,
                      abs(Double(vertical[end + 1] - vertical[end]) - pitch) < max(2.5, pitch * 0.20) {
                    end += 1
                }
                evidence.adjacentDates = max(evidence.adjacentDates, end - start)
                guard end - start >= 28 else { continue }
                let xs = Array(vertical[start...end])
                var main = [top]
                for b in lines.dropFirst(index + 1) {
                    let a = main[main.count - 1]
                    if b - a < spacing { continue }
                    let intact = xs.prefix(29).filter { support($0, a, b) >= 66 }.count
                    if intact < 20 { break }
                    main.append(b)
                }
                guard (4...303).contains(main.count) else { continue }
                let divider = vertical[start - 1]
                let left = start >= 2 ? vertical[start - 2] : max(0, divider - Int(pitch * 1.35))
                return Self(x: xs, y: main, left: left, divider: divider,
                            footer: lines.filter { $0 > main[main.count - 1] }, raster: raster)
            }
        }
        return nil
    }

    private static func centers(_ count: Int, where hit: (Int) -> Bool) -> [Int] {
        var result: [Int] = [], start: Int?
        for i in 0...count {
            if i < count && hit(i) {
                if start == nil { start = i }
            } else if let a = start {
                result.append((a + i - 1) / 2)
                start = nil
            }
        }
        return result
    }
}

struct ImportRaster {
    let width: Int
    let height: Int
    let light: [UInt8]

    init?(_ image: CGImage) {
        let w = image.width, h = image.height
        guard w > 0, h > 0, w <= 6000, h <= 6000, w * h <= 10_000_000 else { return nil }
        var rgba = [UInt8](repeating: 255, count: w * h * 4)
        let ok = rgba.withUnsafeMutableBytes { bytes -> Bool in
            let info = CGImageAlphaInfo.noneSkipLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
            guard let context = CGContext(data: bytes.baseAddress, width: w, height: h, bitsPerComponent: 8,
                                          bytesPerRow: w * 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: info) else { return false }
            context.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
            return true
        }
        guard ok else { return nil }
        width = w; height = h
        // Max-channel brightness ignores the yellow holiday fill and red cell comments.
        light = stride(from: 0, to: rgba.count, by: 4).map { max(rgba[$0], max(rgba[$0 + 1], rgba[$0 + 2])) }
    }

    func dark(_ x: Int, _ y: Int) -> Bool { light[y * width + x] < 133 }

    func glyph(_ rect: CGRect) -> ImportGlyph? {
        let inset = max(1, Int((min(rect.width, rect.height) * 0.065).rounded()))
        var l = max(0, Int(rect.minX) + inset), r = min(width, Int(rect.maxX) - inset)
        var t = max(0, Int(rect.minY) + inset), b = min(height, Int(rect.maxY) - inset)
        guard r > l, b > t else { return nil }
        func railRow(_ y: Int) -> Bool { (l..<r).filter { dark($0, y) }.count * 4 > 3 * (r - l) }
        func railCol(_ x: Int) -> Bool { (t..<b).filter { dark(x, $0) }.count * 4 > 3 * (b - t) }
        while t + 1 < b && railRow(t) { t += 1 }
        while t + 1 < b && railRow(b - 1) { b -= 1 }
        while l + 1 < r && railCol(l) { l += 1 }
        while l + 1 < r && railCol(r - 1) { r -= 1 }
        var histogram = [Int](repeating: 0, count: 256), sum = 0
        for y in t..<b { for x in l..<r {
            let v = Int(light[y * width + x]); histogram[v] += 1; sum += v
        } }
        let n = (r - l) * (b - t)
        var count = 0, lower = 0, threshold = 0, peak = 0.0
        for v in 0..<256 {
            count += histogram[v]; lower += histogram[v] * v
            guard count > 0, count < n else { continue }
            let delta = Double(lower) / Double(count) - Double(sum - lower) / Double(n - count)
            let score = Double(count) * Double(n - count) * delta * delta
            if score > peak { peak = score; threshold = v }
        }
        guard peak > Double(n * n) * 15 else { return nil }
        let cutoff = UInt8(min(180, threshold))
        var minX = r, minY = b, maxX = l - 1, maxY = t - 1
        for y in t..<b { for x in l..<r where light[y * width + x] <= cutoff {
            minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
        } }
        guard maxX > minX, maxY - minY >= 2 else { return nil }
        // The black tip of a red spreadsheet comment sometimes survives the color filter.
        // Remove it only when a gap separates a small upper-right speck from the glyph.
        if maxY - minY > 5 {
            var firstBlank: Int?, pixelsBeforeGap = 0, cornerOnly = true
            for y in minY...maxY {
                let pixels = (l..<r).filter { light[y * width + $0] <= cutoff }
                if pixels.isEmpty { if firstBlank == nil { firstBlank = y }; continue }
                if let gap = firstBlank {
                    if y - gap >= 2, gap - minY <= (b - t) * 23 / 100, cornerOnly,
                       pixelsBeforeGap <= max(3, n / 90) {
                        minY = y; minX = r; maxX = l - 1
                        for yy in minY...maxY { for x in l..<r where light[yy * width + x] <= cutoff {
                            minX = min(minX, x); maxX = max(maxX, x)
                        } }
                    }
                    break
                }
                pixelsBeforeGap += pixels.count
                if let first = pixels.first, first < l + (r - l) * 76 / 100 { cornerOnly = false }
            }
        }
        let w = maxX - minX + 1, h = maxY - minY + 1
        var bits = [Bool](); bits.reserveCapacity(w * h)
        for y in minY...maxY { for x in minX...maxX { bits.append(light[y * width + x] <= cutoff) } }
        return ImportGlyph(w, h, bits)
    }
}

struct ImportGlyph {
    private struct Signature {
        let ratio: Double
        let norm: [Double]
        func distance(_ other: Self) -> Double {
            var sum = 0.0
            for i in norm.indices { let d = norm[i] - other.norm[i]; sum += d * d }
            return sum / Double(norm.count) + 0.055 * abs(log(ratio / other.ratio))
        }
    }
    private let signatures: [Signature]

    init(_ w: Int, _ h: Int, _ bits: [Bool]) {
        var result = [Self.signature(w, h, bits)]
        // At low resolution, thresholding can remove one lightly inked edge row.
        if h > 5 {
            if bits.prefix(w).filter({ $0 }).count <= max(3, w / 5) {
                result.append(Self.signature(w, h - 1, Array(bits.dropFirst(w))))
            }
            if bits.suffix(w).filter({ $0 }).count <= max(3, w / 5) {
                result.append(Self.signature(w, h - 1, Array(bits.dropLast(w))))
            }
        }
        signatures = result
    }

    private static func signature(_ w: Int, _ h: Int, _ bits: [Bool]) -> Signature {
        let length = 20
        var sampled = [Double](repeating: 0, count: length * length)
        for y in 0..<length { for x in 0..<length {
            var count = 0
            for dy in 0..<4 { for dx in 0..<4 {
                let px = (2 * (x * 4 + dx) + 1) * w / (length * 8)
                let py = (2 * (y * 4 + dy) + 1) * h / (length * 8)
                if bits[py * w + px] { count += 1 }
            } }
            sampled[y * length + x] = Double(count) / 16
        } }
        var smooth = sampled
        for y in 0..<length { for x in 0..<length {
            let i = y * length + x
            let horizontal = sampled[y * length + max(0, x - 1)] + sampled[y * length + min(length - 1, x + 1)]
            let vertical = sampled[max(0, y - 1) * length + x] + sampled[min(length - 1, y + 1) * length + x]
            smooth[i] = (4 * sampled[i] + horizontal + vertical) / 8
        } }
        return Signature(ratio: Double(w) / Double(h), norm: smooth)
    }

    init?(_ encoded: String, _ width: Int, _ height: Int) {
        guard let data = Data(base64Encoded: encoded), data.count * 8 >= width * height else { return nil }
        let bytes = Array(data)
        let bits = (0..<(width * height)).map { (bytes[$0 / 8] & (1 << (7 - $0 % 8))) != 0 }
        self.init(width, height, bits)
    }

    func best(in references: [(String, ImportGlyph)]) -> String? {
        let sorted = references.map { (label, reference) -> (String, Double) in
            var distance = Double.infinity
            for a in signatures { for b in reference.signatures { distance = min(distance, a.distance(b)) } }
            return (label, distance)
        }.sorted { $0.1 < $1.1 }
        guard let best = sorted.first else { return nil }
        let margin = (sorted.dropFirst().first { $0.0 != best.0 }?.1 ?? 1) - best.1
        return best.1 < 0.029 || (best.1 < 0.058 && margin > 0.029) || (best.1 < 0.10 && margin > 0.085) ? best.0 : nil
    }
}

// Font samples for the printed form. No schedule or personal data is embedded.
enum ImportFont {
    typealias Sample = (String, Int, Int, String)
    private static func decode(_ samples: [Sample]) -> [(String, ImportGlyph)] {
        samples.compactMap { label, w, h, encoded in
            ImportGlyph(encoded, w, h).map { (label, $0) }
        }
    }
    static let marks = decode([
        ("○", 12, 12, "DwMMQCQDABgBgBABQDQCMMDw"),
        ("★", 12, 10, "AgBgBg//P8D4H4H4EIAE"),
        ("비", 10, 13, "AGEYRhGEfxhGEYR/EAQBAEA="),
        ("휴", 12, 13, "Agf+AAH4IEIEH4AA//EIEIEIEIA="),
        ("출장", 22, 11, "f4/IMAQnOBCAAMP/xIgQISPwAIAAfD8CCAAII/gfAA=="),
        ("연차", 22, 11, "eQISPH9IUCEhQISPAh3EHEAQ2RBENEAAEQAAR/gBAA=="),
        ("독휴", 22, 11, "P4BAAB/gAAAP4PwEBAv/D8AAAB/j/wCAEAAAQAgBAA=="),
        ("보상", 22, 11, "AIEIAAQj8BCAAKMAhIj+ISBAAIEAfP/CCAAIIAAfAA=="),
    ])
    static let weekdays = decode([
        ("화", 11, 11, "MJ/R8mNMaY3fIIQQn/ACAA=="),
        ("수", 10, 10, "DAMB4c7AwA/8MAwDAA=="),
        ("목", 10, 11, "f9A0Df8MP/AB/wDAMAg="),
        ("금", 10, 11, "f4AgCAIAv/AB/kCQJ/g="),
        ("토", 10, 10, "f9AH/f9AH/AAMAw/8A=="),
        ("일", 10, 11, "fPs8bxt8xAf8A3/YB/w="),
        ("월", 10, 11, "OLG+/fP/xAf8A3/YB/w="),
    ])
    static let digits = decode([
        ("1", 4, 10, "PzMzMzM="),
        ("1", 4, 9, "P/MzMzA="),
        ("1", 3, 9, "WSSS4A=="),
        ("2", 5, 10, "dmIRmZjHwA=="),
        ("2", 5, 9, "dMIzsxj4"),
        ("2", 5, 9, "dGIRERHw"),
        ("3", 6, 11, "+iiCOODjji8A"),
        ("3", 5, 9, "dMY3DDNw"),
        ("3", 5, 9, "dEIXBDFw"),
        ("4", 7, 10, "HHjxZs2TfwwQ"),
        ("4", 7, 9, "DDhxZsm/hgw="),
        ("4", 5, 9, "EYylS+I4"),
        ("5", 6, 11, "+gg+iDDDiy8A"),
        ("5", 5, 9, "/jHhhCPw"),
        ("5", 5, 9, "/CHohDFw"),
        ("6", 6, 11, "ezig+yjjjyeA"),
        ("6", 6, 9, "OQg+yijycA=="),
        ("7", 5, 10, "+MYxGMRjAA=="),
        ("7", 6, 9, "/CEEMIIYYA=="),
        ("8", 6, 11, "ciii+yiijycA"),
        ("8", 6, 9, "cyyycyjzeA=="),
        ("9", 6, 11, "eyijjj/Diy+A"),
        ("9", 5, 9, "duMdvCPw"),
    ])
    static let roles = decode([
        ("사복", 22, 11, "EYYYRh/hGGGMYf4x4MHmP/7YACHh/gGAGAYAYBgBgA=="),
        ("직원", 23, 11, "AcHu/YZsMwzYxg8zzAB82P/AADGf4H8AwcYBgYADA/g="),
        ("전체", 21, 11, "AYAb5BtCIAovD1KIEuJBdAIMoBClMAkogAFH4AI="),
    ])
}
