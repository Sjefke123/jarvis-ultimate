import { X509Certificate, generateKeyPairSync, randomBytes, sign } from 'node:crypto';
import { isIP } from 'node:net';

/**
 * Self-signed certificate (ECDSA P-256) without external tools. The Android app and remote desktops pin its fingerprint
 * during pairing, so an encrypted connection works on a home network without a certificate authority.
 */
const len = (n: number): Buffer => (n < 128 ? Buffer.from([n]) : n < 256 ? Buffer.from([0x81, n]) : Buffer.from([0x82, n >> 8, n & 255]));
const tlv = (tag: number, ...parts: Buffer[]): Buffer => { const b = Buffer.concat(parts); return Buffer.concat([Buffer.from([tag]), len(b.length), b]); };
const seq = (...p: Buffer[]) => tlv(0x30, ...p);
const oid = (dotted: string): Buffer => {
  const n = dotted.split('.').map(Number), out = [n[0] * 40 + n[1]];
  for (const v of n.slice(2)) { const b = [v & 127]; for (let x = v >> 7; x > 0; x >>= 7) b.unshift((x & 127) | 128); out.push(...b); }
  return tlv(6, Buffer.from(out));
};
const time = (d: Date): Buffer => tlv(0x18, Buffer.from(d.toISOString().replace(/[-:T]/g, '').slice(0, 14) + 'Z'));
const name = (cn: string): Buffer => seq(tlv(0x31, seq(oid('2.5.4.3'), tlv(0x0c, Buffer.from(cn)))));

function ipBytes(ip: string): Buffer {
  if (isIP(ip) === 4) return Buffer.from(ip.split('.').map(Number));
  const [a, b = ''] = ip.split('%')[0].split('::');
  const left = a ? a.split(':') : [], right = b ? b.split(':') : [];
  const all = [...left, ...Array(8 - left.length - right.length).fill('0'), ...right];
  return Buffer.concat(all.map((h) => { const v = parseInt(h || '0', 16); return Buffer.from([v >> 8, v & 255]); }));
}

export function selfSigned(cn: string, hosts: string[], years = 10): { key: string; cert: string } {
  const { privateKey, publicKey } = generateKeyPairSync('ec', { namedCurve: 'P-256' });
  const alg = seq(oid('1.2.840.10045.4.3.2'));
  const serial = randomBytes(16); serial[0] &= 0x7f; serial[0] |= 1;
  const from = new Date(Date.now() - 86400_000), to = new Date(from); to.setFullYear(to.getFullYear() + years);
  const san = seq(...[...new Set(hosts)].map((h) => (isIP(h) ? tlv(0x87, ipBytes(h)) : tlv(0x82, Buffer.from(h)))));
  const ext = (id: string, value: Buffer, critical = false) => seq(oid(id), ...(critical ? [tlv(1, Buffer.from([255]))] : []), tlv(4, value));
  const tbs = seq(
    tlv(0xa0, tlv(2, Buffer.from([2]))), tlv(2, serial), alg, name(cn), seq(time(from), time(to)), name(cn),
    publicKey.export({ type: 'spki', format: 'der' }),
    tlv(0xa3, seq(ext('2.5.29.19', seq(tlv(1, Buffer.from([255]))), true), ext('2.5.29.17', san))),
  );
  const der = seq(tbs, alg, tlv(3, Buffer.from([0]), sign('sha256', tbs, privateKey)));
  const pem = `-----BEGIN CERTIFICATE-----\n${der.toString('base64').match(/.{1,64}/g)!.join('\n')}\n-----END CERTIFICATE-----\n`;
  return { key: privateKey.export({ type: 'pkcs8', format: 'pem' }) as string, cert: pem };
}

/** SHA-256 of the certificate as lowercase hex without separators. */
export const fingerprint = (certPem: string): string => new X509Certificate(certPem).fingerprint256.replace(/:/g, '').toLowerCase();
