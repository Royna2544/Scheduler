// Pixel coordinates are measured from the top-left, as in Canvas ImageData.
function centers(count, hit) {
  const lines = [];
  let start = -1;
  for (let i = 0; i <= count; i++) {
    if (i < count && hit(i)) {
      if (start < 0) start = i;
    } else if (start >= 0) {
      lines.push(Math.floor((start + i - 1) / 2));
      start = -1;
    }
  }
  return lines;
}

const rect = (left, top, right, bottom) => ({
  x: left, y: top, width: right - left, height: bottom - top,
});

export function detectGrid(imageData, railThreshold = 133) {
  if (!imageData) return null;
  const { width, height, data } = imageData;
  if (!Number.isInteger(width) || !Number.isInteger(height) || width < 1 || height < 1 ||
      width > 6000 || height > 6000 || width * height > 10_000_000 || !data ||
      data.length !== width * height * 4) return null;
  const light = new Uint8Array(width * height);
  // The brightest channel ignores the yellow holiday fill and the red comment indicators.
  for (let i = 0, p = 0; i < light.length; i++, p += 4) {
    const v = Math.max(data[p], data[p + 1], data[p + 2]);
    light[i] = data[p + 3] === 255 ? v : Math.round(255 - (255 - v) * data[p + 3] / 255);
  }
  const step = Math.max(1, Math.floor(width / 1200));
  const densities = new Uint16Array(height);
  let peak = 0;
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x += step) if (light[y * width + x] < railThreshold) densities[y]++;
    peak = Math.max(peak, densities[y]);
  }
  if (peak * step <= Math.floor(width * 3 / 10)) return null;
  const lines = centers(height, y => densities[y] * 100 > peak * 62);
  if (lines.length < 5) return null;
  const spacing = Math.max(4, Math.floor(width / 480));
  function support(x, a, b) {
    let hits = 0;
    for (let y = a + 1; y < b; y++) if (light[y * width + x] < railThreshold) hits++;
    return Math.floor(100 * hits / Math.max(1, b - a - 1));
  }
  for (let i = 0; i < lines.length - 3; i++) {
    const top = lines[i], bottom = lines[i + 3];
    if (bottom - top < 3 * spacing || bottom - top >= Math.floor(height / 2)) continue;
    const vertical = centers(width, x => support(x, top, bottom) > 80);
    for (let start = 1; start < vertical.length - 28; start++) {
      const pitch = (vertical[start + 28] - vertical[start]) / 28;
      if (pitch < 5 || pitch * 28 <= width * 0.31) continue;
      let end = start;
      while (end + 1 < vertical.length &&
             Math.abs(vertical[end + 1] - vertical[end] - pitch) < Math.max(2.5, pitch * 0.2)) end++;
      if (end - start < 28) continue;
      const x = vertical.slice(start, end + 1);
      const y = [top];
      for (let j = i + 1; j < lines.length; j++) {
        const a = y[y.length - 1], b = lines[j];
        if (b - a < spacing) continue;
        let intact = 0;
        for (let c = 0; c < 29; c++) if (support(x[c], a, b) >= 66) intact++;
        if (intact < 20) break;
        y.push(b);
      }
      if (y.length < 4 || y.length > 303) continue;
      const divider = vertical[start - 1];
      const left = start >= 2 ? vertical[start - 2] : Math.max(0, divider - Math.floor(pitch * 1.35));
      const header = (day, line) => rect(x[day - 1], y[line], x[day], y[line + 1]);
      return {
        x, y, left, divider, footer: lines.filter(line => line > y[y.length - 1]),
        days: Math.min(31, x.length - 1), rows: y.length - 3, rect, header,
        cell: (row, day) => header(day, row + 2),
        name: row => rect(divider, y[row + 2], x[0], y[row + 3]),
        role: row => rect(left, y[row + 2], divider, y[row + 3]),
        glyph: bounds => extractGlyph(light, width, height, bounds),
        readNumber: (bounds, digits) => extractGlyph(light, width, height, bounds)?.readNumber(digits) ?? null,
      };
    }
  }
  return null;
}

