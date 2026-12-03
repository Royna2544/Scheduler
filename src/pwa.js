const appRoot = new URL('../', import.meta.url);
const seenKey = 'sched:install-dismissed:' + appRoot.pathname;
let deferredInstall;
let installUI;
let dismissedThisVisit = false;

window.addEventListener('beforeinstallprompt', event => {
  event.preventDefault();
  deferredInstall = event;
  installUI?.offer();
});

function standalone() {
  return navigator.standalone === true ||
    ['standalone', 'minimal-ui', 'fullscreen'].some(mode => window.matchMedia('(display-mode: ' + mode + ')').matches);
}

function userDismissed() {
  try { return dismissedThisVisit || localStorage.getItem(seenKey) === '1'; }
  catch { return dismissedThisVisit; }
}

function rememberDismissal() {
  dismissedThisVisit = true;
  try { localStorage.setItem(seenKey, '1'); } catch { /* The choice still holds until this tab closes. */ }
}

function manualPlatform() {
  if (/iPhone|iPod|iPad/.test(navigator.userAgent) ||
      (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1)) return 'ios';
  if (/Android/.test(navigator.userAgent) && /Firefox\//.test(navigator.userAgent)) return 'firefox';
  return null;
}

function control(text, callback, primary = false) {
  const node = document.createElement('button');
  node.type = 'button';
  node.textContent = text;
  if (primary) node.className = 'pwa-primary';
  node.addEventListener('click', callback);
  return node;
}

export function setupInstall() {
  if (installUI) return installUI.open;
  const host = document.getElementById('install-prompt');
  const card = document.createElement('div');
  card.className = 'pwa-card';
  const title = document.createElement('h2');
  title.id = 'install-title';
  const copy = document.createElement('p');
  copy.id = 'install-instructions';
  const actions = document.createElement('div');
  actions.className = 'pwa-actions';
  card.append(title, copy, actions);
  const modal = document.createElement('dialog');
  modal.className = 'pwa-dialog';
  modal.setAttribute('aria-labelledby', title.id);
  modal.setAttribute('aria-describedby', copy.id);
  host.setAttribute('aria-labelledby', title.id);

  function hide(remember = true) {
    if (remember) rememberDismissal();
    if (modal.open) modal.close();
    host.hidden = true;
  }
  modal.addEventListener('cancel', event => { event.preventDefault(); hide(); });

  function instructions(platform) {
    title.textContent = '홈 화면에 추가';
    copy.textContent = platform === 'ios'
      ? '공유 버튼을 누르고 ‘홈 화면에 추가’를 선택해 주세요. ‘웹 앱으로 열기’가 보이면 켠 뒤 ‘추가’를 누르세요.'
      : platform === 'firefox'
        ? '브라우저 메뉴에서 ‘설치’ 또는 ‘홈 화면에 추가’를 선택해 주세요.'
        : '이 브라우저에서는 설치 창을 직접 열 수 없어요. 브라우저 메뉴에 ‘앱 설치’ 또는 ‘홈 화면에 추가’가 있는지 확인해 주세요.';
    actions.replaceChildren(control('확인', () => hide(), true));
  }

  function render(manual) {
    if (standalone()) { hide(false); return; }
    const platform = manualPlatform();
    if (!manual && (userDismissed() || (!platform && !deferredInstall))) return;
    host.hidden = false;
    if (manual) {
      modal.append(card);
      host.replaceChildren(modal);
      if (!modal.open) modal.showModal();
    } else {
      if (modal.open) return;
      host.replaceChildren(card);
    }
    if (manual && !deferredInstall) { instructions(platform); return; }
    title.textContent = '홈 화면에 설치할까요?';
    copy.textContent = '홈 화면에서 근무표를 바로 열 수 있어요.';
    actions.replaceChildren(control('닫기', () => hide()), control('설치', async () => {
      const event = deferredInstall;
      if (!event) { instructions(platform); return; }
      deferredInstall = null;
      try {
        await event.prompt();
        await event.userChoice;
        hide();
      } catch { instructions(platform); }
    }, true));
  }
  installUI = { open: () => render(true), offer: () => render(false) };
  window.addEventListener('appinstalled', () => {
    deferredInstall = null;
    hide();
  });
  window.matchMedia('(display-mode: standalone)').addEventListener('change', () => {
    if (standalone()) hide(false);
  });
  if ('serviceWorker' in navigator && window.isSecureContext) {
    navigator.serviceWorker.register(new URL('sw.js', appRoot), { scope: appRoot.pathname, updateViaCache: 'none' })
      .catch(() => { /* An unsupported installation keeps the online app usable. */ });
  }
  installUI.offer();
  return installUI.open;
}
