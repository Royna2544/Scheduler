import { test, expect } from '@playwright/test';
import { checkContrast } from './helpers/contrast.js';

for (const scheme of ['dark', 'light']) {
  test.describe(scheme, () => {
    test.use({ colorScheme: scheme, serviceWorkers: 'block' });

    test.beforeEach(async ({ page }) => {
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
    });

    test('home, navigation, calendar and day editor follow the system theme', async ({ page }) => {
      const theme = await page.evaluate(() => {
        const tag = [...document.querySelectorAll('meta[name=theme-color]')].find(meta =>
          !meta.media || matchMedia(meta.media).matches);
        return { chrome: tag?.content, page: getComputedStyle(document.body).getPropertyValue('--bg').trim() };
      });
      expect(theme.chrome).toBe(theme.page);
      await checkContrast(page.locator('.personal-status'), scheme);
      await checkContrast(page.locator('.role-group').getByText('시험직원', { exact: false }), scheme);
      await checkContrast(page.locator('.info-footer'), scheme);

      const workTab = page.getByRole('button', { name: '근무', exact: true });
      const calendarTab = page.getByRole('button', { name: '달력', exact: true });
      await expect(workTab).toHaveAttribute('aria-current', 'page');
      await checkContrast(workTab, scheme);
      await checkContrast(calendarTab, scheme);
      await calendarTab.click();
      await expect(calendarTab).toHaveAttribute('aria-current', 'page');
      await checkContrast(calendarTab, scheme);
      await checkContrast(workTab, scheme);
      for (const duty of ['주간', '야간', '비번']) {
        await checkContrast(page.locator('.month-sheet .day-cell').getByText(duty, { exact: true }).first(), scheme);
      }
      await checkContrast(page.locator('.month-chip[aria-pressed=true] small'), scheme);
      const today = page.getByRole('button', { name: '12월 3일 (목) 주간' });
      await checkContrast(today, scheme, 'borderTopColor', 3);
      await today.press('Shift+F10');
      const editor = page.getByRole('dialog', { name: '12월 3일 (목) 근무 수정' });
      const duty = editor.getByLabel('시험직원', { exact: true });
      await checkContrast(duty, scheme);
      await checkContrast(duty, scheme, 'borderTopColor', 3);
      await duty.selectOption('★');
      await checkContrast(editor.getByRole('status'), scheme);
    });

    test('settings, map and unsaved changes follow a live system theme change', async ({ page }) => {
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
    });

    test('install guide and import review keep instructions and validation readable', async ({ page }) => {
      await page.getByRole('button', { name: '설정', exact: true }).click();
      const settings = page.getByRole('dialog', { name: '설정', exact: true });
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
