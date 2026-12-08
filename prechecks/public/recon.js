'use strict';
// Room reconstruction from one turn-in-place scan. Pure functions with no DOM access, shared by
// scan.html and tools/analyze.mjs so saved scans can be re-run offline with the same code.
//
// Input is a "sinogram": mean echo amplitude per (heading bin, range bin). The phone rides a
// circle of radius rho around the user, so a surface at bearing phi and distance D from the
// user is heard at range  D − rho·cos(heading − phi).  Real walls are only heard while the
// phone roughly faces them, so each one shows up as an arc around heading = phi.

const RECON = {
  WIN_DEG: 70,         // an arc is looked for within this many degrees either side of its bearing
  LIT_SNR: 1.5,        // a cell counts as "echo present" above this signal-to-noise ratio
  MIN_FRACTION: 0.35,  // a surface must be present on at least this fraction of its arc
  REPEAT_DEG: 15,      // a fainter surface this close in bearing behind another is a repeat
  BEHIND_M: 0.1,       // how far past a wall counts as behind it
  SURE_FRACTION: 0.6,  // above this a surface counts as clear rather than faint
  MAX_SURFACES: 10,
  RHO_MIN: 0.3, RHO_MAX: 1.3, RHO_STEP: 0.05,
  SEP_DEG: 25, SEP_M: 0.3,   // two detections closer than this are the same surface
  ERASE_BINS: 3,
  OPPOSITE_DEG: 20,    // two walls this close to facing each other count as a pair
  SPAN_MIN_FRACTION: 0.5, // both walls of a pair must be at least this clear to calibrate on
  SPAN_RHO_M: 0.2,     // a wall-to-wall echo may move the estimated radius by at most this
  STANDING_MIN: 2.5,   // a standing echo must rise this far above its surroundings
};

function medianOf(values) {
  const s = Float32Array.from(values).sort();
  return s.length ? s[s.length >> 1] : 0;
}

// Turns raw amplitudes into signal-to-noise per cell. Each range has its own noise level (the
// median over headings), which also removes whatever sits at a constant range: floor, ceiling.
// Headings where most ranges are loud at once are audio glitches and are dropped.
function prepare(raw, cnt, NB, NR, binM) {
  const snrFor = (cols) => {
    const snr = new Float32Array(NB * NR);
    for (let rb = 0; rb < NR; rb++) {
      const med = medianOf(cols.map((b) => raw[b * NR + rb])) || 1e-12;
      for (const b of cols) { const v = raw[b * NR + rb] / med - 1; snr[b * NR + rb] = v > 0 ? v : 0; }
    }
    return snr;
  };
  let cols = [];
  for (let b = 0; b < NB; b++) if (cnt[b]) cols.push(b);
  let snr = snrFor(cols);
  const busy = cols.map((b) => { let n = 0; for (let rb = 0; rb < NR; rb++) if (snr[b * NR + rb] > RECON.LIT_SNR) n++; return n / NR; });
  const limit = Math.max(0.3, 3 * medianOf(busy));
  const ok = new Uint8Array(NB);
  cols = cols.filter((b, i) => busy[i] <= limit);
  for (const b of cols) ok[b] = 1;
  snr = snrFor(cols);
  const lit = new Uint8Array(NB * NR);
  for (let i = 0; i < lit.length; i++) lit[i] = snr[i] > RECON.LIT_SNR ? 1 : 0;
  return { snr, lit, ok, NB, NR, binM };
}

// For every candidate surface (bearing j, distance bin d): on what fraction of its expected arc
// was an echo actually present?
function stack(lit, p, rho, nPhi) {
  const { ok, NB, NR, binM } = p, acc = new Float32Array(nPhi * NR), seen = new Float32Array(nPhi);
  const win = (RECON.WIN_DEG * Math.PI) / 180, full = (2 * RECON.WIN_DEG / 360) * NB;
  for (let b = 0; b < NB; b++) {
    if (!ok[b]) continue;
    const theta = ((b + 0.5) / NB) * 2 * Math.PI, row = b * NR;
    for (let j = 0; j < nPhi; j++) {
      let a = theta - (j / nPhi) * 2 * Math.PI;
      a = Math.atan2(Math.sin(a), Math.cos(a));
      if (Math.abs(a) > win) continue;
      seen[j]++;
      const s = Math.round((rho * Math.cos(a)) / binM), out = j * NR;
      for (let d = Math.max(0, s), end = Math.min(NR, NR + s); d < end; d++) acc[out + d] += lit[row + d - s];
    }
  }
  // An arc that was mostly not scanned cannot score high on the little that was.
  for (let j = 0; j < nPhi; j++) { const n = Math.max(seen[j], 0.6 * full); for (let d = 0; d < NR; d++) acc[j * NR + d] /= n; }
  return acc;
}

