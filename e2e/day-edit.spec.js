import { test, expect } from '@playwright/test';

test.use({ hasTouch: true });
test.beforeEach(async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-12-03T01:00:00Z'));
  await page.addInitScript(() => {
    const key = 'com.royna.sched.web.v1';
    if (localStorage.getItem(key)) return;
    const people = ['모의직원', '모의사복'].map((name, i) => ({name, role: i ? 'service' : 'staff', marks: Array(31).fill('비')}));
    people[0].marks[2] = '○'; people[1].marks[2] = '★';
    localStorage.setItem(key, JSON.stringify({rosters: {'2026-12': {year: 2026, month: 12, people}}, profile:
      {myName:'모의직원', aliases: {'모의직원':'소장'}, dayStart:510, nightStart:1050, titleTemplate:'{근무}'}}));
  });
  await page.goto(process.env.SCHEDULER_E2E_URL);
  await page.getByRole('button', { name: '달력', exact: true }).click();
});

test('day edit groups all roles and saves only changed cells without leaving the calendar', async ({ page }) => {
  const day = page.getByRole('button', { name: '12월 3일 (목) 주간' });
  await day.click({ button: 'right' });
  const dialog = page.getByRole('dialog', { name: '12월 3일 (목) 근무 수정' });
  await expect(dialog.getByRole('heading', { name: '직원', exact: true })).toBeVisible();
  await expect(dialog.getByRole('heading', { name: '사복', exact: true })).toBeVisible();
  await dialog.getByLabel('소장 (모의직원)', { exact: true }).selectOption('★');
  await dialog.getByLabel('모의사복', { exact: true }).selectOption('');
  await dialog.getByLabel('모의사복 근무명 직접 입력').fill('현장 지원');
  await expect(dialog.getByRole('status')).toHaveText('변경 2명');
  await dialog.getByRole('button', { name: '저장', exact: true }).click();
  await expect(page.getByRole('heading', { name: '근무 달력' })).toBeVisible();
  const updated = page.getByRole('button', { name: '12월 3일 (목) 야간' });
  await updated.click();
  await page.getByRole('button', { name: '근무 수정', exact: true }).click();
  await expect(dialog.getByLabel('모의사복 근무명 직접 입력')).toHaveValue('현장 지원');
  await dialog.getByLabel('소장 (모의직원)', { exact: true }).selectOption('휴');
  await page.keyboard.press('Escape');
  await page.getByRole('alertdialog').getByRole('button', { name: '저장하지 않고 닫기' }).click();
  await page.reload();
  const roster = await page.evaluate(() => JSON.parse(localStorage.getItem('com.royna.sched.web.v1')).rosters['2026-12']);
  expect(roster.people.map(p => p.marks.slice(1,4))).toEqual([['비','★','비'], ['비','현장 지원','비']]);
});

test('touch hold opens editor; drag, keyboard editing and regular tap keep their own actions', async ({ page, context }) => {
  const day = page.getByRole('button', { name: '12월 3일 (목) 주간' });
  const {x,y,width,height} = await day.boundingBox();
  const client = await context.newCDPSession(page);
  const point = {x:x+width/2, y:y+height/2};
  const touch = (type, points) => client.send('Input.dispatchTouchEvent', {type, touchPoints:points});
  await touch('touchStart',[point]); await touch('touchMove',[{x:point.x+35,y:point.y}]);
  await page.waitForTimeout(650); await touch('touchEnd',[]);
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(page.getByRole('heading', {name:'근무 달력'})).toBeVisible();
  await touch('touchStart',[point]);
  const dialog = page.getByRole('dialog', { name: '12월 3일 (목) 근무 수정' });
  await expect(dialog).toBeVisible(); await touch('touchEnd',[]);
  await dialog.getByRole('button',{name:'닫기'}).click();
  await day.focus(); await page.keyboard.press('Shift+F10'); await expect(dialog).toBeVisible();
  await page.keyboard.press('Escape'); await day.tap();
  await expect(page.getByRole('heading',{name:'교대 근무자'})).toBeVisible();
});
