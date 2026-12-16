import { loadState, saveState, buildICS, applyDayChanges, applyAnnualLeave } from './domain.js';
import { mountHome } from './home.js';
import { openImport, openSettings, openDayEditor } from './panels.js';
import { setupInstall } from './pwa.js';

const dialog = document.querySelector('#panel');
const install = setupInstall();
let state = loadState();

function persist(change, options) {
  try {
    const revised = change(loadState());
    saveState(revised);
    state = revised;
    refresh(options);
    return true;
  } catch (error) {
    window.alert(error.message || '이 브라우저에 저장할 수 없어요.');
    return false;
  }
}

function exportCalendar() {
  try {
    const url = URL.createObjectURL(new Blob([buildICS(state)], { type: 'text/calendar;charset=utf-8' }));
    const link = document.createElement('a');
    link.href = url;
    link.download = '근무표.ics';
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 60_000);
  } catch (error) {
    window.alert(error.message || '일정을 내보낼 수 없어요.');
  }
}

const refresh = mountHome(document.querySelector('#app'), {
  getState: () => state,
  onImport: () => openImport(dialog, state, roster => persist(latest => {
    const key = `${String(roster.year).padStart(4, '0')}-${String(roster.month).padStart(2, '0')}`;
    return { ...latest, rosters: { ...latest.rosters, [key]: roster } };
  })),
  onSettings: () => openSettings(dialog, state,
    profile => persist(latest => ({ ...latest, profile })), exportCalendar, install),
  onExport: exportCalendar,
  onAnnualLeave: target => persist(latest => applyAnnualLeave(latest, target), { keepDate: true }),
  onEditDay: date => openDayEditor(dialog, state, date,
    changes => persist(latest => applyDayChanges(latest, date, changes), { keepDate: true })),
});

function reload() { state = loadState(); refresh(); }
window.addEventListener('storage', reload);
window.addEventListener('online', reload);
window.addEventListener('offline', reload);
document.addEventListener('visibilitychange', () => { if (!document.hidden) reload(); });
function tick() {
  setTimeout(() => { if (!document.hidden) refresh(); tick(); }, 60_000 - Date.now() % 60_000);
}
tick();
