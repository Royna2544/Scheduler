const weekdays = ['일', '월', '화', '수', '목', '금', '토'];
const blank = '판독값 없음';

export function reading(value) {
  const text = String(value ?? '').trim().replace(/\s+/gu, ' ');
  return text ? '「' + text + '」' : blank;
}

// Coordinates start at the date-number row and the sequence/role column on the photo.
export function personLocation(sourceIndex, name, draftIndex = sourceIndex) {
  const row = Number.isInteger(sourceIndex) ? '근무표 ' + (sourceIndex + 3) + '행' : '추가한 근무자 ' + (draftIndex + 1) + '행';
  return name?.trim() ? row + ' (' + name.trim() + ')' : row;
}

function dateColumn(month, day) {
  return (day + 2) + '열 (' + month + '월 ' + day + '일)';
}

export function summaryLocation(role, mark) {
  const night = mark === '★', service = role === 'service';
  const row = (night ? 4 : 1) + (service ? 1 : 0);
  return '하단 집계표 ' + row + '행 (' + (night ? '야간' : '주간') + ' ' + (service ? '사복' : '직원') + ')';
}

export function validationIssues(roster, metadata = {}, sourceIndices = null) {
  const { year, month, people } = roster;
  const { printedLastDay, observedWeekdays = {}, numbers, weekdayReadings, counts = [],
    markReadings = [], summaryMisses = [] } = metadata;
  if (!Number.isInteger(year) || year < 1 || year > 9999 || !Number.isInteger(month) || month < 1 || month > 12) {
    return [{ message: '연월 입력란 · 연도 ' + reading(year) + ', 월 ' + reading(month) + ' · 연도 1~9999, 월 1~12 범위로 입력해 주세요.' }];
  }
  const first = new Date(0), last = new Date(0);
  first.setUTCFullYear(year, month - 1, 1);
  last.setUTCFullYear(year, month, 0);
  const length = last.getUTCDate(), issues = [];
  if (printedLastDay && printedLastDay !== length) {
    issues.push({ message: '날짜 머리글 1행 · 사진에서 날짜 열 ' + printedLastDay + '개를 찾았어요. ' +
      year + '년 ' + month + '월은 ' + length + '일까지예요.' });
  }
  numbers?.forEach((value, index) => {
    const day = index + 1;
    if (!/^\d{1,2}$/.test(value ?? '') || Number(value) !== day) {
      issues.push({ day, message: '날짜 번호 · 근무표 1행 ' + dateColumn(month, day) + ' · ' + reading(value) + ' / 예상 ' + day + '일' });
    }
  });
  const weekEntries = weekdayReadings
    ? weekdayReadings.map((value, index) => [index + 1, value])
    : Object.entries(observedWeekdays).map(([day, value]) => [Number(day), value]);
  for (const [day, value] of weekEntries) {
    const expected = day >= 1 && day <= length ? weekdays[(first.getUTCDay() + day - 1) % 7] + '요일' : '해당 날짜 없음';
    if (!value || value + '요일' !== expected) {
      issues.push({ day, message: '요일 · 근무표 2행 ' + dateColumn(month, day) + ' · ' + reading(value) + ' / 달력 ' + expected });
    }
  }
  people.forEach((person, index) => {
    const source = sourceIndices ? sourceIndices[index] : index;
    for (let day = 1; day <= length; day++) {
      const mark = person.marks[day - 1];
      if (!mark?.trim() || mark === '?') {
        const raw = Number.isInteger(source) ? markReadings[source]?.[day] : undefined;
        issues.push({ day, personIndex: index, message: '근무 칸 · ' + personLocation(source, person.name, index) + ' ' + dateColumn(month, day) +
          ' · ' + reading(raw) + ' / 주간·야간 또는 해당 근태를 확인해 주세요.' });
      }
    }
  });
  for (const {day, role, mark, count} of counts) {
    if (day < 1 || day > length) continue;
    const actual = people.filter(p => p.role === role && p.marks[day - 1] === mark).length;
    if (actual !== count) issues.push({ day, message: summaryLocation(role, mark) + ' ' + dateColumn(month, day) +
      ' · 명단 ' + actual + '명 / 표 ' + count + '명' });
  }
  for (const {day, role, mark, word} of summaryMisses) {
    issues.push({ day, message: summaryLocation(role, mark) + ' ' + dateColumn(month, day) + ' · ' + reading(word) + ' / 인원 숫자를 확인해 주세요.' });
  }
  return issues;
}

export function validationWarnings(roster, metadata, sourceIndices) {
  return validationIssues(roster, metadata, sourceIndices).map(issue => issue.message);
}
