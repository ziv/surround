'use strict';
// Shared sonar core: chirp, matched filter, audio capture and a synthetic source for testing.
// Needs fft.js.

const C = 343;              // speed of sound, m/s
const CHIRP_SEC = 0.03;
const AMPLITUDE = 0.8;
const MAX_RANGE_M = 8;
const BANDS = { mid: [10000, 18000], high: [16000, 22000], wide: [3000, 19000] };
const SIM = new URLSearchParams(location.search).has('sim');

/* ---------- Signal processing ---------- */

// Linear chirp with a Hann envelope: the taper keeps range sidelobes low.
function makeChirp(sr, f0, f1, seconds) {
  const n = Math.round(seconds * sr), out = new Float32Array(n), k = (f1 - f0) / seconds;
  for (let i = 0; i < n; i++) {
    const t = i / sr, w = 0.5 - 0.5 * Math.cos((2 * Math.PI * i) / (n - 1));
    out[i] = w * Math.sin(2 * Math.PI * (f0 * t + 0.5 * k * t * t));
  }
  return out;
}

function createProc(N, sr, chirp) {
  const rre = new Float64Array(N), rim = new Float64Array(N);
  rre.set(chirp);
  fft(rre, rim);
  let energy = 0;
  for (let i = 0; i < chirp.length; i++) energy += chirp[i] * chirp[i];
  return {
    N, sr, rre, rim, energy,
    M: Math.min(N - 64, Math.ceil((MAX_RANGE_M * 2 * sr) / C)), // profile length in samples
    p0: -1,           // where the direct speaker→mic path sits inside a period
    directGain: 0,    // its amplitude relative to what was sent
    inputPeak: 0,
    periods: 0, resyncs: 0,
  };
}

// Circular matched filter over exactly one ping period. Returns the complex (analytic) output,
// whose magnitude is the echo envelope; 1.0 means "as loud as what was sent".
function matchedFilter(p, x) {
  const N = p.N, half = N >> 1, re = new Float64Array(N), im = new Float64Array(N);
  re.set(x);
  fft(re, im);
  for (let k = 1; k < half; k++) {
    const a = re[k], b = im[k], c = p.rre[k], d = p.rim[k];
    re[k] = 2 * (a * c + b * d);      // 2·X·conj(R), positive frequencies only,
    im[k] = -2 * (b * c - a * d);     // conjugated so a forward FFT inverts it
  }
  re[0] = im[0] = 0;
  for (let k = half; k < N; k++) re[k] = im[k] = 0;
  fft(re, im);
  const s = 1 / (N * p.energy);
  for (let i = 0; i < N; i++) { re[i] *= s; im[i] *= -s; }
  return { re, im };
}

// One period of microphone samples → complex echo profile, aligned to the direct speaker→mic
// path and divided by it, so index 0 is always 1+0j and index i is i/sr seconds later.
// Returns null while there is nothing usable yet.
function alignedProfile(p, x) {
  p.periods++;
  if (p.periods <= 2) return null; // first periods hold a partial ping

  let inPeak = 0;
  for (let i = 0; i < x.length; i++) { const a = Math.abs(x[i]); if (a > inPeak) inPeak = a; }
  p.inputPeak = inPeak;

  const { re, im } = matchedFilter(p, x);
  const N = p.N;
  let best = 0, idx = 0;
  for (let i = 0; i < N; i++) { const m = re[i] * re[i] + im[i] * im[i]; if (m > best) { best = m; idx = i; } }
  if (best === 0) return null;

  // The direct path is by far the strongest arrival and never moves. If it does, audio glitched.
  const d = Math.abs(idx - p.p0), circ = Math.min(d, N - d);
  let resynced = false;
  if (p.p0 < 0 || circ > 2) {
    if (p.p0 >= 0) p.resyncs++;
    p.p0 = idx;
    resynced = true;
  }
  const dr = re[p.p0], di = im[p.p0], dm = dr * dr + di * di;
  if (dm === 0) return null;
  p.directGain = Math.sqrt(dm);

  const M = p.M, zr = new Float64Array(M), zi = new Float64Array(M);
  for (let i = 0; i < M; i++) {
    const j = (p.p0 + i) % N, a = re[j], b = im[j];
    zr[i] = (a * dr + b * di) / dm;
    zi[i] = (b * dr - a * di) / dm;
  }
  return { zr, zi, resynced };
}

/* ---------- Sources ---------- */

