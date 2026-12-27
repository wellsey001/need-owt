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

const FRACTION = '\\d+(?:[.,/]\\d+)?(?:\\s*[½¼¾⅓⅔⅛]|\\s\\d/\\d)?|[½¼¾⅓⅔⅛]|half an?|half|an?(?=\\s)|one|two|three|four|five|six|seven|eight|nine|ten|twelve|a dozen|dozen';
const NUMBERS = { one: '1', two: '2', three: '3', four: '4', five: '5', six: '6', seven: '7', eight: '8', nine: '9', ten: '10', twelve: '12' };
const CUTS = '(?:finely|roughly|thinly|freshly|coarsely)?\\s*(?:chopped|sliced|diced|crushed|peeled|grated|minced|melted|beaten|softened|halved|quartered|deseeded|trimmed|drained|rinsed|ground)';

/** Reads recipes, messages and speech. [words] is shared/words.json. */
export class Reader {
  constructor(data, aisles) {
    this.aisles = aisles;
    this.basics = new Set(data.basics.map(keyOf));
    this.together = data.together.map((t) => words(t).filter((x) => x !== 'and'));
    this.heads = new Set(data.heads.map((h) => words(h)[0]));
    const all = `${data.units}|${data.small}`;
    this.small = new RegExp(`^(?:${data.small})$`, 'i');
    this.amount = new RegExp(`^(?:about |approx\\.? |around )?((?:${FRACTION})(?:\\s*(?:-|–|to)\\s*(?:${FRACTION}))?)(\\s*x\\s*\\d+(?:[.,]\\d+)?)?(?:\\s*(${all})\\b\\.?)?(?:\\s+(${data.units})\\b)?\\s+(?:of\\s+)?(?:(?:heaped|level|large|medium|small|big|generous|good|ripe)(?:[- ]sized)?\\s+)*(\\S.*)$`, 'i');
    this.loose = new RegExp(`^(?:(?:a|an|some|the)\\s+)?(?:(?:good|large|small|generous|big)\\s+)?(?:(${data.small})\\s+(?:of\\s+)?)(\\S.*)$`, 'i');
  }

