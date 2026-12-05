import MapKit
import SwiftUI

extension WeatherLocation {
    var coordinateLabel: String {
        String(format: "%.4f, %.4f", latitude, longitude)
    }

    fileprivate var mapCoordinate: CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
    }
}

struct WorksitePicker: View {
    let initial: WeatherLocation?
    let onApply: (WeatherLocation) -> Void
    @State private var selection: WeatherLocation?
    @State private var camera: MapCameraPosition
    @State private var center: CLLocationCoordinate2D

    init(initial: WeatherLocation?, onApply: @escaping (WeatherLocation) -> Void) {
        self.initial = initial
        self.onApply = onApply
        let center = initial?.mapCoordinate ?? CLLocationCoordinate2D(latitude: 36.35, longitude: 127.8)
        let span = initial == nil ? 5.0 : 0.03
        let region = MKCoordinateRegion(center: center, span: MKCoordinateSpan(latitudeDelta: span, longitudeDelta: span))
        _selection = State(initialValue: initial)
        _center = State(initialValue: center)
        _camera = State(initialValue: .region(region))
    }

    var body: some View {
        GuardedEditor(isDirty: selection != initial, canSave: selection != nil,
                      message: "선택한 근무지를 설정에 적용해요.", onSave: applySelection) { close in
            NavigationStack {
                VStack(spacing: 0) {
                    MapReader { proxy in
                        Map(position: $camera, interactionModes: [.pan, .zoom]) {
                            if let selection {
                                Marker("근무지", coordinate: selection.mapCoordinate)
                            }
                        }
                        .onMapCameraChange { center = $0.region.center }
                        .onTapGesture { point in
                            if let coordinate = proxy.convert(point, from: .local) {
                                select(coordinate)
                            }
                        }
                    }
                    VStack(spacing: 8) {
                        Text(selection?.coordinateLabel ?? "지도에서 근무지를 눌러 주세요.")
                            .font(.subheadline).foregroundStyle(.secondary)
                        Button("지도 중심을 근무지로 선택") { select(center) }
                    }
                    .padding()
                }
                .navigationTitle("근무지 선택")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("닫기", action: close) }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("적용", action: applySelection).disabled(selection == nil)
                    }
                }
            }
        }
    }

    private func select(_ coordinate: CLLocationCoordinate2D) {
        guard CLLocationCoordinate2DIsValid(coordinate) else { return }
        selection = WeatherLocation(latitude: coordinate.latitude, longitude: coordinate.longitude)
    }

    private func applySelection() {
        if let selection { onApply(selection) }
    }
}
