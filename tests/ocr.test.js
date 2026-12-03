import test from 'node:test';
import assert from 'node:assert/strict';
import {detectGrid} from '../src/ocr-grid.js';
import {marks} from '../src/ocr-font.js';
import {normalizedMark, validationWarnings} from '../src/ocr.js';
import {cleanName, selectName} from '../src/ocr-names.js';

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

test('two high-confidence readings of the same surname cannot suppress a complete name', () => {
  const prefix = {text:'봄', confidence:97, coverage:.30, kind:'natural'};
  const readings = [prefix, {...prefix,kind:'binary-atlas', coverage:null},
    {text:'봄하늘', confidence:75, coverage:.97, kind:'compact'}];
  assert.equal(selectName(readings,3,3.7).name,'봄하늘');
  assert.equal(selectName([prefix],3,3.7).uncertain,true);
});

test('keeps internal word breaks in foreign and mixed names and removes Hangul tracking', () => {
  assert.equal(cleanName('. 봄 하 늘 '),'봄하늘');
  assert.equal(cleanName('Kim   Bo Ra'),'Kim Bo Ra');
  assert.equal(cleanName('민서   Lee'),'민서 Lee');
  assert.equal(cleanName('ㅣ   가 나 다'),'가나다');
});
