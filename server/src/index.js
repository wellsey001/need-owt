import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import zlib from 'node:zlib';
import { config } from './config.js';
import { bump, db, nightly, q, rev, tx } from './db.js';
import { hash, issue, lookUp, setupCode, showCode } from './codes.js';
import { applyOps, createList, fail, join, leave, membersOf, need, newId, saveMeal, saveShop, shopping, stateFor, text } from './lists.js';
import { fetchPublic } from './net.js';
import { publicKey, push, subscribe, subscribed, unsubscribe } from './push.js';
import qrcode from './qrcode-generator.mjs';
import { readRecipe } from './recipe.js';

const DAY = 86_400_000;

// ---------- live updates ----------

/** Open connections, by person. Each is told only "something changed", then fetches it. */
const live = new Map();
function tell(people) {
  const msg = `data: ${rev()}\n\n`;
  for (const p of new Set(people)) for (const res of live.get(p) || []) res.write(msg);
}
setInterval(() => { for (const set of live.values()) for (const res of set) res.write(': still here\n\n'); }, 25_000).unref();

function listen(req, res, me) {
  res.writeHead(200, { 'content-type': 'text/event-stream', 'cache-control': 'no-store', 'x-accel-buffering': 'no' });
  res.write(`data: ${rev()}\n\n`);
  let set = live.get(me.id);
  if (!set) live.set(me.id, (set = new Set()));
  res.token = me.token;
  set.add(res);
  res.on('close', () => { set.delete(res); if (!set.size && live.get(me.id) === set) live.delete(me.id); });
}

function hangUp(person, keep) {
  for (const res of live.get(person) || []) if (res.token !== keep) res.end();
}

// ---------- alerts for the web version ----------

const isOpen = (person) => (token) => [...(live.get(person) || [])].some((r) => r.token === token);
const send = (people, message) => people.forEach((p) => push(p, message, isOpen(p)));

/** "Milk, eggs and 3 more" */
const some = (l) => (l.length === 1 ? l[0] : l.length <= 4 ? `${l.slice(0, -1).join(', ')} and ${l[l.length - 1]}` : `${l.slice(0, 3).join(', ')} and ${l.length - 3} more`);

/** Things added one after another go in one alert, a few seconds after the last. */
const soon = new Map();
const WAIT = Number(process.env.ALERT_WAIT_MS || 12_000);
function added(list, by, id) {
  const k = `${list} ${by}`;
  const s = soon.get(k) || { ids: new Set() };
  s.ids.add(id);
  clearTimeout(s.timer);
  s.timer = setTimeout(() => {
    soon.delete(k);
    try {
      const l = q('SELECT name FROM lists WHERE id = ?').get(list);
      const items = [...s.ids].map((i) => q('SELECT name, qty FROM items WHERE id = ? AND gone = 0 AND done = 0').get(i)).filter(Boolean);
      if (!l || !items.length) return;
      const who = q('SELECT name FROM people WHERE id = ?').get(by).name;
      send(membersOf(list).filter((p) => p !== by), { title: `${who} added to ${l.name}`, body: some(items.map((i) => (i.qty ? `${i.name} (${i.qty})` : i.name))), list });
    } catch (e) { console.error('[push]', e.message); }
  }, WAIT);
  s.timer.unref();
  soon.set(k, s);
}

// ---------- who's asking ----------

function whoIs(req) {
  const m = /^Bearer ([\w-]{20,100})$/.exec(req.headers.authorization || '');
  if (!m) return null;
  const token = hash(m[1]);
  const row = q('SELECT p.id, p.name, d.seen FROM devices d JOIN people p ON p.id = d.person WHERE d.token = ?').get(token);
  if (!row) return null;
  if (Date.now() - row.seen > DAY / 24) q('UPDATE devices SET seen = ? WHERE token = ?').run(Date.now(), token);
  return { id: row.id, name: row.name, token };
}

const deviceName = (v) => text(v, 60) || 'A device';

function signIn(person, device) {
  const token = crypto.randomBytes(32).toString('base64url');
  q('INSERT INTO devices VALUES (?, ?, ?, ?, ?)').run(hash(token), person, deviceName(device), Date.now(), Date.now());
  return token;
}

