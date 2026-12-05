const HOUR = 3_600_000;
const FORECAST_DAYS = 16;
const cacheKey = 'com.royna.sched.web.weather.v1';
const fields = ['temperature_2m', 'precipitation_probability', 'weather_code'];
const conditions = new Map([
  [0, '맑음'], [1, '대체로 맑음'], [2, '구름 조금'], [3, '흐림'],
  [45, '안개'], [48, '착빙성 안개'], [51, '약한 이슬비'], [53, '이슬비'], [55, '강한 이슬비'],
  [56, '약한 어는 이슬비'], [57, '강한 어는 이슬비'], [61, '약한 비'], [63, '비'], [65, '강한 비'],
  [66, '약한 어는 비'], [67, '강한 어는 비'], [71, '약한 눈'], [73, '눈'], [75, '강한 눈'],
  [77, '싸락눈'], [80, '약한 소나기'], [81, '소나기'], [82, '강한 소나기'],
  [85, '약한 눈 소나기'], [86, '강한 눈 소나기'], [95, '뇌우'], [96, '우박 동반 뇌우'], [99, '강한 우박 동반 뇌우']
]);

// Open-Meteo gives the probability for the hour ending at the timestamp.
function forecastHour(date) { return Math.ceil(date.getTime() / HOUR) * 3600; }

export function inForecastWindow(date, now) {
  const first = Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate()) / 1000;
  const hour = forecastHour(date);
  return hour >= first && hour < first + FORECAST_DAYS * 86400;
}

export function commuteTimeText(date, now) {
  const civilDay = d => Date.UTC(d.getFullYear(), d.getMonth(), d.getDate()) / 86400000;
  const days = civilDay(date) - civilDay(now);
  const prefix = days === 0 ? '오늘' : days === 1 ? '내일' : (date.getMonth() + 1) + '월 ' + date.getDate() + '일';
  const hour = date.getHours();
  return prefix + (hour < 12 ? ' 오전 ' : ' 오후 ') + (hour % 12 || 12) + '시' +
    (date.getMinutes() ? ' ' + date.getMinutes() + '분' : '');
}

export function weatherAt(hourly, date) {
  const index = hourly.time.indexOf(forecastHour(date));
  if (index < 0) return null;
  const parts = [];
  const condition = conditions.get(hourly.weather_code[index]);
  const temperature = hourly.temperature_2m[index];
  const chance = hourly.precipitation_probability[index];
  if (condition) parts.push(condition);
  if (Number.isFinite(temperature)) parts.push(Math.round(temperature) + '°C');
  if (Number.isFinite(chance) && chance >= 0 && chance <= 100) parts.push('☂️ ' + Math.round(chance) + '%');
  return parts.join(' · ') || null;
}

function validHourly(data) {
  const times = data?.time;
  return Array.isArray(times) && times.length > 0 && times.length <= FORECAST_DAYS * 24 &&
    times.every((v, i) => Number.isSafeInteger(v) && (!i || v > times[i - 1])) &&
    fields.every(field => Array.isArray(data[field]) && data[field].length === times.length);
}

export function createForecastClient({ fetchForecast = globalThis.fetch, clock = Date.now,
  storage = () => globalThis.localStorage } = {}) {
  let key, point, cached, request, retryAt = 0;

  function setSite(site) {
    const id = site ? [site.latitude.toFixed(4), site.longitude.toFixed(4)].join(',') : null;
    if (key === id) return;
    request?.abort();
    request = null;
    key = id;
    point = site;
    cached = null;
    retryAt = 0;
    try {
      if (key) {
        const item = JSON.parse(storage().getItem(cacheKey));
        if (item?.key === key && Number.isFinite(item.fetchedAt) && validHourly(item.hourly)) {
          cached = item;
          return;
        }
      }
      storage().removeItem(cacheKey);
    } catch { /* Private browsing can disable persistence. */ }
  }

  function snapshot() {
    const age = cached ? clock() - cached.fetchedAt : Infinity;
    return { hourly: age >= 0 && age < 24 * HOUR ? cached?.hourly : null,
      stale: age < 0 || age >= HOUR, unavailable: retryAt > clock() };
  }

  function update() {
    if (!point || request || !snapshot().stale || clock() < retryAt) return null;
    const controller = new AbortController();
    request = controller;
    const url = new URL('https://api.open-meteo.com/v1/forecast');
    url.search = new URLSearchParams({ latitude: point.latitude.toFixed(4), longitude: point.longitude.toFixed(4),
      hourly: fields.join(','), timezone: 'GMT', timeformat: 'unixtime', forecast_days: String(FORECAST_DAYS) });
    const timeout = setTimeout(() => controller.abort(), 12_000);
    return (async () => {
      try {
        const response = await fetchForecast(url, { signal: controller.signal, credentials: 'omit', referrerPolicy: 'no-referrer' });
        if (!response.ok) throw new Error('Forecast unavailable');
        const { hourly } = await response.json();
        if (!validHourly(hourly)) throw new Error('Invalid hourly forecast');
        if (controller !== request) return;
        cached = { key, fetchedAt: clock(), hourly };
        try { storage().setItem(cacheKey, JSON.stringify(cached)); } catch { /* Keep the in-memory forecast. */ }
      } catch {
        if (controller === request) retryAt = clock() + 5 * 60_000;
      } finally {
        clearTimeout(timeout);
        if (controller === request) request = null;
      }
    })();
  }

  return { setSite, snapshot, update };
}