function extractGlyph(light, width, height, bounds) {
  const inset = Math.max(1, Math.round(Math.min(bounds.width, bounds.height) * 0.065));
  let l = Math.max(0, Math.trunc(bounds.x) + inset);
  let r = Math.min(width, Math.trunc(bounds.x + bounds.width) - inset);
  let t = Math.max(0, Math.trunc(bounds.y) + inset);
  let b = Math.min(height, Math.trunc(bounds.y + bounds.height) - inset);
  if (!(r > l && b > t)) return null;

  function railRow(y) {
    let hits = 0;
    for (let x = l; x < r; x++) if (light[y * width + x] < 133) hits++;
    return hits * 4 > 3 * (r - l);
  }
  function railCol(x) {
    let hits = 0;
    for (let y = t; y < b; y++) if (light[y * width + x] < 133) hits++;
    return hits * 4 > 3 * (b - t);
  }
  while (t + 1 < b && railRow(t)) t++;
  while (t + 1 < b && railRow(b - 1)) b--;
  while (l + 1 < r && railCol(l)) l++;
  while (l + 1 < r && railCol(r - 1)) r--;

  const histogram = new Uint32Array(256);
  let sum = 0;
  for (let y = t; y < b; y++) {
    for (let x = l; x < r; x++) {
      const value = light[y * width + x];
      histogram[value]++;
      sum += value;
    }
  }
  const n = (r - l) * (b - t);
  let count = 0, lower = 0, threshold = 0, peak = 0;
  for (let v = 0; v < 256; v++) {
    count += histogram[v];
    lower += histogram[v] * v;
    if (!count || count === n) continue;
    const delta = lower / count - (sum - lower) / (n - count);
    const score = count * (n - count) * delta * delta;
    if (score > peak) { peak = score; threshold = v; }
  }
  if (peak <= n * n * 15) return null;
  const cutoff = Math.min(180, threshold);
  let minX = r, minY = b, maxX = l - 1, maxY = t - 1;
  for (let y = t; y < b; y++) {
    for (let x = l; x < r; x++) {
      if (light[y * width + x] > cutoff) continue;
      minX = Math.min(minX, x); maxX = Math.max(maxX, x);
      minY = Math.min(minY, y); maxY = Math.max(maxY, y);
    }
  }
  if (maxX <= minX || maxY - minY < 2) return null;
  // A tiny dark speck in the upper-right corner can be a comment marker, separate from the glyph.
  if (maxY - minY > 5) {
    let firstBlank = -1, beforeGap = 0, cornerOnly = true;
    for (let y = minY; y <= maxY; y++) {
      let hits = 0, first = r;
      for (let x = l; x < r; x++) {
        if (light[y * width + x] > cutoff) continue;
        hits++;
        first = Math.min(first, x);
      }
      if (!hits) { if (firstBlank < 0) firstBlank = y; continue; }
      if (firstBlank >= 0) {
        if (y - firstBlank >= 2 && firstBlank - minY <= Math.floor((b - t) * .23) &&
            cornerOnly && beforeGap <= Math.max(3, Math.floor(n / 90))) {
          minY = y; minX = r; maxX = l - 1;
          for (let yy = minY; yy <= maxY; yy++) {
            for (let x = l; x < r; x++) {
              if (light[yy * width + x] > cutoff) continue;
              minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            }
          }
        }
        break;
      }
      beforeGap += hits;
      if (first < l + Math.floor((r - l) * .76)) cornerOnly = false;
    }
  }
  const w = maxX - minX + 1, h = maxY - minY + 1;
  const bits = new Uint8Array(w * h);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) bits[y * w + x] = light[(y + minY) * width + x + minX] <= cutoff ? 1 : 0;
  }
  return new Glyph(w, h, bits);
}

const sampleSize = 20;
function signature(w, h, bits) {
  const length = sampleSize;
  const sampled = new Float64Array(length * length);
  const px = new Uint16Array(length * 4), py = new Uint16Array(length * 4);
  for (let i = 0; i < px.length; i++) {
    px[i] = Math.floor((2 * i + 1) * w / (length * 8));
    py[i] = Math.floor((2 * i + 1) * h / (length * 8));
  }
  for (let y = 0; y < length; y++) {
    for (let x = 0; x < length; x++) {
      let hits = 0;
      for (let dy = 0; dy < 4; dy++) {
        const index = py[4 * y + dy] * w;
        for (let dx = 0; dx < 4; dx++) hits += bits[index + px[4 * x + dx]];
      }
      sampled[y * length + x] = hits / 16;
    }
  }
  const norm = new Float64Array(sampled.length);
  for (let y = 0; y < length; y++) {
    for (let x = 0; x < length; x++) {
      const i = y * length + x;
      const hor = sampled[y * length + Math.max(0, x - 1)] + sampled[y * length + Math.min(length - 1, x + 1)];
      const ver = sampled[Math.max(0, y - 1) * length + x] + sampled[Math.min(length - 1, y + 1) * length + x];
      norm[i] = (4 * sampled[i] + hor + ver) / 8;
    }
  }
  return { norm, ratio: w / h };
}

