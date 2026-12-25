const CACHE = 'llanto-v87';
const FILES = ['./', './index.html', './manifest.webmanifest', './icon.svg', './icon-192.png', './icon-512.png', './badge-96.png', './firebase-config.js', './oms.js'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(FILES)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', e => {
  e.waitUntil(
    caches.keys().then(keys => Promise.all(keys.filter(k => k !== CACHE).map(k => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

// Solo cachea la app y las librerías de Firebase; la sincronización de Firestore pasa directo.
self.addEventListener('fetch', e => {
  if (e.request.method !== 'GET') return;
  const url = new URL(e.request.url);
  if (url.origin !== location.origin && url.hostname !== 'www.gstatic.com') return;
  e.respondWith(
    fetch(e.request)
      .then(r => { if (r.ok) { const copy = r.clone(); caches.open(CACHE).then(c => c.put(e.request, copy)); } return r; })
      .catch(() => caches.match(e.request, { ignoreSearch: true }).then(r => r || (url.origin === location.origin ? caches.match('./index.html') : Response.error())))
  );
});

// Avisos (notificaciones push de Firebase para la administradora)
self.addEventListener('push', e => {
  let p = {};
  try { p = e.data ? e.data.json() : {}; } catch (err) { p = { data: { body: e.data && e.data.text() } }; }
  const d = p.data || p.notification || p;
  // Si llegó tarde (el celular estaba en Modo sueño o ahorrando batería): el aviso de "va a despertar" ya no sirve
  // y no se muestra; los demás se muestran diciendo de qué hora son.
  const at = +d.at || 0, late = at ? Date.now() - at : 0, ttl = (+d.ttl || 3600) * 1000;
  if (at && late > ttl) return;
  const hm = t => { const x = new Date(t), h = x.getHours(); return `${h % 12 || 12}:${String(x.getMinutes()).padStart(2, '0')} ${h < 12 ? 'am' : 'pm'}`; };
  const body = (d.body || '') + (at && late > 10 * 60000 ? `\n⏰ Aviso de las ${hm(at)} (llegó tarde)` : '');
  e.waitUntil(self.registration.showNotification(d.title || '¿Qué tiene?', {
    body, tag: d.tag || 'aviso', renotify: true, timestamp: at || Date.now(),
    icon: 'icon-192.png', badge: 'badge-96.png', data: { url: './' }
  }));
});
self.addEventListener('notificationclick', e => {
  e.notification.close();
  e.waitUntil(clients.matchAll({ type: 'window', includeUncontrolled: true }).then(list => {
    const w = list.find(c => c.url.includes(self.registration.scope));
    return w ? w.focus() : clients.openWindow('./');
  }));
});
