const version = '__CACHE_VERSION__';
const shellPaths = __PRECACHE_MANIFEST__;
const scope = new URL(self.registration.scope);
const namespace = 'sched-pwa:' + scope.pathname + ':';
const cacheName = namespace + version;
const shellURLs = shellPaths.map(path => new URL(path, scope).href);
const shell = new Set(shellURLs);
const indexURL = new URL('index.html', scope).href;

self.addEventListener('install', event => {
  event.waitUntil((async () => {
    const cache = await caches.open(cacheName);
    // Install atomically, allowing an older offline session to finish using its own shell.
    await cache.addAll(shellURLs.map(url => new Request(url, { cache: 'reload' })));
  })());
});

self.addEventListener('activate', event => {
  event.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(keys.filter(key => key.startsWith(namespace) && key !== cacheName)
      .map(key => caches.delete(key)));
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', event => {
  const req = event.request;
  if (req.method !== 'GET' || req.headers.has('range')) return;
  const url = new URL(req.url);
  if (url.origin !== scope.origin || !url.pathname.startsWith(scope.pathname)) return;
  const relative = url.pathname.slice(scope.pathname.length);
  const canonical = url.origin + url.pathname;
  const entry = req.mode === 'navigate' && (!relative || relative === 'index.html');
  const bundled = shell.has(canonical);
  // OCR downloads use versioned application cache storage. User-selected files stay in memory.
  const model = relative.startsWith('vendor/') || relative.startsWith('assets/ocr/');
  if (!entry && !bundled && !model) return;
  event.respondWith((async () => {
    const cache = await caches.open(cacheName);
    const key = entry ? indexURL : bundled ? canonical : req;
    const hit = await cache.match(key);
    if (hit) return hit;
    const response = await fetch(req);
    if (response.status === 200 && response.type !== 'opaque' && new URL(response.url).origin === scope.origin) {
      try { await cache.put(key, response.clone()); } catch { /* A full cache still permits online OCR. */ }
    }
    return response;
  })());
});
