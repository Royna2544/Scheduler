import SwiftUI
import XCTest
@testable import Scheduler

final class ShiftAppearanceTests: XCTestCase {
    @MainActor
    func testCalendarShiftLabelsHaveReadableContrast() throws {
        for scheme in [ColorScheme.light, .dark] {
            for selected in [false, true] {
                for shift in Shift.allCases {
                    let swatches = HStack(spacing: 0) {
                        Color.clear.frame(width: 1, height: 1)
                        shift.homeInk(in: scheme).frame(width: 1, height: 1)
                    }
                    .background(selected ? HomeCalendarView.selectedDayFill : .clear)
                    .background(Color(uiColor: .systemBackground))
                    .environment(\.colorScheme, scheme)

                    let image = try XCTUnwrap(ImageRenderer(content: swatches).cgImage)
                    XCTAssertGreaterThanOrEqual(try contrast(of: image), 4.5,
                        "\(scheme) calendar, selected=\(selected), shift=\(shift)")
                }
            }
        }
    }

    // The two pixels contain the cell surface and its label after alpha compositing.
    private func contrast(of image: CGImage) throws -> Double {
        let space = try XCTUnwrap(CGColorSpace(name: CGColorSpace.linearSRGB))
        let context = try XCTUnwrap(CGContext(data: nil, width: 2, height: 1, bitsPerComponent: 8,
            bytesPerRow: 8, space: space, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
                | CGBitmapInfo.byteOrder32Big.rawValue))
        context.draw(image, in: CGRect(x: 0, y: 0, width: 2, height: 1))
        let pixels = try XCTUnwrap(context.data).assumingMemoryBound(to: UInt8.self)
        func luminance(at offset: Int) -> Double {
            (0.2126 * Double(pixels[offset]) + 0.7152 * Double(pixels[offset + 1])
             + 0.0722 * Double(pixels[offset + 2])) / 255
        }
        let surface = luminance(at: 0), label = luminance(at: 4)
        return (max(surface, label) + 0.05) / (min(surface, label) + 0.05)
    }
}
