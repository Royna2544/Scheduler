import {canvasOf, prepareTable} from './ocr-photo.js';
import {marks, roles, weekdays, digits} from './ocr-font.js';

const dayLabels = ['일', '월', '화', '수', '목', '금', '토'];
const sequence = (n, start = 0) => Array.from({length: n}, (_, i) => i + start);

export function validationWarnings(roster, {observedWeekdays = {}, printedLastDay, counts = []} = {}) {
  const {year, month, people} = roster;
  if (!Number.isInteger(year) || year < 1 || year > 9999 || !Number.isInteger(month) || month < 1 || month > 12) {
    return ['연월을 확인해 주세요.'];
  }
  const first = new Date(0);
  first.setUTCFullYear(year, month - 1, 1);
  const last = new Date(0);
  last.setUTCFullYear(year, month, 0);
  const n = last.getUTCDate(), warnings = [];
  if (printedLastDay && printedLastDay !== n) warnings.push(`사진은 ${printedLastDay}일까지이고 선택한 달은 ${n}일까지예요.`);
  const wrongDays = Object.entries(observedWeekdays).filter(([day, label]) => {
    const d = Number(day);
    return d < 1 || d > n || dayLabels[(first.getUTCDay() + d - 1) % 7] !== label;
  });
  if (wrongDays.length) warnings.push('사진과 달력의 요일이 다른 날 · ' + wrongDays.map(([day]) => day + '일').join(', '));
  const missing = people.reduce((s, p) => s + sequence(n).filter(i => !p.marks[i] || p.marks[i] === '?').length, 0);
  if (missing) warnings.push(`판독 확인이 필요한 근무 칸 · ${missing}개`);
  const byDay = new Map();
  for (const {day, role, mark, count} of counts) {
    if (day < 1 || day > n) continue;
    const actual = people.filter(p => p.role === role && p.marks[day - 1] === mark).length;
    if (actual === count) continue;
    if (!byDay.has(day)) byDay.set(day, []);
    byDay.get(day).push(`${role === 'staff' ? '직원' : '사복'} ${mark === '○' ? '주간' : '야간'} 명단 ${actual}명 / 표 ${count}명`);
  }
  for (const [day, descriptions] of [...byDay].sort(([a], [b]) => a - b)) {
    warnings.push(day + '일 인원 확인 · ' + descriptions.join(', '));
  }
  return warnings;
}

export function normalizedMark(word) {
  const s = String(word ?? '').replace(/\s/g, '');
  if (/^[○◯〇Oo]$/.test(s) || s === '주간') return '○';
  if (s === '★' || s === '야간') return '★';
  if (s === '휴' || s === '휴무') return '휴';
  if (s === '비' || s === '비번') return '비';
  return /^[가-힣]{2,5}$/u.test(s) ? s : '?';
}

function crop(source, rect, scale = 1) {
  const page = canvasOf(Math.max(1, Math.round(rect.width * scale)), Math.max(1, Math.round(rect.height * scale)));
  page.getContext('2d').drawImage(source, rect.x, rect.y, rect.width, rect.height, 0, 0, page.width, page.height);
  return page;
}

function includesInOrder(full, partial) {
  let position = 0;
  for (const char of partial) {
    const next = full.indexOf(char, position);
    if (next < 0) return false;
    position = next + 1;
  }
  return true;
}

async function readText(worker, canvas, mode, whitelist = '') {
  if (!worker) return '';
  await worker.setParameters({tessedit_pageseg_mode: String(mode), tessedit_char_whitelist: whitelist, user_defined_dpi: '200'});
  const {data} = await worker.recognize(canvas);
  return data.text.trim();
}

