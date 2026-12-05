import { createHash } from 'node:crypto';
import { cp, mkdir, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { resolve, relative, join } from 'node:path';

const root = fileURLToPath(new URL('../', import.meta.url));
const output = resolve(root, 'dist');
await rm(output, { recursive: true, force: true });
await mkdir(join(output, 'vendor'), { recursive: true });
for (const entry of ['index.html', 'manifest.webmanifest', 'src', 'icons']) {
  await cp(join(root, entry), join(output, entry), { recursive: true });
}
const leaflet = join(root, 'node_modules', 'leaflet');
const mapAssets = join(output, 'map');
await mkdir(mapAssets);
for (const entry of ['leaflet.js', 'leaflet.css', 'images']) {
  await cp(join(leaflet, 'dist', entry), join(mapAssets, entry), { recursive: true });
}
await cp(join(leaflet, 'LICENSE'), join(mapAssets, 'LICENSE.txt'));
const assets = {
  'tesseract.js/dist/tesseract.esm.min.js': 'tesseract.esm.min.js',
  'tesseract.js/dist/worker.min.js': 'worker.min.js',
  'tesseract.js-core/tesseract-core-lstm.wasm.js': 'tesseract-core-lstm.wasm.js',
  'tesseract.js-core/tesseract-core-simd-lstm.wasm.js': 'tesseract-core-simd-lstm.wasm.js',
  'tesseract.js/LICENSE.md': 'LICENSE-tesseract.md',
  'tesseract.js-core/LICENSE': 'LICENSE-core.txt',
  'tesseract.js/dist/worker.min.js.LICENSE.txt': 'worker.min.js.LICENSE.txt',
  'tesseract.js/dist/tesseract.min.js.LICENSE.txt': 'tesseract.min.js.LICENSE.txt',
};
for (const lang of ['eng', 'kor']) {
  assets[`@tesseract.js-data/${lang}/4.0.0_best_int/${lang}.traineddata.gz`] = `${lang}.traineddata.gz`;
}
for (const [source, name] of Object.entries(assets)) {
  await cp(join(root, 'node_modules', source), join(output, 'vendor', name));
}

const shell = [];
const digest = createHash('sha256');
async function indexDirectory(dir) {
  for (const entry of (await readdir(dir, { withFileTypes: true })).sort((a, b) => a.name.localeCompare(b.name))) {
    const path = join(dir, entry.name);
    if (entry.isDirectory()) { await indexDirectory(path); continue; }
    const url = './' + relative(output, path).replaceAll('\\', '/');
    digest.update(url).update(await readFile(path));
    if (!url.startsWith('./vendor/')) shell.push(url);
  }
}
await indexDirectory(output);
const worker = await readFile(join(root, 'sw.js'), 'utf8');
const version = digest.update(worker).digest('hex').slice(0, 16);
if (!worker.includes('__CACHE_VERSION__') || !worker.includes('__PRECACHE_MANIFEST__')) {
  throw new Error('Service worker is missing a build placeholder');
}
await writeFile(join(output, 'sw.js'), worker.replaceAll('__CACHE_VERSION__', version)
  .replace('__PRECACHE_MANIFEST__', JSON.stringify(shell)));
console.log(`Built ${shell.length} offline app files and ${Object.keys(assets).length} local OCR assets (${version})`);
