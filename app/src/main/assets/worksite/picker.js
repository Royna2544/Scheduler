"use strict";

const query = new URLSearchParams(location.search);
const latitude = Number(query.get("lat"));
const longitude = Number(query.get("lon"));
const hasSelection = query.has("lat") && query.has("lon") &&
  Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180;
const map = L.map("map", {
  minZoom: 2,
  maxZoom: 19,
  maxBounds: [[-85.0511, -180], [85.0511, 180]],
  maxBoundsViscosity: 1,
}).setView(hasSelection ? [latitude, longitude] : [36.4, 127.8], hasSelection ? 15 : 6);

// A dialog WebView can finish loading before Compose gives it a viewport.
function refreshMapSize() {
  const element = map.getContainer();
  const size = map.getSize();
  if (size.x !== element.clientWidth || size.y !== element.clientHeight) map.invalidateSize();
}
window.setMapViewport = (nativeWidth, nativeHeight) => {
  const cssWidth = document.documentElement.clientWidth || nativeWidth / window.devicePixelRatio;
  map.getContainer().style.setProperty("--map-height", (nativeHeight * cssWidth / nativeWidth) + "px");
  refreshMapSize();
};
if (window.ResizeObserver) {
  new ResizeObserver(refreshMapSize).observe(map.getContainer());
}

map.attributionControl.setPrefix(false);
map.zoomControl.getContainer().querySelector(".leaflet-control-zoom-in").setAttribute("aria-label", "확대");
map.zoomControl.getContainer().querySelector(".leaflet-control-zoom-out").setAttribute("aria-label", "축소");

const tileError = document.getElementById("tile-error");
const layer = L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
  maxZoom: 19,
  noWrap: true,
  attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
}).on("loading", () => { tileError.hidden = true; })
  .on("tileerror", () => { tileError.hidden = false; })
  .addTo(map);
tileError.querySelector("button").addEventListener("click", () => layer.redraw());

let marker;
function drawSelection(point) {
  if (marker) marker.setLatLng(point);
  else marker = L.circleMarker(point, {
    radius: 8, fillOpacity: 1, fillColor: "#006c60", color: "white", weight: 3, interactive: false,
  }).addTo(map);
}
if (hasSelection) drawSelection([latitude, longitude]);

function select(point) {
  const wrapped = point.wrap();
  if (Math.abs(wrapped.lat) > 85.0511) return;
  drawSelection(wrapped);
  const params = new URLSearchParams({ lat: wrapped.lat.toFixed(5), lon: wrapped.lng.toFixed(5) });
  location.assign("/pick?" + params);
}
map.on("click", event => select(event.latlng));

const centerControl = L.control({ position: "bottomleft" });
centerControl.onAdd = () => {
  const box = L.DomUtil.create("div", "leaflet-bar");
  const button = L.DomUtil.create("button", "center-button", box);
  button.type = "button";
  button.textContent = "지도 중심 선택";
  L.DomEvent.disableClickPropagation(box);
  button.addEventListener("click", () => select(map.getCenter()));
  return box;
};
centerControl.addTo(map);