function separated(peaks, j, d, nPhi, binM) {
  return !peaks.some((q) => {
    const dj = Math.abs(q.j - j);
    return Math.min(dj, nPhi - dj) * (360 / nPhi) <= RECON.SEP_DEG && Math.abs(q.d - d) * binM <= RECON.SEP_M;
  });
}

// The n strongest, mutually separated cells of a stack.
function strongest(acc, nPhi, p, rho, dMax, n) {
  const d0 = Math.ceil((rho + 0.1) / p.binM), cells = [];
  for (let j = 0; j < nPhi; j++) for (let d = d0; d < dMax; d++) { const v = acc[j * p.NR + d]; if (v > 0.2) cells.push([v, j, d]); }
  cells.sort((a, b) => b[0] - a[0]);
  const out = [];
  for (const [v, j, d] of cells) {
    if (!separated(out, j, d, nPhi, p.binM)) continue;
    out.push({ v, j, d });
    if (out.length >= n) break;
  }
  return out;
}

// The arm length is whichever radius makes the arcs line up best. A single arc barely constrains
// it, so score each radius by its six best surfaces together and smooth over neighbours.
function estimateRho(p, dMax) {
  const curve = [];
  for (let rho = RECON.RHO_MIN; rho <= RECON.RHO_MAX + 1e-9; rho += RECON.RHO_STEP) {
    const score = strongest(stack(p.lit, p, rho, 90), 90, p, rho, dMax, 6).reduce((a, q) => a + q.v, 0);
    curve.push([+rho.toFixed(2), +score.toFixed(3)]);
  }
  let best = 0, bestScore = -1;
  for (let i = 0; i < curve.length; i++) {
    const s = (curve[Math.max(0, i - 1)][1] + 2 * curve[i][1] + curve[Math.min(curve.length - 1, i + 1)][1]) / 4;
    if (s > bestScore) { bestScore = s; best = curve[i][0]; }
  }
  return { rho: best, curve };
}

// Pick surfaces one at a time, strongest first, erasing each one's arc before looking for the
// next. Otherwise the places where two real arcs cross show up as extra, fake surfaces.
function findSurfaces(p, rho, dMax, nPhi) {
  const lit = p.lit.slice(), { NB, NR, binM, ok } = p, d0 = Math.ceil((rho + 0.1) / binM), peaks = [];
  let first = null;
  for (let round = 0; round < 3 * RECON.MAX_SURFACES && peaks.length < RECON.MAX_SURFACES; round++) {
    const acc = stack(lit, p, rho, nPhi);
    if (!first) first = acc;
    let v = 0, pj = 0, pd = d0;
    for (let j = 0; j < nPhi; j++) for (let d = d0; d < dMax; d++) if (acc[j * NR + d] > v) { v = acc[j * NR + d]; pj = j; pd = d; }
    if (v < RECON.MIN_FRACTION) break;
    const phi = (pj / nPhi) * 2 * Math.PI;
    if (separated(peaks, pj, pd, nPhi, binM)) peaks.push({ j: pj, d: pd, phi, D: (pd + 0.5) * binM, fraction: v });
    for (let b = 0; b < NB; b++) {
      if (!ok[b]) continue;
      const centre = pd - Math.round((rho * Math.cos(((b + 0.5) / NB) * 2 * Math.PI - phi)) / binM);
      for (let e = Math.max(0, centre - RECON.ERASE_BINS); e <= Math.min(NR - 1, centre + RECON.ERASE_BINS); e++) lit[b * NR + e] = 0;
    }
  }
  return { peaks, acc: first };
}

