import { Aisles, Reader, apply, arrange, atShop, keyOf, parse, split, suggest } from './logic.js';

const APK = 'https://github.com/wellsey001/need-owt/releases/latest/download/NeedOwt.apk';
const COLOURS = ['#7A3FF2', '#0B7285', '#B4530A', '#1E7A3A', '#C2255C', '#1864AB', '#5F3DC4', '#6B5B00'];
const $app = document.getElementById('app');

// ---------- what's kept in this browser ----------

const keep = {
  get(k, d) { try { return JSON.parse(localStorage.getItem(`no.${k}`)) ?? d; } catch { return d; } },
  set(k, v) { try { localStorage.setItem(`no.${k}`, JSON.stringify(v)); } catch { /* private window: it lasts until it's closed */ } },
};
let token = keep.get('token', null);
let base = keep.get('state', null);      // what the server last sent
let waiting = keep.get('waiting', []);   // changes it hasn't had yet
let current = keep.get('list', null);
let sorted = keep.get('sorted', true);
let online = true;
let aisles;
let reader;
let shopFor = keep.get('shops', {});     // which shop's aisle order to use, for each list
let state = null;                        // the two together, which is what's shown

// ---------- small helpers ----------

/** Makes an element. Text always goes in as text, never as HTML. */
function h(tag, props, ...kids) {
  const [name, ...cls] = tag.split('.');
  const e = document.createElement(name);
  if (cls.length) e.className = cls.join(' ');
  for (const [k, v] of Object.entries(props || {})) {
    if (v == null || v === false) continue;
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else if (k in e && k !== 'list') e[k] = v; else e.setAttribute(k, v);
  }
  e.append(...kids.flat().filter((x) => x != null && x !== false));
  return e;
}
const PATHS = {
  mic: 'M12 3.5a3 3 0 00-3 3v5a3 3 0 006 0v-5a3 3 0 00-3-3M5.5 11.5a6.5 6.5 0 0013 0M12 18v3', shop: 'M4 10v10h16V10M3 10l2-6h14l2 6a3 3 0 01-6 0 3 3 0 01-6 0 3 3 0 01-6 0M10 20v-5h4v5', scan: 'M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M8 8v8M12 8v8M16 8v8', book: 'M12 6.5C10 5 7 4.5 4 5v13c3-.5 6 0 8 1.5 2-1.5 5-2 8-1.5V5c-3-.5-6 0-8 1.5v13', pot: 'M4 10h16v6a4 4 0 01-4 4H8a4 4 0 01-4-4zM2 10h20M9 6.5V4M14 6.5V4', no: 'M7 12h10',
  note: 'M6 3.5h9l4 4v13H6zM9.5 9h3M9.5 13h6M9.5 17h6',
  tick: 'M5 12.5l5 5L19 7', plus: 'M12 5v14M5 12h14', close: 'M6 6l12 12M18 6L6 18', down: 'M6 9l6 6 6-6',
  edit: 'M4 20l1-4.5L16 4.5 19.5 8 8.5 19zM13.5 7L17 10.5', share: 'M9 11a4 4 0 100-8 4 4 0 000 8M2.5 20c0-4 3-6 6.5-6s6.5 2 6.5 6M19 8v6M16 11h6', gear: 'M4 7h8M18 7h2M4 17h2M12 17h8M15 4.4a2.6 2.6 0 100 5.2 2.6 2.6 0 000-5.2M9 14.4a2.6 2.6 0 100 5.2 2.6 2.6 0 000-5.2',
};
function icon(n) {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  s.setAttribute('viewBox', '0 0 24 24'); s.setAttribute('class', 'i'); s.setAttribute('aria-hidden', 'true');
  const p = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  p.setAttribute('d', PATHS[n]); s.append(p);
  return s;
}
const face = (p) => { const f = h('span.face', { title: p.name }, [...p.name][0].toUpperCase()); f.style.background = COLOURS[p.colour % 8]; return f; };
const iconButton = (n, label, onclick) => h('button.ib', { type: 'button', 'aria-label': label, title: label, onclick }, icon(n));
const newId = () => Array.from(crypto.getRandomValues(new Uint8Array(12)), (b) => b.toString(16).padStart(2, '0')).join('');

let toastTimer;
function toast(msg, action, fn) {
  const t = document.getElementById('toast');
  t.replaceChildren(h('span', null, msg), ...(action ? [h('button', { onclick: () => { t.className = ''; fn(); } }, action)] : []));
  t.className = 'on';
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { t.className = ''; }, action ? 10000 : 3000);
}

// ---------- talking to the server ----------

class Offline extends Error {}
async function call(method, url, body) {
  let r;
  try {
    r = await fetch(url, { method, headers: { ...(token && { authorization: `Bearer ${token}` }), 'content-type': 'application/json' }, body: body && JSON.stringify(body) });
  } catch { setOnline(false); throw new Offline("Can't reach the server. Check your connection."); }
  if (r.status >= 502 && r.status <= 530) { setOnline(false); throw new Offline("The server isn't answering. Try again in a minute."); }
  setOnline(true);
  const o = await r.json().catch(() => ({}));
  if (r.status === 401 && token) { signedOut(); throw new Error(o.error); }
  if (!r.ok) throw Object.assign(new Error(o.error || 'Something went wrong.'), { status: r.status });
  return o;
}
function setOnline(v) { if (online !== v) { online = v; if (state) draw(); } }

function take(s) { base = s; keep.set('state', s); refresh(); }
function refresh() { state = base && apply(base, waiting); if (state) draw(); }

