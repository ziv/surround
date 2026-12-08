// Dev server for the Surround capability check.
//  - http://localhost:8080      for the Mac itself
//  - https://<LAN-IP>:8443      for the phone (self-signed cert; mic + sensors need a secure context)
//  - POST /report               saves the phone's report into ./reports
import http from 'node:http';
import https from 'node:https';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const root = path.dirname(fileURLToPath(import.meta.url));
const pubDir = path.join(root, 'public');
const reportDir = path.join(root, 'reports');
const certDir = path.join(root, '.certs');
const HTTP_PORT = 8080;
const HTTPS_PORT = 8443;

const TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
};

function lanIps() {
  return Object.values(os.networkInterfaces())
    .flat()
    .filter((i) => i && i.family === 'IPv4' && !i.internal)
    .map((i) => i.address);
}

function ensureCert(ips) {
  fs.mkdirSync(certDir, { recursive: true });
  const key = path.join(certDir, 'key.pem');
  const cert = path.join(certDir, 'cert.pem');
  const stamp = path.join(certDir, 'ips.txt');
  const want = ips.join(',');
  const have = fs.existsSync(stamp) ? fs.readFileSync(stamp, 'utf8') : null;
  if (have !== want || !fs.existsSync(key) || !fs.existsSync(cert)) {
    const cfg = path.join(certDir, 'openssl.cnf');
    const san = ['DNS:localhost', ...ips.map((ip) => `IP:${ip}`)].join(',');
    fs.writeFileSync(
      cfg,
      [
        '[req]', 'distinguished_name=dn', 'x509_extensions=v3', 'prompt=no',
        '[dn]', 'CN=surround-dev',
        '[v3]', `subjectAltName=${san}`, 'basicConstraints=CA:FALSE',
        'keyUsage=digitalSignature,keyEncipherment', 'extendedKeyUsage=serverAuth', '',
      ].join('\n'),
    );
    execFileSync('openssl', [
      'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '365',
      '-keyout', key, '-out', cert, '-config', cfg,
    ], { stdio: 'ignore' });
    fs.writeFileSync(stamp, want);
  }
  return { key: fs.readFileSync(key), cert: fs.readFileSync(cert) };
}

function handler(req, res) {
  const url = new URL(req.url, 'http://x');

  if (req.method === 'POST' && url.pathname === '/report') {
    let size = 0;
    const parts = [];
    req.on('data', (c) => {
      size += c.length;
      if (size > 8_000_000) req.destroy();
      else parts.push(c);
    });
    req.on('end', () => {
      try {
        const data = JSON.parse(Buffer.concat(parts).toString('utf8'));
        fs.mkdirSync(reportDir, { recursive: true });
        const kind = /^[a-z]{1,16}$/.test(data?.type ?? '') ? data.type : 'report';
        const name = `${kind}-${new Date().toISOString().replace(/[:.]/g, '-')}.json`;
        fs.writeFileSync(path.join(reportDir, name), JSON.stringify(data));
        console.log(`saved reports/${name}`);
        res.writeHead(200, { 'content-type': 'application/json' });
        res.end(JSON.stringify({ ok: true, name }));
      } catch {
        res.writeHead(400).end('bad json');
      }
    });
    return;
  }

  if (req.method !== 'GET') return void res.writeHead(405).end();
  const rel = url.pathname === '/' ? 'index.html' : decodeURIComponent(url.pathname).replace(/^\/+/, '');
  const file = path.resolve(pubDir, rel);
  if (file !== pubDir && !file.startsWith(pubDir + path.sep)) return void res.writeHead(403).end();
  fs.readFile(file, (err, buf) => {
    if (err) return void res.writeHead(404).end('not found');
    res.writeHead(200, {
      'content-type': TYPES[path.extname(file)] ?? 'application/octet-stream',
      'cache-control': 'no-store',
    });
    res.end(buf);
  });
}

const ips = lanIps();
http.createServer(handler).listen(HTTP_PORT, '127.0.0.1', () => {
  console.log(`mac:   http://localhost:${HTTP_PORT}`);
});
https.createServer(ensureCert(ips), handler).listen(HTTPS_PORT, '0.0.0.0', () => {
  for (const ip of ips) console.log(`phone: https://${ip}:${HTTPS_PORT}`);
});
