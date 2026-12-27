// Starts a real server on a spare port and uses it as several people would.
import assert from 'node:assert/strict';
import { fork } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import http from 'node:http';
import path from 'node:path';
import crypto from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'needowt-'));
// Stands in for a recipe site, the barcode database and a browser's push service
const inbox = [];
const site = http.createServer((req, res) => {
  const u = req.url;
  if (u === '/moved') { res.writeHead(302, { location: '/recipe' }); return res.end(); }
  if (u === '/recipe') return res.end(`<html><title>x</title><script type="application/ld+json">{"@graph":[{"@type":"WebPage"},{"@type":["Recipe"],"name":"Spag &amp; bol","recipeIngredient":["500g beef mince","1 onion,\n chopped","&frac12; tsp salt"]}]}</script>`);
  if (u === '/old') return res.end('<title>Pie | Site</title><li itemprop="ingredients">2 <b>eggs</b></li>');
  if (u.startsWith('/api/v2/product/5000112637922')) return res.end('{"product":{"product_name":"Beans","brands":"Heinz,Kraft"}}');
  if (u.startsWith('/push')) { const p = []; req.on('data', (d) => p.push(d)); return req.on('end', () => { inbox.push({ headers: req.headers, body: Buffer.concat(p) }); res.writeHead(u === '/push/dead' ? 410 : 201); res.end(); }); }
  res.writeHead(404); res.end('no');
});
await new Promise((ok) => site.listen(0, '127.0.0.1', ok));
const SITE = `http://127.0.0.1:${site.address().port}`;
let allowPrivate = 'yes';
const start = () => new Promise((ok) => {
  const p = fork(new URL('../src/index.js', import.meta.url).pathname, { env: { ...process.env, PORT: '0', DATA_DIR: dir, SETUP_CODE: '', TEST_ALLOW_PRIVATE: allowPrivate, PRODUCTS_URL: SITE, ALERT_WAIT_MS: '150' }, execArgv: ['--disable-warning=ExperimentalWarning'], silent: true });
  p.stderr.pipe(process.stderr);
  p.once('message', (m) => ok({ p, ...m }));
});
let s = await start();
const stop = () => new Promise((ok) => { s.p.once('exit', ok); s.p.kill('SIGTERM'); });
const call = async (token, method, url, body, headers = {}) => {
  const r = await fetch(`http://127.0.0.1:${s.port}${url}`, { method, headers: { ...(token && { authorization: `Bearer ${token}` }), ...headers }, body: body && JSON.stringify(body) });
  const t = await r.text();
  return { status: r.status, etag: r.headers.get('etag'), ...(t && t[0] === '{' ? JSON.parse(t) : {}) };
};
const op = (token, ...ops) => call(token, 'POST', '/api/ops', { now: Date.now(), ops });
const items = (st, l = 0) => st.lists[l].items;

