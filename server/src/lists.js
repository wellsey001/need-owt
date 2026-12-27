// Lists and what's on them.
import crypto from 'node:crypto';
import { bump, q, rev, tx } from './db.js';
import { atShop, keyOf, mergeNotes } from '../web/logic.js';

const DAY = 86_400_000;
export const fail = (status, message) => { throw Object.assign(new Error(message), { status }); };
export const newId = () => crypto.randomBytes(12).toString('base64url');
export const text = (v, max) => (typeof v === 'string' ? v.replace(/[\u0000-\u001f\u007f]+/g, ' ').trim().slice(0, max) : '');

/** Text that's allowed more than one line. */
const lines = (v) => (typeof v === 'string' ? v.replace(/\r\n?/g, '\n').replace(/[\u0000-\u0009\u000b-\u001f\u007f]+/g, ' ').slice(0, 4000).trim() : '');

export const isMember = (list, person) => !!q('SELECT 1 FROM members WHERE list = ? AND person = ?').get(list, person);
export const membersOf = (list) => q('SELECT person FROM members WHERE list = ?').all(list).map((r) => r.person);
export function need(list, person) {
  if (!isMember(list, person)) fail(404, "That list isn't there any more, or you're no longer on it.");
  return q('SELECT * FROM lists WHERE id = ?').get(list);
}

/** What's been bought before, the ones you're most likely to need first. */
function history(list, now) {
  const seen = new Map();
  for (const b of q('SELECT key, name, aisle, at FROM buys WHERE list = ? ORDER BY at').all(list)) {
    let h = seen.get(b.key);
    if (!h) seen.set(b.key, (h = { times: [] }));
    h.name = b.name;
    h.aisle = b.aisle;
    // Two ticks on the same day are one shop
    if (!h.times.length || b.at - h.times[h.times.length - 1] > DAY / 2) h.times.push(b.at);
  }
  return [...seen.values()].map((h) => {
    const n = h.times.length;
    const gaps = h.times.slice(1).map((t, i) => t - h.times[i]).sort((a, b) => a - b);
    const gap = gaps.length ? Math.max(DAY, gaps[gaps.length >> 1]) : 0;
    const wait = now - h.times[n - 1];
    // Regular: bought at least twice, and not given up on
    const regular = n >= 2 && wait < Math.max(gap * 5, 60 * DAY);
    const due = regular && wait >= gap * 0.7;
    return { name: h.name, aisle: h.aisle, regular, score: (due ? 1e6 : 0) + (regular ? 1e3 : 0) + n };
  }).sort((a, b) => b.score - a.score || a.name.localeCompare(b.name)).slice(0, 300)
    .map(({ name, aisle, regular }) => ({ name, aisle, regular }));
}

export function stateFor(person, now = Date.now()) {
  const me = q('SELECT id, name, colour FROM people WHERE id = ?').get(person);
  const lists = q('SELECT l.id, l.name, l.owner, l.shop_by, l.shop_at, l.shop_name, l.notes FROM lists l JOIN members m ON m.list = l.id WHERE m.person = ? ORDER BY m.joined, l.created').all(person);
  return {
    me, rev: rev(),
    lists: lists.map((l) => ({
      id: l.id, name: l.name, owner: l.owner, notes: l.notes,
      shopping: atShop({ shopping: l.shop_by && { by: l.shop_by, at: l.shop_at, shop: l.shop_name || '' } }, now),
      shops: q('SELECT id, name, aisles FROM shops WHERE list = ? ORDER BY name').all(l.id).map((s) => ({ ...s, aisles: JSON.parse(s.aisles) })),
      meals: q('SELECT id, name, items FROM meals WHERE list = ? ORDER BY name').all(l.id).map((m) => ({ ...m, items: JSON.parse(m.items) })),
      members: q('SELECT p.id, p.name, p.colour FROM members m JOIN people p ON p.id = m.person WHERE m.list = ? ORDER BY m.joined').all(l.id),
      items: q('SELECT * FROM items WHERE list = ? AND gone = 0 ORDER BY at').all(l.id).map((i) => ({
        id: i.id, name: i.name, qty: i.qty, note: i.note, aisle: i.aisle, done: !!i.done, doneBy: i.done_by, doneAt: i.done_at, gone: false, out: !!i.out, by: i.by, at: i.at,
      })),
      history: history(l.id, now),
      learned: Object.fromEntries(q('SELECT key, aisle FROM learned WHERE list = ?').all(l.id).map((r) => [r.key, r.aisle])),
    })),
  };
}

