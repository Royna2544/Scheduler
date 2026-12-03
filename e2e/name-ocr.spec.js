import { test, expect } from '@playwright/test';
import { fileURLToPath } from 'node:url';

const image = fileURLToPath(new URL('../tests/fixtures/spaced-korean-names.png', import.meta.url));
// A synthetic sheet rendered once so Korean font availability on the browser runner cannot change its pixels.
const expectedNames = ['봄하늘', '달도담', '별초롱'];

test('reads every syllable of spaced Korean names and verifies a one-character edit', async ({ page }) => {
  await page.goto(process.env.SCHEDULER_E2E_URL);
  await page.getByRole('button', { name: '사진 선택' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('근무표 사진').setInputFiles(image);
  await expect(dialog.getByText('인식한 날짜와 근무 내용을 확인해 주세요.')).toBeVisible({ timeout: 90_000 });
  const rows = dialog.locator('.review-person');
  await expect(rows).toHaveCount(expectedNames.length);
  const recognized = await rows.getByLabel('이름', { exact: true }).evaluateAll(inputs => inputs.map(input => input.value));
  expect(recognized).toEqual(expectedNames);
  const pending = dialog.locator('.review-person[data-name-review="pending"]');
  if (!(await pending.count())) {
    // Still exercise the manual inspection path when this OCR engine version gets all three right.
    await rows.first().getByLabel('이름', { exact: true }).fill(expectedNames[0][0]);
  }
  await expect(pending.first()).toBeVisible();
  await dialog.getByRole('button', { name: '이 달 근무표 저장' }).click();
  await expect(dialog).toBeVisible();
  await expect(dialog.getByRole('alert')).toContainText('이름');
  await expect(pending.first().getByLabel('원본 성명 확대')).toBeVisible();
  for (const [index, expected] of expectedNames.entries()) {
    const row = rows.nth(index);
    const source = row.locator('details.name-source');
    if (!(await source.evaluate(details => details.open))) await source.locator('summary').click();
    const crop = source.getByLabel('원본 성명 확대', { exact: true });
    await expect(crop).toBeVisible();
    // Exclude the black grid frame; a blank/transparent crop is not an original-name preview.
    await expect.poll(() => crop.evaluate(canvas => {
      const w = canvas.width, h = canvas.height;
      if (w < h * 2 || !h) return false;
      const pixels = canvas.getContext('2d').getImageData(0, 0, w, h).data;
      for (let y = Math.floor(h * .2); y < h * .8; y++) {
        for (let x = Math.floor(w * .1); x < w * .9; x++) {
          const p = (y * w + x) * 4;
          if (pixels[p + 3] > 200 && pixels[p] < 175) return true;
        }
      }
      return false;
    })).toBe(true);
    const name = row.getByLabel('이름', { exact: true });
    if (await name.inputValue() !== expected) await name.fill(expected);
    if ((await row.getAttribute('data-name-review')) === 'pending') {
      await row.getByLabel('이름 원본 확인', { exact: true }).check();
      await expect(row).toHaveAttribute('data-name-review', 'confirmed');
    }
  }
  await dialog.getByRole('button', { name: '이 달 근무표 저장' }).click();
  const confirm = dialog.getByRole('button', { name: '확인하고 저장' });
  if (await confirm.isVisible()) await confirm.click();
  await expect(dialog).not.toBeVisible();
  await page.reload();
  await page.getByRole('button', { name: '설정', exact: true }).click();
  const listed = await page.getByLabel('근무표 명단', { exact: true }).locator('option').evaluateAll(options => options.map(o => o.value));
  expect(listed.filter(Boolean)).toEqual(expectedNames);
});
