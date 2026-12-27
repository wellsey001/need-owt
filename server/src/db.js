import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { config } from './config.js';

fs.mkdirSync(config.dataDir, { recursive: true });
export const db = new DatabaseSync(path.join(config.dataDir, 'needowt.db'));
db.exec(`
PRAGMA journal_mode = WAL;
PRAGMA foreign_keys = ON;
PRAGMA busy_timeout = 5000;
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS people (id TEXT PRIMARY KEY, name TEXT NOT NULL, colour INTEGER NOT NULL, created INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS devices (
  token TEXT PRIMARY KEY, person TEXT NOT NULL REFERENCES people(id) ON DELETE CASCADE,
  name TEXT NOT NULL, created INTEGER NOT NULL, seen INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS lists (id TEXT PRIMARY KEY, name TEXT NOT NULL, owner TEXT NOT NULL REFERENCES people(id), created INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS members (
  list TEXT NOT NULL REFERENCES lists(id) ON DELETE CASCADE, person TEXT NOT NULL REFERENCES people(id) ON DELETE CASCADE,
  joined INTEGER NOT NULL, PRIMARY KEY (list, person));
CREATE TABLE IF NOT EXISTS items (
  id TEXT PRIMARY KEY, list TEXT NOT NULL REFERENCES lists(id) ON DELETE CASCADE,
  name TEXT NOT NULL, qty TEXT NOT NULL, note TEXT NOT NULL, aisle TEXT NOT NULL,
  done INTEGER NOT NULL DEFAULT 0, done_by TEXT, done_at INTEGER, gone INTEGER NOT NULL DEFAULT 0,
  by TEXT NOT NULL, at INTEGER NOT NULL, stamps TEXT NOT NULL DEFAULT '{}', changed INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS items_list ON items(list);
CREATE TABLE IF NOT EXISTS buys (
  n INTEGER PRIMARY KEY, list TEXT NOT NULL REFERENCES lists(id) ON DELETE CASCADE,
  item TEXT NOT NULL, key TEXT NOT NULL, name TEXT NOT NULL, aisle TEXT NOT NULL, at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS buys_list ON buys(list, key);
CREATE TABLE IF NOT EXISTS learned (
  list TEXT NOT NULL REFERENCES lists(id) ON DELETE CASCADE, key TEXT NOT NULL, aisle TEXT NOT NULL, PRIMARY KEY (list, key));
CREATE TABLE IF NOT EXISTS codes (
  code TEXT PRIMARY KEY, kind TEXT NOT NULL, list TEXT REFERENCES lists(id) ON DELETE CASCADE,
  person TEXT NOT NULL REFERENCES people(id) ON DELETE CASCADE, expires INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS shops (
  id TEXT PRIMARY KEY, list TEXT NOT NULL REFERENCES lists(id) ON DELETE CASCADE, name TEXT NOT NULL, aisles TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS meals (
  id TEXT PRIMARY KEY, list TEXT NOT NULL REFERENCES lists(id) ON DELETE CASCADE, name TEXT NOT NULL, items TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS products (code TEXT PRIMARY KEY, name TEXT NOT NULL, taught INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS pushes (
  endpoint TEXT PRIMARY KEY, token TEXT NOT NULL REFERENCES devices(token) ON DELETE CASCADE,
  person TEXT NOT NULL REFERENCES people(id) ON DELETE CASCADE, p256dh TEXT NOT NULL, auth TEXT NOT NULL);
`);

/** Adds what newer versions need to a database made by an older one. */
function column(table, name, type) {
  if (!db.prepare(`PRAGMA table_info(${table})`).all().some((c) => c.name === name)) db.exec(`ALTER TABLE ${table} ADD COLUMN ${name} ${type}`);
}
column('items', 'out', 'INTEGER NOT NULL DEFAULT 0');
column('lists', 'shop_by', 'TEXT');
column('lists', 'shop_at', 'INTEGER');
column('lists', 'shop_name', 'TEXT');
column('lists', 'notes', "TEXT NOT NULL DEFAULT ''");

const ready = new Map();
/** A prepared statement, kept for next time. */
export function q(sql) {
  let s = ready.get(sql);
  if (!s) ready.set(sql, (s = db.prepare(sql)));
  return s;
}

export function tx(fn) {
  db.exec('BEGIN IMMEDIATE');
  try {
    const r = fn();
    db.exec('COMMIT');
    return r;
  } catch (e) {
    db.exec('ROLLBACK');
    throw e;
  }
}

export const getMeta = (k) => q('SELECT value FROM meta WHERE key = ?').get(k)?.value;
export const setMeta = (k, v) => q('INSERT INTO meta VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value').run(k, String(v));

export const rev = () => Number(getMeta('rev') || 0);
export const bump = () => setMeta('rev', rev() + 1);

const DAY = 86_400_000;

/** Once a day: a copy of the database, and a clear-out of things removed over a month ago. */
export function nightly(now = Date.now()) {
  const today = new Date(now).toISOString().slice(0, 10);
  if (getMeta('nightly') === today) return;
  setMeta('nightly', today);
  q('DELETE FROM items WHERE gone = 1 AND changed < ?').run(now - 30 * DAY);
  q('DELETE FROM codes WHERE expires < ?').run(now);
  q('DELETE FROM buys WHERE at < ?').run(now - 730 * DAY);
  if (!config.keepBackups) return;
  const dir = path.join(config.dataDir, 'backups');
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, `needowt-${today}.db`);
  fs.rmSync(file, { force: true });
  db.exec(`VACUUM INTO '${file.replaceAll("'", "''")}'`);
  const old = fs.readdirSync(dir).filter((f) => /^needowt-[\d-]+\.db$/.test(f)).sort();
  for (const f of old.slice(0, -config.keepBackups)) fs.rmSync(path.join(dir, f), { force: true });
}
