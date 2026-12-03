import {detectGrid} from './ocr-grid.js';

export function canvasOf(width, height) {
  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;
  return canvas;
}

async function decode(file) {
  let source;
  let url;
  try {
    if (typeof createImageBitmap === 'function') {
      try { source = await createImageBitmap(file, {imageOrientation: 'from-image'}); } catch { /* Try the image decoder. */ }
    }
    if (!source) {
      url = URL.createObjectURL(file);
      source = new Image();
      source.src = url;
      await source.decode();
    }
    const scale = Math.min(1, 3160 / Math.max(source.width, source.height));
    const canvas = canvasOf(Math.max(1, Math.round(source.width * scale)), Math.max(1, Math.round(source.height * scale)));
    const ctx = canvas.getContext('2d', {willReadFrequently: true});
    ctx.fillStyle = 'white';
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    ctx.drawImage(source, 0, 0, canvas.width, canvas.height);
    return canvas;
  } finally {
    source?.close?.();
    if (url) URL.revokeObjectURL(url);
  }
}

function read(canvas) {
  return canvas.getContext('2d', {willReadFrequently: true}).getImageData(0, 0, canvas.width, canvas.height);
}

function gridWithFaintRails(pixels) {
  // Shrinking a screenshot or correcting its angle blends thin rails into the white cells.
  for (const threshold of [133, 161, 181, 201, 216]) {
    const grid = detectGrid(pixels, threshold);
    if (grid) return grid;
  }
  return null;
}

function brightness(image, x, y) {
  const i = (y * image.width + x) * 4;
  return Math.max(image.data[i], image.data[i + 1], image.data[i + 2]);
}

// Use a coarsely sampled bright connected page against a darker photograph background.
// A threshold set from both sides of the paper boundary tolerates uneven illumination.
function pageCorners(image) {
  const step = Math.max(2, Math.floor(Math.max(image.width, image.height) / 180));
  const w = Math.floor(image.width / step), h = Math.floor(image.height / step);
  if (Math.min(w, h) < 18) return null;
  const values = new Uint8Array(w * h), histogram = new Uint32Array(256);
  let sum = 0;
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    let total = 0;
    for (let j = 0; j < 3; j++) for (let i = 0; i < 3; i++) {
      total += brightness(image, x * step + Math.floor((step - 1) * i / 2), y * step + Math.floor((step - 1) * j / 2));
    }
    const v = Math.round(total / 9);
    values[y * w + x] = v; histogram[v]++; sum += v;
  }
  let count = 0, lower = 0, bestScore = 0, cutoff = 0;
  for (let v = 0; v < 255; v++) {
    count += histogram[v]; lower += histogram[v] * v;
    if (!count || count === values.length) continue;
    const delta = lower / count - (sum - lower) / (values.length - count);
    const score = count * (values.length - count) * delta * delta;
    if (score > bestScore) { bestScore = score; cutoff = v; }
  }
  if (bestScore < values.length ** 2 * 85) return null;
  const seen = new Uint8Array(values.length), queue = new Int32Array(values.length);
  let largest = 0, corners;
  for (let seed = 0; seed < values.length; seed++) {
    if (seen[seed] || values[seed] <= cutoff) continue;
    const extrema = [seed, seed, seed, seed];
    let head = 0, end = 1;
    queue[0] = seed; seen[seed] = 1;
    while (head < end) {
      const n = queue[head++], x = n % w, y = Math.floor(n / w);
      const [a,b,c,d] = extrema;
      if (x + y < a % w + Math.floor(a / w)) extrema[0] = n;
      if (x - y > b % w - Math.floor(b / w)) extrema[1] = n;
      if (x + y > c % w + Math.floor(c / w)) extrema[2] = n;
      if (y - x > Math.floor(d / w) - d % w) extrema[3] = n;
      const neighbors = [x ? n - 1 : -1, x + 1 < w ? n + 1 : -1, n - w, n + w];
      for (const j of neighbors) {
        if (j >= 0 && j < values.length && !seen[j] && values[j] > cutoff) { seen[j] = 1; queue[end++] = j; }
      }
    }
    if (end > largest) { largest = end; corners = extrema; }
  }
  if (!corners || largest < values.length * 0.24) return null;
  const points = corners.map(n => ({x: (n % w + 0.5) * step, y: (Math.floor(n / w) + 0.5) * step}));
  const area = Math.abs(points.reduce((s, p, i) => {
    const q = points[(i + 1) % 4];
    return s + p.x * q.y - p.y * q.x;
  }, 0)) / (2 * image.width * image.height);
  return area > 0.24 && area < 0.97 && largest > area * values.length * 0.55 ? points : null;
}

