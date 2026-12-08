// Re-runs the reconstruction on a scan saved by scan.html and writes two pictures next to it.
//   node tools/analyze.mjs reports/scan-....json [rangeMetres] [outDir] [armLengthMetres]
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { createRequire } from 'node:module';
const { RECON, reconstruct } = createRequire(import.meta.url)('../public/recon.js');

const [file, rangeArg = '5', outDir = path.dirname(file ?? '.'), rhoArg] = process.argv.slice(2);
if (!file) { console.error('usage: node tools/analyze.mjs <scan.json> [rangeMetres] [outDir]'); process.exit(1); }
const d = JSON.parse(fs.readFileSync(file, 'utf8'));
const buf = Buffer.from(d.sinogramFloat32Base64, 'base64');
const raw = new Float32Array(buf.buffer, buf.byteOffset, buf.byteLength / 4).slice();
const { NB, NR, binM } = d, rangeM = +rangeArg;
const r = reconstruct(raw, d.counts, NB, NR, binM, rangeM, rhoArg ? +rhoArg : null, d.staticProfile ?? null);

console.log(`pings ${d.pings}, resyncs ${d.resyncs}, dropped headings ${r.droppedHeadings}`);
console.log(`arm length ${r.rho.toFixed(3)} m   per arc: ${r.rhoArcs.map((a) => `${a.rho.toFixed(2)} (${a.bearingDeg.toFixed(0)}°, ${a.n} pts)`).join(', ')}`);
if (r.standing.length) console.log(`standing echoes: ${r.standing.map((e) => `${e.range.toFixed(2)} m (×${e.strength.toFixed(1)})`).join(', ')}`);
if (r.span) console.log(`wall-to-wall echo at ${r.span.span.toFixed(2)} m moved the arm length from ${r.rhoArc.toFixed(3)} to ${r.rho.toFixed(3)} m`);
for (const p of r.peaks) {
  let rel = ((p.phi - d.theta0) * 180 / Math.PI) % 360; if (rel > 180) rel -= 360; if (rel < -180) rel += 360;
  console.log(`  ${p.D.toFixed(2)} m  bearing ${(p.phi * 180 / Math.PI).toFixed(0).padStart(3)}°  (${rel.toFixed(0)}° from start, + is left)  heard on ${(p.fraction * 100).toFixed(0)}% of its arc`);
}

/* ---- pictures ---- */
const HEAT = [[0, 0, 4], [60, 15, 100], [165, 45, 95], [240, 120, 30], [252, 240, 150]];
const heat = (t) => { const u = Math.min(1, Math.max(0, t)) * 4, i = Math.min(3, Math.floor(u)), f = u - i; return HEAT[i].map((a, k) => Math.round(a + f * (HEAT[i + 1][k] - a))); };
function crc32(b) { let crc = ~0; for (let n = 0; n < b.length; n++) { let c = (crc ^ b[n]) & 0xff; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; crc = (crc >>> 8) ^ c; } return ~crc >>> 0; }
function writePng(out, w, h, rgb) {
  const rows = Buffer.alloc((w * 3 + 1) * h);
  for (let y = 0; y < h; y++) rgb.copy(rows, y * (w * 3 + 1) + 1, y * w * 3, (y + 1) * w * 3);
  const chunk = (type, data) => { const td = Buffer.concat([Buffer.from(type), data]), len = Buffer.alloc(4), crc = Buffer.alloc(4); len.writeUInt32BE(data.length); crc.writeUInt32BE(crc32(td)); return Buffer.concat([len, td, crc]); };
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 2;
  fs.writeFileSync(out, Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(rows)), chunk('IEND', Buffer.alloc(0))]));
}
const base = path.join(outDir, path.basename(file, '.json'));

// Sinogram with the fitted arcs drawn over it. x: heading 0–360°, y: range, near at the bottom.
{
  const sx = 5, sy = 3, rows = Math.min(NR, Math.floor(rangeM / binM)), w = NB * sx, h = rows * sy, rgb = Buffer.alloc(w * h * 3);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const b = Math.floor(x / sx), rb = rows - 1 - Math.floor(y / sy);
    rgb.set(r.ok[b] ? heat(Math.log10(1 + r.snr[b * NR + rb]) / Math.log10(30)) : [40, 40, 40], (y * w + x) * 3);
  }
  for (const p of r.peaks) for (let x = 0; x < w; x++) {
    let a = ((x / sx + 0.5) / NB) * 2 * Math.PI - p.phi; a = Math.atan2(Math.sin(a), Math.cos(a));
    if (Math.abs(a) > RECON.WIN_DEG * Math.PI / 180) continue;
    const y = Math.round((rows - (p.D - r.rho * Math.cos(a)) / binM) * sy) - 6; // drawn just above the arc
    if (y >= 0 && y < h) rgb.set([90, 220, 255], (y * w + x) * 3);
  }
  writePng(base + '-sinogram.png', w, h, rgb);
}
// Map seen from above, start direction up.
{
  const W = 600, c = W / 2, scale = (W / 2 - 6) / rangeM, rgb = Buffer.alloc(W * W * 3), dMin = (r.rho + 0.1) / binM;
  for (let py = 0; py < W; py++) for (let px = 0; px < W; px++) {
    const dx = (px - c) / scale, dy = (c - py) / scale, D = Math.hypot(dx, dy), dd = Math.floor(D / binM);
    let t = 0;
    if (D <= rangeM && dd >= dMin && dd < NR) {
      let phi = Math.atan2(dy, dx) + d.theta0 - Math.PI / 2; phi = ((phi % (2 * Math.PI)) + 2 * Math.PI) % (2 * Math.PI);
      t = (r.acc[Math.min(r.nPhi - 1, Math.floor((phi / (2 * Math.PI)) * r.nPhi)) * NR + dd] - 0.25) / 0.75;
    }
    rgb.set(heat(t), (py * W + px) * 3);
  }
  const dot = (x, y, col, rad = 1) => { for (let oy = -rad; oy <= rad; oy++) for (let ox = -rad; ox <= rad; ox++) { const X = Math.round(x) + ox, Y = Math.round(y) + oy; if (X >= 0 && X < W && Y >= 0 && Y < W) rgb.set(col, (Y * W + X) * 3); } };
  for (let m = 1; m <= rangeM; m++) for (let a = 0; a < 2 * Math.PI; a += 0.004) dot(c + m * scale * Math.cos(a), c + m * scale * Math.sin(a), [70, 70, 80], 0);
  for (const p of r.peaks) {
    const a = p.phi - d.theta0 + Math.PI / 2, x = c + p.D * Math.cos(a) * scale, y = c - p.D * Math.sin(a) * scale, half = r.rho * Math.sin(RECON.WIN_DEG * Math.PI / 180) * scale;
    const sure = p.fraction >= RECON.SURE_FRACTION;
    for (let t = -half; t <= half; t += 0.5) if (sure || Math.floor((t + half) / 6) % 2 === 0) dot(x - Math.sin(a) * t, y - Math.cos(a) * t, [90, 220, 255], sure ? 1 : 0);
    dot(x, y, [255, 255, 255], 3);
  }
  dot(c, c, [255, 255, 255], 3);
  writePng(base + '-map.png', W, W, rgb);
}
console.log(`wrote ${base}-sinogram.png and ${base}-map.png`);