// Follows one arc through the data: at each heading near the surface's bearing, where exactly
// did the echo sit? Then least-squares fits  range = D − A·cos(a) − B·sin(a)  to those points.
function traceArc(p, rho, pk) {
  const { snr, ok, NB, NR, binM } = p, win = (RECON.WIN_DEG * Math.PI) / 180;
  const m = [[0, 0, 0], [0, 0, 0], [0, 0, 0]], v = [0, 0, 0], pts = [];
  for (let b = 0; b < NB; b++) {
    if (!ok[b]) continue;
    let a = ((b + 0.5) / NB) * 2 * Math.PI - pk.phi;
    a = Math.atan2(Math.sin(a), Math.cos(a));
    if (Math.abs(a) > win) continue;
    const centre = Math.round((pk.D - rho * Math.cos(a)) / binM - 0.5);
    let best = RECON.LIT_SNR, at = -1;
    for (let e = Math.max(1, centre - 4); e <= Math.min(NR - 2, centre + 4); e++) if (snr[b * NR + e] > best) { best = snr[b * NR + e]; at = e; }
    if (at < 0) continue;
    let sw = 0, sr = 0;
    for (let e = at - 1; e <= at + 1; e++) { const w = snr[b * NR + e]; sw += w; sr += w * (e + 0.5) * binM; }
    const x = [1, -Math.cos(a), -Math.sin(a)], y = sr / sw;
    for (let r = 0; r < 3; r++) { v[r] += x[r] * y; for (let c = 0; c < 3; c++) m[r][c] += x[r] * x[c]; }
    pts.push([a, y]);
  }
  if (pts.length < 25) return null;
  const sol = solve3(m, v);
  return sol ? { pts, D: sol[0], A: sol[1], B: sol[2] } : null;
}

// Sharper arm-length estimate: the radius of each clear arc's fit is hypot(A, B). Each arc gives
// its own answer, and agreement between arcs is the sanity check.
function refineRho(p, rho, peaks) {
  const arcs = [];
  for (const pk of peaks) {
    if (pk.fraction < RECON.SURE_FRACTION) continue;
    const fit = traceArc(p, rho, pk);
    if (!fit) continue;
    const r = Math.hypot(fit.A, fit.B);
    if (r >= RECON.RHO_MIN && r <= RECON.RHO_MAX) arcs.push({ rho: r, n: fit.pts.length, bearingDeg: (pk.phi * 180) / Math.PI });
  }
  if (!arcs.length) return { rho: null, arcs };
  // Median over arcs, each counted by how many points it was traced on.
  const sorted = arcs.slice().sort((a, b) => a.rho - b.rho), total = sorted.reduce((s, a) => s + a.n, 0);
  let run = 0;
  for (const a of sorted) { run += a.n; if (run >= total / 2) return { rho: a.rho, arcs }; }
  return { rho: sorted[sorted.length - 1].rho, arcs };
}

// The stack only places a surface to the nearest bin, and an arc fits almost as well a few
// degrees off. With the radius settled, the traced arc pins bearing and distance down properly.
function refinePeaks(p, rho, peaks) {
  for (const pk of peaks) {
    const fit = traceArc(p, rho, pk);
    if (!fit) continue;
    const delta = Math.atan2(fit.B, fit.A);
    if (Math.abs(delta) > 0.26) continue;
    let sum = 0;
    for (const [a, r] of fit.pts) sum += r + rho * Math.cos(a - delta);
    const D = sum / fit.pts.length;
    if (Math.abs(D - pk.D) > 0.15) continue;
    pk.phi = (pk.phi + delta + 2 * Math.PI) % (2 * Math.PI);
    pk.D = D;
  }
}

function solve3(m, v) {
  const a = m.map((row, i) => [...row, v[i]]);
  for (let c = 0; c < 3; c++) {
    let piv = c;
    for (let r = c + 1; r < 3; r++) if (Math.abs(a[r][c]) > Math.abs(a[piv][c])) piv = r;
    if (Math.abs(a[piv][c]) < 1e-9) return null;
    [a[c], a[piv]] = [a[piv], a[c]];
    for (let r = 0; r < 3; r++) {
      if (r === c) continue;
      const f = a[r][c] / a[c][c];
      for (let k = c; k < 4; k++) a[r][k] -= f * a[c][k];
    }
  }
  return [a[0][3] / a[0][0], a[1][3] / a[1][1], a[2][3] / a[2][2]];
}

// Sound does not pass through a wall, so a surface that lies behind a stronger one is not real:
//  - straight behind it, it is the same wall heard again by way of its corner with the floor
//    or ceiling (measured: it sits at sqrt(distance² + phone height²));
//  - behind a clear wall at any bearing, it is an echo that bounced off several walls.
function dropRepeats(peaks) {
  const kept = [], echoes = [];
  for (const q of peaks) {
    const hidden = peaks.some((n) => {
      if (n === q || n.fraction <= q.fraction) return false;
      const d = Math.abs(n.phi - q.phi), apart = Math.min(d, 2 * Math.PI - d);
      if (q.D * Math.cos(apart) <= n.D + RECON.BEHIND_M) return false; // q is on our side of n
      return apart <= (RECON.REPEAT_DEG * Math.PI) / 180 || n.fraction >= RECON.SURE_FRACTION;
    });
    (hidden ? echoes : kept).push(q);
  }
  return { kept, echoes };
}

