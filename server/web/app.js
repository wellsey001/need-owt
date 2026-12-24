import { Aisles, apply, arrange, keyOf, parse, split, suggest } from './logic.js';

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
  toastTimer = setTimeout(() => { t.className = ''; }, action ? 6000 : 3000);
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
    oninput: () => { typed = input.value; drawChips(); },
    onpaste: (e) => {
      const t = e.clipboardData.getData('text');
      if (/\n/.test(t.trim())) { e.preventDefault(); add(t); }
    },
  });
  $app.replaceChildren(
    h('div.top', null, h('div.bar', { id: 'bar' }), h('div.awning')),
    h('main', { id: 'list' }),
    h('div.add', { id: 'add' }, h('div.chips', { id: 'chips' }),
      h('form', { onsubmit: (e) => { e.preventDefault(); if (add(input.value)) { input.value = typed = ''; drawChips(); } input.focus(); } }, input, h('button.btn', { type: 'submit' }, 'Add'))));
}

/** Adds one thing, or several split by commas. Something already on the list isn't added twice. */
function add(text) {
  const l = listNow();
  const ops = [];
  let last = '';
  for (const part of split(text).slice(0, 200)) {
    const { name, qty } = parse(part);
    const key = keyOf(name);
    const same = l.items.find((i) => !i.gone && keyOf(i.name) === key);
    if (ops.some((o) => o.key === key)) continue;
    if (same && !same.done && (!qty || qty === same.qty)) { last = `${same.name} is already on the list.`; continue; }
    if (same) ops.push({ t: 'set', id: same.id, key, qty, ...(same.done && { done: false, again: true }) });
    else {
      const past = l.history.find((x) => keyOf(x.name) === key);
      ops.push({ t: 'add', id: newId(), key, name, qty, aisle: l.learned[key] || (aisles.guess(part) !== 'other' ? aisles.guess(part) : past?.aisle || 'other') });
    }
    if (same && !same.done) last = `${same.name} changed to ${qty}.`;
  }
  if (ops.length) change(...ops.map(({ key, ...o }) => ({ ...o, list: l.id })));
  if (last) toast(last);
  return ops.length || last;
}

function drawChips() {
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
  return h(`div.row${i.done ? '.done' : ''}${fresh ? '.new' : ''}`, null,
    h('button.tick', { type: 'button', role: 'checkbox', 'aria-checked': String(i.done), 'data-id': i.id, onclick: () => change({ t: 'set', id: i.id, list: l.id, done: !i.done }) },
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
    bar.replaceChildren(h('div.pick', null, h('h1', null, 'Need Owt?')), iconButton('gear', 'Settings', settings));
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
  const a = arrange(l, aisles, sorted);
  const ids = new Set(a.open.map((i) => i.id));
  const fresh = (i) => known.list === l.id && !known.has(i.id);
  main.replaceChildren(
    ...a.groups.map((g) => h('section.aisle', null, g.name && h('h2.ticket', null, g.name), h('div.rows', null, g.items.map((i) => row(l, i, fresh(i)))))),
    ...(!a.open.length ? [h('div.empty', null, h('img', { src: '/icon.svg', alt: '' }), h('h2', null, a.done.length ? 'That’s the lot' : 'Need owt?'),
      h('p', null, a.done.length ? 'Everything’s in the trolley.' : 'Add things below. Try “2 pints of milk, eggs, bread” to add several at once.'))] : []),
    ...(a.done.length ? [h('div.trolley', null, h('h2', null, `In the trolley (${a.done.length})`), h('button.btn.quiet.small', { onclick: () => clearDone(l, a.done) }, 'Clear')), h('div.rows', null, a.done.map((i) => row(l, i)))] : []));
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
  }), h('button.danger', { onclick: () => {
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
      const { code } = await call('POST', `/api/lists/${l.id}/invite`);
      const link = `${location.origin}/join#${code}`;
      const msg = `Join my shopping list “${l.name}” on Need Owt?: ${link}`;
      spot.replaceChildren(h('div.code', null, code), h('p', null, 'Works for a week, for anyone you give it to.'),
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
  const d = sheet('Settings', form([field('Your name', 'me', state.me.name, { required: true, maxLength: 30 }), h('button.btn.quiet', { type: 'submit' }, 'Save name')], async (f) => { take(await call('PATCH', '/api/me', { name: f.elements.me.value })); toast('Saved.'); }),
    h('label.switch', null, 'Sort by aisle', h('input', { type: 'checkbox', checked: sorted, onchange: (e) => { sorted = e.target.checked; keep.set('sorted', sorted); draw(); } })),
    h('a.btn.quiet', { href: APK }, 'Get the Android app'),
    h('button.btn.quiet', { onclick: async () => {
      try {
        const { code } = await call('POST', '/api/me/link');
        others.replaceChildren(h('div.code', null, code), h('p', null, `Type this on the other device within ten minutes. The server address is ${location.origin}`));
      } catch (e) { others.replaceChildren(h('p.err', null, e.message)); }
    } }, 'Use it on another device'), others,
    h('button.danger', { onclick: () => sure('Sign out other devices?', 'Only this one will stay signed in. Do this if you lose your phone.', 'Sign them out', () => call('POST', '/api/me/signout', { others: true }).then(() => toast('Done.'))) }, 'Sign out other devices'),
    h('button.danger', { onclick: () => sure('Sign out here?', 'You’ll need a code to get back in. If this is your only device, use “Use it on another device” first or you’ll come back as a new person.', 'Sign out', async () => { await call('POST', '/api/me/signout', {}); forget(); joinScreen(); }) }, 'Sign out here'));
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
  $app.replaceChildren(h('div.join', null, h('img', { src: '/icon.svg', alt: '' }), h('h1', null, 'Need Owt?'),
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
  aisles = new Aisles(await (await fetch('/aisles.json')).json());
  if ('serviceWorker' in navigator) navigator.serviceWorker.register('/sw.js').catch(() => {});
  const code = location.pathname === '/join' ? decodeURIComponent(location.hash.slice(1)) : '';
  if (!token) return joinScreen();
  if (base) refresh();
  listen();
  try {
    await pull();
    if (code) { history.replaceState(null, '', '/'); const r = await joinWith(code); if (r.list) toast(`You’ve joined ${listNow().name}.`); }
  } catch (e) { if (!base && token) { $app.replaceChildren(h('div.join', null, h('img', { src: '/icon.svg', alt: '' }), h('h1', null, 'Need Owt?'), h('div.sheet', null, h('p', null, e.message), h('button.btn', { onclick: () => location.reload() }, 'Try again')))); } else toast(e.message); }
}
start();
