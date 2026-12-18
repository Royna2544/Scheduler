import {
  activeSlot, adjacent, commuteTimes, dayKey, displayName, markLabel, markOn, monthKey,
  nextLeaveTarget, nextShiftDetail, personalLabel, personalStatus
} from "./domain.js";
import { createForecastClient, inForecastWindow, weatherAt, commuteTimeText } from './weather.js';
import { workerMatches, workerRows } from './worker-search.js';

const weekdays = ["일", "월", "화", "수", "목", "금", "토"];
const shifts = { day: { label: "주간", mark: "○" }, night: { label: "야간", mark: "★" } };
const glyphs = {
  schedule: ["M5 6.5h14v13H5z", "M8.5 4v4M15.5 4v4M5 10.5h14M8.5 14h2M13.5 14h2M8.5 17h2"],
  people: ["M3 19v-2c0-2.3 2.1-4 5-4s5 1.7 5 4v2M15 13.2c3.1.2 5 1.5 5 4v1.8", "M11.5 7.5a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0ZM15 4.4a3.3 3.3 0 0 1 0 6.3"],
  search: ["M16.5 10a6.5 6.5 0 1 1-13 0 6.5 6.5 0 0 1 13 0ZM15 15l5.5 5.5"],
  settings: ["m10.3 3-.5 2-1.7 1-2-.6-1.7 2.9 1.5 1.4-.1 2.1-1.5 1.4 1.7 2.9 2-.6 1.8 1 .5 2h3.4l.5-2 1.8-1 2 .6 1.7-2.9-1.5-1.4v-2.1l1.5-1.4-1.7-2.9-2 .6-1.8-1-.5-2z", "M15 11.2a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z"],
  import: ["M4 15v4a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-4M12 15V4m-4 4 4-4 4 4"],
  export: ["M5 13v6h14v-6M12 3v11m-4-4 4 4 4-4"],
  clock: ["M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0ZM12 7v5l3.4 2"],
  sun: ["M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM12 2v2m0 16v2M2 12h2m16 0h2M4.9 4.9l1.4 1.4m11.4 11.4 1.4 1.4M4.9 19.1l1.4-1.4m11.4-11.4 1.4-1.4"],
  moon: ["M20.5 14.8A8.8 8.8 0 0 1 9.2 3.5a9 9 0 1 0 11.3 11.3Z"],
  left: ["m14.5 5-7 7 7 7"], right: ["m9.5 5 7 7-7 7"],
  down: ["m6 9 6 6 6-6"], info: ["M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0ZM12 11v5M12 8v.1"],
  file: ["M14 2H6a1 1 0 0 0-1 1v18h14V7l-5-5ZM14 2v5h5M8.5 11h7m-7 3.5h7M8.5 18h4"]
};

function node(tag, cls, text) {
  const el = document.createElement(tag);
  if (cls) el.className = cls;
  if (text !== undefined) el.textContent = text;
  return el;
}

function icon(name) {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("aria-hidden", "true");
  svg.classList.add("ui-icon");
  for (const line of glyphs[name]) {
    const path = document.createElementNS(ns, "path");
    path.setAttribute("d", line);
    svg.append(path);
  }
  return svg;
}

function button(cls, label, run, symbol, iconOnly = false) {
  const el = node("button", cls);
  el.type = "button";
  if (symbol) el.append(icon(symbol));
  if (iconOnly) {
    el.setAttribute("aria-label", label);
    el.title = label;
  } else {
    el.append(node("span", "", label));
  }
  el.addEventListener("click", run);
  return el;
}

function monthStart(date, offset = 0) {
  const result = new Date(date);
  result.setHours(0, 0, 0, 0);
  result.setDate(1);
  result.setMonth(result.getMonth() + offset);
  return result;
}

function dateTitle(date) {
  return `${date.getMonth() + 1}월 ${date.getDate()}일 (${weekdays[date.getDay()]})`;
}

function monthTitle(date) { return `${date.getFullYear()}년 ${date.getMonth() + 1}월`; }
function slotTitle(slot) { return `${slot.date.getDate()}일 ${shifts[slot.shift].label}`; }

