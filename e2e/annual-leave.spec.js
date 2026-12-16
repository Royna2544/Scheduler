import { test, expect } from '@playwright/test';

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    const key = 'com.royna.sched.web.v1';
    if (localStorage.getItem(key)) return;
    const personal = Array(31).fill('비');
    personal[2] = '○';
    personal[3] = '★';
    personal[6] = '○';
    const people = [
      { name: '동료', role: 'staff', marks: Array(31).fill('○') },
      { name: '모의사복', role: 'service', marks: personal },
    ];
    localStorage.setItem(key, JSON.stringify({
      profile: { myName: '모의사복', aliases: {}, dayStart: 510, nightStart: 1050, titleTemplate: '{근무}' },
      rosters: { '2026-12': { year: 2026, month: 12, people } },
    }));
  });
});

async function openAt(page, time) {
  await page.clock.setFixedTime(new Date(time));
  await page.goto(process.env.SCHEDULER_E2E_URL);
}

function savedRoster(page) {
  return page.evaluate(() => JSON.parse(localStorage.getItem('com.royna.sched.web.v1')).rosters['2026-12']);
}

test('annual leave confirms the upcoming shift and changes only my roster cell', async ({ page }) => {
  await openAt(page, '2026-12-03T07:30:00+09:00');
  const card = page.locator('.personal-card');
  const leave = card.getByRole('button', { name: '연차', exact: true });
  const nextNight = card.getByText(/다음 근무.*12월 4일.*야간/);
  const original = await savedRoster(page);
  await expect(card.getByRole('heading')).toContainText('1시간 뒤 출근');

  async function respond(accept, date, shift) {
    const [dialog] = await Promise.all([
      page.waitForEvent('dialog').then(async dialog => {
        if (accept) await dialog.accept();
        else await dialog.dismiss();
        return dialog;
      }),
      leave.click(),
    ]);
    expect(dialog.type()).toBe('confirm');
    expect(dialog.message()).toContain(date);
    expect(dialog.message()).toContain(shift);
    expect(dialog.message()).toContain('연차');
  }

  await respond(false, '12월 3일', '주간');
  expect(await savedRoster(page)).toEqual(original);
  await expect(card.getByRole('heading')).toContainText('1시간 뒤 출근');
  await respond(true, '12월 3일', '주간');
  await expect(nextNight).toBeVisible();
  const expected = structuredClone(original);
  expected.people[1].marks[2] = '연차';
  expect(await savedRoster(page)).toEqual(expected);

  await page.getByRole('button', { name: '달력', exact: true }).click();
  await expect(page.getByRole('button', { name: '12월 3일 (목) 연차' })).toBeVisible();
  await page.reload();
  await expect(nextNight).toBeVisible();
  await respond(true, '12월 4일', '야간');
  await expect(card).toContainText(/다음 근무.*12월 7일.*주간/);
  expected.people[1].marks[3] = '연차';
  expect(await savedRoster(page)).toEqual(expected);
  await respond(true, '12월 7일', '주간');
  await expect(leave).toBeHidden();
  await expect(card.getByRole('heading')).toHaveText('오늘은 연차');
  expected.people[1].marks[6] = '연차';
  expect(await savedRoster(page)).toEqual(expected);
});

test('annual leave is hidden on duty, through an overnight shift, and without a next duty', async ({ page }) => {
  const card = page.locator('.personal-card');
  const leave = card.getByRole('button', { name: '연차', exact: true });
  await openAt(page, '2026-12-03T10:00:00+09:00');
  await expect(card).toContainText('퇴근까지');
  await expect(card).toContainText(/다음 근무.*12월 4일.*야간/);
  await expect(leave).toBeHidden();

  await openAt(page, '2026-12-05T07:30:00+09:00');
  await expect(card).toContainText('퇴근까지 1시간');
  await expect(card).toContainText(/다음 근무.*12월 7일.*주간/);
  await expect(leave).toBeHidden();

  await openAt(page, '2026-12-08T10:00:00+09:00');
  await expect(card).toContainText('오늘은 비번');
  await expect(leave).toBeHidden();
});
