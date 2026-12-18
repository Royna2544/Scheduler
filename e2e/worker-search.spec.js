import { test, expect } from '@playwright/test';
import { serveBuild } from '../scripts/serve.js';
import { checkContrast } from './helpers/contrast.js';

const nav = (page, name) => page.getByRole('navigation').getByRole('button', { name, exact: true });
const search = page => page.getByRole('searchbox', { name: '근무자 검색' });
const results = page => page.getByRole('table', { name: '근무자 일정' });
const dataRows = page => results(page).locator('tbody tr');
const month = page => page.getByRole('combobox', { name: '조회 월' });
const scheduleList = page => page.getByRole('region', { name: '근무자 일정 목록' });

// The first result for the date must appear immediately below the pinned column headings.
async function expectFirstDay(page, day) {
  await expect(scheduleList(page)).toBeVisible();
  await expect.poll(() => scheduleList(page).evaluate((list, day) => {
    const first = list.querySelector(`tbody tr[data-day="${day}"]`);
    if (!first) return Infinity;
    const header = list.querySelector('th').getBoundingClientRect();
    const top = list.getBoundingClientRect().top + list.clientTop;
    return Math.max(Math.abs(header.top - top), Math.abs(first.getBoundingClientRect().top - header.bottom));
  }, day)).toBeLessThanOrEqual(2);
}

test.beforeEach(async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-12-03T01:00:00Z'));
  await page.addInitScript(() => {
    const key = 'com.royna.sched.web.v1';
    if (localStorage.getItem(key)) return;
    function worker(name, overrides) {
      const marks = Array(31).fill('비');
      for (const [day, mark] of Object.entries(overrides)) marks[Number(day) - 1] = mark;
      return { name, role: 'staff', marks };
    }
    const december = [
      worker('박지연', { 1: '○', 2: '○', 3: '○', 4: '★', 5: '★', 31: '○' }),
      worker('김민수', { 1: '○', 2: '★', 5: '○', 6: '휴', 7: '?', 8: '현장 지원', 31: '★' }),
      worker('김민지', { 2: '○' })
    ];
    const january = [worker('박지연', { 1: '○' }), worker('김민수', { 1: '○' })];
    const february = [{ name: '박지연', role: 'staff', marks: Array(28).fill('비') }];
    localStorage.setItem(key, JSON.stringify({
      profile: { myName: '박지연', aliases: { 김민수: 'Min 팀장', 박지연: '김민교대장' }, dayStart: 510, nightStart: 1050, titleTemplate: '{근무}' },
      rosters: {
        '2026-12': { year: 2026, month: 12, people: december },
        '2027-01': { year: 2027, month: 1, people: january },
        '2027-02': { year: 2027, month: 2, people: february }
      }
    }));
  });
  await page.goto(process.env.SCHEDULER_E2E_URL);
});