/** Makes a change here now, and tells the server when it can. */
function change(...ops) {
  const at = Date.now();
  waiting.push(...ops.map((o) => ({ list: current, at, ...o })));
  keep.set('waiting', waiting);
  refresh();
  flush();
}
let sending = false;
async function flush() {
  if (sending || !waiting.length || !token) return;
  sending = true;
  let more = false;
  const batch = waiting.slice(0, 400);
  const sent = () => { waiting = waiting.slice(batch.length); keep.set('waiting', waiting); };
  try {
    const s = await call('POST', '/api/ops', { now: Date.now(), ops: batch });
    sent();
    take(s);
    more = true;
  } catch (e) {
    if (e.status === 400 || e.status === 413) { sent(); more = true; }
  } finally { sending = false; }
  if (more) flush();
}
async function pull() {
  if (waiting.length) return flush();
  const s = await call('GET', '/api/state');
  if (!waiting.length) take(s);
}

let listening = null;
async function listen() {
  if (listening || !token || document.hidden) return;
  const stop = listening = new AbortController();
  try {
    const r = await fetch('/api/events', { headers: { authorization: `Bearer ${token}` }, signal: stop.signal });
    if (r.status === 401) return signedOut();
    if (!r.ok) throw new Error();
    setOnline(true);
    const read = r.body.pipeThrough(new TextDecoderStream()).getReader();
    let left = '';
    for (;;) {
      const { value, done } = await read.read();
      if (done) break;
      const lines = (left + value).split('\n');
      left = lines.pop();
      for (const l of lines) if (l.startsWith('data: ') && (Number(l.slice(6)) !== base?.rev || waiting.length)) pull().catch(() => {});
    }
  } catch (e) { if (e.name !== 'AbortError') setOnline(false); } finally {
    if (listening === stop) { listening = null; if (token && !document.hidden) setTimeout(listen, 3000); }
  }
}
document.addEventListener('visibilitychange', () => {
  if (document.hidden) { const l = listening; listening = null; l?.abort(); } else { flush(); listen(); }
});
window.addEventListener('online', () => { flush(); listen(); });

function forget() {
  token = base = state = current = null;
  waiting = [];
  for (const k of ['token', 'state', 'waiting', 'list']) keep.set(k, null);
  waiting = [];
  listening?.abort();
}
function signedOut() { if (!token) return; forget(); document.querySelector('dialog')?.close(); joinScreen(); toast("You've been signed out."); }

// ---------- the list ----------

const listNow = () => state.lists.find((l) => l.id === current) || state.lists[0];
let known = new Set();
let typed = '';

function shell() {
  const input = h('input.in', {
    placeholder: 'Need owt?', 'aria-label': 'Add to the list', enterkeyhint: 'done', autocomplete: 'off', autocapitalize: 'sentences', maxLength: 2000,
    oninput: () => { typed = input.value; micOrAdd(); drawChips(); },
    onpaste: (e) => {
      const t = e.clipboardData.getData('text');
      if (/\n/.test(t.trim())) { e.preventDefault(); add(t); }
    },
  });
  $app.replaceChildren(
    h('div.top', null, h('div.bar', { id: 'bar' }), h('div.awning')),
    h('main', { id: 'list' }),
    h('div.add', { id: 'add' }, h('div.chips', { id: 'chips' }),
      h('form', { onsubmit: (e) => { e.preventDefault(); if (add(input.value)) { input.value = typed = ''; drawChips(); } input.focus(); } },
        h('button.ib.plus', { type: 'button', 'aria-label': 'More ways to add', title: 'More ways to add', onclick: more }, icon('plus')), input,
        Hears && h('button.btn.mic', { type: 'button', id: 'mic', 'aria-label': 'Say what you need', title: 'Say what you need', onclick: hear }, icon('mic')),
        h('button.btn', { type: 'submit', id: 'go', hidden: !!Hears }, 'Add'))));
}

/** Adds one thing, or several split by commas. Something already on the list isn't added twice. */
const add = (text) => addThings(split(text).slice(0, 200).map((part) => ({ ...parse(part), part })));

function addThings(things) {
  const l = listNow();
  const ops = [];
  let last = '';
  for (const { name, qty, part = name } of things) {
    const key = keyOf(name);
    const same = l.items.find((i) => !i.gone && keyOf(i.name) === key);
    if (ops.some((o) => o.key === key)) continue;
    if (same && !same.done && !same.out && (!qty || qty === same.qty)) { last = `${same.name} is already on the list.`; continue; }
    if (same) ops.push({ t: 'set', id: same.id, key, qty, ...(same.done && { done: false }), ...(same.out && { out: false }), ...((same.done || same.out) && { again: true }) });
    else {
      const past = l.history.find((x) => keyOf(x.name) === key);
      ops.push({ t: 'add', id: newId(), key, name, qty, aisle: l.learned[key] || (aisles.guess(part) !== 'other' ? aisles.guess(part) : past?.aisle || 'other') });
    }
    if (same && !same.done && !same.out) last = `${same.name} changed to ${qty}.`;
  }
  if (ops.length) change(...ops.map(({ key, ...o }) => ({ ...o, list: l.id })));
  if (last) toast(last);
  return ops.length || last;
}

function drawChips() {
  micOrAdd();
  const box = document.getElementById('chips');
  const l = listNow();
  if (!box || !l) return;
  const found = suggest(l, typed.split(',').pop());
  box.hidden = !found.length;
  box.replaceChildren(...(!typed && found.length ? [h('span.lead', null, 'The usual:')] : []), ...found.map((x) => h('button.chip', {
    type: 'button',
    onclick: () => {
      const input = document.querySelector('.add input');
      const before = typed.includes(',') ? typed.slice(0, typed.lastIndexOf(',') + 1) : '';
      add(before + x.name); input.value = typed = ''; drawChips();
    },
  }, icon('plus'), x.name)));
  box.scrollLeft = 0;
}

function row(l, i, fresh) {
  const who = l.members.length > 1 && l.members.find((p) => p.id === (i.done ? i.doneBy : i.by));
  return h(`div.row${i.done ? '.done' : i.out ? '.out' : ''}${fresh ? '.new' : ''}`, null,
    h('button.tick', { type: 'button', role: 'checkbox', 'aria-checked': String(i.done), 'data-id': i.id, onclick: () => change({ t: 'set', id: i.id, list: l.id, ...(i.out && !i.done ? { out: false } : { done: !i.done }) }) },
      h('span.box', null, icon('tick')),
      h('span.what', null, h('b', null, i.name), i.note && h('small', null, i.note)),
      i.qty && h('span.qty', null, i.qty), who && who.id !== state.me.id && face(who)),
    iconButton('edit', `Edit ${i.name}`, () => editItem(l, i)));
}

