// Leaflet is bundled with the app. Only an expanded picker requests visible OSM tiles.
export function createWorksitePicker(initial, onChange, signal) {
  const section = document.createElement('section');
  section.className = 'panel-section worksite-picker';
  section.innerHTML = `
    <h3>날씨 예보 근무지</h3>
    <small class="muted selected-site" aria-live="polite"></small>
    <details>
      <summary>지도에서 근무지 선택</summary>
      <p class="muted map-hint">지도를 눌러 근무지를 선택하세요. 방향키로 이동한 뒤 지도 중심을 선택할 수도 있어요.</p>
      <div class="worksite-map" role="region" aria-label="근무지 선택 지도"></div>
      <div class="worksite-actions">
        <button type="button" class="button secondary select-center" disabled>지도 중심 선택</button>
        <button type="button" class="button secondary retry-tiles" hidden>지도 다시 불러오기</button>
      </div>
      <p class="muted map-status" role="status"></p>
    </details>
    <button type="button" class="button secondary clear-site" hidden>근무지 해제</button>`;
  const details = section.querySelector('details');
  const container = section.querySelector('.worksite-map');
  const description = section.querySelector('.selected-site');
  const center = section.querySelector('.select-center');
  const clear = section.querySelector('.clear-site');
  const retry = section.querySelector('.retry-tiles');
  const status = section.querySelector('.map-status');
  let selected = initial ?? null;
  let map, marker, tiles;

  function renderSelection() {
    description.textContent = selected
      ? `위도 ${selected.latitude.toFixed(4)}°, 경도 ${selected.longitude.toFixed(4)}°`
      : '근무지를 선택하면 출퇴근 시간대 예보를 볼 수 있어요.';
    clear.hidden = !selected;
    if (!map) return;
    if (selected) {
      marker.setLatLng([selected.latitude, selected.longitude]).addTo(map);
    } else {
      marker.remove();
    }
  }
  function select(point) {
    const toCoord = n => Number(n.toFixed(4));
    selected = point ? { latitude: toCoord(point.lat), longitude: toCoord(point.wrap().lng) } : null;
    renderSelection();
    onChange(selected);
  }

  details.addEventListener('toggle', async () => {
    if (!details.open) return;
    if (map) { map.invalidateSize(); return; }
    try {
      await import('../map/leaflet.js');
      if (signal.aborted || !details.open || map) return;
      const L = window.L;
      map = L.map(container, {
        center: selected ? [selected.latitude, selected.longitude] : [36.4, 127.8],
        zoom: selected ? 15 : 7, minZoom: 2, maxZoom: 19, zoomControl: false,
        maxBounds: [[-85.0511, -180], [85.0511, 180]], maxBoundsViscosity: 1
      });
      map.attributionControl.setPrefix(false);
      L.control.zoom({ zoomInTitle: '지도 확대', zoomOutTitle: '지도 축소' }).addTo(map);
      marker = L.marker([0, 0], {
        interactive: false, keyboard: false, alt: '선택한 근무지',
        icon: L.icon({
          iconUrl: new URL('../map/images/marker-icon.png', import.meta.url).href,
          iconRetinaUrl: new URL('../map/images/marker-icon-2x.png', import.meta.url).href,
          iconSize: [25, 41], iconAnchor: [12, 41]
        })
      });
      tiles = L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
        maxZoom: 19, noWrap: true, keepBuffer: 0, updateWhenIdle: true,
        attribution: '© <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap contributors</a>'
      });
      tiles.on('loading', () => { status.textContent = ''; retry.hidden = true; });
      tiles.on('tileerror', () => {
        status.textContent = '일부 지도 영역을 불러올 수 없어요. 인터넷 연결을 확인해 주세요.';
        retry.hidden = false;
      });
      tiles.addTo(map);
      map.on('click', event => select(event.latlng));
      center.disabled = false;
      renderSelection();
    } catch {
      status.textContent = '지도를 열 수 없어요. 앱을 다시 열어 주세요.';
    }
  });
  center.addEventListener('click', () => select(map.getCenter()));
  clear.addEventListener('click', () => select(null));
  retry.addEventListener('click', () => tiles.redraw());
  signal.addEventListener('abort', () => map?.remove(), { once: true });
  renderSelection();
  return section;
}
