package com.zivperry.surround.core

/** What [PrototypeRange] reports for one ping. [distanceM] and [levelDb] are null when nothing was found. */
class RangeResult(val distanceM: Double?, val levelDb: Double?, val noiseDb: Double)

/**
 * The nearest-obstacle estimator of the browser prototype, ported unchanged from
 * `prechecks/public/cane-detect.js` and frozen. It is the reference for Gate G0, where the
 * native app must reproduce the browser calibration. It is not the research detector.
 *
 * Every number comes from the wall calibration of 2026-12-07 (Galaxy S21, 10–18 kHz,
 * bottom loudspeaker). Levels are dB relative to the direct path:
 *  - a wall straight ahead returns −28 dB at 1 m and falls off as 1/distance (±1 dB);
 *  - the phone hears the shortest way to a surface, not the way it points;
 *  - the phone and the hand fill the first 25 cm with echoes of their own, which were the
 *    same to within 2 dB from one measurement to the next.
 *
 * The prototype kept its level tables in 32-bit floats; this port does the same, so the
 * two give the same answer for the same profile.
 *
 * @param profileLength samples per echo profile; index 0 is the direct path.
 */
class PrototypeRange(
    sampleRate: Int,
    private val profileLength: Int,
    speedOfSound: Double = Acoustics.SPEED_OF_SOUND,
) {
    /** Range covered by one profile sample, in metres. */
    val binM: Double = speedOfSound / (2 * sampleRate)

    // Samples that can hold an obstacle.
    private val n = minOf(profileLength - 1, Math.ceil(MAX_M / binM).toInt() + 2)
    private val iMin = maxOf(1, Math.ceil(MIN_M / binM).toInt())
    private val iMax = minOf(n - 1, Math.floor(MAX_M / binM).toInt())
    private val nOwn = minOf(n, Math.ceil(OWN_UNTIL_M / binM).toInt())
    private val noiseFrom = minOf(profileLength - 8, Math.floor(NOISE_FROM_M / binM).toInt())

    private val prior = FloatArray(nOwn) { ownLevelAt(it * binM).toFloat() }
    private val wall = FloatArray(n).also {
        for (i in 1 until n) it[i] = (WALL_AT_1M_DB - 20 * StrictMath.log10(i * binM) - WEAKER_DB).toFloat()
    }

    private var own = prior.copyOf()
    private val recent = ArrayDeque<DoubleArray>()
    private val noise = ArrayDeque<Double>()

    fun reset() {
        own = prior.copyOf()
        recent.clear()
        noise.clear()
    }

    /** One ping's complex echo profile in; the nearest obstacle, or none, out. */
    fun push(profile: EchoProfile): RangeResult = push(profile.re, profile.im)

    fun push(zr: DoubleArray, zi: DoubleArray): RangeResult {
        require(zr.size >= profileLength && zi.size >= profileLength) {
            "the profile has ${zr.size} samples, expected $profileLength"
        }
        val pow = DoubleArray(n) { zr[it] * zr[it] + zi[it] * zi[it] }
        val far = DoubleArray(maxOf(0, profileLength - noiseFrom)) {
            val i = noiseFrom + it
            zr[i] * zr[i] + zi[i] * zi[i]
        }
        far.sort()
        recent.addLast(pow)
        noise.addLast(if (far.isEmpty()) 0.0 else far[far.size shr 1])
        if (recent.size > AVERAGE) {
            recent.removeFirst()
            noise.removeFirst()
        }

        val db = FloatArray(n)
        for (i in 0 until n) {
            var s = 0.0
            for (p in recent) s += p[i]
            db[i] = (10 * StrictMath.log10(s / recent.size + 1e-16)).toFloat()
        }
        var noiseSum = 0.0
        for (v in noise) noiseSum += v
        val noiseDb = 10 * StrictMath.log10(noiseSum / noise.size + 1e-16)

        // The phone's own echoes shift a little with the grip, so follow them slowly, as a running
        // median. A wall held at one spot for half a minute would be learned too, hence the limit.
        for (i in 0 until nOwn) {
            own[i] = (own[i].toDouble() + if (db[i] > own[i]) OWN_STEP_DB else -OWN_STEP_DB).toFloat()
            own[i] = minOf(prior[i] + OWN_SWING_DB, maxOf(prior[i] - OWN_SWING_DB, own[i].toDouble())).toFloat()
        }

        var found = -1
        for (i in iMin..iMax) {
            if (i + 1 >= n) continue
            if (!(db[i] > db[i - 1] && db[i] >= db[i + 1])) continue
            val ownNeed = if (i < nOwn) own[i] + OWN_MARGIN_DB else Double.NEGATIVE_INFINITY
            val need = maxOf(wall[i].toDouble(), noiseDb + SNR_DB, ownNeed)
            if (db[i] >= need) {
                found = i
                break
            }
        }
        if (found < 0) return RangeResult(null, null, noiseDb)

        // Parabolic interpolation around the peak.
        val l = db[found - 1].toDouble()
        val r = db[found + 1].toDouble()
        val den = l - 2 * db[found].toDouble() + r
        val offset = if (den < 0) (0.5 * (l - r)) / den else 0.0
        return RangeResult((found + offset) * binM, db[found].toDouble(), noiseDb)
    }

    companion object {
        /** Nearer than this a wall cannot be told from the phone itself. */
        const val MIN_M = 0.08

        /** Beyond this the cane says "clear"; it also keeps the floor out. */
        const val MAX_M = 1.0

        /** Pings averaged, by power, before looking for an echo. */
        const val AVERAGE = 3
        const val WALL_AT_1M_DB = -28.0

        /** An obstacle may be this much weaker than a wall and still count. */
        const val WEAKER_DB = 12.0

        /** An obstacle must stand this far above the noise. */
        const val SNR_DB = 10.0

        /** What comes back from this far is taken as the noise level. */
        const val NOISE_FROM_M = 6.0

        /** How far above the phone's own echoes an obstacle must rise. */
        const val OWN_MARGIN_DB = 8.0

        /** The phone's own echoes matter up to here. */
        const val OWN_UNTIL_M = 0.35

        /** Per ping: how fast the learned own-echo level follows what is heard. */
        const val OWN_STEP_DB = 0.05

        /** How far the learned own-echo level may move from the calibrated one. */
        const val OWN_SWING_DB = 12.0

        /** The phone's own echoes as calibrated: metres and dB. */
        private val OWN = arrayOf(
            doubleArrayOf(0.03, -4.0), doubleArrayOf(0.05, -10.0), doubleArrayOf(0.07, -13.0),
            doubleArrayOf(0.09, -22.0), doubleArrayOf(0.11, -24.0), doubleArrayOf(0.13, -34.0),
            doubleArrayOf(0.15, -33.0), doubleArrayOf(0.19, -35.0), doubleArrayOf(0.21, -40.0),
            doubleArrayOf(0.23, -40.0), doubleArrayOf(0.25, -49.0), doubleArrayOf(0.29, -53.0),
            doubleArrayOf(0.35, -60.0),
        )

        /** The calibrated own-echo level at [m] metres, interpolated linearly. */
        fun ownLevelAt(m: Double): Double {
            val t = OWN
            if (m <= t[0][0]) return t[0][1]
            for (k in 1 until t.size) {
                if (m <= t[k][0]) {
                    return t[k - 1][1] + ((m - t[k - 1][0]) / (t[k][0] - t[k - 1][0])) * (t[k][1] - t[k - 1][1])
                }
            }
            return t[t.size - 1][1]
        }
    }
}