function draw() {
  if (!document.getElementById('list')) shell();
  const l = listNow();
  const main = document.getElementById('list');
  const bar = document.getElementById('bar');
  document.getElementById('add').hidden = !l;
  document.querySelector('.offline')?.remove();
  if (!online) document.querySelector('.top').prepend(h('div.offline', null, waiting.length ? "No connection. Your changes are saved and will be sent when it's back." : "No connection. You can carry on, and changes will be sent when it's back."));
  if (!l) {
    bar.replaceChildren(h('div.pick', null, h('h1.brand', null, 'Need Owt?')), iconButton('gear', 'Settings', settings));
    main.replaceChildren(h('div.empty', null, h('img', { src: '/icon.svg', alt: '' }), h('h2', null, 'Start a list'), h('p', null, 'Make your own, or join someone else’s with their code.'),
      h('button.btn', { onclick: () => nameList() }, 'New list'), ' ', h('button.btn.quiet', { onclick: joinList }, 'Join a list')));
    return;
  }
  const focus = document.activeElement?.dataset?.id;
  bar.replaceChildren(
    h('button.pick', { type: 'button', 'aria-label': `${l.name}. Switch list`, onclick: pickList }, h('h1', null, l.name), icon('down')),
    l.members.length > 1 ? h('button.faces', { type: 'button', 'aria-label': `Shared with ${l.members.length} people`, onclick: () => share(l) }, l.members.slice(0, 4).map(face))
      : iconButton('share', 'Share this list', () => share(l)),
    iconButton('gear', 'Settings', settings));
  const shop = l.shops?.find((s) => s.id === shopFor[l.id]);
  const a = arrange(l, aisles, sorted, shop?.aisles);
  const ids = new Set(a.open.map((i) => i.id));
  const fresh = (i) => known.list === l.id && !known.has(i.id);
  main.replaceChildren(
    shopBar(l, shop),
    ...a.groups.map((g) => h('section.aisle', null, g.name && h('h2.ticket', null, g.name), h('div.rows', null, g.items.map((i) => row(l, i, fresh(i)))))),
    ...(!a.open.length ? [h('div.empty', null, h('img', { src: '/icon.svg', alt: '' }), h('h2', null, a.done.length || a.out.length ? 'That’s the lot' : 'Need owt?'),
      h('p', null, a.done.length || a.out.length ? 'Nothing left to find.' : 'Add things below. Try “2 pints of milk, eggs, bread” to add several at once.'))] : []),
    ...(a.out.length ? [h('div.trolley', null, h('h2', null, `Couldn’t get (${a.out.length})`)), h('div.rows', null, a.out.map((i) => row(l, i)))] : []),
    ...(a.done.length ? [h('div.trolley', null, h('h2', null, `In the trolley (${a.done.length})`), h('button.btn.quiet.small', { onclick: () => clearDone(l, a.done) }, 'Clear')), h('div.rows', null, a.done.map((i) => row(l, i)))] : []),
    ...(l.notes ? [h('section', { id: 'notes' }, h('div.trolley', null, h('h2', null, 'Notes'), h('button.btn.quiet.small', { onclick: () => editNotes(l) }, 'Edit')), h('div.notes', null, l.notes))] : []));
  known = ids; known.list = l.id;
  if (focus) main.querySelector(`[data-id="${CSS.escape(focus)}"]`)?.focus({ preventScroll: true });
  document.title = a.open.length ? `${l.name} (${a.open.length}) · Need Owt?` : `${l.name} · Need Owt?`;
  drawChips();
}

function clearDone(l, done) {
  change(...done.map((i) => ({ t: 'set', id: i.id, list: l.id, gone: true })));
  toast(done.length === 1 ? 'Cleared 1 thing.' : `Cleared ${done.length} things.`, 'Undo', () => change(...done.map((i) => ({ t: 'set', id: i.id, list: l.id, gone: false }))));
}

// ---------- dialogs ----------

function sheet(title, ...kids) {
  document.querySelector('dialog')?.close();
  const d = h('dialog', { onclose: () => d.remove(), onclick: (e) => { if (e.target === d) d.close(); }, 'aria-label': title },
    h('div.sheet', null, h('header', null, h('h2', null, title), iconButton('close', 'Close', () => d.close())), ...kids));
  document.body.append(d);
  d.showModal();
  return d;
}
/** A form that shows what went wrong instead of closing. */
function form(kids, submit) {
  const err = h('p.err', { role: 'alert' });
  const f = h('form', { onsubmit: async (e) => {
    e.preventDefault();
    const b = f.querySelector('[type=submit]');
    b.disabled = true; err.textContent = '';
    try { await submit(f); } catch (x) { err.textContent = x.message; } finally { b.disabled = false; }
  } }, ...kids.slice(0, -1), err, kids[kids.length - 1]);
  f.style.cssText = 'display:grid;gap:14px';
  return f;
}
const field = (label, name, value = '', props = {}) => h('label', null, label, h('input.in', { name, value, autocomplete: 'off', ...props }));

