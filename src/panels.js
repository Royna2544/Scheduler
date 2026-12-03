import { defaultProfile, displayName, markLabel, rosterError } from './domain.js';
import { recognizePhoto, validationWarnings } from './ocr.js';

const mounted = new WeakMap();
let closingTraversal = null;
const marks = ['○', '★', '비', '휴', '출장', '연차', '보상', '특휴', '독휴'];
const uiNames = new Map([['주간', '○'], ['야간', '★'], ['비번', '비'], ['휴무', '휴'], ['미확인', '?']]);

function el(tag, text, className) {
  const node = document.createElement(tag);
  if (text !== undefined) node.textContent = text;
  if (className) node.className = className;
  return node;
}
function button(text, action, className = 'button secondary') {
  const node = el('button', text, className);
  node.type = 'button';
  node.addEventListener('click', action);
  return node;
}
function field(title, control) {
  const wrapper = el('label', undefined, 'field');
  control.setAttribute('aria-label', title);
  wrapper.append(el('span', title), control);
  return wrapper;
}
function input(value = '', type = 'text') {
  const node = el('input');
  node.type = type;
  node.value = value;
  return node;
}
function option(value, text) {
  const node = el('option', text);
  node.value = value;
  return node;
}
function section(title) {
  const node = el('section', undefined, 'panel-section');
  node.append(el('h3', title));
  return node;
}
function newPanel(dialog, title) {
  mounted.get(dialog)?.();
  const controller = new AbortController();
  const cleanups = [];
  let prompt = null, nextAfterSave = null;
  let waitingForPreviousClose = false;
  let beforeUnloadActive = false;
  const historyKey = 'schedulerOpenPanel';
  const marker = `${Date.now()}-${Math.random()}`;
  function pushMarker() {
    try { history.pushState({ ...history.state, [historyKey]: marker }, ''); } catch { /* Embedded hosts may restrict history. */ }
  }
  function beforeUnload(event) {
    if (dialog.open && view.isDirty()) { event.preventDefault(); event.returnValue = ''; }
  }
  function updateDirty() {
    const dirty = dialog.open && view.isDirty();
    if (dirty === beforeUnloadActive) return;
    if (dirty) window.addEventListener('beforeunload', beforeUnload);
    else window.removeEventListener('beforeunload', beforeUnload);
    beforeUnloadActive = dirty;
  }
  function hidePrompt() {
    if (!prompt) return;
    prompt.close(); prompt.remove(); prompt = null;
  }
  const dispose = () => {
    hidePrompt();
    window.removeEventListener('beforeunload', beforeUnload);
    controller.abort();
    cleanups.splice(0).forEach(fn => fn());
    if (mounted.get(dialog) === dispose) mounted.delete(dialog);
  };
  function close() {
    if (!dialog.open) return;
    dialog.close();
    dispose();
    if (history.state?.[historyKey] === marker) {
      closingTraversal = new Promise(resolve => {
        const finished = () => { closingTraversal = null; resolve(); };
        window.addEventListener('popstate', finished, { once: true });
        try { history.back(); }
        catch { window.removeEventListener('popstate', finished); finished(); }
      });
    }
  }
  function saveAndContinue() {
    if (!view.save()) return;
    const next = nextAfterSave ?? close;
    nextAfterSave = null;
    next();
    updateDirty();
  }
  function leave(next = close) {
    if (prompt) return;
    nextAfterSave = null;
    if (!view.isDirty()) { next(); return; }
    prompt = el('dialog', undefined, 'unsaved-prompt');
    prompt.id = 'unsaved-prompt';
    prompt.setAttribute('role', 'alertdialog');
    prompt.setAttribute('aria-labelledby', 'unsaved-title');
    const caption = el('h2', '변경 내용을 저장할까요?');
    caption.id = 'unsaved-title';
    const bar = el('div', undefined, 'panel-actions');
    const keep = button('계속 편집', hidePrompt);
    bar.append(button('저장', () => { hidePrompt(); nextAfterSave = next; saveAndContinue(); }, 'button primary'),
      button('저장하지 않고 닫기', () => { hidePrompt(); next(); updateDirty(); }), keep);
    prompt.append(caption, bar);
    prompt.addEventListener('cancel', e => { e.preventDefault(); hidePrompt(); });
    document.body.append(prompt); prompt.showModal(); keep.focus();
  }
  mounted.set(dialog, dispose);
  dialog.addEventListener('close', () => { if (!dialog.open) dispose(); }, { signal: controller.signal });
  dialog.addEventListener('cancel', e => { e.preventDefault(); leave(); }, { signal: controller.signal });
  window.addEventListener('popstate', () => {
    if (!dialog.open || waitingForPreviousClose || history.state?.[historyKey] === marker) return;
    if (!view.isDirty()) { close(); return; }
    pushMarker();
    if (prompt) hidePrompt(); else leave();
  }, { signal: controller.signal });
  const heading = el('h2', title);
  heading.id = 'panel-title';
  const header = el('header', undefined, 'panel-header');
  header.append(heading, button('닫기', () => leave()));
  const body = el('div', undefined, 'panel-body');
  const error = el('p', undefined, 'error');
  error.setAttribute('role', 'alert');
  const actions = el('div', undefined, 'panel-actions');
  const form = el('form');
  const view = { body, error, actions, cleanups, form, signal: controller.signal,
    isDirty: () => false, save: () => false, saveAndContinue, leave, close, updateDirty };
  form.addEventListener('submit', e => e.preventDefault());
  form.addEventListener('input', updateDirty);
  form.addEventListener('change', updateDirty);
  form.append(header, body, error, actions);
  dialog.setAttribute('aria-labelledby', heading.id);
  dialog.replaceChildren(form);
  if (!dialog.open) dialog.showModal();
  // A close followed by a quick reopen can overlap the old entry's asynchronous history.back().
  if (closingTraversal) {
    waitingForPreviousClose = true;
    closingTraversal.then(() => {
      waitingForPreviousClose = false;
      if (!controller.signal.aborted && dialog.open) pushMarker();
    });
  } else pushMarker();
  dialog.scrollTop = 0;
  return view;
}

