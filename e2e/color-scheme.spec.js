import { test, expect } from '@playwright/test';

// Compare the computed text or border with the surface the user actually sees.
async function checkContrast(element, scheme, property = 'color', minimum = 4.5) {
  await expect(element).toBeVisible();
  const { foreground, background } = await element.evaluate((node, property) => {
    function luminance(rgb) {
      const [r, g, b] = rgb.match(/[\d.]+/g).slice(0, 3).map(channel => {
        const n = Number(channel) / 255;
        return n <= 0.04045 ? n / 12.92 : ((n + 0.055) / 1.055) ** 2.4;
      });
      return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }
    let surface = node;
    while (surface && getComputedStyle(surface).backgroundColor === 'rgba(0, 0, 0, 0)') {
      surface = surface.parentElement;
    }
    if (!surface) throw new Error('Missing background for ' + node.outerHTML);
    return { foreground: luminance(getComputedStyle(node)[property]),
      background: luminance(getComputedStyle(surface).backgroundColor) };
  }, property);
  const [lighter, darker] = scheme === 'dark' ? [foreground, background] : [background, foreground];
  expect((lighter + 0.05) / (darker + 0.05), element.toString() + ' ' + property).toBeGreaterThanOrEqual(minimum);
}

for (const scheme of ['dark', 'light']) {
  test.describe(scheme, () => {
    test.use({ colorScheme: scheme });

    test('home, calendar, settings, map, and import review follow the system theme', async ({ page }) => {
      await page.clock.setFixedTime(new Date('2026-12-03T01:00:00Z'));
      await page.addInitScript(() => {
        const marks = Array(31).fill('비');
        marks[2] = '○';
        marks[3] = '★';
        localStorage.setItem('com.royna.sched.web.v1', JSON.stringify({
          profile: { myName: '시험직원', aliases: {}, dayStart: 510, nightStart: 1050, titleTemplate: '{근무}' },
          rosters: { '2026-12': { year: 2026, month: 12, people: [{ name: '시험직원', role: 'staff', marks }] } }
        }));
      });
      await page.route('https://tile.openstreetmap.org/**', route => route.abort());
      await page.goto(process.env.SCHEDULER_E2E_URL);
      const theme = await page.evaluate(() => {
        const tag = [...document.querySelectorAll('meta[name=theme-color]')].find(meta =>
          !meta.media || matchMedia(meta.media).matches);
        return { chrome: tag?.content, page: getComputedStyle(document.body).getPropertyValue('--bg').trim() };
      });
      expect(theme.chrome).toBe(theme.page);
      await checkContrast(page.locator('.personal-status'), scheme);
      await checkContrast(page.locator('.role-group').getByText('시험직원', { exact: false }), scheme);
      await checkContrast(page.locator('.info-footer'), scheme);

      await page.getByRole('button', { name: '달력', exact: true }).click();
      for (const duty of ['주간', '야간', '비번']) {
        await checkContrast(page.locator('.month-sheet .day-cell').getByText(duty, { exact: true }).first(), scheme);
      }
      await checkContrast(page.locator('.month-chip[aria-pressed=true] small'), scheme);

      await page.getByRole('button', { name: '설정', exact: true }).click();
      const settings = page.getByRole('dialog', { name: '설정', exact: true });
      const name = settings.getByLabel('내 이름', { exact: true });
      await checkContrast(name, scheme);
      await checkContrast(name, scheme, 'borderTopColor', 3);
      await settings.getByText('지도에서 근무지 선택', { exact: true }).click();
      const map = settings.getByRole('region', { name: '근무지 선택 지도' });
      await checkContrast(map.getByRole('button', { name: '지도 확대' }), scheme);
      await checkContrast(map.getByRole('link', { name: 'OpenStreetMap contributors' }), scheme);

      await name.fill('테마 전환 중');
      const opposite = scheme === 'light' ? 'dark' : 'light';
      await page.emulateMedia({ colorScheme: opposite });
      await checkContrast(name, opposite);
      await expect(name).toHaveValue('테마 전환 중');
      await settings.getByRole('button', { name: '닫기' }).click();
      const guard = page.getByRole('alertdialog');
      await checkContrast(guard.getByRole('heading'), opposite);
      await guard.getByRole('button', { name: '저장하지 않고 닫기' }).click();
      await page.emulateMedia({ colorScheme: scheme });

      await page.getByRole('button', { name: '설정', exact: true }).click();
      await settings.getByRole('button', { name: '홈 화면에 설치' }).click();
      const install = page.getByRole('dialog');
      await checkContrast(install.getByRole('heading'), scheme);
      await checkContrast(install.getByRole('paragraph'), scheme);
      await page.keyboard.press('Escape');

      await page.getByRole('button', { name: '근무표 가져오기', exact: true }).click();
      const review = page.getByRole('dialog', { name: '근무표 가져오기' });
      await review.getByLabel('근무표 사진').setInputFiles({
        name: 'damaged.png', mimeType: 'image/png', buffer: Buffer.from('damaged')
      });
      await checkContrast(review.locator('.error'), scheme);
      await review.getByRole('button', { name: '직접 입력' }).click();
      await review.getByRole('button', { name: '근무자 추가' }).click();
      await checkContrast(review.getByRole('region', { name: '1일 검증 결과' }).getByRole('heading'), scheme);
      const mark = review.getByLabel('1일 근무', { exact: true });
      await expect(mark).toHaveAttribute('aria-invalid', 'true');
      await checkContrast(mark, scheme, 'borderTopColor', 3);
      const errorRim = await mark.evaluate(node => getComputedStyle(node).borderTopColor);
      await mark.fill('주간');
      await expect(mark).not.toHaveAttribute('aria-invalid', 'true');
      expect(await mark.evaluate(node => getComputedStyle(node).borderTopColor)).not.toBe(errorRim);
    });
  });
}
