// Keeps the page itself on the phone, so the list opens with no signal. The list's contents are kept by app.js.
const CACHE = 'needowt-1';
const FILES = ['/', '/app.js', '/logic.js', '/style.css', '/aisles.json', '/icon.svg', '/icon-192.png', '/app.webmanifest', '/fonts/sign.woff2', '/fonts/body.woff2', '/fonts/bold.woff2'];
self.addEventListener('install', (e) => { e.waitUntil(caches.open(CACHE).then((c) => c.addAll(FILES))); self.skipWaiting(); });
self.addEventListener('activate', (e) => e.waitUntil(caches.keys().then((k) => Promise.all(k.filter((x) => x !== CACHE).map((x) => caches.delete(x)))).then(() => self.clients.claim())));
self.addEventListener('fetch', (e) => {
  const u = new URL(e.request.url);
  if (e.request.method !== 'GET' || u.origin !== location.origin || u.pathname.startsWith('/api/')) return;
  const key = u.pathname === '/join' ? '/' : u.pathname;
  // Newest first; the kept copy if the server doesn't answer within three seconds
  const net = fetch(e.request).then((r) => { if (r.ok) { const c = r.clone(); caches.open(CACHE).then((x) => x.put(key, c)); } return r; });
  const kept = () => caches.match(key);
  e.respondWith(Promise.race([net, new Promise((ok) => setTimeout(async () => { const k = await kept(); if (k) ok(k); }, 3000))]).catch(async () => (await kept()) || Response.error()));
});
