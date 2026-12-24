// Fetching pages from the internet on someone's behalf. The server sits on a home network, so an address
// that leads back into that network (the router, Unraid itself) is refused, however it's dressed up.
import dns from 'node:dns';
import http from 'node:http';
import https from 'node:https';
import net from 'node:net';
import zlib from 'node:zlib';

const home = new net.BlockList();
for (const [a, n] of [['0.0.0.0', 8], ['10.0.0.0', 8], ['100.64.0.0', 10], ['127.0.0.0', 8], ['169.254.0.0', 16], ['172.16.0.0', 12], ['192.0.0.0', 24], ['192.168.0.0', 16], ['198.18.0.0', 15], ['224.0.0.0', 4], ['240.0.0.0', 4]]) home.addSubnet(a, n, 'ipv4');
// Only ordinary public IPv6 addresses are allowed, less the ranges that can carry an IPv4 address inside them
const world6 = new net.BlockList();
world6.addSubnet('2000::', 3, 'ipv6');
for (const [a, n] of [['2001::', 23], ['2001:db8::', 32], ['2002::', 16]]) home.addSubnet(a, n, 'ipv6');

export function isPublic(ip) {
  const v = net.isIP(ip);
  if (v === 4) return !home.check(ip, 'ipv4');
  return v === 6 && world6.check(ip, 'ipv6') && !home.check(ip, 'ipv6');
}
const allowed = (ip) => isPublic(ip) || process.env.TEST_ALLOW_PRIVATE === 'yes';
const refuse = () => Object.assign(new Error("That address can't be opened."), { status: 400 });

/** The check is on the address actually connected to, so a name can't look public and then turn out private. */
function lookup(host, opts, done) {
  dns.lookup(host, { all: true, verbatim: false }, (e, list) => {
    if (e) return done(e);
    const ok = list.filter((a) => allowed(a.address));
    if (!ok.length) return done(refuse());
    if (opts.all) done(null, ok); else done(null, ok[0].address, ok[0].family);
  });
}

export async function fetchPublic(address, { method = 'GET', headers = {}, body, max = 4 * 1024 * 1024, hops = 5 } = {}) {
  let url;
  try { url = new URL(address); } catch { throw refuse(); }
  const host = url.hostname.replace(/^\[|\]$/g, '');
  if (!/^https?:$/.test(url.protocol) || url.username || (net.isIP(host) && !allowed(host))) throw refuse();
  if (url.port && process.env.TEST_ALLOW_PRIVATE !== 'yes') throw refuse();
  const r = await new Promise((ok, no) => {
    const req = (url.protocol === 'https:' ? https : http).request(url, { method, lookup, headers: { 'accept-encoding': 'gzip, br', ...headers }, signal: AbortSignal.timeout(15_000) }, (res) => {
      if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) { res.resume(); return ok({ status: res.statusCode, to: res.headers.location }); }
      const kind = res.headers['content-encoding'];
      const out = kind === 'gzip' ? res.pipe(zlib.createGunzip()) : kind === 'br' ? res.pipe(zlib.createBrotliDecompress()) : res;
      const parts = [];
      let size = 0;
      out.on('data', (d) => { size += d.length; if (size > max) { req.destroy(); no(new Error('Too big.')); } else parts.push(d); });
      out.on('end', () => ok({ status: res.statusCode, text: Buffer.concat(parts).toString('utf8') }));
      out.on('error', no);
      res.on('error', no);
    });
    req.on('error', no);
    req.end(body);
  });
  if (!r.to) return r;
  if (method !== 'GET' || !hops) throw refuse();
  return fetchPublic(new URL(r.to, url).href, { method, headers, max, hops: hops - 1 });
}
