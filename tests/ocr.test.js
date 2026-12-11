import test from 'node:test';
import assert from 'node:assert/strict';
import {detectGrid} from '../src/ocr-grid.js';
import {marks} from '../src/ocr-font.js';
import {normalizedMark, validationWarnings} from '../src/ocr.js';
import {cleanName, selectName} from '../src/ocr-names.js';
import {rosterError} from '../src/domain.js';
import {validationIssues} from '../src/ocr-diagnostics.js';

test('finds date rails and reads circle/star glyphs from their own cells', () => {
  const width = 820, height = 185;
  const data = new Uint8ClampedArray(width * height * 4).fill(255);
  function fill(x, y, w, h) {
    for (let yy = y; yy < y+h; yy++) for (let xx = x; xx < x+w; xx++) {
      const i = (yy * width + xx) * 4;
      data[i] = data[i+1] = data[i+2] = 0;
    }
  }
  const left = 8, name = 45, start = 113, step = 20, end = start + 31 * step;
  for (const y of [40,60,80,100,120,140]) fill(left, y, end-left+1, 1);
  for (const x of [left, name, ...Array.from({length:32}, (_,i) => start+i*step)]) fill(x,40,1,101);
  function stamp(x, y, w, h, code) {
    const bits = Buffer.from(code, 'base64');
    for (let i = 0; i < w*h; i++) if (bits[i>>3] & (1 << (7-i%8))) fill(x+i%w,y+Math.floor(i/w),1,1);
  }
  stamp(start+4,84,12,12,'DwMMQCQDABgBgBABQDQCMMDw');
  stamp(start+step+4,85,12,10,'AgBgBg//P8D4H4H4EIAE');
  const grid = detectGrid({width,height,data});
  assert.equal(grid?.days,31);
  assert.equal(grid.rows,3);
  assert.equal(grid.glyph(grid.cell(0,1)).best(marks),'○');
  assert.equal(grid.glyph(grid.cell(0,2)).best(marks),'★');
  assert.equal(grid.glyph(grid.cell(1,1)),null);
});

test('validated year, month, shift counts and unknown cells change immediately after corrections', () => {
  const roster = {year:2024,month:2,people:[{name:'직원 A',role:'staff',marks:Array(29).fill('○')}]};
  const metadata = {printedLastDay:29,observedWeekdays:{1:'목',29:'목'},counts:[{day:1,role:'staff',mark:'○',count:1}]};
  assert.deepEqual(validationWarnings(roster,metadata),[]);
  roster.year = 2025;
  roster.people[0].marks[0] = '?';
  const warnings = validationWarnings(roster,metadata);
  assert.ok(warnings.some(w => w.includes('28일')));
  assert.ok(warnings.some(w => w.includes('요일')));
  assert.ok(warnings.some(w => w.includes('근무 칸')));
  assert.ok(warnings.some(w => w.includes('명단 0명 / 표 1명')));
});

test('preserves special Korean duty labels and flags unsupported marks', () => {
  assert.equal(normalizedMark('보 상'),'보상');
  assert.equal(normalizedMark('특휴'),'특휴');
  assert.equal(normalizedMark('!'),'?' );
});

test('reports each bad header, shift and staffing count with its original row, column and reading', () => {
  const roster = {year: 2026, month: 12, people: [{name: '예시', role: 'staff', marks: Array(31).fill('○')}]};
  roster.people[0].marks[6] = '?';
  const metadata = {
    numbers: ['1', '20', ''],
    weekdayReadings: ['화', '화', 'X'],
    markReadings: [{}, {}, {7: '!'}],
    counts: [{day: 7, role: 'service', mark: '★', count: 2}],
    summaryMisses: [{day: 12, role: 'staff', mark: '○', word: '88'}],
  };
  const sourceRow = 2; // Two preceding photo rows were deleted during review.
  const warnings = validationWarnings(roster, metadata, [sourceRow]);
  const issues = validationIssues(roster, {...metadata, printedLastDay: 30}, [sourceRow]);
  assert.equal(issues.filter(issue => issue.day === 7).length, 2);
  assert.equal(issues.find(issue => issue.personIndex === 0).day, 7);
  assert.equal(issues.find(issue => issue.message.includes('사진에서 날짜 열')).day, undefined);
  assert.ok(warnings.some(value => /1행 4열 \(12월 2일\).*「20」.*예상 2일/u.test(value)));
  assert.ok(warnings.some(value => /1행 5열 \(12월 3일\).*판독값 없음/u.test(value)));
  assert.ok(warnings.some(value => /2행 4열.*「화」.*수요일/u.test(value)));
  assert.ok(warnings.some(value => /2행 5열.*「X」.*목요일/u.test(value)));
  assert.ok(warnings.some(value => /5행 \(예시\) 9열 \(12월 7일\).*「!」/u.test(value)));
  assert.ok(warnings.some(value => /집계표 5행 \(야간 사복\) 9열.*명단 0명 \/ 표 2명/u.test(value)));
  assert.ok(warnings.some(value => /집계표 1행 \(주간 직원\) 14열.*「88」/u.test(value)));
  const added = validationWarnings(roster, metadata, [undefined]);
  assert.ok(added.some(value => /추가한 근무자 1행.*12월 7일.*판독값 없음/u.test(value)));
  roster.people[0].marks[6] = '비';
  assert.ok(!validationWarnings(roster, metadata, [sourceRow]).some(s => s.includes('근무 칸')));

  roster.people.push({...roster.people[0]});
  assert.match(rosterError(roster, [sourceRow, undefined]), /추가한 근무자 2행.*2열.*근무표 5행/u);
});

