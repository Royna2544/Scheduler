import test from 'node:test';
import assert from 'node:assert/strict';
import {
  activeSlot, adjacent, applyAnnualLeave, buildICS, commuteTimes, dayKey, defaultProfile, displayName, endOfSlot,
  loadState, markLabel, monthKey, nextLeaveTarget, nextPersonalSlot, nextShiftDetail, personalLabel, personalStatus,
  rosterError, saveState
} from '../src/domain.js';

const local = (y, m, d, h = 0, min = 0) => new Date(y, m - 1, d, h, min);
const profile = { ...defaultProfile(), myName: '예시' };

function roster(year, month, assignments) {
  const count = new Date(year, month, 0).getDate();
  const marks = Array.from({ length: count }, (_, i) => assignments[i + 1] ?? '비');
  return { year, month, people: [{ name: profile.myName, role: 'staff', marks }] };
}

function state(...rosters) {
  return { profile: { ...profile }, rosters: Object.fromEntries(rosters.map(r => [monthKey(local(r.year, r.month, 1)), r])) };
}

test('clock respects changed boundaries and prior-month overnight', () => {
  const custom = { ...profile, dayStart: 540, nightStart: 1080 };
  const day = { date: local(2026, 12, 1), shift: 'day' };
  assert.deepEqual(activeSlot(local(2026, 12, 1, 8, 59), custom), { date: local(2026, 11, 30), shift: 'night' });
  assert.deepEqual(activeSlot(local(2026, 12, 1, 9), custom), day);
  assert.deepEqual(activeSlot(local(2026, 12, 1, 18), custom), adjacent(day, 1));
  assert.equal(dayKey(adjacent(day, -2).date), '2026-11-30');
  assert.deepEqual(endOfSlot(adjacent(day, -1), custom), local(2026, 12, 1, 9));
});

test('tomorrow is one civil day even when less than 24 hours away', () => {
  const data = state(roster(2026, 12, { 3: '보상', 4: '○' }));
  const now = local(2026, 12, 3, 22);
  assert.equal(personalLabel(data, now), '내 근무 · 오늘 보상');
  assert.equal(personalStatus(data, now), '10시간 30분 뒤 출근');
  assert.equal(nextShiftDetail(data, now), '다음 근무: 12월 4일 (금) 주간 · 1일 남음');
});

test('an overnight shift remains active across New Year', () => {
  const data = state(roster(2026, 12, { 31: '★' }), roster(2027, 1, { 2: '○' }));
  const now = local(2027, 1, 1, 2);
  assert.equal(personalLabel(data, now), '내 근무 · 야간');
  assert.equal(personalStatus(data, now), '퇴근까지 6시간 30분');
  assert.equal(nextShiftDetail(data, now), '다음 근무: 1월 2일 (토) 주간 · 1일 남음');
});

test('annual leave updates the next roster month and stops at an unknown assignment', () => {
  const now = local(2026, 12, 31, 20);
  const data = state(roster(2026, 12, {}), roster(2027, 1, { 1: '★', 3: '○', 4: '?', 5: '★' }));
  const updated = applyAnnualLeave(data, nextLeaveTarget(data, now), now);
  assert.equal(data.rosters['2027-01'].people[0].marks[0], '★');
  assert.equal(updated.rosters['2027-01'].people[0].marks[0], '연차');
  assert.equal(updated.rosters['2026-12'], data.rosters['2026-12']);
  assert.deepEqual(commuteTimes(updated, now), { start: local(2027, 1, 3, 8, 30), end: local(2027, 1, 3, 17, 30) });
  assert.doesNotMatch(buildICS(updated, now), /UID:2027-01-01-/);
  const afterSecond = applyAnnualLeave(updated, nextLeaveTarget(updated, now), now);
  assert.equal(nextLeaveTarget(afterSecond, now), null);
});

test('annual leave cannot move to another shift or person while confirmation is open', () => {
  const now = local(2026, 12, 3, 10);
  const data = state(roster(2026, 12, { 4: '○', 5: '★' }));
  const target = nextLeaveTarget(data, now);
  assert.throws(() => applyAnnualLeave(data, target, local(2026, 12, 4, 8, 30)), /변경/);
  const changed = applyAnnualLeave(data, target, now);
  assert.throws(() => applyAnnualLeave(changed, target, now), /변경/);
  const rosterRows = data.rosters['2026-12'].people;
  rosterRows.push({ ...rosterRows[0], name: '동료' });
  data.profile.myName = '동료';
  assert.throws(() => applyAnnualLeave(data, target, now), /변경/);
});

test('commute forecasts distinguish the current end and next start across an overnight shift', () => {
  const data = state(roster(2026, 12, { 30: '연차', 31: '★' }), roster(2027, 1, { 2: '○' }));
  data.profile.dayStart = 8 * 60 + 15;
  data.profile.nightStart = 18 * 60;
  assert.deepEqual(commuteTimes(data, local(2026, 12, 30, 12)), {
    start: local(2026, 12, 31, 18), end: local(2027, 1, 1, 8, 15)
  });
  assert.deepEqual(commuteTimes(data, local(2027, 1, 1, 1)), {
    start: local(2027, 1, 2, 8, 15), end: local(2027, 1, 1, 8, 15)
  });
  assert.deepEqual(commuteTimes(data, local(2027, 1, 1, 8, 15)), {
    start: local(2027, 1, 2, 8, 15), end: local(2027, 1, 2, 18)
  });
  delete data.rosters['2027-01'];
  assert.deepEqual(commuteTimes(data, local(2027, 1, 1, 1)), { start: null, end: local(2027, 1, 1, 8, 15) });
});