function editItem(l, i) {
  const aisle = h('select.in', { name: 'aisle' }, aisles.all.map((a) => h('option', { value: a.id, selected: a.id === (aisles.has(i.aisle) ? i.aisle : 'other') }, a.name)));
  const d = sheet('Edit', form([
    field('What', 'what', i.name, { required: true, maxLength: 120 }),
    h('div.pair', null, field('How much', 'qty', i.qty, { maxLength: 40, placeholder: 'Any' }), h('label', null, 'Aisle', aisle)),
    field('Note', 'note', i.note, { maxLength: 500, placeholder: 'Brand, size, who it’s for…' }),
    h('button.btn', { type: 'submit' }, 'Save'),
  ], (f) => {
    const v = { name: f.elements.what.value.trim(), qty: f.elements.qty.value.trim(), note: f.elements.note.value.trim(), aisle: aisle.value };
    const op = { t: 'set', id: i.id, list: l.id };
    for (const k of Object.keys(v)) if (v[k] !== i[k] && (v[k] || k === 'qty' || k === 'note')) op[k] = v[k];
    if (op.aisle) op.learn = true;
    if (Object.keys(op).length > 3) change(op);
    d.close();
  }), !i.done && h('button.btn.quiet', { onclick: () => {
    d.close();
    change({ t: 'set', id: i.id, list: l.id, out: !i.out });
    if (!i.out) toast(`${i.name} will come back next time you shop.`, 'Undo', () => change({ t: 'set', id: i.id, list: l.id, out: false }));
  } }, i.out ? 'Look for it again' : 'Can’t get it'), h('button.danger', { onclick: () => {
    d.close();
    change({ t: 'set', id: i.id, list: l.id, gone: true });
    toast(`Removed ${i.name}.`, 'Undo', () => change({ t: 'set', id: i.id, list: l.id, gone: false }));
  } }, 'Remove from the list'));
}

function choose(id) { current = id; keep.set('list', id); typed = ''; const i = document.querySelector('.add input'); if (i) i.value = ''; }

function pickList() {
  const now = listNow();
  const d = sheet('Your lists', h('div.rows', null, state.lists.map((l) => {
    const n = l.items.filter((i) => !i.gone && !i.done).length;
    const others = l.members.filter((p) => p.id !== state.me.id).map((p) => p.name);
    return h(`button.line${l === now ? '.on' : ''}`, { onclick: () => { d.close(); choose(l.id); draw(); scrollTo(0, 0); } },
      h('span', null, l.name, h('small', null, `${n ? `${n} to get` : 'Nothing to get'}${others.length ? ` · with ${others.join(', ')}` : ''}`)), l === now && icon('tick'));
  })), h('div.pair', null, h('button.btn', { onclick: () => nameList() }, 'New list'), h('button.btn.quiet', { onclick: joinList }, 'Join a list')));
}

function nameList(l) {
  const d = sheet(l ? 'Rename list' : 'New list', form([
    field('Name', 'title', l?.name, { required: true, maxLength: 60, placeholder: 'Big shop' }), h('button.btn', { type: 'submit' }, l ? 'Save' : 'Make the list'),
  ], async (f) => {
    const name = f.elements.title.value;
    if (l) take(await call('PATCH', `/api/lists/${l.id}`, { name }));
    else { const r = await call('POST', '/api/lists', { name }); choose(r.list); take(r.state); }
    d.close();
  }));
}

function joinList() {
  const d = sheet('Join a list', form([
    field('Code', 'code', '', { required: true, placeholder: 'ABCD-EFGH', autocapitalize: 'characters' }), h('button.btn', { type: 'submit' }, 'Join'),
  ], async (f) => { await joinWith(f.elements.code.value); d.close(); }));
}
async function joinWith(code, name) {
  const r = await call('POST', '/api/join', { code, name, device: browserName() });
  if (r.token) { token = r.token; keep.set('token', token); }
  if (r.list) choose(r.list);
  take(r.state);
  listen();
  return r;
}
const browserName = () => { const u = navigator.userAgent; return `${/Edg/.test(u) ? 'Edge' : /Firefox/.test(u) ? 'Firefox' : /Chrome/.test(u) ? 'Chrome' : /Safari/.test(u) ? 'Safari' : 'Browser'} on ${/iPhone/.test(u) ? 'iPhone' : /iPad/.test(u) ? 'iPad' : /Android/.test(u) ? 'Android' : /Mac/.test(u) ? 'Mac' : /Windows/.test(u) ? 'Windows' : 'Linux'}`; };

async function copy(text) {
  try { await navigator.clipboard.writeText(text); } catch {
    // Plain http pages can't use the clipboard the modern way
    const t = h('textarea', { value: text }); (document.querySelector('dialog') || document.body).append(t); t.select(); document.execCommand('copy'); t.remove();
  }
  toast('Copied.');
}

function share(l) {
  const mine = l.owner === state.me.id;
  const spot = h('div', null, h('button.btn.wide', { onclick: invite }, 'Invite someone'));
  const err = h('p.err', { role: 'alert' });
  async function invite() {
    err.textContent = '';
    try {
      const { code, link, qr } = await call('POST', `/api/lists/${l.id}/invite`, { base: location.origin });
      const msg = `Join my shopping list “${l.name}” on Need Owt?: ${link}`;
      spot.replaceChildren(square(qr), h('p', null, 'They can scan this with their phone’s camera, or type in the code.'), h('div.code', null, code), h('p', null, 'Works for a week, for anyone you give it to.'),
        h('div.pair', null, h('button.btn', { onclick: () => copy(link) }, 'Copy link'), navigator.share && h('button.btn.quiet', { onclick: () => navigator.share({ text: msg }).catch(() => {}) }, 'Send…')));
      spot.style.cssText = 'display:grid;gap:12px';
    } catch (e) { err.textContent = e.message; }
  }
  const act = async (fn) => { try { take(await fn()); d.close(); } catch (e) { err.textContent = e.message; } };
  const d = sheet(l.name, h('div.rows', null, l.members.map((p) => h('div.line', null, face(p), h('span', null, p.name, p.id === state.me.id && ' (you)', p.id === l.owner && h('small', null, 'Owner')),
    mine && p.id !== state.me.id && iconButton('close', `Remove ${p.name}`, () => sure(`Remove ${p.name}?`, 'They’ll stop seeing this list, and old invite codes for it will stop working.', 'Remove', () => call('DELETE', `/api/lists/${l.id}/members/${p.id}`)))))),
  spot, err, h('div.pair', null, h('button.btn.quiet', { onclick: () => nameList(l) }, 'Rename'),
    mine && l.members.length === 1 ? null : h('button.btn.quiet', { onclick: () => sure(`Leave ${l.name}?`, 'It’ll stay there for everyone else.', 'Leave', () => call('POST', `/api/lists/${l.id}/leave`)) }, 'Leave')),
  mine && h('button.danger', { onclick: () => sure(`Delete ${l.name}?`, l.members.length > 1 ? 'It’ll go for everyone on it, and can’t be brought back.' : 'It can’t be brought back.', 'Delete list', () => call('DELETE', `/api/lists/${l.id}`)) }, 'Delete list'));
}

