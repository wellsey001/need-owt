// Codes people type in: the server's own setup code, list invites, and codes for adding another device.
import crypto from 'node:crypto';
import { config } from './config.js';
import { getMeta, q, setMeta } from './db.js';

const LETTERS = '23456789ABCDEFGHJKMNPQRSTVWXYZ';
export const makeCode = () => Array.from({ length: 8 }, () => LETTERS[crypto.randomInt(LETTERS.length)]).join('');
export const cleanCode = (s) => String(s ?? '').toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 64);
export const showCode = (c) => (c.length === 8 ? `${c.slice(0, 4)}-${c.slice(4)}` : c);
export const hash = (s) => crypto.createHash('sha256').update(s).digest('hex');

let setup = cleanCode(config.setupCode);
if (setup && setup.length < 8) {
  console.warn('[setup] SETUP_CODE needs at least 8 letters or numbers, so it was ignored.');
  setup = '';
}
if (!setup) {
  setup = getMeta('setup') || makeCode();
  setMeta('setup', setup);
}
export const setupCode = setup;

// Wrong codes are counted for everyone together, so guessing can't be spread over many addresses.
// It only holds up new people joining: anyone already in isn't affected.
const LIMIT = 60;
const WINDOW = 10 * 60_000;
let wrong = [];

/** What a code is for, or null. Throws once too many wrong ones have been tried. */
export function lookUp(raw) {
  const now = Date.now();
  wrong = wrong.filter((t) => t > now - WINDOW);
  if (wrong.length >= LIMIT) throw Object.assign(new Error('Too many wrong codes. Try again in ten minutes.'), { status: 429 });
  const code = cleanCode(raw);
  if (code.length >= 8) {
    if (crypto.timingSafeEqual(Buffer.from(hash(code)), Buffer.from(hash(setup)))) return { kind: 'setup' };
    const row = q('SELECT * FROM codes WHERE code = ? AND expires > ?').get(hash(code), now);
    if (row) return row;
  }
  wrong.push(now);
  return null;
}

/** Only a hash is stored, so a copy of the database can't be used to join. */
export function issue(kind, person, list, ms) {
  const code = makeCode();
  const expires = Date.now() + ms;
  if (kind === 'link') q("DELETE FROM codes WHERE kind = 'link' AND person = ?").run(person);
  q('INSERT INTO codes VALUES (?, ?, ?, ?, ?)').run(hash(code), kind, list, person, expires);
  return { code: showCode(code), expires };
}
