// The rules for names, quantities and aisles. The Android app has the same ones in Rules.kt,
// and both are tested against shared/cases.json, so a list looks the same everywhere.

/** One word, lower case, without accents or a plural ending. */
function stem(w) {
  if (w.length > 3) {
    if (w.endsWith('ies')) return w.slice(0, -3) + 'y';
    if (/(ch|sh|ss|x|o)es$/.test(w)) return w.slice(0, -2);
    if (w.endsWith('s') && !w.endsWith('ss')) return w.slice(0, -1);
  }
  return w;
}

export function words(s) {
  return s.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/['’]/g, '')
    .split(/[^a-z0-9]+/).filter(Boolean).map(stem);
}

/** Two names with the same key are the same thing: "Tomato" and "tomatoes". */
export const keyOf = (s) => words(s).join(' ') || s.trim().toLowerCase();

const UNITS = 'kg|g|ml|cl|l|lb|lbs|oz|litres?|liters?|pints?|packs?|packets?|tins?|cans?|bottles?|bags?|boxes|box|jars?|loaves|loaf|bunch|bunches|tubs?|rolls?';
const FRONT = new RegExp(`^(\\d+(?:[.,]\\d+)?|½|half(?: an?)?|(?:a )?dozen)(?:\\s*x(?=\\s)|(\\s*(?:${UNITS}))(?=\\s))?\\s+(?:of\\s+)?(\\S.*)$`, 'i');
const TIMES = /^(.*\S)\s+x\s*(\d+)$/i;
const BACK = new RegExp(`^(.*\\S)\\s+(\\d+(?:[.,]\\d+)?\\s*(?:${UNITS}))$`, 'i');

const tidy = (s) => { const t = s.trim(); return t.charAt(0).toUpperCase() + t.slice(1); };

/** "2 pints of milk" is Milk, 2 pints. */
export function parse(text) {
  const s = text.replace(/\s+/g, ' ').trim();
  let m;
  if (/^7 ?up$/i.test(s)) return { name: s, qty: '' };
  if ((m = TIMES.exec(s))) return { name: tidy(m[1]), qty: m[2] };
  if ((m = FRONT.exec(s))) return { name: tidy(m[3]), qty: (m[1].replace(/ an?$/i, '').replace(/^a /i, '') + (m[2] || '')).trim() };
  if ((m = BACK.exec(s))) return { name: tidy(m[1]), qty: m[2] };
  return { name: tidy(s), qty: '' };
}

/** Several things typed or pasted at once, split by commas or lines. A comma inside a number (1,5 kg) stays. */
export const split = (text) => text.replace(/(\d),(?=\d)/g, '$1\u0001').split(/[\n,]/).map((s) => s.replace(/\u0001/g, ',').replace(/^\s*[-•*]\s*/, '').trim()).filter(Boolean);

export class Aisles {
  constructor(data) {
    this.all = data;
    this.map = new Map();
    this.longest = 1;
    for (const a of data) for (const w of a.words) {
      const k = words(w);
      this.map.set(k.join(' '), a.id);
      this.longest = Math.max(this.longest, k.length);
    }
  }

  name(id) { return (this.all.find((a) => a.id === id) || this.all[this.all.length - 1]).name; }
  has(id) { return this.all.some((a) => a.id === id); }

  /** The longest name we know wins. When two are as long, the last one does: milk chocolate is chocolate. */
  guess(text) {
    const w = words(text);
    for (let n = Math.min(w.length, this.longest); n > 0; n--) {
      if (n === 1) {
        if (w[0] === 'frozen') return 'frozen';
        if (w.includes('tin') || w.includes('tinned') || w.includes('canned')) return 'cupboard';
      }
      for (let i = w.length - n; i >= 0; i--) {
        const id = this.map.get(w.slice(i, i + n).join(' '));
        if (id) return id;
      }
    }
    return 'other';
  }
}

/** Puts changes the server hasn't had yet on top of what it last sent. */
export function apply(state, ops) {
  if (!ops.length) return state;
  const lists = state.lists.map((l) => ({ ...l, items: l.items.map((i) => ({ ...i })) }));
  for (const op of ops) {
    const l = lists.find((x) => x.id === op.list);
    if (!l) continue;
    const it = l.items.find((i) => i.id === op.id);
    if (op.t === 'add') {
      if (!it) l.items.push({ id: op.id, name: op.name, qty: op.qty || '', note: op.note || '', aisle: op.aisle || 'other', done: false, gone: false, by: state.me.id, at: op.at });
    } else if (it) {
      for (const k of ['name', 'qty', 'note', 'aisle', 'done', 'gone']) if (k in op) it[k] = op[k];
      if ('done' in op) { it.doneBy = op.done ? state.me.id : null; it.doneAt = op.at; }
      if (op.again) { it.by = state.me.id; it.at = op.at; }
    }
  }
  return { ...state, lists };
}

/** What's still to get, grouped by aisle in shop order, and what's in the trolley (newest first). */
export function arrange(list, aisles, sorted) {
  const here = list.items.filter((i) => !i.gone);
  const open = here.filter((i) => !i.done).sort((a, b) => a.at - b.at);
  const done = here.filter((i) => i.done).sort((a, b) => (b.doneAt || 0) - (a.doneAt || 0));
  const groups = !sorted ? (open.length ? [{ id: '', name: '', items: open }] : [])
    : aisles.all.map((a) => ({ id: a.id, name: a.name, items: open.filter((i) => (aisles.has(i.aisle) ? i.aisle : 'other') === a.id) })).filter((g) => g.items.length);
  return { groups, open, done };
}

/** Things to offer: matches for what's being typed, or the regulars when nothing is. */
export function suggest(list, typed, max = 10) {
  const on = new Set(list.items.filter((i) => !i.gone && !i.done).map((i) => keyOf(i.name)));
  const free = list.history.filter((h) => !on.has(keyOf(h.name)));
  const q = typed.trim().toLowerCase();
  if (!q) return free.filter((h) => h.regular).slice(0, max);
  return free.filter((h) => h.name.toLowerCase().split(/\s+/).some((w) => w.startsWith(q)) || h.name.toLowerCase().startsWith(q)).slice(0, max);
}
