import { personLocation, reading } from './ocr-diagnostics.js';

const storageKey = 'com.royna.sched.web.v1';
const shiftMarks = { day: '○', night: '★' };
const weekdays = ['일', '월', '화', '수', '목', '금', '토'];
const markLabels = new Map([['○', '주간'], ['★', '야간'], ['비', '비번'], ['휴', '휴무'], ['?', '미확인']]);

export function defaultProfile() {
  return { myName: '', aliases: {}, dayStart: 510, nightStart: 1050, titleTemplate: '[아성전자] {근무}근무', worksite: null };
}

export function localDate(year, month, day) {
  // setFullYear also preserves input years from 1 through 99.
  const date = new Date(2000, 0, 1);
  date.setFullYear(year, month - 1, day);
  return date;
}

function midnight(date) {
  return localDate(date.getFullYear(), date.getMonth() + 1, date.getDate());
}

function civilDayNumber(date) {
  const utc = new Date(0);
  utc.setUTCFullYear(date.getFullYear(), date.getMonth(), date.getDate());
  return utc.getTime() / 86400000;
}

export function monthKey(date) {
  return String(date.getFullYear()).padStart(4, '0') + '-' + String(date.getMonth() + 1).padStart(2, '0');
}

export function dayKey(date) {
  return monthKey(date) + '-' + String(date.getDate()).padStart(2, '0');
}

export function markLabel(mark) {
  return markLabels.get(mark) ?? mark ?? '';
}

export function markOn(person, date) {
  return person?.marks?.[date.getDate() - 1] ?? null;
}

export function displayName(person, profile) {
  const alias = Object.hasOwn(profile.aliases, person.name) ? profile.aliases[person.name].trim() : '';
  return person.role === 'staff' && alias && alias !== person.name ? alias + ' (' + person.name + ')' : person.name;
}

export function adjacent(slot, delta) {
  const offset = (slot.shift === 'night' ? 1 : 0) + delta;
  const date = midnight(slot.date);
  date.setDate(date.getDate() + Math.floor(offset / 2));
  return { date, shift: offset % 2 === 0 ? 'day' : 'night' };
}

export function startOfSlot(slot, profile) {
  const date = midnight(slot.date);
  const minutes = slot.shift === 'day' ? profile.dayStart : profile.nightStart;
  date.setHours(Math.floor(minutes / 60), minutes % 60, 0, 0);
  return date;
}

export function endOfSlot(slot, profile) {
  return startOfSlot(adjacent(slot, 1), profile);
}

export function activeSlot(now, profile) {
  const day = { date: midnight(now), shift: 'day' };
  if (now < startOfSlot(day, profile)) return adjacent(day, -1);
  const night = { date: day.date, shift: 'night' };
  return now < startOfSlot(night, profile) ? day : night;
}

function myRow(state, date) {
  return state.rosters[monthKey(date)]?.people.find(row => row.name === state.profile.myName);
}

function myMark(state, date) {
  return markOn(myRow(state, date), date);
}

export function isMyShift(state, slot) {
  return myMark(state, slot.date) === shiftMarks[slot.shift];
}

export function nextPersonalSlot(state, now = new Date()) {
  if (!state.profile.myName.trim()) return null;
  let slot = adjacent(activeSlot(now, state.profile), 1);
  for (;;) {
    const mark = myMark(state, slot.date);
    if (!mark?.trim() || mark === '?') return null;
    if (mark === shiftMarks[slot.shift]) return slot;
    slot = adjacent(slot, 1);
  }
}

export function nextLeaveTarget(state, now = new Date()) {
  if (isMyShift(state, activeSlot(now, state.profile))) return null;
  const next = nextPersonalSlot(state, now);
  if (!next) return null;
  const { name, role } = myRow(state, next.date);
  return { ...next, name, role };
}

export function applyAnnualLeave(state, target, now = new Date()) {
  // The shift may have started or another tab may have edited the roster during confirmation.
  const next = nextLeaveTarget(state, now);
  if (!next || next.name !== target.name || next.shift !== target.shift || dayKey(next.date) !== dayKey(target.date)) {
    throw new Error('다음 근무가 변경됐어요. 근무표를 다시 확인해 주세요.');
  }
  return applyDayChanges(state, target.date, [{
    name: target.name, role: target.role, before: shiftMarks[target.shift], after: '연차'
  }]);
}

export function commuteTimes(state, now = new Date()) {
  const active = activeSlot(now, state.profile);
  const next = nextPersonalSlot(state, now);
  const departing = isMyShift(state, active) ? active : next;
  return {
    start: next ? startOfSlot(next, state.profile) : null,
    end: departing ? endOfSlot(departing, state.profile) : null
  };
}

function remaining(from, until) {
  const total = Math.max(0, Math.ceil((until - from) / 60000));
  const days = Math.floor(total / 1440);
  const hours = Math.floor(total / 60) % 24;
  const minutes = total % 60;
  const parts = [];
  if (days) parts.push(days + '일');
  if (hours) parts.push(hours + '시간');
  if (!days && minutes) parts.push(minutes + '분');
  return parts.join(' ') || '0분';
}

