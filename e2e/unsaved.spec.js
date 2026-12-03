import { test, expect } from '@playwright/test';
import { fileURLToPath } from 'node:url';

const photo = fileURLToPath(new URL('../tests/fixtures/spaced-korean-names.png', import.meta.url));

test.beforeEach(async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-12-03T01:00:00Z'));
  await page.goto(process.env.SCHEDULER_E2E_URL);
});

test('settings can continue, discard or save, and invalid shifts keep the draft', async ({ page }) => {
  const settingsButton = page.getByRole('button', { name: '설정', exact: true });
  const settings = page.getByRole('dialog', { name: '설정', exact: true });
  const guard = page.getByRole('alertdialog', { name: '변경 내용을 저장할까요?' });
  const close = settings.getByRole('button', { name: '닫기', exact: true });
  const name = settings.getByLabel('내 이름', { exact: true });

  await settingsButton.click();
  await page.keyboard.press('Escape');
  await expect(settings).not.toBeVisible();
  await expect(guard).not.toBeVisible();

  await settingsButton.click();
  await name.fill('편집중');
  await page.keyboard.press('Escape');
  await expect(guard).toBeVisible();
  await guard.getByRole('button', { name: '계속 편집' }).click();
  await expect(name).toHaveValue('편집중');
  await close.click();
  await guard.getByRole('button', { name: '저장하지 않고 닫기' }).click();
  await expect(settings).not.toBeVisible();
  await settingsButton.click();
  await expect(name).toHaveValue('');

  await name.fill('가상근무자');
  const dayStart = settings.getByLabel('주간 시작');
  await dayStart.fill('23:00');
  await close.click();
  await guard.getByRole('button', { name: '저장', exact: true }).click();
  await expect(guard).not.toBeVisible();
  await expect(settings.getByRole('alert')).toContainText('주간 시작');
  await expect(name).toHaveValue('가상근무자');
  await expect(dayStart).toHaveValue('23:00');
  await dayStart.fill('09:00');
  await close.click();
  await guard.getByRole('button', { name: '저장', exact: true }).click();
  await expect(settings).not.toBeVisible();
  await page.reload();
  await settingsButton.click();
  await expect(name).toHaveValue('가상근무자');
  await expect(dayStart).toHaveValue('09:00');
  await close.click();
  await expect(settings).not.toBeVisible();
  await expect(guard).not.toBeVisible();
});

test('new OCR results are unsaved even before editing and discard leaves the month empty', async ({ page }) => {
  const importButton = page.getByRole('button', { name: '사진 선택' });
  const panel = page.getByRole('dialog', { name: '근무표 가져오기' });
  const guard = page.getByRole('alertdialog', { name: '변경 내용을 저장할까요?' });
  await importButton.click();
  await panel.getByRole('button', { name: '닫기' }).click();
  await expect(panel).not.toBeVisible();
  await expect(guard).not.toBeVisible();
  await importButton.click();
  await panel.getByLabel('근무표 사진').setInputFiles(photo);
  await expect(panel.getByLabel('이름', { exact: true })).toHaveCount(3, { timeout: 90_000 });
  await page.keyboard.press('Escape');
  await expect(guard).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(guard).not.toBeVisible();
  await expect(panel.getByLabel('이름', { exact: true }).first()).toHaveValue('봄하늘');
  await panel.getByRole('button', { name: '닫기' }).click();
  await guard.getByRole('button', { name: '저장하지 않고 닫기' }).click();
  await expect(panel).not.toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { name: '근무표를 가져와 주세요' })).toBeVisible();
});

test('saving from the close prompt respects roster validation and completes the original save', async ({ page }) => {
  const panel = page.getByRole('dialog', { name: '근무표 가져오기' });
  const guard = page.getByRole('alertdialog', { name: '변경 내용을 저장할까요?' });
  await page.getByRole('button', { name: '사진 선택' }).click();
  await panel.getByLabel('근무표 사진').setInputFiles(photo);
  const firstName = panel.getByLabel('이름', { exact: true }).first();
  await expect(firstName).toHaveValue('봄하늘', { timeout: 90_000 });
  const uncheckedNames = panel.locator('.review-person[data-name-review="pending"]').getByLabel('이름 원본 확인');
  for (let n = await uncheckedNames.count(); n > 0; n--) await uncheckedNames.first().check();
  await firstName.fill('');
  await panel.getByRole('button', { name: '닫기' }).click();
  await guard.getByRole('button', { name: '저장', exact: true }).click();
  await expect(guard).not.toBeVisible();
  await expect(firstName).toHaveValue('');
  await expect(panel.getByRole('alert')).toContainText('이름');
  await firstName.fill('검토완료');
  for (let n = await uncheckedNames.count(); n > 0; n--) await uncheckedNames.first().check();
  await panel.getByRole('button', { name: '닫기' }).click();
  await guard.getByRole('button', { name: '저장', exact: true }).click();
  // This fixture intentionally lacks staffing totals; the usual warning acknowledgment still applies.
  await panel.getByRole('button', { name: '확인하고 저장' }).click();
  await expect(panel).not.toBeVisible();
  await page.reload();
  await page.getByRole('button', { name: '설정', exact: true }).click();
  const names = page.getByLabel('근무표 명단');
  await expect(names.locator('option', { hasText: '검토완료' })).toHaveCount(1);
  await expect(names.locator('option', { hasText: '봄하늘' })).toHaveCount(0);
});
