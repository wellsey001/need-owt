// Alerts for the web version, using the browser's own push service (Apple's, Google's or Mozilla's).
// The message is encrypted for the one browser it's going to (RFC 8291), so that service can't read it.
import crypto from 'node:crypto';
import { getMeta, q, setMeta } from './db.js';
import { fetchPublic } from './net.js';

let pair = getMeta('push') && JSON.parse(getMeta('push'));
if (!pair) {
  const k = crypto.generateKeyPairSync('ec', { namedCurve: 'P-256' }).privateKey.export({ format: 'jwk' });
  pair = { d: k.d, x: k.x, y: k.y };
  setMeta('push', JSON.stringify(pair));
}
const b = (s) => Buffer.from(s, 'base64url');
const signer = crypto.createPrivateKey({ key: { kty: 'EC', crv: 'P-256', ...pair }, format: 'jwk' });
/** What a browser needs to know to accept alerts from this server, and nobody else. */
export const publicKey = Buffer.concat([Buffer.from([4]), b(pair.x), b(pair.y)]).toString('base64url');

const mac = (key, ...d) => { const h = crypto.createHmac('sha256', key); d.forEach((x) => h.update(x)); return h.digest(); };

export function seal(text, p256dh, auth, ) {
  const salt = crypto.randomBytes(16);
  const mine = crypto.createECDH('prime256v1');
  mine.generateKeys();
  const theirs = b(p256dh);
  const pub = mine.getPublicKey();
  const ikm = mac(mac(b(auth), mine.computeSecret(theirs)), Buffer.from('WebPush: info\0'), theirs, pub, Buffer.from([1]));
  const prk = mac(salt, ikm);
  const key = mac(prk, Buffer.from('Content-Encoding: aes128gcm\0\x01')).subarray(0, 16);
  const nonce = mac(prk, Buffer.from('Content-Encoding: nonce\0\x01')).subarray(0, 12);
  const c = crypto.createCipheriv('aes-128-gcm', key, nonce);
  const body = Buffer.concat([c.update(Buffer.concat([Buffer.from(text), Buffer.from([2])])), c.final(), c.getAuthTag()]);
  return Buffer.concat([salt, Buffer.from([0, 0, 16, 0, pub.length]), pub, body]);
}

function pass(endpoint) {
  const part = (o) => Buffer.from(JSON.stringify(o)).toString('base64url');
  const s = `${part({ typ: 'JWT', alg: 'ES256' })}.${part({ aud: new URL(endpoint).origin, exp: Math.floor(Date.now() / 1000) + 12 * 3600, sub: 'https://github.com/wellsey001/need-owt' })}`;
  return `${s}.${crypto.sign('sha256', Buffer.from(s), { key: signer, dsaEncoding: 'ieee-p1363' }).toString('base64url')}`;
}

export function subscribe(token, person, body) {
  const { endpoint, keys } = body;
  let ok = typeof endpoint === 'string' && endpoint.length < 1000 && typeof keys?.p256dh === 'string' && typeof keys?.auth === 'string';
  try {
    ok = ok && (new URL(endpoint).protocol === 'https:' || process.env.TEST_ALLOW_PRIVATE === 'yes');
    if (ok) seal('test', keys.p256dh, keys.auth);
  } catch { ok = false; }
  if (!ok) throw Object.assign(new Error("This browser's alerts can't be used."), { status: 400 });
  q('DELETE FROM pushes WHERE token = ? OR endpoint = ?').run(token, endpoint);
  q('INSERT INTO pushes VALUES (?, ?, ?, ?, ?)').run(endpoint, token, person, keys.p256dh, keys.auth);
}
export const unsubscribe = (token) => q('DELETE FROM pushes WHERE token = ?').run(token);
export const subscribed = (token) => !!q('SELECT 1 FROM pushes WHERE token = ?').get(token);

/** Sends to every browser the person has alerts on in, apart from any [open] right now. */
export async function push(person, message, open = () => false) {
  await Promise.all(q('SELECT * FROM pushes WHERE person = ?').all(person).filter((p) => !open(p.token)).map(async (p) => {
    try {
      const r = await fetchPublic(p.endpoint, {
        method: 'POST', body: seal(JSON.stringify(message), p.p256dh, p.auth), max: 64 * 1024,
        headers: { authorization: `vapid t=${pass(p.endpoint)}, k=${publicKey}`, 'content-encoding': 'aes128gcm', 'content-type': 'application/octet-stream', ttl: '7200', urgency: 'high' },
      });
      // The browser has been uninstalled, or alerts turned off there
      if (r.status === 404 || r.status === 410) q('DELETE FROM pushes WHERE endpoint = ?').run(p.endpoint);
      else if (r.status >= 400) console.error(`[push] ${new URL(p.endpoint).host} said ${r.status}`);
    } catch (e) { console.error(`[push] ${e.message}`); }
  }));
}
