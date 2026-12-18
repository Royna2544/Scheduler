import { adjacent, displayName, isMyShift, localDate, markLabel, monthKey } from './domain.js';

function searchKey(text) {
  return text.normalize('NFKC').replace(/\s+/gu, '').toLowerCase();
}

export function workerMatches(state, monthDate, query) {
  const people = state.rosters[monthKey(monthDate)]?.people ?? [];
  const key = searchKey(query);
  return people.filter(person => person.name !== state.profile.myName && searchKey(displayName(person, state.profile)).includes(key));
}

function shiftRelations(state, date, shift) {
  const slot = { date, shift };
  const labels = [];
  if (isMyShift(state, slot)) labels.push('함께 근무');
  if (isMyShift(state, adjacent(slot, -1))) {
    labels.push(shift === 'night' ? '내 주간 후 교대' : '전날 내 야간 후 교대');
  }
  if (isMyShift(state, adjacent(slot, 1))) {
    labels.push(shift === 'night' ? '다음 날 내 주간과 교대' : '내 야간과 교대');
  }
  return labels;
}

export function workerRows(state, monthDate, people) {
  const rows = [];
  const coworkers = people.filter(person => person.name !== state.profile.myName);
  const dayCount = coworkers[0]?.marks.length ?? 0;
  for (let index = 0; index < dayCount; index++) {
    const date = localDate(monthDate.getFullYear(), monthDate.getMonth() + 1, index + 1);
    const relationsByShift = new Map();
    for (const person of coworkers) {
      const mark = person.marks[index];
      const shift = mark === '○' ? 'day' : mark === '★' ? 'night' : null;
      let relations = [];
      if (shift && state.profile.myName.trim()) {
        if (!relationsByShift.has(shift)) relationsByShift.set(shift, shiftRelations(state, date, shift));
        relations = relationsByShift.get(shift);
      }
      rows.push({ date, name: displayName(person, state.profile), mark, label: markLabel(mark.trim() || '?'), relations });
    }
  }
  return rows;
}