const WORKLET = `
class Cap extends AudioWorkletProcessor {
  constructor(o) { super(); this.N = o.processorOptions.N; this.buf = new Float32Array(this.N); this.pos = 0; }
  process(inputs) {
    const c = inputs[0][0];
    if (!c) return true;
    this.buf.set(c, this.pos);
    this.pos += c.length;
    if (this.pos >= this.N) {
      this.port.postMessage(this.buf, [this.buf.buffer]);
      this.buf = new Float32Array(this.N);
      this.pos = 0;
    }
    return true;
  }
}
registerProcessor('cap', Cap);`;

// Pings from one speaker channel and calls onProfile(proc, profile) once per ping.
async function startAudio({ N, band, channel, onProfile }) {
  const stream = await navigator.mediaDevices.getUserMedia({
    audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false }, video: false,
  });
  let ctx;
  try { ctx = new AudioContext({ sampleRate: 48000, latencyHint: 'interactive' }); }
  catch { ctx = new AudioContext(); }
  const stop = () => { stream.getTracks().forEach((t) => t.stop()); ctx.close().catch(() => {}); };
  try {
    await ctx.resume();
    await ctx.audioWorklet.addModule(URL.createObjectURL(new Blob([WORKLET], { type: 'application/javascript' })));
    const sr = ctx.sampleRate, [f0, f1] = BANDS[band];
    const chirp = makeChirp(sr, f0, Math.min(f1, sr / 2 - 500), CHIRP_SEC);
    const proc = createProc(N, sr, chirp);

    const cap = new AudioWorkletNode(ctx, 'cap', {
      numberOfInputs: 1, numberOfOutputs: 1, outputChannelCount: [1],
      channelCount: 1, channelCountMode: 'explicit', processorOptions: { N },
    });
    cap.port.onmessage = (e) => { const prof = alignedProfile(proc, e.data); if (prof) onProfile(proc, prof); };
    const mute = ctx.createGain();
    mute.gain.value = 0;
    ctx.createMediaStreamSource(stream).connect(cap);
    cap.connect(mute); mute.connect(ctx.destination);

    // One ping per loop of an N-sample buffer: the period is exact to the sample.
    const buf = ctx.createBuffer(2, N, sr), data = buf.getChannelData(channel);
    for (let i = 0; i < chirp.length; i++) data[i] = AMPLITUDE * chirp[i];
    const ping = ctx.createBufferSource();
    ping.buffer = buf; ping.loop = true;
    ping.connect(ctx.destination);
    ping.start();
    return { proc, stop };
  } catch (e) { stop(); throw e; }
}

// Synthetic input (?sim) so processing and display can be checked without a microphone.
// echoes(t) returns [[rangeMetres, gainRelativeToDirect], ...] for virtual time t.
function startSim({ N, band, echoes, onProfile, tickMs }) {
  const sr = 48000, [f0, f1] = BANDS[band], chirp = makeChirp(sr, f0, f1, CHIRP_SEC);
  const proc = createProc(N, sr, chirp);
  const add = (x, delay, gain) => { for (let i = 0; i < chirp.length; i++) x[(delay + i) % N] += gain * chirp[i]; };
  let t = 0;
  const timer = setInterval(() => {
    t += N / sr;
    const x = new Float32Array(N);
    for (let i = 0; i < N; i++) x[i] = (Math.random() - 0.5) * 2e-3;
    add(x, 700, 0.4);                                   // direct path
    add(x, 700 + 9, 0.02); add(x, 700 + 31, 0.006);     // ringing / phone body
    for (const [r, g] of echoes(t)) add(x, 700 + Math.round((r * 2 * sr) / C), 0.4 * g);
    const prof = alignedProfile(proc, x);
    if (prof) onProfile(proc, prof);
  }, tickMs ?? (N / sr) * 1000);
  return { proc, stop: () => clearInterval(timer) };
}

/* ---------- Drawing helpers ---------- */

const HEAT = [[0, 0, 4], [60, 15, 100], [165, 45, 95], [240, 120, 30], [252, 240, 150]];

// Writes the colour for t in [0,1] into an RGBA array at offset o.
function heat(t, data, o) {
  const u = Math.min(1, Math.max(0, t)) * (HEAT.length - 1);
  const i = Math.min(HEAT.length - 2, Math.floor(u)), f = u - i, a = HEAT[i], b = HEAT[i + 1];
  data[o] = a[0] + f * (b[0] - a[0]);
  data[o + 1] = a[1] + f * (b[1] - a[1]);
  data[o + 2] = a[2] + f * (b[2] - a[2]);
  data[o + 3] = 255;
}

function fitCanvas(cv) {
  const dpr = window.devicePixelRatio || 1;
  const w = Math.round(cv.clientWidth * dpr), h = Math.round(cv.clientHeight * dpr);
  if (cv.width !== w || cv.height !== h) { cv.width = w; cv.height = h; }
  return dpr;
}