export function personalLabel(state, now = new Date()) {
  const current = activeSlot(now, state.profile);
  if (isMyShift(state, current)) return '내 근무 · ' + markLabel(shiftMarks[current.shift]);
  const today = myMark(state, now);
  if (today?.trim() && !['○', '★', '?'].includes(today)) return '내 근무 · 오늘 ' + markLabel(today);
  const next = nextPersonalSlot(state, now);
  return next ? '내 근무 · ' + markLabel(shiftMarks[next.shift]) : '내 근무';
}

export function personalStatus(state, now = new Date()) {
  if (!Object.keys(state.rosters).length) return '근무표를 가져와 주세요';
  if (!state.profile.myName.trim()) return '내 이름을 선택해 주세요';
  const current = activeSlot(now, state.profile);
  if (isMyShift(state, current)) {
    return '퇴근까지 ' + remaining(now, endOfSlot(current, state.profile));
  }
  const next = nextPersonalSlot(state, now);
  if (next) return remaining(now, startOfSlot(next, state.profile)) + ' 뒤 출근';
  const mark = myMark(state, now);
  if (mark == null) return '내 근무표가 없어요';
  if (!mark.trim() || mark === '?') return '근무표 확인 필요';
  if (mark === '○' || mark === '★') return '예정된 근무가 없어요';
  return '오늘은 ' + markLabel(mark);
}

export function nextShiftDetail(state, now = new Date()) {
  const next = nextPersonalSlot(state, now);
  if (!next) return null;
  const date = next.date;
  const days = civilDayNumber(date) - civilDayNumber(now);
  if (days <= 0) return null;
  const when = (date.getMonth() + 1) + '월 ' + date.getDate() + '일 (' + weekdays[date.getDay()] + ')';
  return '다음 근무: ' + when + ' ' + markLabel(shiftMarks[next.shift]) + ' · ' + days + '일 남음';
}

export function rosterError(roster, sourceIndices = null) {
  if (!roster || !Number.isInteger(roster.year) || roster.year < 1 || roster.year > 9999 ||
      !Number.isInteger(roster.month) || roster.month < 1 || roster.month > 12) return '연월 입력란 · 연도 ' +
        reading(roster?.year) + ', 월 ' + reading(roster?.month) + ' / 연도 1~9999, 월 1~12 범위로 입력해 주세요.';
  if (!Array.isArray(roster.people) || !roster.people.length) return '근무자가 한 명 이상 필요해요.';
  const dayCount = localDate(roster.year, roster.month + 1, 0).getDate();
  const names = new Map();
  for (const [index, person] of roster.people.entries()) {
    const location = personLocation(sourceIndices ? sourceIndices[index] : index,
      typeof person?.name === 'string' ? person.name : '', index);
    if (!person || typeof person.name !== 'string' || !person.name.trim()) return location + ' 2열 (성명) · 이름을 입력해 주세요.';
    const name = person.name.trim();
    if (names.has(name)) return location + ' 2열 (성명) · 이름이 ' + names.get(name) + '의 이름과 같아요.';
    names.set(name, location);
    if (!['staff', 'service'].includes(person.role)) return location + ' 1열 (구분) · 입력 ' +
      reading(person.role) + ' / 직원 또는 사복을 선택해 주세요.';
    if (!Array.isArray(person.marks) || person.marks.length !== dayCount) return location +
      ' 날짜별 근무 칸 · 입력 ' + (Array.isArray(person.marks) ? person.marks.length : 0) + '칸 / 예상 ' + dayCount + '칸';
    const invalid = Array.from(person.marks).findIndex(mark => typeof mark !== 'string');
    if (invalid >= 0) return location + ' ' + (invalid + 3) + '열 (' + roster.month + '월 ' + (invalid + 1) +
      '일 근무 칸) · ' + reading(person.marks[invalid]) + ' / 근무 기호 또는 원문을 입력해 주세요.';
  }
  return null;
}