// ---------- the API ----------

const routes = [];
const on = (method, pattern, fn, open = false) =>
  routes.push({ method: new RegExp(`^${method}$`), re: new RegExp(`^${pattern.replace(/:(\w+)/g, '(?<$1>[\\w-]{1,40})')}$`), fn, open });

on('GET', '/api/health', () => ({ ok: true, app: 'need-owt' }), true);

/** What a code would let you into, so the join screen can say so. */
on('POST', '/api/peek', ({ body }) => {
  const c = lookUp(body.code) || fail(404, "That code isn't right, or it's run out. Ask for a new one.");
  const by = c.person && q('SELECT name FROM people WHERE id = ?').get(c.person).name;
  return { kind: c.kind, by: by || null, list: c.list ? q('SELECT name FROM lists WHERE id = ?').get(c.list).name : null };
}, true);

on('POST', '/api/join', ({ body, req }) => {
  const c = lookUp(body.code) || fail(404, "That code isn't right, or it's run out. Ask for a new one.");
  let me = whoIs(req);
  let token = null;
  if (c.kind === 'link') {
    if (me) fail(400, "This device is already signed in.");
    q('DELETE FROM codes WHERE code = ?').run(c.code);
    me = { id: c.person };
    token = signIn(me.id, body.device);
  } else if (!me) {
    const name = text(body.name, 30) || fail(400, 'Tell people your name first.');
    if (q('SELECT count(*) n FROM people').get().n >= 500) fail(400, 'This server is full.');
    me = { id: newId() };
    token = tx(() => {
      q('INSERT INTO people VALUES (?, ?, ?, ?)').run(me.id, name, q('SELECT count(*) n FROM people').get().n % 8, Date.now());
      return signIn(me.id, body.device);
    });
  }
  if (c.kind === 'invite') { join(c.list, me.id); tell(membersOf(c.list)); }
  return { token, list: c.list || null, state: stateFor(me.id) };
}, true);

