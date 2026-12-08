// Writes the golden files in ../resources/golden from the browser prototype itself.
// The Kotlin core is a port of that prototype; GoldenTest feeds it the same input and
// expects the same output.
//
//   node android/core/src/test/golden/generate.mjs
//
// Run it again only if the prototype in prechecks/public changes, which it should not.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const pub = path.resolve(here, '../../../../../prechecks/public');
const out = path.resolve(here, '../resources/golden');

// The prototype files are plain browser scripts. Load them into one function scope.
const source = ['fft.js', 'core.js', 'cane-detect.js']
  .map((f) => fs.readFileSync(path.join(pub, f), 'utf8'))
  .join('\n');
const proto = new Function('location', 'module', `${source}
  return { makeChirp, createProc, alignedProfile, createCaneDetector, C, CHIRP_SEC, BANDS };`)(
  { search: '' }, { exports: {} });

const SR = 48000, N = 4096, PERIODS = 6;
const [f0, f1] = proto.BANDS.mid;
const chirp = proto.makeChirp(SR, f0, f1, proto.CHIRP_SEC);

// Fixed noise, so the files are the same on every run.
function mulberry32(seed) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const delayOf = (rangeM) => Math.round((rangeM * 2 * SR) / proto.C);
const wallGain = (rangeM) => Math.pow(10, -28 / 20) / rangeM;

// name → echoes as [delay in samples after the direct path, gain relative to the direct path]
const scenarios = {
  wall: [[delayOf(0.5), wallGain(0.5)]],   // a wall half a metre away
  near: [[delayOf(0.2), wallGain(0.2)]],   // inside the zone of the phone's own echoes
  clear: [],                               // nothing in front of the phone
};

const write = (name, typed) =>
  fs.writeFileSync(path.join(out, name), Buffer.from(typed.buffer, typed.byteOffset, typed.byteLength));

fs.mkdirSync(out, { recursive: true });
write('chirp.f32', chirp);

let seed = 1;
for (const [name, echoes] of Object.entries(scenarios)) {
  const random = mulberry32(seed++);
  const proc = proto.createProc(N, SR, chirp);
  const detector = proto.createCaneDetector(SR, proc.M, proto.C);
  const input = new Float32Array(PERIODS * N);
  const ranges = new Float64Array(PERIODS * 4);   // per period: has profile, distance, level, noise
  let lastProfile = null;

  for (let p = 0; p < PERIODS; p++) {
    const x = input.subarray(p * N, (p + 1) * N);
    const add = (delay, gain) => { for (let i = 0; i < chirp.length; i++) x[(delay + i) % N] += gain * chirp[i]; };
    for (let i = 0; i < N; i++) x[i] = (random() - 0.5) * 2e-3;
    add(700, 0.4);                                    // direct path
    add(700 + 9, 0.02); add(700 + 31, 0.006);         // ringing and the phone body
    for (const [delay, gain] of echoes) add(700 + delay, 0.4 * gain);

    const profile = proto.alignedProfile(proc, x);
    ranges.fill(NaN, p * 4, p * 4 + 4);
    ranges[p * 4] = profile ? 1 : 0;
    if (profile) {
      const r = detector.push(profile.zr, profile.zi);
      ranges[p * 4 + 1] = r.distanceM ?? NaN;
      ranges[p * 4 + 2] = r.levelDb ?? NaN;
      ranges[p * 4 + 3] = r.noiseDb;
      lastProfile = profile;
    }
  }

  const profile = new Float64Array(2 * proc.M);       // the last period: real parts, then imaginary parts
  profile.set(lastProfile.zr, 0);
  profile.set(lastProfile.zi, proc.M);
  write(`${name}.input.f32`, input);
  write(`${name}.profile.f64`, profile);
  write(`${name}.range.f64`, ranges);
  const last = (PERIODS - 1) * 4;
  console.log(`${name}: M=${proc.M} direct at ${proc.p0}, resyncs ${proc.resyncs}, ` +
    `last distance ${ranges[last + 1]}, level ${ranges[last + 2]}, noise ${ranges[last + 3]}`);
}
