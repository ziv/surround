package com.zivperry.surround.core

/**
 * The complex echo profile of one ping. Index 0 is the direct loudspeaker-to-microphone
 * path and is always 1 + 0i; index i is i / sampleRate seconds later. A magnitude of 1
 * means "as loud as the direct path".
 */
class EchoProfile(val re: DoubleArray, val im: DoubleArray, val resynced: Boolean) {
    val size: Int get() = re.size

    fun power(i: Int): Double = re[i] * re[i] + im[i] * im[i]

    /** Level at index [i] in dB relative to the direct path. */
    fun levelDb(i: Int): Double = 10 * StrictMath.log10(power(i) + 1e-16)
}

/**
 * Turns one period of microphone samples into an [EchoProfile].
 *
 * The mathematics is that of the browser prototype (`createProc`, `matchedFilter` and
 * `alignedProfile` in `prechecks/public/core.js`): a circular matched filter over exactly
 * one ping period, aligned to the direct path and divided by it. Because the direct path
 * is the time and level reference, the unknown offset between playback and capture
 * does not matter.
 *
 * @param reference the signal that was played, at any amplitude, without period padding.
 * @param periodSamples length of one ping period; a power of two.
 * @param skipPeriods periods ignored at the start, because they may hold a partial ping.
 */
class EchoProfiler(
    reference: FloatArray,
    val periodSamples: Int,
    val sampleRate: Int,
    maxRangeM: Double = 8.0,
    val speedOfSound: Double = Acoustics.SPEED_OF_SOUND,
    private val skipPeriods: Int = 2,
) {
    private val n = periodSamples
    private val refRe = DoubleArray(n)
    private val refIm = DoubleArray(n)
    private val energy: Double

    /** Number of samples in each profile. */
    val profileLength: Int

    /** Range covered by one profile sample, in metres. */
    val binMetres: Double = speedOfSound / (2.0 * sampleRate)

    /** Where the direct path sits inside a period, or -1 before the first usable period. */
    var directIndex: Int = -1
        private set

    /** Amplitude of the direct path relative to what was sent. */
    var directGain: Double = 0.0
        private set

    /** Largest absolute input sample of the last period. */
    var inputPeak: Double = 0.0
        private set

    /** Periods pushed so far. */
    var periods: Int = 0
        private set

    /**
     * Times the direct path moved by more than two samples. The loudspeaker and the microphone
     * do not move relative to each other, so a shift means that audio samples were lost or inserted.
     */
    var resyncs: Int = 0
        private set

    /**
     * Where the strongest arrival of the last period sits, in samples, with the part of a
     * sample found by fitting a parabola to the peak. It should not change from one period
     * to the next; a slow change means that playback and capture run at different rates.
     */
    var peakPosition: Double = Double.NaN
        private set

    init {
        require(Fft.isPowerOfTwo(n)) { "the period of $n samples is not a power of two" }
        require(reference.size in 1..n) { "the reference has ${reference.size} samples, the period $n" }
        var e = 0.0
        for (i in reference.indices) {
            refRe[i] = reference[i].toDouble()
            e += reference[i].toDouble() * reference[i].toDouble()
        }
        require(e > 0) { "the reference signal is silent" }
        energy = e
        Fft.transform(refRe, refIm)
        profileLength = minOf(n - 64, Math.ceil((maxRangeM * 2 * sampleRate) / speedOfSound).toInt())
    }

    /**
     * Circular matched filter over one period. Returns the complex (analytic) output, whose
     * magnitude is the echo envelope; 1.0 means "as loud as what was sent".
     */
    fun matchedFilter(x: FloatArray): Pair<DoubleArray, DoubleArray> {
        require(x.size == n) { "expected one period of $n samples, got ${x.size}" }
        val half = n shr 1
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        for (i in 0 until n) re[i] = x[i].toDouble()
        Fft.transform(re, im)
        for (k in 1 until half) {
            val a = re[k]
            val b = im[k]
            val c = refRe[k]
            val d = refIm[k]
            re[k] = 2 * (a * c + b * d)      // 2·X·conj(R), positive frequencies only,
            im[k] = -2 * (b * c - a * d)     // conjugated so that a forward FFT inverts it
        }
        re[0] = 0.0
        im[0] = 0.0
        for (k in half until n) {
            re[k] = 0.0
            im[k] = 0.0
        }
        Fft.transform(re, im)
        val s = 1 / (n * energy)
        for (i in 0 until n) {
            re[i] *= s
            im[i] *= -s
        }
        return Pair(re, im)
    }

    /** One period of microphone samples in, the aligned profile out; null while nothing is usable yet. */
    fun push(x: FloatArray): EchoProfile? {
        periods++
        if (periods <= skipPeriods) return null

        var inPeak = 0.0
        for (v in x) {
            val a = Math.abs(v).toDouble()
            if (a > inPeak) inPeak = a
        }
        inputPeak = inPeak

        val (re, im) = matchedFilter(x)
        var best = 0.0
        var idx = 0
        for (i in 0 until n) {
            val m = re[i] * re[i] + im[i] * im[i]
            if (m > best) {
                best = m
                idx = i
            }
        }
        if (best == 0.0) return null
        peakPosition = idx + parabolicOffset(
            re[(idx + n - 1) % n], im[(idx + n - 1) % n], best, re[(idx + 1) % n], im[(idx + 1) % n],
        )

        // The direct path is by far the strongest arrival and never moves. If it does, audio glitched.
        val d = Math.abs(idx - directIndex)
        val circ = minOf(d, n - d)
        var resynced = false
        if (directIndex < 0 || circ > 2) {
            if (directIndex >= 0) resyncs++
            directIndex = idx
            resynced = true
        }
        val dr = re[directIndex]
        val di = im[directIndex]
        val dm = dr * dr + di * di
        if (dm == 0.0) return null
        directGain = Math.sqrt(dm)

        val m = profileLength
        val zr = DoubleArray(m)
        val zi = DoubleArray(m)
        for (i in 0 until m) {
            val j = (directIndex + i) % n
            val a = re[j]
            val b = im[j]
            zr[i] = (a * dr + b * di) / dm
            zi[i] = (b * dr - a * di) / dm
        }
        return EchoProfile(zr, zi, resynced)
    }

    /** Offset of the true peak from the centre sample, in samples, from the log power of its neighbours. */
    private fun parabolicOffset(lRe: Double, lIm: Double, centrePower: Double, rRe: Double, rIm: Double): Double {
        val l = StrictMath.log(lRe * lRe + lIm * lIm + 1e-300)
        val c = StrictMath.log(centrePower + 1e-300)
        val r = StrictMath.log(rRe * rRe + rIm * rIm + 1e-300)
        val den = l - 2 * c + r
        return if (den < 0) (0.5 * (l - r)) / den else 0.0
    }
}