// Sound that goes to one wall, across to the opposite wall and back to the phone travels twice
// the distance between the two walls wherever the phone is. So while the phone turns that echo
// stays at one range, the room's width (or length, or height), and survives in the part of the
// recording that never changed. Measured in a 2.75 × 4.10 m room: peaks at 2.77 and 4.16 m.
function standingEchoes(profile, binM) {
  const out = [], n = profile.length;
  for (let i = 2; i < n - 2; i++) {
    const v = profile[i];
    if (!(v > profile[i - 1] && v >= profile[i + 1] && v > profile[i - 2] && v >= profile[i + 2])) continue;
    const around = medianOf(Array.from(profile.slice(Math.max(0, i - 30), i + 31)));
    if (!(around > 0) || v / around < RECON.STANDING_MIN) continue;
    const l = profile[i - 1], r = profile[i + 1], den = l - 2 * v + r;
    out.push({ range: (i + (den < 0 ? (0.5 * (l - r)) / den : 0)) * binM, strength: v / around });
  }
  return out;
}

// The curve of an arc gives the radius only to about ±10 cm, and that error counts twice in the
// room's width. A standing echo gives the width directly: if two clear walls face each other and
// a standing echo sits where their spacing should be, take the radius that makes them agree.
function spanRho(peaks, standing, rho) {
  let best = null;
  for (let i = 0; i < peaks.length; i++) for (let j = i + 1; j < peaks.length; j++) {
    const a = peaks[i], b = peaks[j];
    if (Math.min(a.fraction, b.fraction) < RECON.SPAN_MIN_FRACTION) continue;
    const d = Math.abs(a.phi - b.phi), off = Math.abs(Math.PI - Math.min(d, 2 * Math.PI - d));
    if (off > (RECON.OPPOSITE_DEG * Math.PI) / 180) continue;
    const nearest = a.D + b.D - 2 * rho; // the two closest approaches, which do not depend on rho
    for (const e of standing) {
      const r = (e.range - nearest) / 2;
      if (r < RECON.RHO_MIN || r > RECON.RHO_MAX || Math.abs(r - rho) > RECON.SPAN_RHO_M) continue;
      if (!best || e.strength > best.strength) best = { rho: r, span: e.range, strength: e.strength };
    }
  }
  return best;
}

// rhoFixed: the phone's distance from the turning axis if it was measured; otherwise estimated.
function reconstruct(raw, cnt, NB, NR, binM, rangeM, rhoFixed = null, staticProfile = null, nPhi = 180) {
  const p = prepare(raw, cnt, NB, NR, binM), dMax = Math.min(NR, Math.floor(rangeM / binM));
  let rho = rhoFixed, curve = [], arcs = [], found;
  if (!rhoFixed) {
    ({ rho, curve } = estimateRho(p, dMax));
    for (let pass = 0; pass < 2; pass++) {
      found = findSurfaces(p, rho, dMax, nPhi);
      const fine = refineRho(p, rho, found.peaks);
      arcs = fine.arcs;
      if (fine.rho == null || Math.abs(fine.rho - rho) < 0.005) break;
      rho = fine.rho;
      found = null;
    }
  }
  const settle = () => {
    const f = found ?? findSurfaces(p, rho, dMax, nPhi);
    refinePeaks(p, rho, f.peaks);
    return { acc: f.acc, ...dropRepeats(f.peaks) };
  };
  let { acc, kept, echoes } = settle();
  const standing = staticProfile ? standingEchoes(staticProfile, binM) : [], rhoArc = rho;
  const span = rhoFixed ? null : spanRho(kept, standing, rho);
  if (span) {
    rho = span.rho;
    found = null;
    ({ acc, kept, echoes } = settle());
  }
  let dropped = 0;
  for (let b = 0; b < NB; b++) if (cnt[b] && !p.ok[b]) dropped++;
  return { ...p, rho, rhoArc, span, standing, rhoFixed: !!rhoFixed, rhoCurve: curve, rhoArcs: arcs, peaks: kept, echoes, acc, nPhi, rangeM, droppedHeadings: dropped };
}

if (typeof module === 'object' && module.exports) module.exports = { RECON, prepare, stack, estimateRho, refineRho, findSurfaces, standingEchoes, reconstruct };