function assigned(state, slot) {
  const roster = state.rosters[monthKey(slot.date)];
  return roster ? roster.people.filter(person => markOn(person, slot.date) === shifts[slot.shift].mark) : null;
}

function bindDate(day, select, edit) {
  if (!edit) { day.addEventListener('click', select); return; }
  let pointer = null, timer, x, y, moved = false, opened = false;
  function open() {
    if (opened || moved || !day.isConnected) return;
    opened = true;
    edit();
  }
  day.title = '길게 누르거나 우클릭해서 근무 수정';
  day.setAttribute('aria-keyshortcuts', 'Shift+F10');
  day.addEventListener('pointerdown', e => {
    if (!e.isPrimary) return;
    if (e.button === 2) { opened = false; moved = false; return; }
    if (e.button !== 0) return;
    clearTimeout(timer);
    pointer = e.pointerId; x = e.clientX; y = e.clientY; moved = false; opened = false;
    if (day.isConnected) day.setPointerCapture(e.pointerId);
    timer = setTimeout(open, 550);
  });
  day.addEventListener('pointermove', e => {
    if (e.pointerId === pointer && Math.hypot(e.clientX - x, e.clientY - y) > 10) {
      moved = true; clearTimeout(timer);
    }
  });
  function end(e) {
    if (e.pointerId !== pointer) return;
    clearTimeout(timer); pointer = null;
    if (e.type === 'pointercancel') moved = true;
  }
  for (const type of ['pointerup', 'pointercancel', 'lostpointercapture']) day.addEventListener(type, end);
  day.addEventListener('contextmenu', e => {
    e.preventDefault(); clearTimeout(timer);
    open();
  });
  day.addEventListener('keydown', e => {
    if ((e.key === 'F10' && e.shiftKey) || e.key === 'ContextMenu') { e.preventDefault(); edit(); }
  });
  day.addEventListener('click', e => {
    if (e.detail && (opened || moved)) { e.preventDefault(); return; }
    select();
  });
}

