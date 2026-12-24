// Starts a real server on a spare port and uses it as several people would.
import assert from 'node:assert/strict';
import { fork } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'needowt-'));
const start = () => new Promise((ok) => {
  const p = fork(new URL('../src/index.js', import.meta.url).pathname, { env: { ...process.env, PORT: '0', DATA_DIR: dir, SETUP_CODE: '' }, execArgv: ['--disable-warning=ExperimentalWarning'], silent: true });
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

  // Keeping other people out
  const eve = await call(null, 'POST', '/api/join', { code: s.setup, name: 'Eve' });
  const E = eve.token;
  assert.equal(eve.state.lists.length, 0);
  await op(E, { t: 'set', id: 'milk', list: L, name: 'Nowt', at: Date.now() }, { t: 'add', id: 'evil', list: L, name: 'Nowt', at: Date.now() });
  const eveList = (await call(E, 'POST', '/api/lists', { name: 'Mine' })).list;
  await op(E, { t: 'set', id: 'milk', list: eveList, name: 'Nowt', at: Date.now() });
  assert.deepEqual(items(await call(A, 'GET', '/api/state')).map((i) => i.name), ['Milk']);
  for (const [m, u] of [['PATCH', ''], ['DELETE', ''], ['POST', '/invite'], ['POST', '/leave']]) assert.equal((await call(E, m, `/api/lists/${L}${u}`, { name: 'x' })).status, 404);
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
  s = await start();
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
  await stop();
  fs.rmSync(dir, { recursive: true, force: true });
}
