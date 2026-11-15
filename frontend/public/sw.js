/*
 * CIMS service worker: makes the portals installable and lets the installed student app open without a network.
 * API calls are never cached here (personal and financial data: the student app keeps its own copy, see src/api/offline.ts).
 * In the installed app it keeps every built file listed in sw-assets.json (written by the build, b109), so any page of the app
 * opens offline, not only the pages already visited. Built files have their content hash in their name: they are served from the
 * keep first. Pages (navigations) go to the network first and fall back to the kept app shell.
 */
const SHELL = ['/', '/student', '/student/login', '/favicon.png', '/icon-192.png', '/icon-512.png', '/manifest.webmanifest'];
const PREFIX = 'cims-shell-';

async function assetList() {
  try {
    const res = await fetch('/sw-assets.json', { cache: 'no-store' });
    if (res.ok) return await res.json();
  } catch { /* development, or the list is missing: keep the shell only */ }
  return { version: 'dev', files: [] };
}

self.addEventListener('install', (event) => {
  event.waitUntil((async () => {
    const list = await assetList();
    const cache = await caches.open(PREFIX + list.version);
    await cache.addAll(SHELL);
    // the installed app keeps every file of this release at once (it said so before, see 'keep-app')
    if (await keepsApp()) await keepFiles(cache, list.files);
    await self.skipWaiting();
  })());
});

const FLAG = 'cims-flags';

async function keepsApp() {
  return !!(await (await caches.open(FLAG)).match('/keep-app'));
}

async function keepFiles(cache, files) {
  // one missing file must not stop the rest being kept
  await Promise.all(files.map((f) => cache.match(f).then((hit) => hit || cache.add(f).catch(() => undefined))));
}

// The installed student app asks to keep the whole app (b109); a browser tab never does, so applicants download only what they use.
self.addEventListener('message', (event) => {
  if (!event.data || event.data.type !== 'keep-app') return;
  event.waitUntil((async () => {
    await (await caches.open(FLAG)).put('/keep-app', new Response('1'));
    const list = await assetList();
    await keepFiles(await caches.open(PREFIX + list.version), list.files);
  })());
});

self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    const list = await assetList();
    const keep = PREFIX + list.version;
    const keys = await caches.keys();
    // older versions go once this one holds the shell (a failed install keeps the previous one)
    if (keys.includes(keep)) await Promise.all(keys.filter((k) => k.startsWith(PREFIX) && k !== keep).map((k) => caches.delete(k)));
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  const url = new URL(req.url);
  if (req.method !== 'GET' || url.origin !== self.location.origin || url.pathname.startsWith('/api/')) return;
  if (url.pathname.startsWith('/assets/')) {
    event.respondWith(caches.match(req).then((hit) => hit || fetch(req).then((res) => {
      if (res.ok) {
        const copy = res.clone();
        caches.keys().then((keys) => {
          const current = keys.filter((k) => k.startsWith(PREFIX)).pop();
          if (current) caches.open(current).then((c) => c.put(req, copy));
        });
      }
      return res;
    })));
    return;
  }
  event.respondWith(
    fetch(req)
      .then((res) => {
        if (res.ok && req.mode === 'navigate') {
          const copy = res.clone();
          caches.keys().then((keys) => {
            const current = keys.filter((k) => k.startsWith(PREFIX)).pop();
            if (current) caches.open(current).then((c) => c.put('/', copy));
          });
        }
        return res;
      })
      .catch(() => caches.match(req.mode === 'navigate' ? '/' : req).then((r) => r || Response.error())),
  );
});
