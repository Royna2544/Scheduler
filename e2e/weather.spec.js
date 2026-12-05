import { test, expect } from '@playwright/test';

test('home uses the next actual start and overnight end, then reuses the last forecast offline', async ({ page, context }) => {
  // 22:00 on December 31 in Seoul. This overnight shift ends January 1.
  await page.clock.setFixedTime(new Date('2026-12-31T13:00:00Z'));
  await page.addInitScript(() => {
    const key = 'com.royna.sched.web.v1';
    if (localStorage.getItem(key)) return;
    function roster(year, month, day, mark) {
      const marks = Array(31).fill('비');
      marks[day - 1] = mark;
      return { year, month, people: [{ name: '모의직원', role: 'staff', marks }] };
    }
    localStorage.setItem(key, JSON.stringify({ profile: { myName: '모의직원', aliases: {}, dayStart: 510, nightStart: 1050,
      titleTemplate: '{근무}', worksite: { latitude: 37.5, longitude: 127 } },
      rosters: { '2026-12': roster(2026, 12, 31, '★'), '2027-01': roster(2027, 1, 2, '○') } }));
  });
  let count = 0;
  await page.route('https://api.open-meteo.com/v1/forecast?**', async route => {
    count++;
    await route.fulfill({ json: { hourly: { time: ['2027-01-01', '2027-01-02'].map(day => Date.parse(day + 'T00:00:00Z') / 1000),
      temperature_2m: [6, -1], precipitation_probability: [0, 75], weather_code: [0, 73] } } });
  });
  await page.goto(process.env.SCHEDULER_E2E_URL);
  const region = page.getByRole('region', { name: '근무지 출퇴근 예보' });
  await expect(region.locator('p').nth(0)).toHaveText('다음 출근 1월 2일 오전 8시 30분 눈 · -1°C · ☂️ 75%');
  await expect(region.locator('p').nth(1)).toHaveText('퇴근 내일 오전 8시 30분 맑음 · 6°C · ☂️ 0%');
  await page.getByRole('button', { name: '달력', exact: true }).click();
  await expect(region).toHaveCount(0);
  await page.getByRole('button', { name: '근무', exact: true }).click();
  await expect(region).toBeVisible();
  expect(count).toBe(1);
  await context.setOffline(true);
  await expect(region).toContainText('저장된 예보');
  await expect(region).toContainText('☂️ 0%');
  expect(count).toBe(1);
});