on('GET', '/api/state', ({ me, req, res }) => {
  const tag = `"${rev()}-${me.id}-${Math.floor(Date.now() / DAY)}"`;
  res.setHeader('etag', tag);
  // Proxies such as Cloudflare mark the tag as weak when they compress
  if ((req.headers['if-none-match'] || '').replace(/^W\//, '') === tag) return 304;
  return stateFor(me.id);
});

on('GET', '/api/events', ({ me, req, res }) => { listen(req, res, me); return null; });

on('POST', '/api/ops', ({ me, body }) => {
  if (!Array.isArray(body.ops) || body.ops.length > 500) fail(400, 'Bad request.');
  const done = applyOps(me.id, body.ops, body.now);
  for (const l of done.touched) tell(membersOf(l));
  for (const a of done.added) added(a.list, me.id, a.id);
  return stateFor(me.id);
});

on('POST', '/api/lists', ({ me, body }) => {
  const id = createList(me.id, body.name);
  tell([me.id]);
  return { list: id, state: stateFor(me.id) };
});

on('(?:PATCH|POST)', '/api/lists/:id', ({ me, body, id }) => {
  need(id, me.id);
  q('UPDATE lists SET name = ? WHERE id = ?').run(text(body.name, 60) || fail(400, 'Give the list a name.'), id);
  bump();
  tell(membersOf(id));
  return stateFor(me.id);
});

on('DELETE', '/api/lists/:id', ({ me, id }) => {
  if (need(id, me.id).owner !== me.id) fail(403, 'Only the person who owns the list can delete it.');
  const was = membersOf(id);
  q('DELETE FROM lists WHERE id = ?').run(id);
  bump();
  tell(was);
  return stateFor(me.id);
});

on('POST', '/api/lists/:id/leave', ({ me, id }) => {
  need(id, me.id);
  const was = membersOf(id);
  leave(id, me.id);
  tell(was);
  return stateFor(me.id);
});

on('DELETE', '/api/lists/:id/members/:person', ({ me, id, person }) => {
  if (need(id, me.id).owner !== me.id) fail(403, 'Only the person who owns the list can remove people.');
  if (person === me.id) fail(400, 'To go yourself, leave the list.');
  const was = membersOf(id);
  leave(id, person);
  // They may still know an old code, so those stop working
  q("DELETE FROM codes WHERE kind = 'invite' AND list = ?").run(id);
  tell(was);
  return stateFor(me.id);
});

/** The join link as a square to scan, one string of 0s and 1s for each row. */
function withSquare(made, base) {
  let origin;
  try { const u = new URL(base); if (/^https?:$/.test(u.protocol)) origin = u.origin; } catch { /* an older app, which doesn't ask for one */ }
  if (!origin || origin.length > 200) return made;
  const c = qrcode(0, 'M');
  c.addData(`${origin}/join#${made.code}`);
  c.make();
  const n = c.getModuleCount();
  return { ...made, link: `${origin}/join#${made.code}`, qr: Array.from({ length: n }, (_, y) => Array.from({ length: n }, (_, x) => (c.isDark(y, x) ? '1' : '0')).join('')) };
}
on('POST', '/api/lists/:id/invite', ({ me, id, body }) => { need(id, me.id); return withSquare(issue('invite', me.id, id, 7 * DAY), body.base); });

for (const [kind, save] of [['shops', saveShop], ['meals', saveMeal]]) {
  on('POST', `/api/lists/:id/${kind}`, ({ me, id, body }) => {
    need(id, me.id);
    const made = save(id, body);
    tell(membersOf(id));
    return { id: made, state: stateFor(me.id) };
  });
  on('DELETE', `/api/lists/:id/${kind}/:which`, ({ me, id, which }) => {
    need(id, me.id);
    q(`DELETE FROM ${kind} WHERE id = ? AND list = ?`).run(which, id);
    bump();
    tell(membersOf(id));
    return stateFor(me.id);
  });
}

on('POST', '/api/lists/:id/shopping', ({ me, id, body }) => {
  const l = need(id, me.id);
  const again = l.shop_by === me.id && Date.now() - l.shop_at < 10 * 60_000;
  shopping(id, me.id, !!body.on, body.shop);
  tell(membersOf(id));
  // Pressing it twice, or changing which shop, doesn't bother everyone twice
  if (body.on && !again) send(membersOf(id).filter((p) => p !== me.id), { title: `${me.name} is at ${text(body.shop, 40) || 'the shop'}`, body: `Need owt? Add it to ${l.name} now.`, list: id });
  return stateFor(me.id);
});

/** Looking things up on the internet: a few at a time each, so it can't be used to hammer another site. */
const looks = new Map();
function lookOnce(person) {
  const now = Date.now();
  const mine = (looks.get(person) || []).filter((t) => t > now - 10 * 60_000);
  if (mine.length >= 60) fail(429, "That's a lot of looking things up. Try again in ten minutes.");
  looks.set(person, [...mine, now]);
}
const BROWSER = { 'user-agent': 'Mozilla/5.0 (compatible; NeedOwt/1.0; +https://github.com/wellsey001/need-owt)', accept: 'text/html,application/xhtml+xml,*/*;q=0.8', 'accept-language': 'en-GB,en;q=0.9' };

on('POST', '/api/recipe', async ({ me, body }) => {
  lookOnce(me.id);
  let r;
  try { r = await fetchPublic(String(body.url || '').slice(0, 2000), { headers: BROWSER }); } catch (e) { fail(400, e.status ? e.message : "That page wouldn't open. Copy the ingredients and paste them in instead."); }
  if (r.status >= 400) fail(400, "That site wouldn't let the page be read. Copy the ingredients and paste them in instead.");
  return readRecipe(r.text) || fail(404, "Couldn't find any ingredients on that page. Copy them and paste them in instead.");
});

const isCode = (c) => /^\d{8,14}$/.test(c);
on('GET', '/api/barcode/:code', async ({ me, code }) => {
  if (!isCode(code)) fail(400, "That isn't a shopping barcode.");
  const had = q('SELECT name FROM products WHERE code = ?').get(code);
  if (had) return { code, name: had.name };
  lookOnce(me.id);
  let name = '';
  try {
    const r = await fetchPublic(`${process.env.PRODUCTS_URL || 'https://world.openfoodfacts.org'}/api/v2/product/${code}.json?product_type=all&fields=product_name,product_name_en,brands`, { headers: { ...BROWSER, 'user-agent': 'NeedOwt/1.0 (https://github.com/wellsey001/need-owt)', accept: 'application/json' } });
    const p = r.status === 200 ? JSON.parse(r.text).product || {} : {};
    name = text(p.product_name_en || p.product_name, 100);
    const brand = text(String(p.brands || '').split(',')[0], 40);
    if (name && brand && !name.toLowerCase().includes(brand.toLowerCase())) name = `${brand} ${name}`;
  } catch (e) { console.error(`[barcode] ${e.message}`); }
  if (name) q('INSERT OR IGNORE INTO products VALUES (?, ?, 0)').run(code, name);
  return { code, name };
});
/** What someone calls it. Scanning it again gives that name. */
on('POST', '/api/barcode', ({ body }) => {
  const code = String(body.code || '');
  const name = text(body.name, 120);
  if (!isCode(code) || !name) fail(400, 'Give it a name.');
  q('INSERT INTO products VALUES (?, ?, 1) ON CONFLICT(code) DO UPDATE SET name = excluded.name, taught = 1').run(code, name);
  return { code, name };
});

on('GET', '/api/push', ({ me }) => ({ key: publicKey, on: subscribed(me.token) }));
on('POST', '/api/push', ({ me, body }) => {
  if (body.off) unsubscribe(me.token); else subscribe(me.token, me.id, body);
  return { on: !body.off };
});

on('(?:PATCH|POST)', '/api/me', ({ me, body }) => {
  q('UPDATE people SET name = ? WHERE id = ?').run(text(body.name, 30) || fail(400, 'Your name can’t be empty.'), me.id);
  bump();
  tell(q('SELECT DISTINCT b.person FROM members a JOIN members b ON a.list = b.list WHERE a.person = ?').all(me.id).map((r) => r.person).concat(me.id));
  return stateFor(me.id);
});

on('POST', '/api/me/link', ({ me, body }) => withSquare(issue('link', me.id, null, 10 * 60_000), body.base));
on('GET', '/api/me/devices', ({ me }) => ({
  devices: q('SELECT token, name, seen FROM devices WHERE person = ? ORDER BY seen DESC').all(me.id).map((d) => ({ name: d.name, seen: d.seen, here: d.token === me.token })),
}));
on('POST', '/api/me/signout', ({ me, body }) => {
  if (body.others) {
    q('DELETE FROM devices WHERE person = ? AND token != ?').run(me.id, me.token);
    q("DELETE FROM codes WHERE kind = 'link' AND person = ?").run(me.id);
    hangUp(me.id, me.token);
  } else {
    q('DELETE FROM devices WHERE token = ?').run(me.token);
    for (const res of live.get(me.id) || []) if (res.token === me.token) res.end();
  }
  return { ok: true };
});

function readBody(req) {
  return new Promise((ok, no) => {
    let size = 0;
    const parts = [];
    req.on('data', (d) => {
      size += d.length;
      if (size > 512 * 1024) { no(Object.assign(new Error('Too big.'), { status: 413 })); req.destroy(); } else parts.push(d);
    });
    req.on('error', no);
    req.on('end', () => {
      if (!size) return ok({});
      try {
        const o = JSON.parse(Buffer.concat(parts));
        ok(o && typeof o === 'object' && !Array.isArray(o) ? o : {});
      } catch { no(Object.assign(new Error('Bad request.'), { status: 400 })); }
    });
  });
}

function reply(req, res, status, data) {
  let buf = Buffer.from(JSON.stringify(data));
  res.setHeader('content-type', 'application/json; charset=utf-8');
  res.setHeader('cache-control', 'private, no-cache');
  if (buf.length > 1400 && /\bgzip\b/.test(req.headers['accept-encoding'] || '')) {
    buf = zlib.gzipSync(buf);
    res.setHeader('content-encoding', 'gzip');
  }
  res.setHeader('content-length', buf.length);
  res.writeHead(status);
  res.end(buf);
}

async function api(req, res, url) {
  try {
    for (const r of routes) {
      const m = r.method.test(req.method) && r.re.exec(url);
      if (!m) continue;
      const me = whoIs(req);
      if (!me && !r.open) fail(401, "You've been signed out. Join again with a code.");
      const body = req.method === 'GET' ? {} : await readBody(req);
      const out = await r.fn({ req, res, me, body, ...m.groups });
      if (out === null) return;
      if (out === 304) { res.writeHead(304); return res.end(); }
      return reply(req, res, 200, out);
    }
    fail(404, 'Not found.');
  } catch (e) {
    if (!e.status) console.error(`[api] ${req.method} ${url}:`, e);
    if (!res.headersSent) reply(req, res, e.status || 500, { error: e.status ? e.message : 'Something went wrong on the server.' });
  }
}

// ---------- the web version ----------

const TYPES = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.json': 'application/json', '.webmanifest': 'application/manifest+json', '.svg': 'image/svg+xml', '.png': 'image/png', '.woff2': 'font/woff2' };
const files = new Map();
function load(dir, base) {
  for (const f of fs.readdirSync(dir, { withFileTypes: true })) {
    if (f.isDirectory()) load(path.join(dir, f.name), `${base}${f.name}/`);
    else if (TYPES[path.extname(f.name)]) keep(base + f.name, fs.readFileSync(path.join(dir, f.name)));
  }
}
function keep(url, raw) {
  const type = TYPES[path.extname(url)];
  const small = /text|json|svg|manifest/.test(type) ? zlib.gzipSync(raw, { level: 9 }) : null;
  files.set(url, { raw, type, small, tag: `"${hash(raw).slice(0, 16)}"` });
}
load(config.webDir, '/');
for (const f of ['aisles.json', 'words.json']) keep(`/${f}`, fs.readFileSync(path.join(config.sharedDir, f)));

function page(req, res, url) {
  const f = files.get(url === '/' || url === '/join' ? '/index.html' : url);
  if (!f || (req.method !== 'GET' && req.method !== 'HEAD')) { res.writeHead(404, { 'content-type': 'text/plain' }); return res.end('Not found'); }
  res.setHeader('etag', f.tag);
  res.setHeader('cache-control', f.type === 'font/woff2' ? 'public, max-age=31536000' : 'no-cache');
  if ((req.headers['if-none-match'] || '').replace(/^W\//, '') === f.tag) { res.writeHead(304); return res.end(); }
  const zip = f.small && /\bgzip\b/.test(req.headers['accept-encoding'] || '');
  if (zip) res.setHeader('content-encoding', 'gzip');
  res.setHeader('vary', 'accept-encoding');
  res.writeHead(200, { 'content-type': f.type, 'content-length': (zip ? f.small : f.raw).length });
  res.end(req.method === 'HEAD' ? undefined : zip ? f.small : f.raw);
}

const server = http.createServer((req, res) => {
  const url = req.url.split('?')[0];
  res.setHeader('x-content-type-options', 'nosniff');
  res.setHeader('referrer-policy', 'no-referrer');
  res.setHeader('content-security-policy', "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
  if (url.startsWith('/api/')) api(req, res, url); else page(req, res, url);
});

server.listen(config.port, () => {
  console.log(`[need-owt] Listening on port ${server.address().port}. Data is in ${config.dataDir}`);
  console.log(`[need-owt] Setup code, for the first person to join: ${showCode(setupCode)}`);
  process.send?.({ port: server.address().port, setup: setupCode });
});

const daily = () => { try { nightly(); } catch (e) { console.error('[backup]', e.message); } };
daily();
setInterval(daily, 3_600_000).unref();

function stop() {
  for (const set of live.values()) for (const res of set) res.end();
  server.close(() => { db.close(); process.exit(0); });
  setTimeout(() => process.exit(0), 3000).unref();
}
process.on('SIGTERM', stop);
process.on('SIGINT', stop);