function clockText(minutes) {
  return [Math.floor(minutes / 60), minutes % 60].map(n => String(n).padStart(2, '0')).join(':');
}
function minutesFrom(value) {
  if (!/^\d\d:\d\d$/.test(value)) return NaN;
  const [hours, minutes] = value.split(':').map(Number);
  return hours * 60 + minutes;
}

export function openSettings(dialog, state, onSaveProfile, onExport, onInstall) {
  const view = newPanel(dialog, '설정');
  const draft = { ...defaultProfile(), ...state.profile };
  const aliases = Object.assign(Object.create(null), draft.aliases);
  const people = new Map();
  Object.keys(state.rosters).sort().reverse().forEach(key => {
    for (const p of state.rosters[key].people) if (!people.has(p.name)) people.set(p.name, p);
  });
  const identity = section('내 근무');
  const name = input(draft.myName);
  name.autocomplete = 'off';
  identity.append(field('내 이름', name));
  const choose = el('select');
  choose.append(option('', '근무표 명단에서 선택'));
  for (const p of people.values()) choose.append(option(p.name, displayName(p, draft)));
  choose.value = people.has(name.value) ? name.value : '';
  choose.addEventListener('change', () => { if (choose.value) name.value = choose.value; });
  name.addEventListener('input', () => { choose.value = people.has(name.value) ? name.value : ''; });
  if (people.size) identity.append(field('근무표 명단', choose));
  view.body.append(identity);

  const staff = [...people.values()].filter(p => p.role === 'staff');
  if (staff.length) {
    const manage = el('details', undefined, 'alias-manager');
    manage.append(el('summary', '직원 표시 이름 관리'));
    for (const p of staff) {
      const value = input(aliases[p.name] ?? '');
      value.placeholder = '표시할 이름 또는 직책';
      value.addEventListener('input', () => {
        const alias = value.value.trim();
        if (alias && alias !== p.name) aliases[p.name] = alias;
        else delete aliases[p.name];
        const selected = [...choose.options].find(opt => opt.value === p.name);
        if (selected) selected.textContent = displayName(p, { ...draft, aliases });
      });
      manage.append(field(p.name, value));
    }
    identity.append(manage);
  }

  const clock = section('교대 시각');
  const day = input(clockText(draft.dayStart), 'time');
  const night = input(clockText(draft.nightStart), 'time');
  day.required = night.required = true;
  const clockFields = el('div', undefined, 'clock-fields');
  clockFields.append(field('주간 시작', day), field('야간 시작', night));
  clock.append(clockFields);

  const calendar = section('내 캘린더');
  const title = input(draft.titleTemplate);
  title.required = true;
  const sample = el('small', undefined, 'muted');
  function titlePreview() {
    sample.textContent = ['주간', '야간'].map(s => title.value.replaceAll('{근무}', s)).join(' · ');
  }
  title.addEventListener('input', titlePreview);
  titlePreview();
  calendar.append(field('일정 제목 형식', title), sample);
  const exportButton = button('내 근무 일정 내보내기 (.ics)', () => {
    if (!persist(true)) return;
    try { onExport(); } catch (error) { view.error.textContent = error.message || '캘린더 파일을 만들지 못했어요.'; }
  });
  calendar.append(exportButton);
  view.body.append(clock, calendar);
  if (onInstall && !window.matchMedia('(display-mode: standalone)').matches && !navigator.standalone) {
    const install = section('앱 설치');
    install.append(button('홈 화면에 설치', () => view.leave(() => { view.close(); onInstall(); })));
    view.body.append(install);
  }

  function snapshot() {
    const sortedAliases = Object.keys(aliases).sort().map(key => [key, aliases[key]]);
    return JSON.stringify([name.value.trim(), day.value, night.value, title.value.trim(), sortedAliases]);
  }
  let savedSnapshot = snapshot();
  view.isDirty = () => snapshot() !== savedSnapshot;
  function persist(exporting) {
    view.error.textContent = '';
    if (!view.form.reportValidity()) return false;
    const dayStart = minutesFrom(day.value), nightStart = minutesFrom(night.value);
    if (!(dayStart < nightStart)) { view.error.textContent = '주간 시작은 야간 시작보다 빨라야 해요.'; return false; }
    if (!title.value.trim()) { view.error.textContent = '일정 제목 형식을 입력해 주세요.'; return false; }
    if (exporting && !people.has(name.value.trim())) {
      view.error.textContent = '캘린더로 내보낼 이름을 근무표 명단에서 선택해 주세요.'; return false;
    }
    try {
      const ok = onSaveProfile({ ...draft, myName: name.value.trim(), aliases: { ...aliases }, dayStart, nightStart,
        titleTemplate: title.value.trim() });
      if (ok) { savedSnapshot = snapshot(); view.updateDirty(); }
      else view.error.textContent = '설정을 저장하지 못했어요.';
      return ok;
    } catch (error) { view.error.textContent = error.message || '설정을 저장하지 못했어요.'; return false; }
  }
  view.save = () => persist(false);
  view.actions.append(button('저장', view.saveAndContinue, 'button primary'));
}