function record(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

function stateError(state) {
  if (!record(state) || !record(state.rosters) || !record(state.profile)) return '근무표 저장 형식을 확인해 주세요.';
  for (const [key, roster] of Object.entries(state.rosters)) {
    const error = rosterError(roster);
    if (error) return error;
    if (key !== monthKey(localDate(roster.year, roster.month, 1))) return '근무표의 연월이 일치하지 않아요.';
  }
  const p = state.profile;
  if (typeof p.myName !== 'string' || !record(p.aliases) ||
      !Object.values(p.aliases).every(value => typeof value === 'string') || typeof p.titleTemplate !== 'string') {
    return '이름과 캘린더 제목 설정을 확인해 주세요.';
  }
  if (!Number.isInteger(p.dayStart) || !Number.isInteger(p.nightStart) ||
      p.dayStart < 0 || p.nightStart > 1439 || p.dayStart >= p.nightStart) return '주간 시작이 야간 시작보다 빨라야 해요.';
  return null;
}

function decode(raw) {
  try {
    const state = JSON.parse(raw);
    if (stateError(state)) return null;
    const site = state.profile.worksite;
    if (!site || !Number.isFinite(site.latitude) || Math.abs(site.latitude) > 90 ||
        !Number.isFinite(site.longitude) || Math.abs(site.longitude) > 180) state.profile.worksite = null;
    return state;
  } catch {
    return null;
  }
}

export function loadState() {
  try {
    const raw = globalThis.localStorage.getItem(storageKey);
    if (raw !== null) {
      const restored = decode(raw);
      if (restored) return restored;
    }
  } catch {
    // Some privacy modes disallow storage access. The current tab can still display the app.
  }
  return { rosters: {}, profile: defaultProfile() };
}

export function saveState(state) {
  const error = stateError(state);
  if (error) throw new Error(error);
  try {
    const storage = globalThis.localStorage;
    const encoded = JSON.stringify(state);
    const previous = storage.getItem(storageKey);
    if (previous !== null && !decode(previous)) {
      // Keep the original bytes even if a later write is over quota.
      storage.setItem(storageKey + '.recovery', previous);
    }
    storage.setItem(storageKey, encoded);
  } catch {
    throw new Error('이 브라우저에 저장할 수 없어요. 저장 공간과 사이트 데이터 설정을 확인해 주세요.');
  }
  return state;
}

function textValue(value) {
  return value.replaceAll('\\', '\\\\').replace(/\r\n|\r|\n/g, '\\n')
    .replace(/[\u0000-\u0008\u000A-\u001F\u007F]/g, '').replaceAll(';', '\\;').replaceAll(',', '\\,');
}

function folded(line) {
  let result = '', used = 0;
  for (const character of line) {
    const code = character.codePointAt(0);
    const length = code < 0x80 ? 1 : code < 0x800 ? 2 : code < 0x10000 ? 3 : 4;
    if (used + length > 75) {
      result += '\r\n ';
      used = 1;
    }
    result += character;
    used += length;
  }
  return result;
}

function utcStamp(date) {
  return date.toISOString().replace(/[-:]/g, '').replace(/\.\d{3}Z$/, 'Z');
}

export function buildICS(state, now = new Date()) {
  const { profile, rosters } = state;
  if (!profile.myName.trim()) throw new Error('설정에서 내 이름을 먼저 선택해 주세요.');
  const lines = ['BEGIN:VCALENDAR', 'VERSION:2.0', 'PRODID:-//Royna//Scheduler//KO', 'CALSCALE:GREGORIAN'];
  const stamp = utcStamp(now);
  let count = 0;
  for (const key of Object.keys(rosters).sort()) {
    const roster = rosters[key];
    const person = roster.people.find(row => row.name === profile.myName);
    if (!person) continue;
    person.marks.forEach((mark, index) => {
      if (mark !== '○' && mark !== '★') return;
      const date = localDate(roster.year, roster.month, index + 1);
      const slot = { date, shift: mark === '○' ? 'day' : 'night' };
      const title = (profile.titleTemplate || defaultProfile().titleTemplate).replaceAll('{근무}', markLabel(mark));
      lines.push('BEGIN:VEVENT', 'UID:' + dayKey(date) + '-' + encodeURIComponent(person.name) + '@com.royna.sched',
        'DTSTAMP:' + stamp, 'DTSTART:' + utcStamp(startOfSlot(slot, profile)), 'DTEND:' + utcStamp(endOfSlot(slot, profile)),
        'SUMMARY:' + textValue(title), 'END:VEVENT');
      count++;
    });
  }
  if (!count) throw new Error('등록된 근무표에 내보낼 주간·야간 근무가 없어요.');
  lines.push('END:VCALENDAR');
  return lines.map(folded).join('\r\n') + '\r\n';
}

export function applyDayChanges(state, date, changes) {
  const key = monthKey(date), index = date.getDate() - 1;
  const roster = state.rosters[key];
  if (!roster) throw new Error('이 달의 근무표가 없어요.');
  const rows = new Map(roster.people.map(person => [person.name, person]));
  const patches = new Map();
  for (const { name, role, before, after } of changes) {
    const person = rows.get(name);
    const current = person?.marks[index];
    if (!person || person.role !== role || (current !== before && current !== after)) {
      throw new Error(`${name}의 근무표가 변경됐어요. 날짜를 다시 열어 확인해 주세요.`);
    }
    if (!after.trim()) throw new Error(`${name}의 근무를 입력해 주세요.`);
    patches.set(name, after.trim());
  }
  const people = roster.people.map(person => {
    if (!patches.has(person.name)) return person;
    const marks = [...person.marks];
    marks[index] = patches.get(person.name);
    return { ...person, marks };
  });
  return { ...state, rosters: { ...state.rosters, [key]: { ...roster, people } } };
}
