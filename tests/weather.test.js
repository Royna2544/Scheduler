import test from 'node:test';
import assert from 'node:assert/strict';
import { createForecastClient, inForecastWindow, weatherAt, commuteTimeText } from '../src/weather.js';

const time = Date.parse('2027-01-01T09:00:00Z');
const point = { latitude: 37.444444, longitude: 127 };
const hourly = { time: [time / 1000, time / 1000 + 3600], weather_code: [0, 95],
  temperature_2m: [6.1, -4.7], precipitation_probability: [0, 82] };
const response = () => ({ ok: true, json: async () => ({ hourly }) });
function memoryStorage() {
  const entries = new Map();
  return { getItem: key => entries.get(key) ?? null, setItem: (key, value) => entries.set(key, value),
    removeItem: key => entries.delete(key) };
}

test('joins the preceding-hour probability and corresponding weather, preserving zero and missing values', () => {
  assert.equal(weatherAt(hourly, new Date(time - 30 * 60_000)), '맑음 · 6°C · ☂️ 0%');
  assert.equal(weatherAt(hourly, new Date(time)), '맑음 · 6°C · ☂️ 0%');
  assert.equal(weatherAt(hourly, new Date(time + 30 * 60_000)), '뇌우 · -5°C · ☂️ 82%');
  assert.equal(weatherAt(hourly, new Date(time + 4 * 3_600_000)), null);
  assert.equal(weatherAt({ ...hourly, weather_code: [null], precipitation_probability: [null],
    temperature_2m: [null] }, new Date(time)), null);
  assert.equal(weatherAt({ ...hourly, precipitation_probability: [null] }, new Date(time)), '맑음 · 6°C');
  const now = new Date(time);
  assert.ok(inForecastWindow(new Date('2027-01-16T23:00:00Z'), now));
  assert.equal(inForecastWindow(new Date('2027-01-16T23:30:00Z'), now), false);
  assert.equal(commuteTimeText(new Date(2027, 0, 1, 8, 30), new Date(2026, 11, 31, 18)), '내일 오전 8시 30분');
});

test('requests only the worksite, caches by location and retains usable stale data through an outage', async () => {
  const memory = memoryStorage();
  let now = time;
  const options = { clock: () => now, storage: () => memory };
  const urls = [];
  const client = createForecastClient({ ...options, fetchForecast: async url => { urls.push(url); return response(); } });
  client.setSite(null);
  assert.equal(client.update(), null);
  client.setSite(point);
  const loading = client.update();
  assert.equal(client.update(), null);
  await loading;
  assert.equal(client.update(), null);
  assert.deepEqual(client.snapshot().hourly, hourly);
  assert.equal(urls.length, 1);
  assert.deepEqual(Object.fromEntries(urls[0].searchParams), { latitude: '37.4444', longitude: '127.0000',
    hourly: 'temperature_2m,precipitation_probability,weather_code', timezone: 'GMT', timeformat: 'unixtime', forecast_days: '16' });

  const offline = createForecastClient({ ...options, fetchForecast: async () => { throw new Error('offline'); } });
  offline.setSite(point);
  assert.equal(offline.update(), null);
  now += 61 * 60_000;
  await offline.update();
  assert.deepEqual(offline.snapshot(), { hourly, stale: true, unavailable: true });
  assert.equal(offline.update(), null);
  now += 24 * 3_600_000;
  assert.equal(offline.snapshot().hourly, null);
  offline.setSite({ ...point, longitude: 129 });
  assert.equal(offline.snapshot().hourly, null);
});

test('an in-flight result cannot replace forecasts after a location change or removal', async () => {
  const memory = memoryStorage();
  let deliver;
  const client = createForecastClient({ storage: () => memory, fetchForecast: () => new Promise(ok => { deliver = ok; }) });
  client.setSite(point);
  const loading = client.update();
  client.setSite({ latitude: 33, longitude: 126 });
  deliver(response());
  await loading;
  assert.equal(client.snapshot().hourly, null);
  const latest = client.update();
  deliver(response());
  await latest;
  assert.deepEqual(client.snapshot().hourly, hourly);
  client.setSite(null);
  client.setSite({ latitude: 33, longitude: 126 });
  assert.equal(client.snapshot().hourly, null);
});