const FIELDS = { name: 120, qty: 40, note: 500, aisle: 20 };

/**
 * Applies changes made on a phone, some perhaps an hour ago in a shop with no signal.
 * Each part of an item (name, amount, ticked...) keeps the time it last changed, and the latest
 * change wins. Sending the same change twice does nothing, so a phone can safely retry.
 */
export function applyOps(person, ops, theirNow) {
  const now = Date.now();
  const skew = Number.isFinite(theirNow) ? now - theirNow : 0;
  const touched = new Set();
  const added = [];
  tx(() => {
    for (const op of ops) {
      if (!op || typeof op !== 'object') continue;
      const id = text(op.id, 40);
      const list = text(op.list, 40);
      if (!id || !isMember(list, person)) continue;
      const at = Math.round(Math.min(now, (Number.isFinite(op.at) ? op.at : now) + skew));
      if (op.t === 'notes') {
        const had = q('SELECT notes FROM lists WHERE id = ?').get(list).notes;
        const next = lines(mergeNotes(had, lines(op.was), lines(op.notes)));
        if (next === had) continue;
        q('UPDATE lists SET notes = ? WHERE id = ?').run(next, list);
        touched.add(list);
        continue;
      }
      const old = q('SELECT * FROM items WHERE id = ?').get(id);
      if (op.t === 'add') {
        const name = text(op.name, FIELDS.name);
        if (old || !name) continue;
        if (q('SELECT count(*) n FROM items WHERE list = ? AND gone = 0').get(list).n >= 1000) continue;
        q('INSERT INTO items (id, list, name, qty, note, aisle, by, at, changed) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)')
          .run(id, list, name, text(op.qty, FIELDS.qty), text(op.note, FIELDS.note), text(op.aisle, FIELDS.aisle) || 'other', person, at, now);
        touched.add(list);
        added.push({ list, id });
      } else if (op.t === 'set' && old && old.list === list) {
        set(old, op, person, at, now);
        touched.add(list);
        if (op.again) added.push({ list, id });
      }
    }
    if (touched.size) bump();
  });
  return { touched: [...touched], added };
}

function set(it, op, person, at, now) {
  const stamps = JSON.parse(it.stamps);
  const newer = (k) => { if (!(k in op) || at < (stamps[k] || 0)) return false; stamps[k] = at; return true; };
  for (const [k, max] of Object.entries(FIELDS)) {
    const v = text(op[k], max);
    if ((k === 'name' || k === 'aisle') && !v) continue;
    if (newer(k)) it[k] = v;
  }
  // Moving something to another aisle is remembered for next time
  if (op.learn && op.aisle && stamps.aisle === at) {
    q('INSERT INTO learned VALUES (?, ?, ?) ON CONFLICT(list, key) DO UPDATE SET aisle = excluded.aisle').run(it.list, keyOf(it.name), it.aisle);
  }
  if (newer('gone')) it.gone = op.gone ? 1 : 0;
  if (newer('done')) {
    const done = op.done ? 1 : 0;
    if (done && !it.done) {
      if (!q('SELECT 1 FROM buys WHERE item = ? AND at > ?').get(it.id, at - DAY / 2)) {
        q('INSERT INTO buys (list, item, key, name, aisle, at) VALUES (?, ?, ?, ?, ?, ?)').run(it.list, it.id, keyOf(it.name), it.name, it.aisle, at);
      }
    } else if (!done && it.done) {
      // Unticked soon after: a slip of the thumb, not something bought
      q('DELETE FROM buys WHERE item = ? AND at > ?').run(it.id, at - DAY / 2);
    }
    it.done = done;
    if (done) it.out = 0;
    it.done_by = done ? person : null;
    it.done_at = done ? at : null;
  }
  // Couldn't be got. It waits there until the next shop.
  if (newer('out')) it.out = op.out && !it.done ? 1 : 0;
  // Asked for again, after being bought or not found
  if (op.again && !it.done && at >= it.at) { it.by = person; it.at = at; }
  q('UPDATE items SET name=?, qty=?, note=?, aisle=?, done=?, done_by=?, done_at=?, gone=?, out=?, by=?, at=?, stamps=?, changed=? WHERE id=?')
    .run(it.name, it.qty, it.note, it.aisle, it.done, it.done_by, it.done_at, it.gone, it.out, it.by, it.at, JSON.stringify(stamps), now, it.id);
}

