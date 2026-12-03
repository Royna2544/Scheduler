import { test as base, expect } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';

const fixedNow = new Date('2026-12-03T01:00:00Z'); // 10:00 in Seoul
const test = base.extend({
  baseURL: async ({}, use) => { await use(process.env.SCHEDULER_E2E_URL); }
});
test.beforeEach(async ({ page }) => {
  await page.clock.setFixedTime(fixedNow);
  await page.goto('./');
});

test('review, settings, calendar, ICS and saved roster work offline', async ({ page, context }) => {
  await expect(page.getByRole('heading', { name: '근무표를 가져와 주세요' })).toBeVisible();
  await page.getByRole('button', { name: '사진 선택' }).click();
  const dialog = page.getByRole('dialog');
  // A damaged attachment goes through the same recovery UI available to a real user.
  await dialog.getByLabel('근무표 사진').setInputFiles({
    name: '손상된-예시.png', mimeType: 'image/png', buffer: Buffer.from('damaged example')
  });
  await dialog.getByRole('button', { name: '직접 입력' }).click();
  await dialog.getByRole('button', { name: '근무자 추가' }).click();
  await dialog.getByLabel('이름', { exact: true }).fill('예시소장');
  await dialog.getByLabel('검토할 날짜').selectOption('3');
  await dialog.getByLabel('3일 근무', { exact: true }).fill('주간');
  await dialog.getByLabel('검토할 날짜').selectOption('4');
  await dialog.getByLabel('4일 근무', { exact: true }).fill('야간');
  await dialog.getByLabel('검토할 날짜').selectOption('5');
  await dialog.getByLabel('5일 근무', { exact: true }).fill('비번');
  await dialog.getByRole('button', { name: '이 달 근무표 저장' }).click();
  await dialog.getByRole('button', { name: '확인하고 저장' }).click();
  await expect(dialog).not.toBeVisible();

  await page.getByRole('button', { name: '설정', exact: true }).click();
  await dialog.getByLabel('근무표 명단', { exact: true }).selectOption('예시소장');
  await dialog.getByText('직원 표시 이름 관리', { exact: true }).click();
  await dialog.getByLabel('예시소장', { exact: true }).fill('가상직원');
  await dialog.getByLabel('주간 시작').fill('09:00');
  await dialog.getByRole('button', { name: '저장', exact: true }).click();
  await expect(page.getByRole('listitem').filter({ hasText: '가상직원 (예시소장)' })).toBeVisible();
  await expect(page.getByText('다음 근무: 12월 4일 (금) 야간 · 1일 남음')).toBeVisible();

  await page.getByRole('button', { name: '달력', exact: true }).click();
  const months = page.getByRole('group', { name: '월 선택' });
  await expect(months.getByRole('button')).toHaveCount(12);
  await months.getByRole('button', { name: '2026년 11월 미등록' }).click();
  await expect(page.getByText('이 달의 근무표가 없어요.')).toBeVisible();
  await months.getByRole('button', { name: '2026년 12월 등록됨' }).click();
  await expect(page.getByRole('button', { name: '12월 5일 (토) 비번' })).toBeVisible();
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: '캘린더 내보내기' }).click();
  const file = await download;
  expect(file.suggestedFilename()).toBe('근무표.ics');
  const ics = await readFile(await file.path(), 'utf8');
  expect(ics.match(/BEGIN:VEVENT/g)).toHaveLength(2);
  expect(ics).toContain('DTSTART:20261203T000000Z'); // configured 09:00
  expect(ics).toContain('SUMMARY:[아성전자] 야간근무');
  await page.getByRole('button', { name: '12월 4일 (금) 야간' }).click();
  await expect(page.getByRole('heading', { name: '12월 4일 (금)' })).toBeVisible();

  await page.waitForFunction(() => Boolean(navigator.serviceWorker.controller));
  await context.setOffline(true);
  await page.reload();
  await expect(page.getByText('다음 근무: 12월 4일 (금) 야간 · 1일 남음')).toBeVisible();
  await page.getByRole('button', { name: '설정', exact: true }).click();
  await expect(dialog.getByLabel('내 이름', { exact: true })).toHaveValue('예시소장');
  await expect(dialog.getByLabel('주간 시작')).toHaveValue('09:00');
});