test('real names and aliases filter date-ordered results and retain the query across months and tabs', async ({ page }) => {
  await nav(page, '근무자').click();
  const suggestions = page.getByRole('group', { name: '근무자 선택' });
  await expect(suggestions.getByRole('button', { name: /김민수/ })).toBeVisible();
  await expect(suggestions.getByRole('button')).toHaveCount(2);
  await expect(suggestions.getByRole('button', { name: /박지연|김민교대장/ })).toHaveCount(0);
  await expect(dataRows(page)).toHaveCount(0);
  for (const self of ['박지연', '김민교대장']) {
    await search(page).fill(self);
    await expect(dataRows(page)).toHaveCount(0);
    await expect(suggestions.getByRole('button')).toHaveCount(0);
  }
  await search(page).fill('김 민');
  await expect(dataRows(page)).toHaveCount(62);
  const days = await dataRows(page).locator('> :first-child').allTextContents();
  expect(days.map(day => parseInt(day, 10))).toEqual(Array.from({ length: 62 }, (_, i) => Math.floor(i / 2) + 1));
  await search(page).fill('m I n');
  await expect(dataRows(page)).toHaveCount(31);
  await expect(dataRows(page).first()).toContainText('함께 근무');
  await expect(dataRows(page).nth(1)).toContainText('내 주간 후 교대');
  await expect(dataRows(page).nth(1)).toContainText('다음 날 내 주간과 교대');
  await expect(dataRows(page).nth(4)).toContainText('전날 내 야간 후 교대');
  await expect(dataRows(page).nth(4)).toContainText('내 야간과 교대');
  await expect(dataRows(page).nth(2)).toContainText('비번');
  await expect(dataRows(page).nth(5)).toContainText('휴무');
  await expect(dataRows(page).nth(6)).toContainText('미확인');
  await expect(dataRows(page).nth(7)).toContainText('현장 지원');
  for (const index of [2, 5, 6, 7]) await expect(dataRows(page).nth(index)).not.toContainText(/교대|함께 근무/);
  await expect(dataRows(page).last()).toContainText('다음 날 내 주간과 교대');
  await month(page).selectOption('2027-01');
  await expect(dataRows(page).first()).toContainText('1일 (금)');
  await expect(dataRows(page).first()).toContainText('함께 근무');
  await nav(page, '근무').click();
  await nav(page, '근무자').click();
  await expect(search(page)).toHaveValue('m I n');
  await expect(month(page)).toHaveValue('2027-01');
  await search(page).fill('없는이름');
  await expect(dataRows(page)).toHaveCount(0);
  await search(page).fill('');
  await month(page).selectOption('2027-02');
  await expect(page.getByRole('status')).toHaveText('이 달에는 다른 근무자가 없어요.');
  await expect(suggestions.getByRole('button')).toHaveCount(0);
  await expect(dataRows(page)).toHaveCount(0);
});

test('a day edited in another tab updates the open worker schedule', async ({ page, context }) => {
  await nav(page, '근무자').click();
  await search(page).fill('민수');
  await expect(dataRows(page).first()).toContainText('함께 근무');
  await expectFirstDay(page, '2026-12-03');
  const manualPosition = await scheduleList(page).evaluate(list => {
    list.scrollTop = 37;
    return list.scrollTop;
  });
  expect(manualPosition).toBe(37);

  const calendar = await context.newPage();
  await calendar.clock.setFixedTime(new Date('2026-12-03T01:00:00Z'));
  await calendar.goto(process.env.SCHEDULER_E2E_URL);
  await nav(calendar, '달력').click();
  await calendar.getByRole('button', { name: '12월 1일 (화) 주간', exact: true }).press('Shift+F10');
  const editor = calendar.getByRole('dialog');
  await editor.getByLabel('Min 팀장 (김민수)', { exact: true }).selectOption('휴');
  await editor.getByRole('button', { name: '저장', exact: true }).click();

  await expect(search(page)).toHaveValue('민수');
  await expect(dataRows(page).first()).toContainText('휴무');
  await expect(dataRows(page).first()).not.toContainText('함께 근무');
  expect(await scheduleList(page).evaluate(list => list.scrollTop)).toBe(manualPosition);
});

test('search and worker selection anchor the local calendar date, including the last day of the month', async ({ page }) => {
  // 00:15 on the 31st in Seoul, while the active night shift still belongs to the 30th.
  await page.clock.setFixedTime(new Date('2026-12-30T15:15:00Z'));
  await page.setViewportSize({ width: 320, height: 640 });
  const workerTab = nav(page, '근무자');
  await workerTab.click();
  const choices = page.getByRole('group', { name: '근무자 선택' });
  const choice = choices.getByRole('button', { name: /김민수/ });
  await choice.click();
  await expectFirstDay(page, '2026-12-31');
  await expect(choice).toBeFocused();
  await expect(search(page)).toBeInViewport({ ratio: 1 });
  await expect(month(page)).toBeInViewport({ ratio: 1 });
  await expect(workerTab).toBeInViewport({ ratio: 1 });

  await search(page).fill('김 민');
  await expect(dataRows(page)).toHaveCount(62);
  await expectFirstDay(page, '2026-12-31');
  await expect(search(page)).toBeFocused();
  const list = scheduleList(page);
  await expect(list).toHaveAttribute('tabindex', '0');
  await list.press('Home');
  await expectFirstDay(page, '2026-12-01');
  await choice.press('Enter');
  await expect(dataRows(page)).toHaveCount(31);
  await expectFirstDay(page, '2026-12-31');
  await expect(choice).toBeFocused();

  await month(page).selectOption('2027-01');
  await expectFirstDay(page, '2027-01-01');
  await month(page).selectOption('2026-12');
  await expectFirstDay(page, '2026-12-31');
});

