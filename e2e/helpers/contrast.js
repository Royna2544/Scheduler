import { expect } from '@playwright/test';

// Compare the computed text or border with the surface the user actually sees.
export async function checkContrast(element, scheme, property = 'color', minimum = 4.5) {
  await expect(element).toBeVisible();
  const { foreground, background } = await element.evaluate((node, property) => {
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 1;
    const context = canvas.getContext('2d', { willReadFrequently: true });
    function paint(color) {
      context.fillStyle = color;
      context.fillRect(0, 0, 1, 1);
    }
    function luminance() {
      const pixel = context.getImageData(0, 0, 1, 1).data;
      if (pixel[3] !== 255) throw new Error('Missing opaque background for ' + node.outerHTML);
      const [r, g, b] = Array.from(pixel).slice(0, 3).map(channel => {
        const n = channel / 255;
        return n <= 0.04045 ? n / 12.92 : ((n + 0.055) / 1.055) ** 2.4;
      });
      return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }
    const style = getComputedStyle(node);
    if (property === 'borderTopColor' && (parseFloat(style.borderTopWidth) === 0 || style.borderTopStyle === 'hidden')) {
      throw new Error('Missing visible border for ' + node.outerHTML);
    }
    const layers = [];
    for (let surface = node; surface; surface = surface.parentElement) {
      layers.push(getComputedStyle(surface).backgroundColor);
    }
    layers.reverse().forEach(paint);
    const background = luminance();
    paint(style[property]);
    return { foreground: luminance(), background };
  }, property);
  const [lighter, darker] = scheme === 'dark' ? [foreground, background] : [background, foreground];
  expect((lighter + 0.05) / (darker + 0.05), element.toString() + ' ' + property).toBeGreaterThanOrEqual(minimum);
}