function distance(a, b) {
  let sum = 0;
  for (let i = 0; i < a.norm.length; i++) {
    const delta = a.norm[i] - b.norm[i];
    sum += delta * delta;
  }
  return sum / a.norm.length + .055 * Math.abs(Math.log(a.ratio / b.ratio));
}

class Glyph {
  constructor(w, h, bits) {
    this.width = w;
    this.height = h;
    this.bits = bits;
    this.signatures = [signature(w, h, bits)];
    if (h <= 5) return;
    const edgeMax = Math.max(3, Math.floor(w / 5));
    let top = 0, bottom = 0;
    for (let x = 0; x < w; x++) { top += bits[x]; bottom += bits[(h - 1) * w + x]; }
    if (top <= edgeMax) this.signatures.push(signature(w, h - 1, bits.subarray(w)));
    if (bottom <= edgeMax) this.signatures.push(signature(w, h - 1, bits.subarray(0, bits.length - w)));
  }

  ranked(references) {
    const scores = [];
    for (const [label, ref] of references) {
      let best = Infinity;
      for (const a of this.signatures) {
        for (const b of ref.signatures) best = Math.min(best, distance(a, b));
      }
      scores.push({ label, score: best });
    }
    scores.sort((a, b) => a.score - b.score);
    return scores;
  }

  best(references) {
    const scores = this.ranked(references);
    if (!scores.length) return null;
    const { label, score } = scores[0];
    const runner = scores.find(other => other.label !== label);
    const margin = (runner ? runner.score : 1) - score;
    return score < .029 || (score < .058 && margin > .029) || (score < .10 && margin > .085) ? label : null;
  }

  readNumber(digits) {
    const spans = [];
    let start = -1;
    for (let x = 0; x <= this.width; x++) {
      let ink = false;
      for (let y = 0; x < this.width && y < this.height && !ink; y++) {
        ink = Boolean(this.bits[y * this.width + x]);
      }
      if (ink && start < 0) start = x;
      if (!ink && start >= 0) { spans.push([start, x]); start = -1; }
    }
    if (!spans.length || spans.length > 2) return null;
    const result = [];
    for (const [left, right] of spans) {
      let top = this.height, bottom = -1;
      for (let y = 0; y < this.height; y++) {
        for (let x = left; x < right; x++) {
          if (!this.bits[y * this.width + x]) continue;
          top = Math.min(top, y); bottom = Math.max(bottom, y);
        }
      }
      const width = right - left, height = bottom - top + 1;
      if (height < 4 || width / height > .97) return null;
      const bits = new Uint8Array(width * height);
      for (let y = 0; y < height; y++) {
        const offset = (top + y) * this.width + left;
        bits.set(this.bits.subarray(offset, offset + width), y * width);
      }
      const digit = new Glyph(width, height, bits);
      // Thin serifs can move the cropped box by one column across adjacent cells.
      // Retain signatures with either sparse edge removed, without altering the source bitmap.
      for (const edge of [0, width - 1]) {
        if (width < 4) continue;
        let edgeInk = 0;
        for (let y = 0; y < height; y++) edgeInk += bits[y * width + edge];
        if (edgeInk > Math.max(1, Math.floor(height / 7))) continue;
        const narrow = new Uint8Array((width - 1) * height);
        for (let y = 0; y < height; y++) {
          const offset = y * width + (edge === 0 ? 1 : 0);
          narrow.set(bits.subarray(offset, offset + width - 1), y * (width - 1));
        }
        digit.signatures.push(...new Glyph(width - 1, height, narrow).signatures);
      }
      const ranked = digit.ranked(digits);
      if (!ranked.length) return null;
      const { label, score } = ranked[0];
      const other = ranked.find(candidate => candidate.label !== label);
      if (!/^\d$/.test(label) || score > .065 || (other && other.score - score < .017 && score > .006)) return null;
      result.push(label);
    }
    return result.join('');
  }
}

export function sampleGlyph(w, h, base64) {
  if (!Number.isInteger(w) || !Number.isInteger(h) || w < 1 || h < 1) throw new Error('Invalid glyph dimensions');
  const bytes = atob(base64);
  if (bytes.length * 8 < w * h) throw new Error('Incomplete glyph bitmap');
  const bits = new Uint8Array(w * h);
  for (let i = 0; i < bits.length; i++) bits[i] = (bytes.charCodeAt(i >>> 3) >>> (7 - i % 8)) & 1;
  return new Glyph(w, h, bits);
}