test('offline search starts in the calendar month and profiles update the open results', async ({ page }) => {
  const server = await serveBuild();
  try {
    await page.goto(server.url);
    await page.waitForFunction(() => Boolean(navigator.serviceWorker.controller));
  } finally {
    await server.close();
  }
  await page.reload();
  await nav(page, '달력').click();
  await page.getByRole('button', { name: '다음 달' }).click();
  await nav(page, '근무자').click();
  await expect(month(page)).toHaveValue('2027-01');
  await page.getByRole('group', { name: '근무자 선택' }).getByRole('button', { name: /김민수/ }).click();
  await expect(dataRows(page).first()).toContainText('함께 근무');
  await page.getByRole('button', { name: '설정', exact: true }).click();
  const settings = page.getByRole('dialog');
  await settings.getByLabel('근무표 명단', { exact: true }).selectOption('김민수');
  await settings.getByText('직원 표시 이름 관리', { exact: true }).click();
  await settings.getByLabel('김민수', { exact: true }).fill('김 팀장');
  await settings.getByRole('button', { name: '저장', exact: true }).click();
  await expect(dataRows(page)).toHaveCount(0);
  await search(page).fill('');
  const choices = page.getByRole('group', { name: '근무자 선택' });
  await expect(choices.getByRole('button', { name: /김민수|김 팀장/ })).toHaveCount(0);
  await choices.getByRole('button', { name: /박지연/ }).click();
  await expect(dataRows(page).first()).toContainText('박지연');
  await expect(dataRows(page).first()).toContainText('함께 근무');
});

for (const scheme of ['light', 'dark']) {
  test.describe(scheme, () => {
    test.use({ colorScheme: scheme, viewport: { width: 320, height: 740 } });
    test('narrow layout keeps the date, name, duty and handovers inside each row', async ({ page }) => {
      const workerTab = nav(page, '근무자');
      await workerTab.click();
      await expect(workerTab).toHaveAttribute('aria-current', 'page');
      const choice = page.getByRole('group', { name: '근무자 선택' }).getByRole('button', { name: /김민수/ });
      await checkContrast(choice, scheme);
      await choice.click();
      await checkContrast(choice, scheme);
      await checkContrast(search(page), scheme);
      await checkContrast(search(page), scheme, 'borderTopColor', 3);
      const handover = dataRows(page).nth(1);
      await checkContrast(handover.getByText('야간', { exact: true }), scheme);
      await checkContrast(handover.getByText('다음 날 내 주간과 교대', { exact: true }), scheme);
      const geometry = await handover.evaluate(row => {
        const cells = [...row.cells];
        return {
          pageWidth: document.documentElement.scrollWidth,
          viewport: innerWidth,
          inside: cells.every(cell => {
            const box = cell.getBoundingClientRect();
            return box.left >= 0 && box.right <= innerWidth + 1 && cell.scrollWidth <= cell.clientWidth + 1;
          })
        };
      });
      expect(geometry.pageWidth).toBeLessThanOrEqual(geometry.viewport);
      expect(geometry.inside).toBe(true);
      await expect(workerTab).toBeInViewport();
    });
  });
}