function rectify(image, [a,b,c,d]) {
  const distance = (p, q) => Math.hypot(p.x - q.x, p.y - q.y);
  const w = Math.min(3160, Math.round(Math.max(distance(a,b), distance(c,d))));
  const h = Math.min(3160, Math.round(Math.max(distance(a,d), distance(b,c))));
  if (w < 180 || h < 80) return null;
  const ex = b.x - c.x, ey = b.y - c.y, fx = d.x - c.x, fy = d.y - c.y;
  const dx = a.x - b.x + c.x - d.x, dy = a.y - b.y + c.y - d.y;
  const det = ex * fy - fx * ey;
  if (Math.abs(det) < 1) return null;
  const g = (dx * fy - fx * dy) / det, k = (ex * dy - dx * ey) / det;
  const px = b.x - a.x + g * b.x, qx = d.x - a.x + k * d.x;
  const py = b.y - a.y + g * b.y, qy = d.y - a.y + k * d.y;
  function toSource(x, y) {
    const u = x / w, v = y / h, z = 1 + g * u + k * v;
    return [(a.x + px * u + qx * v) / z, (a.y + py * u + qy * v) / z];
  }
  const canvas = canvasOf(w, h), ctx = canvas.getContext('2d', {willReadFrequently: true});
  const flat = ctx.createImageData(w, h);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const [sx, sy] = toSource(x, y);
    const lx = Math.max(0, Math.min(image.width - 2, Math.floor(sx)));
    const ly = Math.max(0, Math.min(image.height - 2, Math.floor(sy)));
    const fx = Math.max(0, Math.min(1, sx - lx)), fy = Math.max(0, Math.min(1, sy - ly));
    const base = (ly * image.width + lx) * 4, target = (y * w + x) * 4, stride = image.width * 4;
    for (let ch = 0; ch < 3; ch++) {
      const i = base + ch;
      flat.data[target + ch] = (1 - fy) * ((1 - fx) * image.data[i] + fx * image.data[i+4]) +
        fy * ((1 - fx) * image.data[i+stride] + fx * image.data[i+stride+4]);
    }
    flat.data[target + 3] = 255;
  }
  ctx.putImageData(flat, 0, 0);
  return {canvas, grid: gridWithFaintRails(flat), toSource};
}

function straighten(canvas, image) {
  const step = Math.max(1, Math.ceil(image.width / 430));
  const points = [];
  for (let y = 0; y < image.height; y += step) for (let x = 0; x < image.width; x += step) {
    if (brightness(image, x, y) < 133) points.push([x / step, y / step]);
  }
  const w = Math.ceil(image.width / step), h = Math.ceil(image.height / step);
  let best = 0, angle = 0;
  for (let i = -48; i <= 48; i++) {
    const theta = i * Math.PI / 720, slope = Math.tan(theta), bins = new Int32Array(h + w + 3);
    for (const [x,y] of points) {
      const j = Math.round(y - slope * (x - w / 2) + w / 2);
      if (j >= 0 && j < bins.length) bins[j]++;
    }
    let score = 0;
    for (const n of bins) if (n > w * 0.19) score += n ** 3;
    if (score > best) { angle = theta; best = score; }
  }
  if (!angle) return null;
  const cos = Math.cos(angle), sin = Math.sin(angle);
  const dw = Math.ceil(Math.abs(cos) * canvas.width + Math.abs(sin) * canvas.height);
  const dh = Math.ceil(Math.abs(sin) * canvas.width + Math.abs(cos) * canvas.height);
  // Keep subpixel detail when the input has small, rotated type.
  const scale = Math.min(2, 3160 / Math.max(dw, dh));
  const flat = canvasOf(Math.round(dw * scale), Math.round(dh * scale)), ctx = flat.getContext('2d', {willReadFrequently: true});
  ctx.fillStyle = 'white'; ctx.fillRect(0, 0, flat.width, flat.height);
  ctx.scale(scale, scale);
  ctx.translate(dw / 2, dh / 2); ctx.rotate(-angle);
  ctx.drawImage(canvas, -canvas.width / 2, -canvas.height / 2);
  return {
    canvas: flat, grid: gridWithFaintRails(read(flat)),
    toSource(x, y) {
      x /= scale; y /= scale;
      return [canvas.width / 2 + (x - dw / 2) * cos - (y - dh / 2) * sin,
        canvas.height / 2 + (x - dw / 2) * sin + (y - dh / 2) * cos];
    },
  };
}

export async function prepareTable(file) {
  let source;
  try {
    source = await decode(file);
  } catch (error) {
    throw new Error('입력 사진 「' + file.name + '」 · 이미지 데이터를 열 수 없어 행·열을 확인할 수 없어요. 사진 파일을 다시 선택해 주세요.', {cause: error});
  }
  const pixels = read(source);
  let result = {canvas: source, grid: gridWithFaintRails(pixels), toSource: (x,y) => [x,y]};
  if (!result.grid) {
    const corners = pageCorners(pixels);
    result = corners && rectify(pixels, corners);
    if (!result?.grid) result = straighten(source, pixels);
  }
  if (!result?.grid) throw new Error('날짜 격자 · 사진 「' + file.name + '」에서 날짜 28~31열과 근무자 행의 경계를 찾지 못했어요. 제목과 근무표 전체가 정면으로 보이는 사진을 선택해 주세요.');
  function sourceRect({x,y,width,height}) {
    const pts = [[x,y],[x+width,y],[x,y+height],[x+width,y+height]].map(([cx,cy]) => result.toSource(cx,cy));
    const left = Math.max(0, Math.min(...pts.map(p => p[0]))), top = Math.max(0, Math.min(...pts.map(p => p[1])));
    return {x: left, y: top, width: Math.min(source.width, Math.max(...pts.map(p => p[0]))) - left,
      height: Math.min(source.height, Math.max(...pts.map(p => p[1]))) - top};
  }
  return {...result, sourceRect, imageWidth: source.width, imageHeight: source.height};
}