test('an actual table image is recognized locally and opens the cell review', async ({ page, context, baseURL }) => {
  const requests = [];
  context.on('request', request => {
    const url = new URL(request.url());
    if (['http:', 'https:'].includes(url.protocol)) requests.push({ url, method: request.method() });
  });
  // Two fictional staff rows. Draw the marks as shapes so the fixture is independent of Korean system fonts.
  const image = await page.evaluate(() => {
    const c = document.createElement('canvas');
    c.width = 1450; c.height = 510;
    const ctx = c.getContext('2d');
    ctx.fillStyle = 'white'; ctx.fillRect(0, 0, c.width, c.height);
    ctx.fillStyle = '#000'; ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
    ctx.font = 'bold 30px sans-serif'; ctx.fillText('2026년 12월', 700, 60);
    const left = 15, role = 72, name = 200, top = 140, cell = 38, height = 38, right = name + 31 * cell;
    const verticals = [left, role, ...Array.from({ length: 32 }, (_, i) => name + i * cell)];
    for (const x of verticals) ctx.fillRect(x, top, 2, height * 4 + 2);
    for (let r = 0; r <= 4; r++) ctx.fillRect(left, top + r * height, right - left + 2, 2);
    ctx.font = '18px sans-serif';
    for (let r = 0; r < 2; r++) {
      const y = top + height * (r + 2.5);
      ctx.fillText(String(r + 1), (left + role) / 2, y);
      ctx.fillText(r ? 'BETA' : 'ALPHA', (role + name) / 2, y);
    }
    for (let d = 1; d <= 31; d++) {
      const x = name + cell * (d - 0.5);
      ctx.fillText(String(d), x, top + height * .5);
      ctx.fillText('일월화수목금토'[new Date(2026, 11, d).getDay()], x, top + height * 1.5);
      ctx.beginPath(); ctx.arc(x, top + height * 2.5, 8, 0, Math.PI * 2); ctx.lineWidth = 1.7; ctx.stroke();
      ctx.beginPath();
      for (let k = 0; k < 10; k++) {
        const angle = k * Math.PI / 5 - Math.PI / 2, radius = k % 2 ? 4 : 10;
        const px = x + radius * Math.cos(angle), py = top + height * 3.5 + radius * Math.sin(angle);
        if (k === 0) ctx.moveTo(px, py); else ctx.lineTo(px, py);
      }
      ctx.fill();
    }
    return c.toDataURL('image/png').split(',')[1];
  });
  await page.getByRole('button', { name: '사진 선택' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('근무표 사진').setInputFiles({
    name: 'synthetic-roster.png', mimeType: 'image/png', buffer: Buffer.from(image, 'base64')
  });
  await expect(dialog.getByText('인식한 날짜와 근무 내용을 확인해 주세요.')).toBeVisible({ timeout: 90_000 });
  await expect(dialog.getByLabel('이름', { exact: true })).toHaveCount(2);
  await expect(dialog.getByLabel('1일 근무', { exact: true }).first()).toHaveValue('주간');
  const summary = dialog.getByText(/^검증 결과 \d+건$/);
  const warning = dialog.getByText('하단 근무인원 집계를 읽지 못했어요.', { exact: true });
  await expect(warning).toBeVisible();
  await expect(dialog.getByText(/문자 인식 모델을 열지 못했어요/)).toHaveCount(0);
  await summary.click();
  await expect(warning).toBeHidden();
  await dialog.getByLabel('검토할 날짜').selectOption('2');
  await expect(warning).toBeHidden();
  await dialog.getByLabel('2일 근무', { exact: true }).first().fill('연차');
  await expect(warning).toBeHidden();
  await summary.click();
  await expect(warning).toBeVisible();
  await summary.click();
  await expect(warning).toBeHidden();
  await dialog.getByLabel('근무표 사진').setInputFiles(
    fileURLToPath(new URL('../tests/fixtures/spaced-korean-names.png', import.meta.url))
  );
  await page.getByRole('alertdialog', { name: '변경 내용을 저장할까요?' })
    .getByRole('button', { name: '저장하지 않고 닫기' }).click();
  await expect(dialog.getByLabel('이름', { exact: true })).toHaveCount(3, { timeout: 90_000 });
  await expect(warning).toBeVisible();
  expect(requests.some(({ url }) => url.pathname.endsWith('/vendor/tesseract.esm.min.js'))).toBe(true);
  for (const { url, method } of requests) {
    expect(url.origin).toBe(new URL(baseURL).origin);
    expect(['GET', 'HEAD']).toContain(method);
  }
});