export function mountHome(root, { getState, onImport, onSettings, onExport, onEditDay, onAnnualLeave }) {
  let tab = "work";
  let pinned = null;
  let month = monthStart(new Date());
  let workerMonth;
  let workerQuery = "";
  let selectedWorker = "";
  let workerResize;
  let signature = "";
  let oldRosters = null;
  const forecast = createForecastClient();

  const mast = node("header", "mast");
  const bar = node("div", "mast-inner");
  const brand = button("brand", "근무표", () => openTab("work", true));
  const tile = node("span", "brand-tile");
  tile.append(icon("schedule"));
  brand.prepend(tile);

  const tabs = node("nav", "main-nav");
  tabs.setAttribute("aria-label", "주 메뉴");
  const workTab = button("nav-item", "근무", () => openTab("work"), "people");
  const calendarTab = button("nav-item", "달력", () => openTab("calendar"), "schedule");
  const workersTab = button("nav-item", "근무자", () => openTab("workers"), "search");
  tabs.append(workTab, calendarTab, workersTab);
  const actions = node("div", "mast-actions");
  actions.append(button("icon-button", "설정", onSettings, "settings", true),
    button("button primary mast-import", "근무표 가져오기", onImport, "import"));
  bar.append(brand, tabs, actions);
  mast.append(bar);

  const main = node("main", "page");
  main.id = "main";
  main.tabIndex = -1;
  const footer = node("footer", "info-footer");
  footer.append(icon("info"), node("span", "", "사진 인식에 오류가 있을 수 있어요. 중요한 일정은 원본 근무표에서 다시 확인해 주세요."));
  root.replaceChildren(mast, main, footer);

  function selection() {
    return pinned ?? activeSlot(new Date(), getState().profile);
  }

  function openTab(next, today = false) {
    if (today) pinned = null;
    if (next === "workers" && (tab === "calendar" || !workerMonth)) {
      workerMonth = monthStart(tab === "calendar" ? month : (pinned?.date ?? new Date()));
    }
    if (next === "calendar" && tab !== next) month = monthStart(tab === "workers" ? workerMonth : selection().date);
    const changed = tab !== next;
    tab = next;
    refresh();
    if (changed) window.scrollTo({ top: 0, behavior: "instant" });
  }

  function chooseSlot(slot) {
    if (slot.date.getFullYear() < 1 || slot.date.getFullYear() > 9999) return;
    const live = activeSlot(new Date(), getState().profile);
    pinned = slot.shift === live.shift && dayKey(slot.date) === dayKey(live.date) ? null : slot;
    openTab("work");
  }

  function chooseDate(date) { chooseSlot({ date, shift: selection().shift }); }

  function changeMonth(date) {
    month = monthStart(date);
    refresh();
  }

  function restoreFocus(id) {
    if (!id) return;
    for (const candidate of main.querySelectorAll("[data-focus-id]")) {
      if (candidate.dataset.focusId === id) {
        candidate.focus({ preventScroll: true });
        break;
      }
    }
  }

  function refresh({ keepDate = false } = {}) {
    const state = getState();
    const now = new Date();
    const live = activeSlot(now, state.profile);
    const rosters = JSON.stringify(state.rosters);
    if (tab !== "workers" && !keepDate && oldRosters !== null && oldRosters !== rosters) {
      const before = JSON.parse(oldRosters);
      const changed = Object.entries(state.rosters).filter(([key, roster]) =>
        JSON.stringify(before[key]) !== JSON.stringify(roster));
      if (changed.length === 1) {
        const [key, roster] = changed[0];
        month = monthStart(now);
        month.setFullYear(roster.year, roster.month - 1, 1);
        pinned = key === monthKey(live.date) ? null : { date: new Date(month), shift: "day" };
        tab = "work";
      }
    }
    oldRosters = rosters;
    workersTab.setAttribute("aria-current", tab === "workers" ? "page" : "false");
    workTab.setAttribute("aria-current", tab === "work" ? "page" : "false");
    calendarTab.setAttribute("aria-current", tab === "calendar" ? "page" : "false");
    if (tab === "workers") {
      const key = JSON.stringify([tab, monthKey(workerMonth), dayKey(now), rosters, state.profile]);
      if (key !== signature) {
        const focus = document.activeElement?.dataset?.focusId;
        const previous = main.querySelector(".worker-results");
        const sameMonth = previous?.dataset.month === monthKey(workerMonth);
        const scroll = sameMonth && previous.firstElementChild ? previous.scrollTop : undefined;
        signature = key;
        showWorkersPage(state, scroll);
        restoreFocus(focus);
      }
      return;
    }
    if (workerResize) {
      workerResize.disconnect();
      workerResize = null;
    }
    const slot = pinned ?? live;
    const label = personalLabel(state, now);
    const status = personalStatus(state, now);
    const next = nextShiftDetail(state, now);
    forecast.setSite(state.profile.worksite);
    const times = tab === 'work' && state.profile.worksite ? commuteTimes(state, now) : {};
    const trips = [['다음 출근', times.start], ['퇴근', times.end]].filter(([, time]) => time);
    const offline = !navigator.onLine;
    if (!offline && trips.some(([, time]) => inForecastWindow(time, now))) {
      forecast.update()?.then(() => refresh());
    }
    const { hourly, stale, unavailable } = forecast.snapshot();
    const weatherRows = trips.map(([name, time]) => {
      let summary;
      if (!inForecastWindow(time, now)) summary = '예보 제공 기간 밖';
      else if (hourly) summary = weatherAt(hourly, time) ?? '이 시간대 예보 없음';
      else if (offline || unavailable) summary = '예보를 불러올 수 없음';
      else summary = '예보 불러오는 중…';
      return [name, commuteTimeText(time, now), summary];
    });
    const savedWeather = Boolean(hourly && (stale || offline));
    const key = JSON.stringify([rosters, state.profile, tab, dayKey(slot.date), slot.shift, monthKey(month),
      dayKey(now), label, status, next, weatherRows, savedWeather]);
    if (key === signature) return;
    signature = key;
    const focus = document.activeElement?.dataset?.focusId;
    const previousStrip = main.querySelector(".month-strip");
    const previousScroll = previousStrip?.scrollLeft;
    const previousMonth = previousStrip?.dataset.month;
    main.replaceChildren(tab === "work" ? workPage(state, slot, now, label, status, next, weatherRows, savedWeather) : calendarPage(state, slot, now));
    restoreFocus(focus);
    const strip = main.querySelector(".month-strip");
    if (strip) {
      if (previousMonth === strip.dataset.month && previousScroll !== undefined) strip.scrollLeft = previousScroll;
      else requestAnimationFrame(() => {
        const selected = strip.querySelector('[aria-pressed="true"]');
        if (selected) strip.scrollLeft = selected.offsetLeft - strip.clientWidth / 2 + selected.offsetWidth / 2;
      });
    }
  }

  function workPage(state, slot, now, label, status, next, weatherRows, savedWeather) {
    const section = node("section", "work-page");
    const heading = node("div", "page-heading");
    const dateColumn = node("div");
    dateColumn.append(node("p", "heading-kicker", String(slot.date.getFullYear()) + "년"));
    const title = node("h1");
    const pickDate = button("date-heading", dateTitle(slot.date), () => openTab("calendar"));
    pickDate.append(icon("down"));
    title.append(pickDate);
    dateColumn.append(title);
    const dateActions = node('div', 'month-controls');
    if (state.rosters[monthKey(slot.date)]) {
      const edit = button('button subtle', '근무 수정', () => onEditDay(slot.date));
      edit.dataset.focusId = 'edit-' + dayKey(slot.date);
      dateActions.append(edit);
    }
    dateActions.append(button("button subtle", "오늘", () => openTab("work", true)));
    heading.append(dateColumn, dateActions);
    section.append(heading);

    const layout = node("div", "dashboard-layout");
    const left = node("div", "dashboard-primary");
    const hasRosters = Object.keys(state.rosters).length !== 0;
    const personalShift = label.includes("야간") ? "night" : label.includes("주간") ? "day" : "idle";
    const card = node("section", "personal-card tone-" + personalShift);
    const cardCopy = node("div", "personal-copy");
    const eyebrow = node("div", "personal-label");
    eyebrow.append(icon("clock"), node("span", "", label));
    cardCopy.append(eyebrow, node("h2", "personal-status", status));
    const target = nextLeaveTarget(state, now);
    if (next || target) {
      const duty = node("div", "next-duty");
      duty.append(node("p", "", next ?? `다음 근무: 오늘 ${shifts[target.shift].label}`));
      if (target) {
        const leave = button("button hero-action", "연차", () => {
          const when = `${dateTitle(target.date)} ${shifts[target.shift].label}`;
          if (window.confirm(`${target.name}님의 ${when} 근무를 연차로 변경할까요?`)) onAnnualLeave(target);
        });
        leave.dataset.focusId = "annual-leave";
        duty.append(leave);
      }
      cardCopy.append(duty);
    }
    if (!hasRosters || !state.profile.myName) {
      const action = !hasRosters ? button("button hero-action", "사진 선택", onImport, "import")
        : button("button hero-action", "내 이름 설정", onSettings, "settings");
      cardCopy.append(action);
    }
    const motif = node("span", "hero-motif");
    motif.append(icon(personalShift === "day" ? "sun" : personalShift === "night" ? "moon" : "schedule"));
    card.append(cardCopy, motif);
    if (weatherRows.length) {
      const weather = node('section', 'commute-weather');
      weather.setAttribute('aria-label', '근무지 출퇴근 예보');
      for (const [name, when, summary] of weatherRows) {
        const row = node('p', 'commute-weather-row');
        row.append(node('strong', '', name), ' ', node('span', '', when), ' ', node('span', '', summary));
        weather.append(row);
      }
      const credit = node('small', 'weather-credit');
      if (savedWeather) credit.append('저장된 예보 · ');
      const source = node('a', '', 'Open-Meteo');
      source.setAttribute('aria-label', '날씨 데이터 제공 Open-Meteo');
      source.href = 'https://open-meteo.com/';
      source.target = '_blank';
      source.rel = 'noopener noreferrer';
      credit.append(source);
      weather.append(credit);
      card.append(weather);
    }
    left.append(card);

    const rosterSection = node("section", "roster-section");
    const toolbar = node("div", "roster-heading");
    toolbar.append(node("h2", "", "교대 근무자"));
    const toggle = node("div", "shift-toggle");
    toggle.setAttribute("role", "group");
    toggle.setAttribute("aria-label", "근무 시간대");
    for (const [key, value] of Object.entries(shifts)) {
      const choice = button("shift-option", value.label, () => chooseSlot({ date: slot.date, shift: key }),
        key === "day" ? "sun" : "moon");
      choice.setAttribute("aria-pressed", String(slot.shift === key));
      choice.dataset.focusId = "shift-" + key;
      toggle.append(choice);
    }
    toolbar.append(toggle);
    const cards = node("div", "shift-cards");
    const previous = adjacent(slot, -1);
    const after = adjacent(slot, 1);
    cards.append(adjacentCard(state, previous, true), rosterCard(state, slot), adjacentCard(state, after, false));
    let origin = null;
    let swiped = false;
    cards.addEventListener("pointerdown", event => {
      if (event.isPrimary && event.button === 0) { origin = [event.clientX, event.clientY]; swiped = false; }
    });
    cards.addEventListener("pointercancel", () => { origin = null; });
    cards.addEventListener("pointerup", event => {
      if (!origin) return;
      const dx = event.clientX - origin[0], dy = event.clientY - origin[1];
      origin = null;
      if (Math.abs(dx) > 45 && Math.abs(dx) > Math.abs(dy) * 1.45) {
        swiped = true;
        chooseSlot(dx < 0 ? after : previous);
      }
    });
    cards.addEventListener("click", event => {
      if (swiped) { event.stopPropagation(); event.preventDefault(); }
    }, true);
    rosterSection.append(toolbar, cards);
    left.append(rosterSection);
    layout.append(left, miniCalendar(state, slot, now));
    section.append(layout);
    return section;
  }

  function adjacentCard(state, slot, previous) {
    const names = assigned(state, slot);
    const el = node("button", "adjacent-card");
    el.type = "button";
    el.dataset.focusId = previous ? "prev-slot" : "next-slot";
    el.addEventListener("click", () => chooseSlot(slot));
    const arrow = node("span", "adjacent-arrow");
    arrow.append(icon(previous ? "left" : "right"));
    el.append(arrow, node("strong", "", previous ? "전 근무자" : "다음 근무자"),
      node("span", "adjacent-date", slotTitle(slot)), node("span", "adjacent-count", names === null ? "미등록" : names.length + "명"));
    return el;
  }

  function rosterCard(state, slot) {
    const people = assigned(state, slot);
    const card = node("article", "roster-card tone-" + slot.shift);
    const title = node("h3");
    title.append(icon(slot.shift === "day" ? "sun" : "moon"), node("span", "", slotTitle(slot)));
    card.append(title);
    if (people === null) {
      card.append(node("p", "roster-empty", "이 달의 근무표가 없어요."));
      return card;
    }
    for (const [role, label] of [["staff", "직원"], ["service", "사복"]]) {
      const group = node("div", "role-group");
      group.append(node("h4", "", label));
      const list = node("ul", "names");
      const matches = people.filter(person => person.role === role);
      if (!matches.length) list.append(node("li", "muted", "없음"));
      for (const person of matches) {
        const item = node("li", "", displayName(person, state.profile));
        if (person.name === state.profile.myName) item.append(node("span", "me", "나"));
        list.append(item);
      }
      group.append(list);
      card.append(group);
    }
    return card;
  }

  function miniCalendar(state, slot, now) {
    const side = node("aside", "mini-calendar");
    const heading = node("div", "mini-heading");
    const text = node("div");
    text.append(node("p", "heading-kicker", "내 근무 달력"), node("h2", "", monthTitle(slot.date)));
    heading.append(text, button("icon-button", "전체 달력 보기", () => openTab("calendar"), "right", true));
    side.append(heading, monthGrid(state, monthStart(slot.date), slot.date, now));
    return side;
  }

  function showWorkersPage(state, savedScroll) {
    workerResize?.disconnect();
    const page = node("section", "workers-page");
    const heading = node("div", "page-heading");
    const pickMonth = node("select", "worker-month");
    pickMonth.setAttribute("aria-label", "조회 월");
    pickMonth.dataset.focusId = "worker-month";
    const key = monthKey(workerMonth);
    const dates = new Set([key, ...Object.keys(state.rosters)]);
    for (const value of [...dates].sort().reverse()) {
      const [year, month] = value.split("-").map(Number);
      const option = node("option", "", `${year}년 ${month}월`);
      option.value = value;
      pickMonth.append(option);
    }
    pickMonth.value = key;
    pickMonth.addEventListener("change", () => {
      const [year, number] = pickMonth.value.split("-").map(Number);
      workerMonth.setFullYear(year, number - 1, 1);
      refresh();
    });
    heading.append(node("h1", "", "근무자"), pickMonth);

    const sheet = node("div", "worker-sheet");
    const search = node("input");
    search.type = "search";
    search.setAttribute("aria-label", "근무자 검색");
    search.dataset.focusId = "worker-search";
    search.placeholder = "이름 또는 표시 이름";
    search.autocomplete = "off";
    search.value = workerQuery;
    const searchField = node("div", "worker-search");
    searchField.append(icon("search"), search);
    const suggestions = node("div", "worker-choices");
    suggestions.setAttribute("role", "group");
    suggestions.setAttribute("aria-label", "근무자 선택");
    const result = node("div", "worker-results");
    result.setAttribute("role", "region");
    result.setAttribute("aria-label", "근무자 일정 목록");
    result.tabIndex = 0;
    result.dataset.month = key;
    result.dataset.focusId = "worker-results";
    const message = node("p", "worker-message");
    message.setAttribute("role", "status");
    sheet.append(searchField, suggestions, message, result);
    page.append(heading, sheet);

    function update(scroll) {
      const matches = workerMatches(state, workerMonth, workerQuery);
      suggestions.replaceChildren();
      for (const person of matches) {
        const choice = button("worker-choice", displayName(person, state.profile), () => {
          selectedWorker = person.name;
          search.value = workerQuery = person.name;
          update();
          restoreFocus("worker-choice-" + person.name);
        });
        choice.dataset.focusId = "worker-choice-" + person.name;
        choice.setAttribute("aria-pressed", String(person.name === selectedWorker));
        suggestions.append(choice);
      }
      suggestions.hidden = !matches.length;
      const people = selectedWorker ? matches.filter(person => person.name === selectedWorker) : matches;
      result.replaceChildren();
      if (!state.rosters[key]) message.textContent = "이 달의 근무표가 없어요.";
      else if (!state.rosters[key].people.some(person => person.name !== state.profile.myName)) {
        message.textContent = "이 달에는 다른 근무자가 없어요.";
      } else if (!people.length) message.textContent = "이 달에 일치하는 근무자가 없어요.";
      else if (!workerQuery.trim()) message.textContent = "근무자를 선택하면 날짜별 일정을 볼 수 있어요.";
      else {
        const rows = workerRows(state, workerMonth, people);
        message.textContent = `${people.length}명의 일정`;
        result.append(workerTable(rows));
        const offset = measureAnchor();
        result.scrollTop = scroll ?? offset;
      }
    }
    // Keep the last matching day alignable even when only one row remains below the header.
    function measureAnchor() {
      const table = result.firstElementChild;
      const today = table?.querySelector(`tbody tr[data-day="${dayKey(new Date())}"]`);
      if (!today) {
        result.style.removeProperty("--worker-tail");
        return 0;
      }
      const bounds = table.getBoundingClientRect();
      const offset = today.getBoundingClientRect().top - bounds.top - table.tHead.getBoundingClientRect().height;
      const tail = Math.max(0, result.clientHeight - (bounds.height - offset));
      result.style.setProperty("--worker-tail", Math.ceil(tail) + "px");
      return offset;
    }
    search.addEventListener("input", () => {
      workerQuery = search.value;
      selectedWorker = "";
      update();
    });
    main.replaceChildren(page);
    update(savedScroll);
    workerResize = new ResizeObserver(measureAnchor);
    workerResize.observe(result);
  }

  function workerTable(rows) {
    const table = node("table", "worker-table");
    table.setAttribute("aria-label", "근무자 일정");
    const header = table.createTHead().insertRow();
    for (const title of ["날짜", "근무자", "근무"]) {
      const column = node("th", "", title);
      column.scope = "col";
      header.append(column);
    }
    const body = table.createTBody();
    for (const { date, name, mark, label, relations } of rows) {
      const row = body.insertRow();
      row.dataset.day = dayKey(date);
      row.insertCell().textContent = `${date.getDate()}일 (${weekdays[date.getDay()]})`;
      row.insertCell().textContent = name;
      const duty = row.insertCell();
      const tone = mark === "○" ? " tone-day" : mark === "★" ? " tone-night" : "";
      duty.append(node("span", "worker-duty" + tone, label));
      for (const relation of relations) duty.append(node("span", "worker-relation", relation));
    }
    return table;
  }

  function calendarPage(state, slot, now) {
    const page = node("section", "calendar-page");
    const heading = node("div", "page-heading");
    heading.append(node("h1", "", "근무 달력"), button("button subtle", "캘린더 내보내기", onExport, "export"));
    page.append(heading);
    const sheet = node("div", "month-sheet");
    const toolbar = node("div", "month-toolbar");
    toolbar.append(node("h2", "", monthTitle(month)));
    const controls = node("div", "month-controls");
    controls.append(button("button subtle", "오늘", () => openTab("work", true)));
    for (const [delta, label, symbol] of [[-1, "이전 달", "left"], [1, "다음 달", "right"]]) {
      const control = button("icon-button", label, () => changeMonth(monthStart(month, delta)), symbol, true);
      const year = monthStart(month, delta).getFullYear();
      control.disabled = year < 1 || year > 9999;
      control.dataset.focusId = symbol + "-month";
      controls.append(control);
    }
    toolbar.append(controls);
    const strip = node("div", "month-strip");
    strip.dataset.month = monthKey(month);
    strip.setAttribute("role", "group");
    strip.setAttribute("aria-label", "월 선택");
    for (let number = 0; number < 12; number++) {
      const date = monthStart(month, number - month.getMonth());
      const chip = node("button", "month-chip");
      chip.type = "button";
      chip.dataset.focusId = "month-" + number;
      const available = Boolean(state.rosters[monthKey(date)]);
      chip.setAttribute("aria-pressed", String(number === month.getMonth()));
      chip.append(node("strong", "", monthTitle(date)), node("small", available ? "is-registered" : "", available ? "등록됨" : "미등록"));
      chip.addEventListener("click", () => changeMonth(date));
      strip.append(chip);
    }
    sheet.append(toolbar, strip, monthGrid(state, month, slot.date, now));
    if (!state.rosters[monthKey(month)]) {
      const empty = node("div", "month-empty");
      empty.append(node("span", "", "이 달의 근무표가 없어요."), button("button text-button", "근무표 가져오기", onImport));
      sheet.append(empty);
    }
    page.append(sheet);
    return page;
  }

  function monthGrid(state, start, chosen, now) {
    const grid = node("div", "month-grid");
    const today = dayKey(now), selected = dayKey(chosen);
    const person = state.rosters[monthKey(start)]?.people.find(item => item.name === state.profile.myName);
    for (const [index, name] of weekdays.entries()) grid.append(node("span", "weekday w" + index, name));
    for (let i = 0; i < start.getDay(); i++) grid.append(node("span", "blank-date"));
    const cursor = new Date(start);
    while (cursor.getMonth() === start.getMonth()) {
      const date = new Date(cursor);
      const key = dayKey(date);
      const mark = person ? markOn(person, date) : null;
      const duty = mark ? markLabel(mark) : "";
      const day = node("button", "day-cell w" + date.getDay());
      day.type = "button";
      day.setAttribute("aria-label", dateTitle(date) + (duty ? " " + duty : ""));
      if (key === today) day.setAttribute("aria-current", "date");
      if (key === selected) day.classList.add("selected");
      day.dataset.focusId = "date-" + key;
      day.append(node("span", "day-number", String(date.getDate())));
      if (duty) day.append(node("small", mark === "○" ? "duty-day" : mark === "★" ? "duty-night" : "", duty));
      const edit = state.rosters[monthKey(start)] ? () => onEditDay(date) : null;
      bindDate(day, () => chooseDate(date), edit);
      grid.append(day);
      cursor.setDate(cursor.getDate() + 1);
    }
    return grid;
  }

  refresh();
  return refresh;
}