// PSM 6 sees a single column of isolated cells. Use line bounding boxes rather than
// array offsets because the recognizer legitimately skips some rows.
async function atlas(worker, source, rects, whitelist = '', binary = false) {
  const results = rects.map(() => ({word: '', confidence: 0}));
  if (!worker || !rects.length) return results;
  const width = 220, height = 68, perPage = 32;
  await worker.setParameters({tessedit_pageseg_mode: '6', tessedit_char_whitelist: whitelist, user_defined_dpi: '200'});
  for (let start = 0; start < rects.length; start += perPage) {
    const count = Math.min(perPage, rects.length - start);
    const page = canvasOf(width, count * height), ctx = page.getContext('2d');
    ctx.fillStyle = 'white'; ctx.fillRect(0, 0, width, page.height);
    ctx.imageSmoothingEnabled = true;
    for (let i = 0; i < count; i++) {
      const r = rects[start + i], pad = Math.max(1, Math.round(Math.min(r.width, r.height) * 0.065));
      const w = r.width - 2 * pad, h = r.height - 2 * pad;
      if (w <= 0 || h <= 0) continue;
      const scale = Math.min((width - 18) / w, (height - 14) / h);
      ctx.drawImage(source, r.x + pad, r.y + pad, w, h,
        (width - w * scale) / 2, i * height + (height - h * scale) / 2, w * scale, h * scale);
    }
    if (binary) {
      const image = ctx.getImageData(0, 0, width, page.height);
      for (let i = 0; i < image.data.length; i += 4) {
        const value = Math.max(image.data[i], image.data[i + 1], image.data[i + 2]) < 165 ? 0 : 255;
        image.data[i] = image.data[i + 1] = image.data[i + 2] = value;
      }
      ctx.putImageData(image, 0, 0);
    }
    const {data} = await worker.recognize(page, {}, {blocks: true});
    for (const block of data.blocks ?? []) for (const para of block.paragraphs ?? []) for (const line of para.lines ?? []) {
      for (const word of line.words ?? []) {
        const {bbox: b, text, confidence} = word;
        const row = Math.floor((b.y0 + b.y1) / (2 * height));
        if (row < 0 || row >= count || b.y1 - b.y0 > height) continue;
        const result = results[start + row];
        result.confidence = result.word ? Math.min(confidence, result.confidence) : confidence;
        result.word += text.replace(/\s/g, '');
      }
    }
  }
  return results;
}

async function readHeader(worker, canvas, grid, notes) {
  let heading = '';
  if (worker && grid.y[0] > 2) {
    const region = {x: 0, y: 0, width: canvas.width, height: grid.y[0]};
    heading = await readText(worker, crop(canvas, region, Math.min(2.5, 3200 / canvas.width)), 11);
  }
  let year = heading.match(/(?:^|\D)((?:19|20|21)\d{2})(?!\d)/)?.[1];
  if (!year && worker && grid.y[0] > 2) {
    const nameRowHeight = grid.y[1] - grid.y[0], left = grid.left;
    const top = Math.max(0, Math.floor(grid.y[0] - nameRowHeight * 1.6));
    const r = {x: left, y: top, width: Math.min(canvas.width - left, grid.x[0] - left + (grid.x[1] - grid.x[0]) * 2),
      height: grid.y[0] - top};
    const raw = await readText(worker, crop(canvas, r, Math.min(4, 130 / r.height)), 7, '0123456789');
    year = raw.match(/(?:19|20|21)\d{2}/)?.[0];
  }
  const month = heading.match(/(?:^|[^0-9])(1[0-2]|0?[1-9])\s*월/)?.[1];
  if (!year) notes.push('사진에서 연도를 읽지 못했어요. 연도를 직접 확인해 주세요.');
  if (!month) notes.push('사진에서 월을 읽지 못했어요. 월을 직접 확인해 주세요.');
  const now = new Date();
  return {year: Number(year) || now.getFullYear(), month: Number(month) || now.getMonth() + 1};
}

