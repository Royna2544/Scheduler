import { test, expect } from '@playwright/test';
import { fileURLToPath } from 'node:url';

const tile = fileURLToPath(new URL('../icons/icon-192.png', import.meta.url));
test.use({ serviceWorkers: 'block' });

test('지도 위치를 선택하고 저장하거나 해제한 변경을 취소할 수 있다', async ({ page }) => {
  let tileRequests = 0;
  await page.route('https://tile.openstreetmap.org/**', route => {
    tileRequests++;
    return route.fulfill({ path: tile, contentType: 'image/png' });
  });
  await page.goto(process.env.SCHEDULER_E2E_URL);
  const open = page.getByRole('button', { name: '설정', exact: true });
  const settings = page.getByRole('dialog', { name: '설정', exact: true });
  const openMap = settings.getByText('지도에서 근무지 선택', { exact: true });
  const map = settings.getByRole('region', { name: '근무지 선택 지도' });
  const clear = settings.getByRole('button', { name: '근무지 해제' });
  const selection = settings.locator('.selected-site');
  await open.click();
  expect(tileRequests).toBe(0);
  await openMap.click();
  await expect.poll(() => tileRequests).toBeGreaterThan(0);
  await expect(map.getByRole('link', { name: 'OpenStreetMap contributors' })).toBeVisible();
  await map.click({ position: { x: 160, y: 88 } });
  await expect(clear).toBeVisible();
  const chosen = await selection.textContent();
  expect(chosen).toMatch(/위도 [\d.]+°, 경도 [\d.]+°/);
  await settings.getByRole('button', { name: '저장', exact: true }).click();
  await page.reload();
  await open.click();
  await expect(selection).toHaveText(chosen);
  await clear.click();
  await settings.getByRole('button', { name: '닫기', exact: true }).click();
  const guard = page.getByRole('alertdialog');
  await guard.getByRole('button', { name: '저장하지 않고 닫기' }).click();
  await open.click();
  await expect(selection).toHaveText(chosen);
  await openMap.click();
  await expect(map.getByAltText('선택한 근무지')).toBeVisible();
  await map.focus();
  await page.keyboard.press('ArrowRight');
  await expect(async () => {
    await settings.getByRole('button', { name: '지도 중심 선택' }).click();
    expect(await selection.textContent()).not.toBe(chosen);
  }).toPass({ timeout: 5_000 });
  await clear.click();
  await settings.getByRole('button', { name: '저장', exact: true }).click();
  await open.click();
  await expect(clear).not.toBeVisible();
});

test('일시적으로 지도를 읽지 못하면 다시 불러올 수 있다', async ({ page }) => {
  let fail = true;
  await page.route('https://tile.openstreetmap.org/**', route => fail
    ? route.abort('internetdisconnected')
    : route.fulfill({ path: tile, contentType: 'image/png' }));
  await page.goto(process.env.SCHEDULER_E2E_URL);
  await page.getByRole('button', { name: '설정', exact: true }).click();
  await page.getByText('지도에서 근무지 선택', { exact: true }).click();
  const retry = page.getByRole('button', { name: '지도 다시 불러오기' });
  await expect(retry).toBeVisible();
  fail = false;
  await retry.click();
  await expect(page.locator('.leaflet-tile-loaded').first()).toBeVisible();
  await expect(retry).not.toBeVisible();
});