  /** "2 x 400g tins chopped tomatoes, drained" is Chopped tomatoes, 2 x 400g tins. Spoonfuls are left out: you buy a jar. */
  thing(line) {
    let s = line.replace(/\s+/g, ' ').replace(/^\s*[-•*▢☐✓]\s*/, '').replace(/\s*\([^)]*\)/g, '').replace(/(\d),(?=\d)/g, '$1.').split(/[,;]| [–—-] /)[0].trim();
    let qty = '';
    let m = this.amount.exec(s);
    if (m) {
      const n = m[1].toLowerCase().replace(/^half an?$/, 'half').replace(/^a dozen$/, 'dozen');
      const num = NUMBERS[n] || (/^an?$/.test(n) ? '1' : n);
      const unit = m[3] || '';
      if (!this.small.test(unit)) {
        const gap = unit && !/^(?:kg|g|ml|cl|l)$/i.test(unit) ? ' ' : '';
        qty = `${num}${m[2] || ''}${unit ? gap + unit : ''}${m[4] ? ` ${m[4]}` : ''}`.replace(/\s*x\s*/, ' x ');
        if (qty === '1' && /^an?$/.test(n)) qty = '';
      }
      s = m[5];
    } else if ((m = this.loose.exec(s))) s = m[2];
    s = s.replace(new RegExp(`^${CUTS.replace('chopped|', '')}\\s+`, 'i'), '').replace(/^(?:finely|roughly) chopped\s+/i, '').replace(/^(?:some|the|more|fresh)\s+/i, '')
      .replace(/\s+(?:to taste|to serve|to garnish|to decorate|for (?:serving|frying|dusting|greasing|brushing|garnish)|plus .*|if (?:you|needed|liked).*|optional|or .*)$/i, '').replace(new RegExp(`\\s+${CUTS}$`, 'i'), '').replace(/[.!?:]+$/, '');
    return { name: tidy(s).slice(0, 120), qty: qty.trim().slice(0, 40) };
  }

  /** A line of a saved meal, as it's shown for editing ("Mince, 500g") and read back. */
  mealLine(text) {
    const m = /^(.*\S),\s*((?:\d|[½¼¾⅓⅔⅛]|half|dozen).*)$/i.exec(text.trim());
    return m ? { name: tidy(m[1]), qty: m[2] } : this.thing(text);
  }

  /** Ingredients from a recipe. Water and salt start unticked, because you'll have them. */
  recipe(lines) {
    return this.tidyUp(lines.map((l) => this.thing(l))).map((t) => ({ ...t, on: !this.basics.has(keyOf(t.name)) }));
  }

  /** Splits at "and", except in things like salt and vinegar crisps. */
  ands(s) {
    const t = s.trim().split(/\s+/);
    const w = t.map((x) => words(x).join(' '));
    const out = [[]];
    t.forEach((x, i) => {
      const joins = /^(?:and|&|then|also|plus)$/i.test(x);
      const kept = joins && i && this.together.some(([a, ...b]) => w[i - 1] === a && b.every((y, n) => w[i + 1 + n] === y));
      if (joins && !kept) out.push([]); else out[out.length - 1].push(x);
    });
    return out.map((x) => x.join(' ')).filter(Boolean);
  }

  /** What a message or a pasted note is asking for. Things it recognises start ticked. */
  message(text) {
    const lines = split(text.replace(/https?:\/\/\S+/g, ' ')).filter((l) => l.length <= 140);
    const out = lines.flatMap((l) => this.ands(l)).map((l) => l
      .replace(/^(?:(?:hi|hiya|hey|hello|please|pls|also|oh|and|love|mum|dad)[ ,!]+)*/i, '')
      .replace(/^(?:(?:can|could|will|would) (?:you|u|ya)|(?:do you|don't forget|remember)(?: to)?|we(?:'re| are)? (?:out of|need|low on)|we've run out of|run out of|i(?:'ll)? need|need|get|grab|buy|pick up|bring)\s+/i, '')
      .replace(/^(?:please |pls )?(?:get|grab|buy|pick up|bring|need)(?: me| us)?\s+/i, '')
      .replace(/\s+(?:please|pls|thanks|thank you|ta|cheers|from the shops?|x+)[\s.!?x]*$/i, ''));
    return this.tidyUp(out.map((l) => this.thing(l))).map((t) => ({ ...t, on: this.aisles.guess(t.name) !== 'other' && t.name.split(' ').length <= 5 }));
  }

  tidyUp(things) {
    const seen = new Set();
    return things.filter((t) => { const k = keyOf(t.name); if (!/[a-z]/i.test(t.name) || t.name.length < 2 || seen.has(k)) return false; seen.add(k); return true; }).slice(0, 80);
  }

  /** Speech comes without commas: "milk eggs and two loaves" becomes "milk, eggs, 2 loaves". */
  spoken(text) {
    const out = [];
    for (const chunk of text.split(',').flatMap((c) => this.ands(c))) {
      const raw = chunk.split(/\s+/).map((w) => NUMBERS[w.toLowerCase()] || w);
      const w = raw.map((x) => words(x).join(' '));
      let now = [];
      let has = false;
      for (let i = 0; i < raw.length;) {
        let n = Math.min(raw.length - i, this.aisles.longest);
        while (n > 0 && !this.aisles.map.has(w.slice(i, i + n).join(' '))) n--;
        const number = /^\d/.test(raw[i]);
        const joined = /^(?:and|&)$/i.test(raw[i]) || /^(?:and|&)$/i.test(raw[i - 1] || '');
        if (has && !joined && (number || (n && !(n === 1 && this.heads.has(w[i]))))) { out.push(now.join(' ')); now = []; has = false; }
        now.push(...raw.slice(i, i + Math.max(1, n)));
        if (n) has = true;
        i += Math.max(1, n);
      }
      if (now.length) out.push(now.join(' '));
    }
    return out.join(', ');
  }
}