async function readSummary(worker, canvas, grid, people) {
  const gap = Math.max(3, (grid.y.at(-1) - grid.y[2]) / grid.rows / 2), boundaries = [];
  for (const y of grid.footer) if (!boundaries.length || y - boundaries.at(-1) > gap) boundaries.push(y);
  if (boundaries.length < 7) return [];
  const expected = ['직원', '사복', '전체', '직원', '사복', '전체'];
  const boxes = expected.map((_, i) => ({x: grid.divider, y: boundaries[i], width: grid.x[0] - grid.divider,
    height: boundaries[i + 1] - boundaries[i]}));
  const labels = boxes.map(r => grid.glyph(r)?.best(roles));
  if (labels.filter((s, i) => s === expected[i]).length < 3) {
    const text = await atlas(worker, canvas, boxes);
    if (labels.filter((s, i) => s === expected[i] || text[i].word === expected[i]).length < 3) return [];
  }
  const counts = [], pending = [], rects = [];
  for (const row of [0, 1, 3, 4]) for (let d = 1; d <= grid.days; d++) {
    const rect = {x: grid.x[d-1], y: boundaries[row], width: grid.x[d] - grid.x[d-1], height: boundaries[row+1] - boundaries[row]};
    const entry = {day: d, role: (row === 0 || row === 3) ? 'staff' : 'service', mark: row < 3 ? '○' : '★'};
    const glyph = grid.glyph(rect), value = glyph ? glyph.best(digits) : '0';
    if (value !== null && Number(value) <= people.length) counts.push({...entry, count: Number(value)});
    else { rects.push(rect); pending.push(entry); }
  }
  const text = await atlas(worker, canvas, rects, '0123456789');
  text.forEach(({word}, i) => {
    if (/^\d{1,2}$/.test(word) && Number(word) <= people.length) counts.push({...pending[i], count: Number(word)});
  });
  return counts;
}