function sure(title, text, yes, fn) {
  const err = h('p.err', { role: 'alert' });
  const d = sheet(title, h('p', null, text), err, h('div.pair', null, h('button.btn.quiet', { onclick: () => d.close() }, 'Cancel'),
    h('button.btn', { onclick: async () => { try { const s = await fn(); d.close(); if (s?.lists) take(s); } catch (e) { err.textContent = e.message; } } }, yes)));
}

function settings() {
  const others = h('div');
  const alerts = h('div');
  alertRow(alerts);
  const d = sheet('Settings', form([field('Your name', 'me', state.me.name, { required: true, maxLength: 30 }), h('button.btn.quiet', { type: 'submit' }, 'Save name')], async (f) => { take(await call('PATCH', '/api/me', { name: f.elements.me.value })); toast('Saved.'); }),
    h('label.switch', null, 'Sort by aisle', h('input', { type: 'checkbox', checked: sorted, onchange: (e) => { sorted = e.target.checked; keep.set('sorted', sorted); draw(); } })),
    alerts,
    h('a.btn.quiet', { href: APK }, 'Get the Android app'),
    h('button.btn.quiet', { onclick: async () => {
      try {
        const { code, qr } = await call('POST', '/api/me/link', { base: location.origin });
        others.replaceChildren(square(qr), h('div.code', null, code), h('p', null, `Scan this with the other device, or type the code on it, within ten minutes. The server address is ${location.origin}`));
      } catch (e) { others.replaceChildren(h('p.err', null, e.message)); }
    } }, 'Use it on another device'), others,
    h('button.danger', { onclick: () => sure('Sign out other devices?', 'Only this one will stay signed in. Do this if you lose your phone.', 'Sign them out', () => call('POST', '/api/me/signout', { others: true }).then(() => toast('Done.'))) }, 'Sign out other devices'),
    h('button.danger', { onclick: () => sure('Sign out here?', 'You’ll need a code to get back in. If this is your only device, use “Use it on another device” first or you’ll come back as a new person.', 'Sign out', async () => { await call('POST', '/api/me/signout', {}); forget(); joinScreen(); }) }, 'Sign out here'));
}

// ---------- other ways to add ----------

const Hears = window.SpeechRecognition || window.webkitSpeechRecognition;

/** The microphone gives way to Add as soon as there's something typed. */
function micOrAdd() {
  const mic = document.getElementById('mic');
  if (!mic) return;
  mic.hidden = !!typed.trim();
  document.getElementById('go').hidden = !typed.trim();
}

let ears = null;
function hear() {
  if (ears) return ears.stop();
  const input = document.querySelector('.add input');
  const mic = document.getElementById('mic');
  ears = new Hears();
  ears.lang = 'en-GB';
  ears.interimResults = true;
  mic.classList.add('on');
  input.placeholder = 'Listening…';
  ears.onresult = (e) => {
    const all = [...e.results];
    const done = all.every((r) => r.isFinal);
    const text = all.map((r) => r[0].transcript).join(' ').trim();
    input.value = done ? reader.spoken(text) : text;
    if (done) { typed = input.value; drawChips(); toast('Check it, then press Add.'); }
  };
  ears.onerror = (e) => { if (e.error !== 'aborted') toast({ 'not-allowed': 'Allow the microphone in your browser’s settings to use this.', 'no-speech': 'Didn’t catch that. Try again.' }[e.error] || 'Speech isn’t working here right now.'); };
  ears.onend = () => { ears = null; mic.classList.remove('on'); input.placeholder = 'Need owt?'; };
  try { ears.start(); } catch { ears.onend(); }
}

const choice = (name, text, i, go) => h('button.line', { type: 'button', onclick: go }, icon(i), h('span', null, name, h('small', null, text)));

function more() {
  sheet('More ways to add', h('div.rows', null,
    choice('Scan a barcode', 'Off the empty packet, before you bin it', 'scan', scan),
    choice('From a recipe or message', 'Paste a link or some text', 'book', paste),
    choice('Saved meals', 'Everything for a favourite in one go', 'pot', meals)));
}

/** Tick what to add. Anything already on the list starts unticked. */
function pickThings(title, things, asMeal) {
  const on = new Set(listNow().items.filter((i) => !i.gone && !i.done && !i.out).map((i) => keyOf(i.name)));
  const rows = things.map((t) => {
    const here = on.has(keyOf(t.name));
    return { t, box: h('input', { type: 'checkbox', checked: t.on !== false && !here, onchange: () => count() }), here };
  });
  const chosen = () => rows.filter((r) => r.box.checked).map((r) => r.t);
  const go = h('button.btn', { onclick: () => { const c = chosen(); d.close(); addThings(c.map(({ name, qty }) => ({ name, qty }))); toast(c.length === 1 ? 'Added 1 thing.' : `Added ${c.length} things.`); } });
  const count = () => { const n = chosen().length; go.textContent = n ? `Add ${n}` : 'Nothing ticked'; go.disabled = !n; };
  const d = sheet(title, h('div.rows.scroll', null, rows.map((r) => h('label.pickrow', null, r.box, h('span', null, r.t.name, r.here && h('small', null, ' (on the list)')), r.t.qty && h('small', null, r.t.qty)))), go,
    asMeal && h('button.btn.quiet', { onclick: () => editMeal({ name: title === 'What to add' ? '' : title, items: chosen() }) }, 'Save as a meal'));
  count();
}