export function createList(person, name) {
  const n = text(name, 60) || fail(400, 'Give the list a name.');
  if (q('SELECT count(*) n FROM members WHERE person = ?').get(person).n >= 50) fail(400, "That's fifty lists already. Delete one first.");
  const id = newId();
  tx(() => {
    q('INSERT INTO lists (id, name, owner, created) VALUES (?, ?, ?, ?)').run(id, n, person, Date.now());
    q('INSERT INTO members VALUES (?, ?, ?)').run(id, person, Date.now());
    bump();
  });
  return id;
}

export function join(list, person) {
  q('INSERT OR IGNORE INTO members VALUES (?, ?, ?)').run(list, person, Date.now());
  bump();
}

/** Someone leaves or is removed. The list passes to whoever's been on it longest, or goes if nobody's left. */
export function leave(list, person) {
  tx(() => {
    q('DELETE FROM members WHERE list = ? AND person = ?').run(list, person);
    const next = q('SELECT person FROM members WHERE list = ? ORDER BY joined LIMIT 1').get(list);
    if (!next) q('DELETE FROM lists WHERE id = ?').run(list);
    else q('UPDATE lists SET owner = ? WHERE id = ? AND owner = ?').run(next.person, list, person);
    q('UPDATE lists SET shop_by = NULL WHERE id = ? AND shop_by = ?').run(list, person);
    // Their invites stop working too
    q('DELETE FROM codes WHERE list = ? AND person = ?').run(list, person);
    bump();
  });
}

/** A shop, with its aisles in the order you walk past them. */
export function saveShop(list, body) {
  const name = text(body.name, 40) || fail(400, 'Give the shop a name.');
  const aisles = JSON.stringify((Array.isArray(body.aisles) ? body.aisles : []).map((a) => text(a, 20)).filter(Boolean).slice(0, 40));
  return save('shops', list, body.id, name, 'aisles', aisles);
}

/** Things that go together, to add in one go. */
export function saveMeal(list, body) {
  const name = text(body.name, 60) || fail(400, 'Give the meal a name.');
  const items = (Array.isArray(body.items) ? body.items : []).slice(0, 80)
    .map((i) => ({ name: text(i?.name, FIELDS.name), qty: text(i?.qty, FIELDS.qty) })).filter((i) => i.name);
  if (!items.length) fail(400, 'Put in at least one thing.');
  return save('meals', list, body.id, name, 'items', JSON.stringify(items));
}

// [table] and [column] only ever come from the two functions above
function save(table, list, id, name, column, value) {
  const had = text(id, 40);
  if (had) {
    if (!q(`UPDATE ${table} SET name = ?, ${column} = ? WHERE id = ? AND list = ?`).run(name, value, had, list).changes) fail(404, "That isn't there any more.");
    bump();
    return had;
  }
  if (q(`SELECT count(*) n FROM ${table} WHERE list = ?`).get(list).n >= 200) fail(400, 'There are 200 already. Delete one first.');
  const made = newId();
  q(`INSERT INTO ${table} (id, list, name, ${column}) VALUES (?, ?, ?, ?)`).run(made, list, name, value);
  bump();
  return made;
}

export function shopping(list, person, on, shop) {
  tx(() => {
    if (on) {
      q('UPDATE lists SET shop_by = ?, shop_at = ?, shop_name = ? WHERE id = ?').run(person, Date.now(), text(shop, 40), list);
      // A new shop, so what the last one didn't have is worth looking for again
      q('UPDATE items SET out = 0, changed = ? WHERE list = ? AND out = 1').run(Date.now(), list);
    } else q('UPDATE lists SET shop_by = NULL WHERE id = ?').run(list);
    bump();
  });
}