test('two high-confidence readings of the same surname cannot suppress a complete name', () => {
  const prefix = {text:'봄', confidence:97, coverage:.30, kind:'natural'};
  const readings = [prefix, {...prefix,kind:'binary-atlas', coverage:null},
    {text:'봄하늘', confidence:75, coverage:.97, kind:'compact'}];
  assert.equal(selectName(readings,3,3.7).name,'봄하늘');
  assert.equal(selectName([prefix],3,3.7).uncertain,true);
});

test('repeated partial passes yield to a reading spanning the name cell', () => {
  const full = {text:'Kim Bo Ra', confidence:72, coverage:.98, kind:'compact'};
  for (const coverage of [[.31, .31, .31], [null, null, .31], [.76, .76, .76]]) {
    const partials = ['atlas', 'binary-atlas', 'natural'].map((kind, i) => ({
      text:'Kim', confidence:[95, 97, 98][i], coverage:coverage[i], kind
    }));
    for (const readings of [[...partials, full], [full, ...partials]]) {
      assert.deepEqual(selectName(readings, 3, 5), {name:'Kim Bo Ra', uncertain:false});
    }
  }
});

test('a partial or unmeasured consensus still needs confirmation', () => {
  const partial = {text:'Kim', confidence:98, coverage:.31, kind:'natural'};
  const atlas = {...partial, coverage:null, kind:'atlas'};
  const repeated = [atlas, {...atlas, kind:'binary-atlas'}];
  for (const readings of [repeated, [...repeated, partial],
    [...repeated, partial, {...partial, kind:'compact', coverage:.98, confidence:40}]]) {
    assert.deepEqual(selectName(readings, 3, 5), {name:'Kim', uncertain:true});
  }
});

test('similarly supported full spellings need confirmation even if one is repeated', () => {
  const first = {text:'Kim Bo Ra', confidence:85, coverage:.98, kind:'natural'};
  const second = {text:'Kim Bo Na', confidence:84, coverage:.97, kind:'compact'};
  const readings = [first, {...first, coverage:null, kind:'atlas'}, {...first, coverage:null, kind:'binary-atlas'}, second];
  for (const order of [readings, readings.toReversed()]) {
    assert.deepEqual(selectName(order, 3, 5), {name:first.text, uncertain:true});
  }
});

test('conflicting evidence keeps the measured spelling pending review', () => {
  const measured = {text:'Kim Bo Ra', confidence:75, coverage:.80, kind:'natural'};
  for (const rival of [
    {text:'Kim Bo Na', confidence:98, coverage:null, kind:'atlas'},
    {text:'Kim Bo Ram', confidence:40, coverage:.99, kind:'compact'},
  ]) {
    for (const readings of [[measured, rival], [rival, measured]]) {
      assert.deepEqual(selectName(readings, 3, 5), {name:measured.text, uncertain:true});
    }
  }
});

test('a full-span short name or mixed-script name keeps its spelling', () => {
  for (const [text, minHangul, aspect] of [
    ['김', 1, 1], ['이준', 2, 2], ['Li', 3, 2], ['민서 Lee', 3, 5],
  ]) {
    assert.deepEqual(selectName([{text, confidence:90, coverage:.98, kind:'natural'}], minHangul, aspect),
      {name:text, uncertain:false});
  }
  const short = {text:'Li', confidence:91, coverage:.98, kind:'natural'};
  const longer = {text:'Liam', confidence:89, coverage:.36, kind:'compact'};
  assert.deepEqual(selectName([short, longer], 3, 2), {name:'Li', uncertain:false});
  assert.deepEqual(selectName([short, {...longer, coverage:.98}], 3, 2), {name:'Li', uncertain:true});
});

test('keeps internal word breaks in foreign and mixed names and removes Hangul tracking', () => {
  assert.equal(cleanName('. 봄 하 늘 '),'봄하늘');
  assert.equal(cleanName('Kim   Bo Ra'),'Kim Bo Ra');
  assert.equal(cleanName('민서   Lee'),'민서 Lee');
  assert.equal(cleanName('ㅣ   가 나 다'),'가나다');
});