function paste() {
  sheet('From a recipe or message', form([
    h('label', null, 'Paste a link or some text', h('textarea.in', { name: 'what', rows: 6, required: true, placeholder: 'https://… or a list of ingredients' })),
    h('button.btn', { type: 'submit' }, 'Find the ingredients'),
  ], async (f) => {
    const text = f.elements.what.value.trim();
    const link = /https?:\/\/\S+/.exec(text);
    let title = 'What to add';
    let things;
    // A link with a few words round it is somebody sharing a page
    if (link && text.replace(link[0], '').split(/\n/).filter((x) => x.trim()).length < 3) {
      const r = await call('POST', '/api/recipe', { url: link[0] });
      title = r.title || title;
      things = reader.recipe(r.lines);
    } else things = /\n/.test(text) ? reader.recipe(split(text)) : reader.message(text);
    if (!things.length) throw new Error('Couldn’t find anything to add in that.');
    pickThings(title, things, true);
  }));
}

function meals() {
  const l = listNow();
  const all = l.meals || [];
  const d = sheet('Saved meals', all.length ? h('div.rows.scroll', null, all.map((m) => h('div.row', null,
    h('button.tick', { onclick: () => pickThings(m.name, m.items) }, h('span.what', null, h('b', null, m.name), h('small', null, m.items.map((i) => i.name).join(', ')))),
    iconButton('edit', `Edit ${m.name}`, () => editMeal(m)))))
    : h('p', null, 'Save the things for a meal once, then add them all with a tap. Everyone on this list can use them.'),
  h('button.btn', { onclick: () => editMeal() }, 'New meal'));
  return d;
}

function editMeal(m) {
  const l = listNow();
  const err = h('p.err', { role: 'alert' });
  const d = sheet(m?.id ? 'Edit meal' : 'New meal', form([
    field('Name', 'title', m?.name, { required: true, maxLength: 60, placeholder: 'Spag bol' }),
    h('label', null, 'What it needs, one on each line', h('textarea.in', { name: 'items', rows: 8, required: true, placeholder: '500g mince\n2 tins of tomatoes\nSpaghetti', value: (m?.items || []).map((i) => (i.qty ? `${i.name}, ${i.qty}` : i.name)).join('\n') })),
    h('button.btn', { type: 'submit' }, 'Save'),
  ], async (f) => {
    const items = f.elements.items.value.split('\n').filter((x) => x.trim()).map((x) => reader.mealLine(x));
    take((await call('POST', `/api/lists/${l.id}/meals`, { id: m?.id, name: f.elements.title.value, items })).state);
    d.close(); meals();
  }), err, m?.id && h('button.danger', { onclick: async () => { try { take(await call('DELETE', `/api/lists/${l.id}/meals/${m.id}`)); d.close(); meals(); } catch (e) { err.textContent = e.message; } } }, 'Delete meal'));
}

function script(src) {
  return new Promise((ok, no) => { const s = h('script', { src, onload: ok, onerror: () => no(new Error('The scanner didn’t load. Check your connection.')) }); document.head.append(s); });
}

/** Something that looks at a video and gives the barcode in it, if there is one. */
async function reading() {
  if ('BarcodeDetector' in window && (await BarcodeDetector.getSupportedFormats()).includes('ean_13')) {
    const eye = new BarcodeDetector({ formats: ['ean_13', 'ean_8', 'upc_a', 'upc_e'] });
    return async (video) => (await eye.detect(video).catch(() => []))[0]?.rawValue;
  }
  // iPhones and Firefox don't have one built in, so this fetches one
  if (!window.ZXing) await script('/zxing.js');
  const F = ZXing.BarcodeFormat;
  const eye = new ZXing.MultiFormatReader();
  eye.setHints(new Map([[ZXing.DecodeHintType.POSSIBLE_FORMATS, [F.EAN_13, F.EAN_8, F.UPC_A, F.UPC_E]], [ZXing.DecodeHintType.TRY_HARDER, true]]));
  const c = document.createElement('canvas');
  const g = c.getContext('2d', { willReadFrequently: true });
  return async (video) => {
    c.width = video.videoWidth; c.height = video.videoHeight;
    g.drawImage(video, 0, 0);
    const p = g.getImageData(0, 0, c.width, c.height).data;
    const grey = new Uint8ClampedArray(c.width * c.height);
    for (let i = 0; i < grey.length; i++) grey[i] = (p[i * 4] + 2 * p[i * 4 + 1] + p[i * 4 + 2]) >> 2;
    try { return eye.decode(new ZXing.BinaryBitmap(new ZXing.HybridBinarizer(new ZXing.RGBLuminanceSource(grey, c.width, c.height)))).getText(); } catch { return ''; }
  };
}

function scan() {
  const video = h('video', { playsInline: true, muted: true, autoplay: true });
  const say = h('p', { role: 'status' }, 'Hold the barcode across the yellow line.');
  const d = sheet('Scan a barcode', h('div.cam', null, video), say, h('button.btn.quiet', { onclick: () => { d.close(); found(''); } }, 'Type it instead'));
  let stop = false;
  let stream;
  const end = () => { stop = true; stream?.getTracks().forEach((t) => t.stop()); };
  d.addEventListener('close', end);
  const got = (code) => { if (stop || !/^\d{8,14}$/.test(code)) return; end(); navigator.vibrate?.(60); d.close(); found(code); };
  (async () => {
    if (!navigator.mediaDevices?.getUserMedia) throw new Error('The camera only works over https. Open Need Owt? at its https address.');
    stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment', width: { ideal: 1280 } } });
    if (stop) return end();
    video.srcObject = stream;
    const read = await reading();
    while (!stop) {
      if (video.readyState >= 2) { const code = await read(video); if (code) got(code); }
      await new Promise((ok) => setTimeout(ok, 120));
    }
  })().catch((e) => { say.textContent = e.name === 'NotAllowedError' ? 'Allow the camera in your browser’s settings to scan.' : e.name === 'NotFoundError' ? 'There’s no camera here. Type it instead.' : e.message; });
}