try {
  // Joining
  assert.equal((await call(null, 'GET', '/api/state')).status, 401);
  assert.equal((await call(null, 'POST', '/api/join', { code: 'WRONGONE', name: 'X' })).status, 404);
  assert.equal((await call(null, 'POST', '/api/join', { code: s.setup, name: '  ' })).status, 400);
  const ann = await call(null, 'POST', '/api/join', { code: s.setup.toLowerCase(), name: 'Ann', device: 'Phone' });
  assert.equal(ann.status, 200);
  const A = ann.token;
  const made = await call(A, 'POST', '/api/lists', { name: 'Big shop' });
  const L = made.list;
  const inv = await call(A, 'POST', `/api/lists/${L}/invite`);
  assert.match(inv.code, /^[A-Z0-9]{4}-[A-Z0-9]{4}$/);
  assert.deepEqual((({ kind, by, list }) => ({ kind, by, list }))(await call(null, 'POST', '/api/peek', { code: inv.code })), { kind: 'invite', by: 'Ann', list: 'Big shop' });
  const bob = await call(null, 'POST', '/api/join', { code: inv.code, name: 'Bob' });
  const B = bob.token;
  assert.equal(bob.state.lists[0].members.length, 2);

  // Bob hears about Ann's change straight away
  const ev = await fetch(`http://127.0.0.1:${s.port}/api/events`, { headers: { authorization: `Bearer ${B}` } });
  const reader = ev.body.getReader();
  await reader.read();
  await op(A, { t: 'add', id: 'milk', list: L, name: 'Milk', qty: '2 pints', aisle: 'dairy', at: Date.now() });
  const heard = await Promise.race([reader.read(), new Promise((_, no) => setTimeout(() => no(new Error('no live update')), 2000))]);
  assert.match(new TextDecoder().decode(heard.value), /^data: \d+/);
  await reader.cancel();
  let st = await call(B, 'GET', '/api/state');
  assert.equal(items(st)[0].name, 'Milk');
  assert.equal((await call(B, 'GET', '/api/state', null, { 'if-none-match': `W/${st.etag}` })).status, 304);

  // The same change sent twice counts once
  await op(A, { t: 'add', id: 'milk', list: L, name: 'Milk again', at: Date.now() });
  assert.equal(items(await call(A, 'GET', '/api/state'))[0].name, 'Milk');

  // Offline: Bob ticked it 10 minutes ago, Ann changed the amount since. Both stick. An older tick loses to a newer one.
  const t = Date.now();
  await op(A, { t: 'set', id: 'milk', list: L, qty: '4 pints', at: t });
  st = await op(B, { t: 'set', id: 'milk', list: L, done: true, qty: '1 pint', at: t - 600_000 });
  assert.equal(items(st)[0].qty, '4 pints');
  assert.equal(items(st)[0].done, true);
  await op(A, { t: 'set', id: 'milk', list: L, done: false, at: t });
  st = await op(B, { t: 'set', id: 'milk', list: L, done: true, at: t - 1000 });
  assert.equal(items(st)[0].done, false);
  // A phone with its clock an hour fast doesn't win everything
  st = await call(B, 'POST', '/api/ops', { now: Date.now() + 3_600_000, ops: [{ t: 'set', id: 'milk', list: L, note: 'blue top', at: Date.now() + 3_600_000 }] });
  await new Promise((r) => setTimeout(r, 5));
  st = await op(A, { t: 'set', id: 'milk', list: L, note: 'green top', at: Date.now() });
  assert.equal(items(st)[0].note, 'green top');

  // Remove, then undo
  st = await op(A, { t: 'set', id: 'milk', list: L, gone: true, at: Date.now() });
  assert.equal(items(st).length, 0);
  await new Promise((r) => setTimeout(r, 5));
  st = await op(A, { t: 'set', id: 'milk', list: L, gone: false, at: Date.now() });
  assert.equal(items(st).length, 1);

  // A slip of the thumb isn't a purchase; a tick is
  await op(A, { t: 'set', id: 'milk', list: L, done: true, at: Date.now() });
  await new Promise((r) => setTimeout(r, 5));
  st = await op(A, { t: 'set', id: 'milk', list: L, done: false, at: Date.now() });
  assert.equal(st.lists[0].history.length, 0);
  await new Promise((r) => setTimeout(r, 5));
  st = await op(A, { t: 'set', id: 'milk', list: L, done: true, at: Date.now() });
  assert.deepEqual(st.lists[0].history, [{ name: 'Milk', aisle: 'dairy', regular: false }]);

  // Moving aisles is remembered
  st = await op(B, { t: 'set', id: 'milk', list: L, aisle: 'drinks', learn: true, at: Date.now() });
  assert.deepEqual(st.lists[0].learned, { milk: 'drinks' });

  // Couldn't get it: stays on, and comes back at the next shop
  const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
  await op(A, { t: 'add', id: 'yeast', list: L, name: 'Yeast', at: Date.now() });
  await wait(5);
  st = await op(A, { t: 'set', id: 'yeast', list: L, out: true, at: Date.now() });
  assert.equal(items(st).find((i) => i.id === 'yeast').out, true);

  // Bob gets a web alert, encrypted so only his browser can read it
  const browser = crypto.createECDH('prime256v1'); browser.generateKeys();
  const auth = crypto.randomBytes(16);
  const sub = { endpoint: `${SITE}/push/1`, keys: { p256dh: browser.getPublicKey('base64url'), auth: auth.toString('base64url') } };
  assert.equal((await call(B, 'POST', '/api/push', { endpoint: 'x', keys: {} })).status, 400);
  assert.equal((await call(B, 'POST', '/api/push', sub)).on, true);
  assert.equal((await call(B, 'GET', '/api/push')).on, true);
  const open = (m) => {
    const mac = (k, ...d) => { const h = crypto.createHmac('sha256', k); d.forEach((x) => h.update(x)); return h.digest(); };
    const salt = m.body.subarray(0, 16); const theirs = m.body.subarray(21, 86); const c = m.body.subarray(86);
    const prk = mac(salt, mac(mac(auth, browser.computeSecret(theirs)), 'WebPush: info\0', browser.getPublicKey(), theirs, Buffer.from([1])));
    const d = crypto.createDecipheriv('aes-128-gcm', mac(prk, 'Content-Encoding: aes128gcm\0\x01').subarray(0, 16), mac(prk, 'Content-Encoding: nonce\0\x01').subarray(0, 12));
    d.setAuthTag(c.subarray(-16));
    return JSON.parse(Buffer.concat([d.update(c.subarray(0, -16)), d.final()]).subarray(0, -1));
  };
  await wait(300); inbox.length = 0;
  await op(A, { t: 'add', id: 'jam', list: L, name: 'Jam', at: Date.now() });
  await op(A, { t: 'add', id: 'tea', list: L, name: 'Tea', qty: '2', at: Date.now() });
  await wait(500);
  assert.equal(inbox.length, 1);
  assert.deepEqual(open(inbox[0]), { title: 'Ann added to Big shop', body: 'Jam and Tea (2)', list: L });
  // The signature checks out against the key browsers are given
  const [, jwt, k] = /^vapid t=(.+), k=(.+)$/.exec(inbox[0].headers.authorization);
  const raw = Buffer.from(k, 'base64url');
  const vk = crypto.createPublicKey({ format: 'jwk', key: { kty: 'EC', crv: 'P-256', x: raw.subarray(1, 33).toString('base64url'), y: raw.subarray(33).toString('base64url') } });
  assert.ok(crypto.verify('sha256', Buffer.from(jwt.split('.').slice(0, 2).join('.')), { key: vk, dsaEncoding: 'ieee-p1363' }, Buffer.from(jwt.split('.')[2], 'base64url')));

  // At the shop: Bob's told once, and what couldn't be got is back on
  inbox.length = 0;
  st = await call(A, 'POST', `/api/lists/${L}/shopping`, { on: true, shop: 'Aldi' });
  assert.equal(st.lists[0].shopping.shop, 'Aldi');
  assert.equal(items(st).find((i) => i.id === 'yeast').out, false);
  await call(A, 'POST', `/api/lists/${L}/shopping`, { on: true, shop: 'Tesco' });
  await wait(200);
  assert.deepEqual(inbox.map((m) => open(m).title), ['Ann is at Aldi']);
  assert.equal((await call(A, 'POST', `/api/lists/${L}/shopping`, { on: false })).lists[0].shopping, null);
  // A browser that's gone is forgotten
  await call(B, 'POST', '/api/push', { ...sub, endpoint: `${SITE}/push/dead` });
  await op(A, { t: 'add', id: 'ham', list: L, name: 'Ham', at: Date.now() });
  await wait(400);
  assert.equal((await call(B, 'GET', '/api/push')).on, false);
  await op(A, ...['yeast', 'jam', 'tea', 'ham'].map((id) => ({ t: 'set', id, list: L, gone: true, at: Date.now() })));

  // Notes: two people editing at once both get kept
  st = await op(A, { t: 'notes', id: 'notes', list: L, was: '', notes: 'Not the own-brand beans\r\nBrown bread', at: Date.now() });
  assert.equal(st.lists[0].notes, 'Not the own-brand beans\nBrown bread');
  await op(B, { t: 'notes', id: 'notes', list: L, was: st.lists[0].notes, notes: `${st.lists[0].notes}\nBob: oat milk`, at: Date.now() });
  st = await op(A, { t: 'notes', id: 'notes', list: L, was: 'Not the own-brand beans\nBrown bread', notes: 'Brown bread\nAnn: no nuts', at: Date.now() });
  assert.equal(st.lists[0].notes, 'Brown bread\nAnn: no nuts\nBob: oat milk');

  // Shops and meals
  const shop = await call(A, 'POST', `/api/lists/${L}/shops`, { name: 'Aldi', aisles: ['pets', 'veg'] });
  assert.deepEqual(shop.state.lists[0].shops.map((x) => [x.name, x.aisles]), [['Aldi', ['pets', 'veg']]]);
  await call(B, 'POST', `/api/lists/${L}/shops`, { id: shop.id, name: 'Aldi 2', aisles: [] });
  const meal = await call(A, 'POST', `/api/lists/${L}/meals`, { name: 'Spag bol', items: [{ name: 'Mince', qty: '500g' }, {}, { name: 'Pasta' }] });
  st = await call(B, 'GET', '/api/state');
  assert.equal(st.lists[0].shops[0].name, 'Aldi 2');
  assert.equal(st.lists[0].meals[0].items.length, 2);
  assert.equal((await call(A, 'POST', `/api/lists/${L}/meals`, { name: 'Nowt', items: [] })).status, 400);
  assert.equal((await call(A, 'DELETE', `/api/lists/${L}/shops/${shop.id}`)).lists[0].shops.length, 0);

  // Recipes and barcodes
  assert.deepEqual((({ title, lines }) => ({ title, lines }))(await call(A, 'POST', '/api/recipe', { url: `${SITE}/moved` })), { title: 'Spag & bol', lines: ['500g beef mince', '1 onion, chopped', '½ tsp salt'] });
  assert.deepEqual((await call(A, 'POST', '/api/recipe', { url: `${SITE}/old` })).lines, ['2 eggs']);
  assert.equal((await call(A, 'POST', '/api/recipe', { url: `${SITE}/none` })).status, 400);
  assert.equal((await call(A, 'GET', '/api/barcode/5000112637922')).name, 'Heinz Beans');
  assert.equal((await call(A, 'GET', '/api/barcode/11111111')).name, '');
  await call(A, 'POST', '/api/barcode', { code: '11111111', name: "Our Kev's pie" });
  assert.equal((await call(B, 'GET', '/api/barcode/11111111')).name, "Our Kev's pie");

  // The square to scan
  const sq = await call(A, 'POST', `/api/lists/${L}/invite`, { base: 'https://shop.example.com' });
  assert.equal(sq.link, `https://shop.example.com/join#${sq.code}`);
  assert.ok(sq.qr.length > 20 && sq.qr.every((r) => r.length === sq.qr.length));

  // Keeping other people out
  const eve = await call(null, 'POST', '/api/join', { code: s.setup, name: 'Eve' });
  const E = eve.token;
  assert.equal(eve.state.lists.length, 0);
  await op(E, { t: 'set', id: 'milk', list: L, name: 'Nowt', at: Date.now() }, { t: 'add', id: 'evil', list: L, name: 'Nowt', at: Date.now() }, { t: 'notes', id: 'notes', list: L, was: '', notes: 'Nowt' });
  assert.ok(!(await call(A, 'GET', '/api/state')).lists[0].notes.includes('Nowt'));
  const eveList = (await call(E, 'POST', '/api/lists', { name: 'Mine' })).list;
  await op(E, { t: 'set', id: 'milk', list: eveList, name: 'Nowt', at: Date.now() });
  assert.deepEqual(items(await call(A, 'GET', '/api/state')).map((i) => i.name), ['Milk']);
  for (const [m, u] of [['PATCH', ''], ['DELETE', ''], ['POST', '/invite'], ['POST', '/leave'], ['POST', '/shops'], ['POST', '/meals'], ['DELETE', `/meals/${meal.id}`], ['POST', '/shopping']]) assert.equal((await call(E, m, `/api/lists/${L}${u}`, { name: 'x' })).status, 404);
  assert.equal((await call(B, 'DELETE', `/api/lists/${L}`)).status, 403);

  // A second device for Ann, with a code that works once
  const link = await call(A, 'POST', '/api/me/link');
  const ann2 = await call(null, 'POST', '/api/join', { code: link.code });
  assert.equal(ann2.state.me.name, 'Ann');
  assert.equal((await call(null, 'POST', '/api/join', { code: link.code, name: 'Z' })).status, 404);
  assert.equal((await call(A, 'GET', '/api/me/devices')).devices.length, 2);
  await call(A, 'POST', '/api/me/signout', { others: true });
  assert.equal((await call(ann2.token, 'GET', '/api/state')).status, 401);

  // Removing Bob also stops the old invite
  await call(A, 'DELETE', `/api/lists/${L}/members/${bob.state.me.id}`);
  assert.equal((await call(B, 'GET', '/api/state')).lists.length, 0);
  assert.equal((await call(B, 'POST', '/api/join', { code: inv.code })).status, 404);
  // Bob comes back on a new invite, then Ann leaves and it's his
  await call(B, 'POST', '/api/join', { code: (await call(A, 'POST', `/api/lists/${L}/invite`)).code });
  await call(A, 'POST', `/api/lists/${L}/leave`);
  st = await call(B, 'GET', '/api/state');
  assert.equal(st.lists[0].owner, bob.state.me.id);

  // Nonsense doesn't break it
  for (const b of [{ ops: 'x' }, { ops: [null, 1, {}, { t: 'add' }, { t: 'set', id: 'milk', list: L }] }, []]) assert.notEqual((await call(B, 'POST', '/api/ops', b)).status, 500);
  for (const u of ['/', '/join', '/aisles.json']) assert.equal((await call(null, 'GET', u)).status, 200);
  assert.equal((await call(null, 'GET', '/../src/index.js')).status, 404);

  // Regulars come from past shops; everything survives a restart
  await stop();
  const db = new DatabaseSync(path.join(dir, 'needowt.db'));
  const DAY = 86_400_000;
  for (const [n, days] of [['Bread', [21, 14, 7]], ['Turkey', [365]], ['Jam', [40, 20, 1]]]) for (const d of days) db.prepare("INSERT INTO buys (list, item, key, name, aisle, at) VALUES (?, 'old', ?, ?, 'other', ?)").run(L, n.toLowerCase(), n, Date.now() - d * DAY);
  db.close();
  allowPrivate = '';
  s = await start();
  assert.equal((await call(B, 'GET', '/api/state')).lists[0].meals.length, 1);
  // Pages on the home network can't be read through the server
  for (const url of [`${SITE}/recipe`, 'http://localhost/', 'http://[::1]/', 'http://[::ffff:127.0.0.1]/', 'http://2130706433/', 'http://192.168.1.1/', 'file:///etc/passwd', 'http://a:b@example.com/', 'nonsense']) {
    const r = await call(B, 'POST', '/api/recipe', { url });
    assert.equal(r.error, "That address can't be opened.", url);
  }
  st = await call(B, 'GET', '/api/state');
  assert.deepEqual(st.lists[0].history.map((h) => [h.name, h.regular]), [['Bread', true], ['Jam', true], ['Milk', false], ['Turkey', false]]);
  assert.equal(fs.readdirSync(path.join(dir, 'backups')).length, 1);

  // Guessing codes gets shut off
  let last;
  for (let i = 0; i < 62; i++) last = await call(null, 'POST', '/api/peek', { code: 'AAAAAAA' + (i % 9) });
  assert.equal(last.status, 429);
  assert.equal((await call(B, 'GET', '/api/state')).status, 200);
  console.log('api: ok');
} finally {
  site.close();
  await stop();
  fs.rmSync(dir, { recursive: true, force: true });
}