export async function recognizePhoto(file, {onProgress = () => {}} = {}) {
  onProgress(0);
  const {canvas, grid, sourceRect, imageWidth, imageHeight} = await prepareTable(file);
  const notes = [];
  let worker;
  try {
    try {
      const {createLocalWorker} = await import('./ocr-worker.js');
      let progress = 0;
      worker = await createLocalWorker(({status, progress: fraction}) => {
        if (status === 'loading language traineddata' && Number.isFinite(fraction)) {
          progress = Math.max(progress, Math.min(0.18, 0.18 * fraction));
          onProgress(progress);
        }
      });
    } catch {
      notes.push('문자 인식 모델을 열지 못했어요. 이름·연월과 미확인 칸을 원본에서 확인해 주세요.');
    }
    onProgress(0.2);
    const period = await readHeader(worker, canvas, grid, notes);
    const days = sequence(grid.days, 1), rows = sequence(grid.rows);
    const numbers = days.map(d => grid.readNumber(grid.header(d, 0), digits));
    const unreadNumbers = days.filter(d => !numbers[d-1]);
    const numberText = await atlas(worker, canvas, unreadNumbers.map(d => grid.header(d, 0)), '0123456789');
    numberText.forEach(({word}, i) => { numbers[unreadNumbers[i] - 1] = word; });
    const misnumbered = days.filter(d => /^\d{1,2}$/.test(numbers[d-1]) && +numbers[d-1] !== d);
    if (misnumbered.length) notes.push('날짜 번호를 확인해 주세요 · ' + misnumbered.map(d => d + '일').join(', '));
    if (Number(numbers.at(-1)) !== grid.days) notes.push('사진에서 마지막 날짜 숫자를 확인해 주세요.');
    const observedWeekdays = {}, unread = [];
    for (const d of days) {
      const label = grid.glyph(grid.header(d, 1))?.best(weekdays);
      if (label) observedWeekdays[d] = label;
      else unread.push(d);
    }
    const weekdayWords = await atlas(worker, canvas, unread.map(d => grid.header(d, 1)));
    weekdayWords.forEach(({word}, i) => { if (dayLabels.includes(word)) observedWeekdays[unread[i]] = word; });
    if (Object.keys(observedWeekdays).length < grid.days) notes.push('일부 요일을 읽지 못했어요. 연월을 확인해 주세요.');
    onProgress(0.45);
    const nameRects = rows.map(r => grid.name(r));
    const names = await atlas(worker, canvas, nameRects);
    const binaryNames = await atlas(worker, canvas, nameRects, '', true);
    const people = [], ambiguous = [], anchors = new Map(), missingRoles = [];
    for (const r of rows) {
      const cleanup = s => s.replace(/[^\p{L}\p{N}·]/gu, '');
      const original = cleanup(names[r].word), alternate = cleanup(binaryNames[r].word);
      let name = original || alternate, disputed = !!(original && alternate && original !== alternate);
      if (disputed) {
        // A single-line pass at a different scale can recover syllables dropped in a column of names.
        const b = nameRects[r], pad = Math.max(1, Math.round(b.height * 0.08));
        const single = crop(canvas, {x: b.x+pad, y: b.y+pad, width:b.width-2*pad, height:b.height-2*pad},
          Math.min(4.5, 95 / b.height));
        const third = cleanup(await readText(worker, single, 7));
        if (third === original || third === alternate) {
          name = third; disputed = false;
        } else if (binaryNames[r].confidence >= 75 && includesInOrder(alternate, original)) {
          name = alternate;
        }
      }
      if (!name || names[r].confidence < 80 || disputed) {
        notes.push(`${r + 1}번째 행의 이름을 확인해 주세요.`);
      }
      const glyph = grid.glyph(grid.role(r));
      const role = glyph?.best(roles);
      if (role !== '직원' && role !== '사복' && !glyph?.best(digits)) missingRoles.push(r);
      const person = {name: name || `이름 확인 ${r + 1}`, role: role === '사복' ? 'service' : 'staff', marks: []};
      for (const d of days) {
        const rect = grid.cell(r, d), glyph = grid.glyph(rect), mark = glyph?.best(marks);
        person.marks.push(mark || '?');
        if (glyph && !mark) ambiguous.push({r, d, rect, glyph});
        if (mark) {
          if (!anchors.has(mark)) anchors.set(mark, []);
          anchors.get(mark).push(glyph);
        }
      }
      people.push(person);
    }
    const roleWords = await atlas(worker, canvas, missingRoles.map(r => grid.role(r)));
    roleWords.forEach(({word}, i) => {
      const r = missingRoles[i];
      if (word.includes('사복') || word.includes('사회복무')) people[r].role = 'service';
      else if (!/^\d+$/.test(word) && word !== '직원') notes.push(`${r + 1}번째 행의 직원·사복 구분을 확인해 주세요.`);
    });
    // The same printed glyph repeats across a sheet. Use evenly spaced, independently
    // recognized examples to resolve variations introduced by perspective correction.
    const localFont = [];
    for (const [label, glyphs] of anchors) {
      const count = Math.min(12, glyphs.length);
      for (let i = 0; i < count; i++) localFont.push([label, glyphs[Math.floor(i * glyphs.length / count)]]);
    }
    const rects = [], pending = [];
    for (const {r, d, rect, glyph} of ambiguous) {
      const local = anchors.size > 1 ? glyph.best(localFont) : null;
      if (local) people[r].marks[d - 1] = local;
      else { pending.push([r, d - 1]); rects.push(rect); }
    }
    const additional = await atlas(worker, canvas, rects);
    additional.forEach(({word}, i) => { const [r, col] = pending[i]; people[r].marks[col] = normalizedMark(word); });
    onProgress(0.8);
    const counts = await readSummary(worker, canvas, grid, people);
    if (!counts.length) notes.push('하단 근무인원 집계를 읽지 못했어요.');
    else if (counts.length < 4 * grid.days) notes.push(`하단 근무인원 집계 ${4 * grid.days}칸 중 ${counts.length}칸을 읽었어요.`);
    const roster = {...period, people};
    const metadata = {printedLastDay: grid.days, observedWeekdays, counts};
    const cellRects = rows.map(r => days.map(d => sourceRect(grid.cell(r, d))));
    const warnings = [...notes, ...validationWarnings(roster, metadata)];
    onProgress(1);
    return {roster, ...metadata, cellRects, imageWidth, imageHeight, notes, warnings};
  } finally {
    if (worker) await worker.terminate();
  }
}