test('a clock-change weekend still advances exactly one roster date', () => {
  const data = state(roster(2026, 10, {}), roster(2026, 11, { 1: '○' }));
  assert.equal(nextShiftDetail(data, local(2026, 10, 31, 22)), '다음 근무: 11월 1일 (일) 주간 · 1일 남음');
  const overnight = { date: local(2026, 10, 31), shift: 'night' };
  assert.deepEqual(endOfSlot(overnight, data.profile), local(2026, 11, 1, 8, 30));
});

test('unknown or missing days interrupt predictions and same-day work has no detail', () => {
  const data = state(roster(2026, 12, { 3: '★', 4: '?', 5: '○' }));
  assert.equal(nextShiftDetail(data, local(2026, 12, 3, 8, 30)), null);
  assert.equal(nextPersonalSlot(data, local(2026, 12, 3, 18)), null);
  assert.equal(nextPersonalSlot(data, local(2026, 12, 31, 23)), null);
});

test('sheet validation covers leap days and duplicate names; labels preserve original leave', () => {
  const leap = roster(2028, 2, { 29: '특휴' });
  assert.equal(rosterError(leap), null);
  assert.ok(rosterError({ ...leap, year: 2027 }));
  assert.ok(rosterError({ ...leap, people: [leap.people[0], { ...leap.people[0], name: ' 예시 ' }] }));
  const custom = { ...profile, aliases: { '소장': ' 예시 ' } };
  assert.equal(displayName({ name: '소장', role: 'staff' }, custom), '예시 (소장)');
  assert.equal(displayName({ name: '소장', role: 'service' }, custom), '소장');
  assert.equal(markLabel('특휴'), '특휴');
});

test('ICS escapes content, folds UTF-8, preserves wall times and only includes own work', () => {
  const r = roster(2026, 12, { 3: '★', 5: '보상', 6: '○' });
  r.people.push({ name: '다른 사람', role: 'service', marks: Array(31).fill('○') });
  const data = state(r);
  data.profile.titleTemplate = '근'.repeat(90) + ' {근무},휴;무\\폴더\r\nEND:VEVENT';
  const now = new Date('2026-12-01T00:00:00Z');
  const ics = buildICS(data, now);
  const unfolded = ics.replace(/\r\n /g, '');
  assert.equal(unfolded.match(/^BEGIN:VEVENT\r?$/gm)?.length, 2);
  assert.equal(unfolded.match(/^END:VEVENT\r?$/gm)?.length, 2);
  assert.ok(!unfolded.includes('VALARM'));
  assert.ok(unfolded.includes('야간\\,휴\\;무\\\\폴더\\nEND:VEVENT'));
  const utc = d => d.toISOString().replace(/[-:]/g, '').replace('.000Z', 'Z');
  assert.ok(unfolded.includes('DTSTART:' + utc(local(2026, 12, 3, 17, 30))));
  assert.ok(unfolded.includes('DTEND:' + utc(local(2026, 12, 4, 8, 30))));
  for (const line of ics.split('\r\n')) assert.ok(Buffer.byteLength(line) <= 75);
  assert.match(ics, /\r\n /);
  assert.ok(ics.endsWith('END:VCALENDAR\r\n'));
  const originalIDs = unfolded.match(/^UID:.+$/gm);
  data.profile.titleTemplate = '{근무}';
  data.profile.dayStart += 30;
  assert.deepEqual(buildICS(data).replace(/\r\n /g, '').match(/^UID:.+$/gm), originalIDs);
  assert.throws(() => buildICS(state(roster(2026, 12, {}))), /내보낼/);
});

test('storage keeps old content on failed validation or writes and backs up malformed input', t => {
  const values = new Map();
  const previousDescriptor = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  let rejectWrites = false;
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: {
    getItem: key => values.get(key) ?? null,
    setItem(key, value) {
      if (rejectWrites) throw Error('quota');
      values.set(key, value);
    }
  } });
  t.after(() => {
    if (previousDescriptor) Object.defineProperty(globalThis, 'localStorage', previousDescriptor);
    else delete globalThis.localStorage;
  });
  assert.deepEqual(loadState(), { profile: defaultProfile(), rosters: {} });
  const existing = state(roster(2026, 12, { 1: '○' }));
  assert.deepEqual(saveState(existing), existing);
  assert.deepEqual(loadState(), existing);
  const invalid = structuredClone(existing);
  invalid.rosters['2026-12'].people = [];
  assert.throws(() => saveState(invalid), /근무자가/);
  assert.deepEqual(loadState(), existing);
  rejectWrites = true;
  assert.throws(() => saveState(state()), /저장할 수 없어요/);
  assert.deepEqual(loadState(), existing);
  rejectWrites = false;
  const [key] = values.keys();
  const legacy = structuredClone(existing);
  delete legacy.profile.worksite;
  values.set(key, JSON.stringify(legacy));
  assert.deepEqual(loadState(), existing);
  legacy.profile.worksite = { latitude: 99, longitude: 127 };
  values.set(key, JSON.stringify(legacy));
  assert.deepEqual(loadState(), existing);
  values.set(key, 'broken');
  assert.deepEqual(loadState().rosters, {});
  assert.equal(values.get(key), 'broken');
  saveState(existing);
  assert.ok([...values.values()].includes('broken'));
  assert.deepEqual(loadState(), existing);
});
