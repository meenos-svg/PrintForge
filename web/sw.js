// Keeps a copy of the whole app so it opens with no internet. Online, it always asks for the newest first.
const STORE = 'printforge-12';
const FILES = ['./', 'index.html', 'style.css', 'app.js', 'save.js', 'send.js', 'viewer.js', 'worker.js', 'manifest.webmanifest',
  'slicer/slicer.js', 'slicer/region.js', 'slicer/gcode.js', 'slicer/printers.js', 'slicer/stl.js', 'slicer/open.js', 'slicer/obj.js', 'slicer/support.js',
  'fonts/space_grotesk.ttf', 'fonts/inter.ttf', 'icons/icon-192.png', 'icons/icon-512.png', 'models/scraper.stl'];

self.addEventListener('install', (e) => e.waitUntil(caches.open(STORE).then((c) => c.addAll(FILES)).then(() => self.skipWaiting())));
self.addEventListener('activate', (e) => e.waitUntil(caches.keys().then((ks) => Promise.all(ks.filter((k) => k.startsWith('printforge-') && k !== STORE).map((k) => caches.delete(k)))).then(() => self.clients.claim())));
self.addEventListener('fetch', (e) => {
  if (e.request.method !== 'GET' || new URL(e.request.url).origin !== location.origin) return;
  e.respondWith(fetch(e.request).then((r) => {
    if (r.ok) { const copy = r.clone(); caches.open(STORE).then((c) => c.put(e.request, copy)); }
    return r;
  }).catch(async () => (await caches.match(e.request, { ignoreSearch: true })) || (e.request.mode === 'navigate' ? caches.match('index.html') : Response.error())));
});
