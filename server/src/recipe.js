// Finds the ingredients on a recipe page. Nearly every recipe site labels them for search engines.
const NAMED = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ', frac12: '½', frac14: '¼', frac34: '¾', frac13: '⅓', frac23: '⅔', deg: '°', eacute: 'é', egrave: 'è', ecirc: 'ê', agrave: 'à', acirc: 'â', ccedil: 'ç', icirc: 'î', ntilde: 'ñ', ouml: 'ö', uuml: 'ü', ndash: '–', mdash: '—', rsquo: '’', lsquo: '‘', times: 'x' };
const plain = (s) => String(s).replace(/<[^>]*>/g, ' ')
  .replace(/&(?:#x([\da-f]{1,6})|#(\d{1,7})|(\w{2,8}));/gi, (all, x, d, n) => {
    if (n) return NAMED[n] ?? all;
    const c = x ? parseInt(x, 16) : Number(d);
    return c > 31 && c < 0x110000 ? String.fromCodePoint(c) : ' ';
  }).replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim();

function find(o, depth = 0) {
  if (!o || typeof o !== 'object' || depth > 8) return null;
  if (Array.isArray(o)) { for (const x of o) { const r = find(x, depth + 1); if (r) return r; } return null; }
  const list = o.recipeIngredient || o.ingredients;
  if ([].concat(o['@type'] || []).some((t) => /(^|\/)Recipe$/.test(t)) && list) return { title: plain(o.name || ''), lines: [].concat(list).flatMap((l) => String(l).split('\n')).map(plain) };
  for (const v of Object.values(o)) { const r = find(v, depth + 1); if (r) return r; }
  return null;
}

export function readRecipe(html) {
  let got = null;
  for (const m of html.matchAll(/<script\b[^>]*application\/ld\+json[^>]*>([\s\S]*?)<\/script>/gi)) {
    // Some sites leave raw line breaks inside the text, which strict JSON doesn't allow
    try { got = find(JSON.parse(m[1].replace(/^\s*(?:<!--|\/\/<!\[CDATA\[)|(?:-->|\/\/\]\]>)\s*$/g, '').replace(/[\u0000-\u001f]+/g, ' '))); } catch { /* try the next one */ }
    if (got) break;
  }
  if (!got) {
    const lines = [...html.matchAll(/<(\w+)\b[^>]*\bitemprop=["']?(?:recipeIngredient|ingredients)\b[^>]*>([\s\S]{1,600}?)<\/\1>/gi)].map((m) => plain(m[2]));
    got = { title: '', lines };
  }
  got.lines = got.lines.filter(Boolean).slice(0, 80).map((l) => l.slice(0, 200));
  if (!got.lines.length) return null;
  if (!got.title) got.title = plain((/<title[^>]*>([\s\S]*?)<\/title>/i.exec(html) || [])[1] || '').split(/ [|–-] /)[0];
  got.title = got.title.slice(0, 60);
  return got;
}