async function found(code) {
  let name = '';
  let note = code ? 'That one’s new. Tell me what it is and I’ll know next time.' : '';
  if (code) { try { name = (await call('GET', `/api/barcode/${code}`)).name; if (name) note = 'Change the name if you like. It’ll be remembered for next time.'; } catch (e) { note = e.message; } }
  let again = false;
  const d = sheet('What is it?', form([
    note && h('p', null, note), field('Name', 'what', name, { required: true, maxLength: 120 }),
    h('div.pair', null, h('button.btn', { type: 'submit', onclick: () => { again = false; } }, 'Add'), code && h('button.btn.quiet', { type: 'submit', onclick: () => { again = true; } }, 'Add and scan another')),
  ].filter(Boolean), async (f) => {
    const typedName = f.elements.what.value.trim();
    if (code && typedName !== name) call('POST', '/api/barcode', { code, name: typedName }).catch(() => {});
    d.close();
    addThings([{ name: typedName, qty: '' }]);
    if (again) scan();
  }));
}

/** The join link, drawn as a square to scan. */
function square(rows) {
  const n = rows.length;
  const ns = 'http://www.w3.org/2000/svg';
  const s = document.createElementNS(ns, 'svg');
  s.setAttribute('viewBox', `0 0 ${n} ${n}`); s.setAttribute('role', 'img'); s.setAttribute('aria-label', 'QR code with the join link'); s.setAttribute('shape-rendering', 'crispEdges');
  const p = document.createElementNS(ns, 'path');
  p.setAttribute('d', rows.map((r, y) => [...r].map((c, x) => (c === '1' ? `M${x} ${y}h1v1h-1z` : '')).join('')).join(''));
  s.append(p);
  return h('div.qr', null, s);
}

// ---------- at the shop ----------

/** What to know about this list as a whole: brands, sizes, what not to get. */
function editNotes(l) {
  const was = l.notes || '';
  const d = sheet('Notes', form([
    h('p', null, l.members.length > 1 ? 'Everyone on this list can see and change these.' : 'These stay with this list.'),
    h('textarea.in', { name: 'notes', rows: 8, value: was, maxLength: 4000, 'aria-label': 'Notes', placeholder: 'Any brown bread is fine\nNot the own-brand beans\nNo nuts, Sam’s coming' }),
    h('button.btn', { type: 'submit' }, 'Save'),
  ], (f) => {
    const notes = f.elements.notes.value.trim();
    d.close();
    if (notes !== was) change({ t: 'notes', id: 'notes', list: l.id, was, notes });
  }));
}

const bannerAnd = (l, ...kids) => h('div', null, h('div.banner', null, ...kids), l.notes && h('div.shopbar', null, notesButton(l)));

/** Goes to the notes, or starts some. */
const notesButton = (l) => h('button.btn.quiet.small', { onclick: () => {
  const at = document.getElementById('notes');
  if (at) at.scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth', block: 'center' }); else editNotes(l);
} }, icon('note'), l.notes ? 'Notes' : 'Add notes');

function shopBar(l, shop) {
  const at = atShop(l);
  const quiet = async (go) => { try { take(await go()); } catch (e) { toast(e.message); } };
  if (at && at.by === state.me.id) return bannerAnd(l, h('span', null, `You’re at ${at.shop || 'the shop'}`, h('small', null, l.members.length > 1 ? 'Everyone knows. New things show up here.' : shop ? `Aisles are in ${shop.name} order.` : '')),
    h('button', { onclick: () => quiet(() => call('POST', `/api/lists/${l.id}/shopping`, { on: false })) }, 'Finished'));
  if (at) return bannerAnd(l, h('span', null, `${l.members.find((p) => p.id === at.by)?.name || 'Someone'} is at ${at.shop || 'the shop'}`, h('small', null, 'Need owt? Add it now.')));
  return h('div.shopbar', null, notesButton(l), h('button.btn.quiet.small', { onclick: goShopping }, icon('shop'), shop ? `I’m at the shop (${shop.name})` : 'I’m at the shop'));
}

function goShopping() {
  const l = listNow();
  const err = h('p.err', { role: 'alert' });
  const go = async (s) => {
    shopFor = { ...shopFor, [l.id]: s?.id };
    keep.set('shops', shopFor);
    draw();
    try { take(await call('POST', `/api/lists/${l.id}/shopping`, { on: true, shop: s?.name || '' })); d.close(); } catch (e) { err.textContent = e instanceof Offline ? 'No connection, so the others won’t hear. The aisles are in order though.' : e.message; }
  };
  const d = sheet('Which shop?', h('p', null, l.members.length > 1 ? 'Everyone else on the list gets told, so they can add last-minute things.' : 'Your list goes in the order you walk round.'),
    h('div.rows', null, (l.shops || []).map((s) => h('div.row', null, h('button.tick', { onclick: () => go(s) }, icon('shop'), h('span.what', null, h('b', null, s.name))), iconButton('edit', `Edit ${s.name}`, () => editShop(s)))),
      h('div.row', null, h('button.tick', { onclick: () => go(null) }, icon('shop'), h('span.what', null, h('b', null, l.shops?.length ? 'Somewhere else' : 'Any shop'), h('small', null, 'Usual aisle order'))))),
    err, h('button.btn.quiet', { onclick: () => editShop() }, 'Add a shop'));
}