function daysIn(year, month) {
  const date = new Date(0);
  date.setFullYear(year, month, 0);
  return date.getDate();
}
function weekday(year, month, day) {
  const date = new Date(0);
  date.setFullYear(year, month - 1, day);
  return '일월화수목금토'[date.getDay()];
}
function copyRoster(roster) {
  return { year: roster.year, month: roster.month,
    people: roster.people.map(person => ({ ...person, marks: [...person.marks] })) };
}

export function openImport(dialog, state, onSaveRoster) {
  const view = newPanel(dialog, '근무표 가져오기');
  const fileInput = input('', 'file');
  fileInput.accept = 'image/*';
  const fileField = field('근무표 사진', fileInput);
  const progress = el('progress');
  progress.max = 1;
  progress.hidden = true;
  progress.setAttribute('aria-label', '사진 인식 진행률');
  const status = el('p', undefined, 'muted');
  status.setAttribute('role', 'status');
  const preview = el('details', undefined, 'photo-preview');
  preview.hidden = true;
  const photo = el('img');
  photo.alt = '가져온 근무표 원본';
  preview.append(el('summary', '사진 원본 보기'), photo);
  const review = el('div', undefined, 'photo-review');
  view.body.append(fileField, progress, status, preview, review);
  let url, task = 0, scan, roster, activeDay = 1, confirmed = false;
  let acceptedFiles = null;
  let validationDetails;
  const sourceRows = new WeakMap();
  const checkedNames = new WeakMap();
  let uncertainRows = new Set();
  const clearPhoto = () => { if (url) URL.revokeObjectURL(url); url = undefined; };
  view.cleanups.push(() => { task++; clearPhoto(); });
  view.isDirty = () => Boolean(roster);

  function beginReview(result) {
    scan = result;
    validationDetails = el('details');
    validationDetails.open = true;
    roster = copyRoster(scan.roster);
    uncertainRows = new Set(scan.uncertainNameRows ?? []);
    roster.people.forEach((person, index) => sourceRows.set(person, index));
    activeDay = 1;
    confirmed = false;
    drawReview();
    view.updateDirty();
  }
  fileInput.addEventListener('change', () => {
    const selectedFiles = fileInput.files;
    const file = selectedFiles?.[0];
    if (!file) return;
    // Keep the original filename and review intact when a replacement is declined.
    if (acceptedFiles) fileInput.files = acceptedFiles;
    view.leave(() => {
      acceptedFiles = selectedFiles;
      fileInput.files = selectedFiles;
      readPhoto(file);
    });
  });
  async function readPhoto(file) {
    const token = ++task;
    roster = null;
    view.save = () => false;
    view.updateDirty();
    clearPhoto();
    url = URL.createObjectURL(file);
    photo.src = url;
    preview.hidden = false;
    progress.hidden = false;
    progress.value = 0;
    status.textContent = '사진에서 근무표를 읽는 중…';
    review.replaceChildren(); view.actions.replaceChildren(); view.error.textContent = '';
    try {
      const result = await recognizePhoto(file, { onProgress: fraction => {
        if (token === task && Number.isFinite(fraction)) progress.value = Math.min(1, Math.max(0, fraction));
      } });
      if (token !== task || view.signal.aborted) return;
      status.textContent = '인식한 날짜와 근무 내용을 확인해 주세요.';
      beginReview(result);
    } catch (error) {
      if (token !== task || view.signal.aborted) return;
      status.textContent = '';
      view.error.textContent = error.message || '사진을 읽지 못했어요. 표 전체가 보이는 사진을 선택해 주세요.';
      const now = new Date();
      view.actions.append(button('직접 입력', () => {
        view.error.textContent = '';
        beginReview({ roster: { year: now.getFullYear(), month: now.getMonth() + 1, people: [] } });
      }));
    } finally { if (token === task) progress.hidden = true; }
  }

  function needsNameCheck(person) {
    const name = person.name.trim().normalize('NFC');
    return Array.from(name).length === 1 || uncertainRows.has(sourceRows.get(person));
  }
  function nameIsPending(person) {
    return needsNameCheck(person) && checkedNames.get(person) !== person.name.trim();
  }
  function cropDetail(rect, title, description) {
    if (!rect || !(rect.width > 0 && rect.height > 0 && scan.imageWidth > 0 && scan.imageHeight > 0)) return null;
    const detail = el('details', undefined, 'cell-source');
    const canvas = el('canvas');
    canvas.setAttribute('role', 'img');
    canvas.setAttribute('aria-label', description);
    const draw = () => {
      if (!photo.naturalWidth || !photo.naturalHeight) return;
      const sx = photo.naturalWidth / scan.imageWidth, sy = photo.naturalHeight / scan.imageHeight;
      const width = rect.width * sx, height = rect.height * sy;
      canvas.height = 72; canvas.width = Math.max(1, Math.round(72 * width / height));
      canvas.getContext('2d')?.drawImage(photo, rect.x * sx, rect.y * sy, width, height, 0, 0, canvas.width, canvas.height);
    };
    detail.append(el('summary', title), canvas);
    detail.addEventListener('toggle', () => {
      if (detail.open && photo.complete) draw();
      else if (detail.open) photo.addEventListener('load', draw, { once: true, signal: view.signal });
    });
    return detail;
  }

  function drawReview() {
    review.replaceChildren(); view.actions.replaceChildren(); view.error.textContent = '';
    const period = section('근무표 검토');
    const year = input(String(roster.year), 'number'), month = el('select');
    year.min = '1'; year.max = '9999'; year.required = true;
    for (let m = 1; m <= 12; m++) month.append(option(String(m), `${m}월`));
    month.value = String(roster.month);
    function changeMonth() {
      const y = Number(year.value), m = Number(month.value);
      if (!Number.isInteger(y) || y < 1 || y > 9999 || !Number.isInteger(m) || m < 1 || m > 12) return;
      if (y === roster.year && m === roster.month) return;
      roster.year = y; roster.month = m;
      const count = daysIn(y, m);
      for (const person of roster.people) while (person.marks.length < count) person.marks.push('?');
      activeDay = Math.min(activeDay, count); confirmed = false; drawReview();
    }
    year.addEventListener('change', changeMonth); month.addEventListener('change', changeMonth);
    const dates = el('div', undefined, 'clock-fields');
    dates.append(field('연도', year), field('월', month)); period.append(dates);
    const dayCount = daysIn(roster.year, roster.month);
    const daySelect = el('select');
    for (let d = 1; d <= dayCount; d++) {
      daySelect.append(option(String(d), `${d}일 (${weekday(roster.year, roster.month, d)})`));
    }
    daySelect.value = String(activeDay);
    const step = by => { activeDay += by; drawReview(); };
    const prev = button('이전 날', () => step(-1)), next = button('다음 날', () => step(1));
    prev.disabled = activeDay <= 1; next.disabled = activeDay >= dayCount;
    daySelect.addEventListener('change', () => { activeDay = Number(daySelect.value); drawReview(); });
    const dayNav = el('div', undefined, 'day-review-nav');
    dayNav.append(prev, field('검토할 날짜', daySelect), next);
    period.append(dayNav); review.append(period);

    const oldKey = `${String(roster.year).padStart(4, '0')}-${String(roster.month).padStart(2, '0')}`;
    const old = state.rosters[oldKey];
    const diagnostics = el('div', undefined, 'review-checks');
    diagnostics.setAttribute('aria-live', 'polite');
    const getDraft = () => ({ year: roster.year, month: roster.month, people: roster.people.map(p => ({
      name: p.name.trim(), role: p.role, marks: Array.from({ length: dayCount }, (_, i) => p.marks[i]?.trim() || '?')
    })) });
    let warnings = [];
    function updateChecks() {
      const draft = getDraft();
      warnings = [...new Set([...(scan.notes || []), ...validationWarnings(draft, scan)])];
      diagnostics.replaceChildren();
      const pending = roster.people.filter(nameIsPending).length;
      if (pending) diagnostics.append(el('p', `원본과 비교할 이름 ${pending}명`, 'name-review-status'));
      if (old) {
        const before = new Map(old.people.map(p => [p.name, p]));
        let changes = 0;
        for (const p of draft.people) {
          const prior = before.get(p.name);
          if (!prior) changes += 1;
          else {
            if (p.role !== prior.role) changes++;
            changes += p.marks.filter((v, i) => v !== prior.marks[i]).length;
            before.delete(p.name);
          }
        }
        diagnostics.append(el('p', `기존 근무표와 다른 항목 ${changes + before.size}건`));
      }
      validationDetails.replaceChildren(el('summary', `검증 결과 ${warnings.length}건`));
      if (warnings.length) {
        const list = el('ul'); warnings.forEach(w => list.append(el('li', w))); validationDetails.append(list);
      }
      diagnostics.append(validationDetails);
    }
    updateChecks(); review.append(diagnostics);
    const rows = el('div', undefined, 'review-people');
    const markList = el('datalist'); markList.id = 'schedule-marks';
    marks.forEach(mark => markList.append(option(markLabel(mark), markLabel(mark))));
    review.append(markList, rows);
    const touched = () => {
      confirmed = false; view.error.textContent = ''; save.textContent = '이 달 근무표 저장'; updateChecks();
    };
    for (const person of roster.people) {
      const row = el('div', undefined, 'review-person');
      const name = input(person.name); name.placeholder = '이름 또는 직책';
      const nameGroup = el('div', undefined, 'review-person-name');
      nameGroup.append(field('이름', name));
      const index = sourceRows.get(person);
      const nameSource = cropDetail(scan.nameRects?.[index], '원본 성명 보기', '원본 성명 확대');
      if (nameSource) {
        nameSource.classList.add('name-source');
        nameSource.open = nameIsPending(person);
        nameGroup.append(nameSource);
      }
      const checkLabel = el('label', undefined, 'name-confirm');
      const check = input('', 'checkbox');
      check.setAttribute('aria-label', '이름 원본 확인');
      checkLabel.append(check, el('span', '원본을 확인했고 이 이름으로 저장할게요.'));
      nameGroup.append(checkLabel);
      function updateNameControls() {
        const required = needsNameCheck(person);
        checkLabel.hidden = !required;
        check.checked = required && !nameIsPending(person);
        row.dataset.nameReview = required ? (check.checked ? 'confirmed' : 'pending') : 'ready';
      }
      updateNameControls();
      check.addEventListener('change', () => {
        if (check.checked) checkedNames.set(person, person.name.trim());
        else checkedNames.delete(person);
        updateNameControls(); touched();
      });
      const role = el('select'); role.append(option('staff', '직원'), option('service', '사복')); role.value = person.role;
      const mark = input(markLabel(person.marks[activeDay - 1] || '?'));
      mark.setAttribute('list', markList.id);
      mark.addEventListener('input', () => {
        const value = mark.value.trim(); person.marks[activeDay - 1] = uiNames.get(value) ?? value; touched();
      });
      name.addEventListener('input', () => {
        person.name = name.value; checkedNames.delete(person);
        updateNameControls();
        if (nameIsPending(person) && nameSource) nameSource.open = true;
        touched();
      });
      role.addEventListener('change', () => { person.role = role.value; touched(); });
      row.append(nameGroup, field('구분', role), field(`${activeDay}일 근무`, mark));
      const before = old?.people.find(p => p.name === person.name)?.marks[activeDay - 1];
      if (before && before !== person.marks[activeDay - 1]) row.append(el('small', `기존 ${markLabel(before)}`, 'muted'));
      const remove = button('행 삭제', () => {
        if (!window.confirm(`${person.name || '선택한 근무자'} 행을 지울까요?`)) return;
        roster.people.splice(roster.people.indexOf(person), 1); confirmed = false; drawReview();
      });
      remove.classList.add('remove-person'); row.append(remove);
      const cellSource = cropDetail(scan.cellRects?.[index]?.[activeDay - 1], '원본 칸 보기', `${activeDay}일 ${person.name} 원본 칸`);
      if (cellSource) row.append(cellSource);
      rows.append(row);
    }
    review.append(button('근무자 추가', () => {
      roster.people.push({ name: '', role: 'staff', marks: Array(dayCount).fill('?') });
      confirmed = false; drawReview();
      review.querySelector('.review-person:last-child input')?.focus();
    }));

    view.save = () => {
      if (!view.form.reportValidity()) return false;
      const unresolved = rows.querySelector('[data-name-review="pending"]');
      if (unresolved) {
        view.error.textContent = '확인이 필요한 이름이 있어요. 사진과 비교해 수정하거나 그대로 확인해 주세요.';
        const detail = unresolved.querySelector('.name-source');
        if (detail) detail.open = true;
        unresolved.querySelector('input[aria-label="이름"]')?.focus();
        return false;
      }
      const value = getDraft(), issue = rosterError(value);
      if (issue) { view.error.textContent = issue; return false; }
      if (!confirmed && (old || warnings.length)) {
        confirmed = true;
        view.error.textContent = [old && '기존 월 근무표를 교체해요.', warnings.length && `검증 결과 ${warnings.length}건이 있어요.`, '확인했으면 저장해 주세요.'].filter(Boolean).join(' ');
        save.textContent = '확인하고 저장'; return false;
      }
      try {
        if (onSaveRoster(value)) return true;
        view.error.textContent = '근무표를 저장하지 못했어요.';
      } catch (error) { view.error.textContent = error.message || '근무표를 저장하지 못했어요.'; }
      return false;
    };
    const save = button(confirmed ? '확인하고 저장' : '이 달 근무표 저장', view.saveAndContinue, 'button primary');
    view.actions.append(save);
  }
}