/** Aisles in the order they come in a shop. Any it doesn't mention keep their usual place at the end. */
export function inOrder(all, order) {
  if (!order?.length) return all;
  const first = order.map((id) => all.find((a) => a.id === id)).filter(Boolean);
  return [...first, ...all.filter((a) => !order.includes(a.id))];
}

/** Who's at the shop now. It lapses after two hours, in case they forget to say they've finished. */
export const atShop = (list, now = Date.now()) => (list.shopping && now - list.shopping.at < 2 * 3_600_000 ? list.shopping : null);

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

/**
 * A list's notes after an edit. [was] is what they said when the person started, [mine] is what they left, and
 * [now] is what they say by then. If someone else has changed them in between, both people's lines are kept.
 */
export function mergeNotes(now, was, mine) {
  if (now === was) return mine;
  const [n, w, m] = [now, was, mine].map((t) => t.split('\n'));
  const kept = m.filter((l) => !l.trim() || !w.includes(l) || n.includes(l));
  return [...kept, ...n.filter((l) => l.trim() && !w.includes(l) && !m.includes(l))].join('\n').trim();
}

/** Puts changes the server hasn't had yet on top of what it last sent. */
export function apply(state, ops) {
  if (!ops.length) return state;
  const lists = state.lists.map((l) => ({ ...l, items: l.items.map((i) => ({ ...i })) }));
  for (const op of ops) {
    const l = lists.find((x) => x.id === op.list);
    if (!l) continue;
    if (op.t === 'notes') { l.notes = mergeNotes(l.notes || '', op.was, op.notes); continue; }
    const it = l.items.find((i) => i.id === op.id);
    if (op.t === 'add') {
      if (!it) l.items.push({ id: op.id, name: op.name, qty: op.qty || '', note: op.note || '', aisle: op.aisle || 'other', done: false, gone: false, out: false, by: state.me.id, at: op.at });
    } else if (it) {
      for (const k of ['name', 'qty', 'note', 'aisle', 'done', 'gone', 'out']) if (k in op) it[k] = op[k];
      if ('done' in op) { it.doneBy = op.done ? state.me.id : null; it.doneAt = op.at; it.out = false; }
      if (op.again) { it.by = state.me.id; it.at = op.at; }
    }
  }
  return { ...state, lists };
}

/** What's still to get, grouped by aisle in shop order, and what's in the trolley (newest first). */
export function arrange(list, aisles, sorted, order) {
  const here = list.items.filter((i) => !i.gone);
  const open = here.filter((i) => !i.done && !i.out).sort((a, b) => a.at - b.at);
  const out = here.filter((i) => !i.done && i.out).sort((a, b) => a.at - b.at);
  const done = here.filter((i) => i.done).sort((a, b) => (b.doneAt || 0) - (a.doneAt || 0));
  const groups = !sorted ? (open.length ? [{ id: '', name: '', items: open }] : [])
    : inOrder(aisles.all, order).map((a) => ({ id: a.id, name: a.name, items: open.filter((i) => (aisles.has(i.aisle) ? i.aisle : 'other') === a.id) })).filter((g) => g.items.length);
  return { groups, open, done, out };
}

/** Things to offer: matches for what's being typed, or the regulars when nothing is. */
export function suggest(list, typed, max = 10) {
  const on = new Set(list.items.filter((i) => !i.gone && !i.done).map((i) => keyOf(i.name)));
  const free = list.history.filter((h) => !on.has(keyOf(h.name)));
  const q = typed.trim().toLowerCase();
  if (!q) return free.filter((h) => h.regular).slice(0, max);
  return free.filter((h) => h.name.toLowerCase().split(/\s+/).some((w) => w.startsWith(q)) || h.name.toLowerCase().startsWith(q)).slice(0, max);
}