/** Tap the aisles in the order you reach them. */
function editShop(s) {
  const l = listNow();
  let order = [...(s?.aisles || [])];
  const box = h('div.rows.scroll');
  const fill = () => box.replaceChildren(...aisles.all.map((a) => {
    const n = order.indexOf(a.id);
    return h('button.line', { type: 'button', 'aria-pressed': String(n >= 0), onclick: () => { order = n >= 0 ? order.filter((x) => x !== a.id) : [...order, a.id]; fill(); } },
      h(`b.num${n < 0 ? '.no' : ''}`, null, n < 0 ? '' : String(n + 1)), h('span', null, a.name));
  }));
  fill();
  const err = h('p.err', { role: 'alert' });
  const d = sheet(s ? 'Edit shop' : 'Add a shop', form([
    field('Name', 'title', s?.name, { required: true, maxLength: 40, placeholder: 'Aldi' }),
    h('p', null, 'Tap the aisles in the order you walk past them. Tap again to take one out.'), box,
    h('button.btn', { type: 'submit' }, 'Save'),
  ], async (f) => { take((await call('POST', `/api/lists/${l.id}/shops`, { id: s?.id, name: f.elements.title.value, aisles: order })).state); d.close(); goShopping(); }),
  err, s && h('button.danger', { onclick: async () => { try { take(await call('DELETE', `/api/lists/${l.id}/shops/${s.id}`)); d.close(); goShopping(); } catch (e) { err.textContent = e.message; } } }, 'Delete shop'));
}

// ---------- alerts ----------

async function alertRow(box) {
  const say = (t) => box.replaceChildren(h('p', null, t));
  const iPhone = /iPhone|iPad/.test(navigator.userAgent);
  if (!('serviceWorker' in navigator) || !('PushManager' in window) || !('Notification' in window)) {
    return say(iPhone ? 'For alerts on an iPhone: Share, then Add to Home Screen, and open Need Owt? from there.' : window.isSecureContext ? 'This browser can’t do alerts.' : 'Alerts need the https address.');
  }
  const err = h('p.err', { role: 'alert' });
  const box2 = h('input', { type: 'checkbox', disabled: true, onchange: () => flip() });
  box.replaceChildren(h('label.switch', null, 'Alerts when someone adds something', box2), err);
  let key;
  try {
    const r = await call('GET', '/api/push');
    key = r.key;
    box2.checked = r.on && Notification.permission === 'granted';
    box2.disabled = false;
  } catch (e) { err.textContent = e.message; }
  async function flip() {
    err.textContent = '';
    box2.disabled = true;
    try {
      if (!box2.checked) await call('POST', '/api/push', { off: true });
      else {
        if (await Notification.requestPermission() !== 'granted') throw new Error('Allow notifications for this site in your browser’s settings first.');
        const reg = await navigator.serviceWorker.ready;
        await (await reg.pushManager.getSubscription())?.unsubscribe();
        const sub = await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: key });
        await call('POST', '/api/push', sub.toJSON());
      }
    } catch (e) { box2.checked = !box2.checked; err.textContent = e.name === 'AbortError' ? 'The browser’s alert service isn’t available here.' : e.message; }
    box2.disabled = false;
  }
}

// ---------- joining ----------

function joinScreen() {
  const code = decodeURIComponent(location.hash.slice(1));
  let card;
  const go = form([
    h('p', { hidden: true, id: 'who' }),
    field('Code', 'code', code, { required: true, placeholder: 'ABCD-EFGH', autocapitalize: 'characters', oninput: (e) => look(e.target.value) }),
    field('Your name', 'me', '', { maxLength: 30, placeholder: 'So people know who added what', autocomplete: 'given-name' }),
    h('button.btn', { type: 'submit' }, 'Join'),
  ], async (f) => { await joinWith(f.elements.code.value, f.elements.me.value); history.replaceState(null, '', '/'); });
  const android = /Android/.test(navigator.userAgent);
  $app.replaceChildren(h('div.join', null, h('img', { src: '/icon.svg', alt: '' }), h('h1.brand', null, 'Need Owt?'),
    card = h('div.sheet', null, go,
      android && code && h('a.btn.quiet', { href: `needowt://join?server=${encodeURIComponent(location.origin)}&code=${encodeURIComponent(code)}` }, 'Open in the app'),
      android && h('a.btn.quiet', { href: APK }, 'Get the Android app'),
      !code && h('p', null, 'Got no code? Ask someone on the list for an invite. If this is your server, the setup code is in its log.'))));
  const who = card.querySelector('#who');
  let turn = 0;
  async function look(c) {
    const mine = ++turn;
    who.hidden = true;
    go.elements.me.parentElement.hidden = false;
    if (c.replace(/[^a-z0-9]/gi, '').length !== 8) return;
    try {
      const p = await call('POST', '/api/peek', { code: c });
      if (mine !== turn) return;
      who.textContent = p.kind === 'invite' ? `${p.by} has invited you to “${p.list}”.` : p.kind === 'link' ? `Hello again, ${p.by}. This adds your new device.` : 'That’s the setup code. Welcome in.';
      who.hidden = false;
      go.elements.me.parentElement.hidden = p.kind === 'link';
    } catch { /* it'll say so when you press Join */ }
  }
  if (code) look(code);
}

async function start() {
  const [a, w] = await Promise.all(['/aisles.json', '/words.json'].map(async (f) => (await fetch(f)).json()));
  aisles = new Aisles(a);
  reader = new Reader(w, aisles);
  if ('serviceWorker' in navigator) navigator.serviceWorker.register('/sw.js').catch(() => {});
  const code = location.pathname === '/join' ? decodeURIComponent(location.hash.slice(1)) : '';
  const wanted = new URLSearchParams(location.search).get('list');
  if (wanted) { current = wanted; keep.set('list', wanted); history.replaceState(null, '', '/'); }
  navigator.serviceWorker?.addEventListener('message', (e) => { if (e.data?.list && state) { choose(e.data.list); draw(); } });
  if (!token) return joinScreen();
  if (base) refresh();
  listen();
  try {
    await pull();
    if (code) { history.replaceState(null, '', '/'); const r = await joinWith(code); if (r.list) toast(`You’ve joined ${listNow().name}.`); }
  } catch (e) { if (!base && token) { $app.replaceChildren(h('div.join', null, h('img', { src: '/icon.svg', alt: '' }), h('h1.brand', null, 'Need Owt?'), h('div.sheet', null, h('p', null, e.message), h('button.btn', { onclick: () => location.reload() }, 'Try again')))); } else toast(e.message); }
}
start();
