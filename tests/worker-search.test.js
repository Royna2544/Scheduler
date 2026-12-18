import test from 'node:test';
import assert from 'node:assert/strict';
import { dayKey, defaultProfile, localDate, monthKey } from '../src/domain.js';
import { workerMatches, workerRows } from '../src/worker-search.js';

const december = localDate(2026, 12, 1);
const january = localDate(2027, 1, 1);

function month(date, definitions) {
  const year = date.getFullYear(), month = date.getMonth() + 1;
  const dayCount = localDate(year, month + 1, 0).getDate();
  const people = definitions.map(([name, role, assignments = {}]) => ({
    name, role, marks: Array.from({ length: dayCount }, (_, i) => assignments[i + 1] ?? '비')
  }));
  return { year, month, people };
}

function fixture(...rosters) {
  return {
    profile: { ...defaultProfile(), myName: '나', aliases: { '김민수': 'Min Su', '서지원': 'Min J', '복무자': 'Hidden' } },
    rosters: Object.fromEntries(rosters.map(r => [monthKey(localDate(r.year, r.month, 1)), r]))
  };
}

function search(state, date, query) {
  return workerRows(state, date, workerMatches(state, date, query));
}

test('matches the real name or a visible alias in the selected month, ignoring spaces and case', () => {
  const state = fixture(month(december, [['김민수', 'staff'], ['서지원', 'staff'], ['복무자', 'service']]),
    month(january, [['겨울', 'service']]));
  const names = query => workerMatches(state, december, query).map(p => p.name);
  assert.deepEqual(names(' M i N '), ['김민수', '서지원']);
  assert.deepEqual(names('민 수'), ['김민수']);
  assert.deepEqual(names('Hidden'), []);
  assert.deepEqual(names('겨울'), []);
  assert.deepEqual(names(' '), ['김민수', '서지원', '복무자']);
  assert.deepEqual(workerMatches(state, localDate(2026, 11, 1), ''), []);
});

test('rows stay in date order, retain every day and show custom, rest, leave and unknown labels', () => {
  const leap = localDate(2028, 2, 1);
  const state = fixture(month(leap, [
    ['김민수', 'staff', { 1: '연차', 2: '출장', 3: '?', 4: '', 29: '★' }],
    ['서지원', 'staff', { 1: '휴', 3: '○' }]
  ]));
  const rows = search(state, leap, 'min');
  assert.equal(rows.length, 58);
  assert.deepEqual(rows.slice(0, 6).map(r => [r.date.getDate(), r.name, r.label]), [
    [1, 'Min Su (김민수)', '연차'], [1, 'Min J (서지원)', '휴무'],
    [2, 'Min Su (김민수)', '출장'], [2, 'Min J (서지원)', '비번'],
    [3, 'Min Su (김민수)', '미확인'], [3, 'Min J (서지원)', '주간']
  ]);
  assert.equal(rows[6].label, '미확인');
  assert.equal(dayKey(rows.at(-2).date), '2028-02-29');
  assert.equal(rows.at(-2).label, '야간');
});

test('both sides of a night or day shift can cross New Year and only adjacent slots count', () => {
  const state = fixture(
    month(december, [['나', 'service', { 31: '○' }], ['김민수', 'staff', { 31: '★' }]]),
    month(january, [['나', 'service', { 1: '○', 5: '○' }], ['김민수', 'staff', { 1: '○', 3: '★' }]])
  );
  assert.deepEqual(search(state, december, '김민수').at(-1).relations, ['내 주간 후 교대', '다음 날 내 주간과 교대']);
  assert.deepEqual(search(state, january, '김민수')[2].relations, []);
  state.rosters['2026-12'].people[0].marks[30] = '★';
  assert.deepEqual(search(state, december, '김민수').at(-1).relations, ['함께 근무', '다음 날 내 주간과 교대']);
  assert.deepEqual(search(state, january, '김민수')[0].relations, ['함께 근무', '전날 내 야간 후 교대']);
  state.rosters['2027-01'].people[0].marks[0] = '★';
  assert.deepEqual(search(state, january, '김민수')[0].relations, ['전날 내 야간 후 교대', '내 야간과 교대']);
  delete state.rosters['2026-12'];
  assert.deepEqual(search(state, january, '김민수')[0].relations, ['내 야간과 교대']);
});

test('non-shift marks and missing profile workers never suggest a working relationship', () => {
  const state = fixture(month(december, [
    ['나', 'staff', { 1: '○', 2: '○', 3: '★' }], ['김민수', 'staff', { 1: '○', 2: '연차', 3: '?' }]
  ]));
  const worker = search(state, december, '김민수');
  assert.deepEqual(worker[0].relations, ['함께 근무']);
  assert.ok(worker.slice(1).every(row => row.relations.length === 0));
  for (const name of ['', '없는 사람']) {
    state.profile.myName = name;
    assert.ok(search(state, december, '김민수').every(row => row.relations.length === 0));
  }
});

test('self is excluded by real name, including when aliases collide or the profile changes', () => {
  const state = fixture(
    month(december, [['나', 'staff', { 1: '○' }], ['김민수', 'staff', { 1: '○' }]]),
    month(january, [['나', 'staff']])
  );
  state.profile.aliases['나'] = 'Min Su';
  const names = query => workerMatches(state, december, query).map(person => person.name);
  assert.deepEqual(names(''), ['김민수']);
  assert.deepEqual(names('나'), []);
  assert.deepEqual(names('min su'), ['김민수']);
  assert.deepEqual(search(state, december, 'Min Su')[0].relations, ['함께 근무']);
  assert.deepEqual(workerMatches(state, january, ''), []);
  assert.deepEqual(workerRows(state, january, state.rosters['2027-01'].people), []);

  const selected = workerMatches(state, december, '김민수');
  state.profile.myName = '김민수';
  assert.deepEqual(workerRows(state, december, selected), []);
  assert.deepEqual(names(''), ['나']);
  assert.deepEqual(names('min su'), ['나']);

  state.profile.myName = '';
  assert.deepEqual(names(''), ['나', '김민수']);
  assert.equal(search(state, january, '나').length, 31);
});
