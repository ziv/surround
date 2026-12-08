'use strict';
// Nearest-obstacle detector for the sound cane. No DOM access, so it also runs under Node
// against the saved calibration measurements.
//
// Every number here comes from the wall calibration of 2026-12-07 (Galaxy S21, 10–18 kHz,
// bottom speaker). Levels are dB relative to the direct speaker→microphone path:
//   - a wall straight ahead returns −28 dB at 1 m and falls off as 1/distance (±1 dB);
//   - the phone hears the shortest way to a surface, not the way it points;
//   - the phone and the hand fill the first 25 cm with echoes of their own, and those were
//     the same to within 2 dB from one measurement to the next.

const CANE = {
  MIN_M: 0.08,            // nearer than this a wall cannot be told from the phone itself
  MAX_M: 1.0,             // beyond this the cane says "clear"; it also keeps the floor out
  AVERAGE: 3,             // pings averaged (by power) before looking for an echo
  WALL_AT_1M_DB: -28,
  WEAKER_DB: 12,          // an obstacle may be this much weaker than a wall and still count
  SNR_DB: 10,             // and must stand this far above the noise
  NOISE_FROM_M: 6,        // what comes back from this far is taken as the noise level
  OWN_MARGIN_DB: 8,       // how far above the phone's own echoes an obstacle must rise
  OWN_UNTIL_M: 0.35,      // the phone's own echoes matter up to here
  OWN_STEP_DB: 0.05,      // per ping: how fast the learned own-echo level follows what is heard
  OWN_SWING_DB: 12,       // and how far it may move from the calibrated level
  // The phone's own echoes as calibrated: [metres, dB].
  OWN: [[0.03, -4], [0.05, -10], [0.07, -13], [0.09, -22], [0.11, -24], [0.13, -34], [0.15, -33],
    [0.19, -35], [0.21, -40], [0.23, -40], [0.25, -49], [0.29, -53], [0.35, -60]],
};

function ownLevelAt(m) {
  const t = CANE.OWN;
  if (m <= t[0][0]) return t[0][1];
  for (let k = 1; k < t.length; k++) {
    if (m <= t[k][0]) return t[k - 1][1] + ((m - t[k - 1][0]) / (t[k][0] - t[k - 1][0])) * (t[k][1] - t[k - 1][1]);
  }
  return t[t.length - 1][1];
}

// sr: sample rate; M: samples per echo profile (index 0 is the direct path); c: speed of sound.
function createCaneDetector(sr, M, c = 343) {
  const binM = c / (2 * sr);
  const n = Math.min(M - 1, Math.ceil(CANE.MAX_M / binM) + 2);         // samples that can hold an obstacle
  const iMin = Math.max(1, Math.ceil(CANE.MIN_M / binM)), iMax = Math.min(n - 1, Math.floor(CANE.MAX_M / binM));
  const nOwn = Math.min(n, Math.ceil(CANE.OWN_UNTIL_M / binM));
  const noiseFrom = Math.min(M - 8, Math.floor(CANE.NOISE_FROM_M / binM));

  const prior = new Float32Array(nOwn), wall = new Float32Array(n);
  for (let i = 0; i < nOwn; i++) prior[i] = ownLevelAt(i * binM);
  for (let i = 1; i < n; i++) wall[i] = CANE.WALL_AT_1M_DB - 20 * Math.log10(i * binM) - CANE.WEAKER_DB;

  let own, recent, noise;
  const reset = () => { own = Float32Array.from(prior); recent = []; noise = []; };
  reset();

  // One ping's complex echo profile in; the nearest obstacle (or null) out.
  function push(zr, zi) {
    const pow = new Float64Array(n);
    for (let i = 0; i < n; i++) pow[i] = zr[i] * zr[i] + zi[i] * zi[i];
    const far = [];
    for (let i = noiseFrom; i < M; i++) far.push(zr[i] * zr[i] + zi[i] * zi[i]);
    far.sort((a, b) => a - b);
    recent.push(pow); noise.push(far[far.length >> 1] ?? 0);
    if (recent.length > CANE.AVERAGE) { recent.shift(); noise.shift(); }

    const db = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      let s = 0;
      for (const p of recent) s += p[i];
      db[i] = 10 * Math.log10(s / recent.length + 1e-16);
    }
    const noiseDb = 10 * Math.log10(noise.reduce((a, b) => a + b, 0) / noise.length + 1e-16);

    // The phone's own echoes shift a little with the grip, so follow them slowly, as a running
    // median. A wall held at one spot for half a minute would be learned too, hence the limit.
    for (let i = 0; i < nOwn; i++) {
      own[i] += db[i] > own[i] ? CANE.OWN_STEP_DB : -CANE.OWN_STEP_DB;
      own[i] = Math.min(prior[i] + CANE.OWN_SWING_DB, Math.max(prior[i] - CANE.OWN_SWING_DB, own[i]));
    }

    let found = -1;
    for (let i = iMin; i <= iMax; i++) {
      if (!(db[i] > db[i - 1] && db[i] >= db[i + 1])) continue;
      const need = Math.max(wall[i], noiseDb + CANE.SNR_DB, i < nOwn ? own[i] + CANE.OWN_MARGIN_DB : -Infinity);
      if (db[i] >= need) { found = i; break; }
    }
    if (found < 0) return { distanceM: null, levelDb: null, noiseDb };
    const l = db[found - 1], r = db[found + 1], den = l - 2 * db[found] + r;
    return { distanceM: (found + (den < 0 ? (0.5 * (l - r)) / den : 0)) * binM, levelDb: db[found], noiseDb };
  }

  return { push, reset, binM };
}

if (typeof module === 'object' && module.exports) module.exports = { CANE, createCaneDetector };
