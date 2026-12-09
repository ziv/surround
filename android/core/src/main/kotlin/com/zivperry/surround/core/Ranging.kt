package com.zivperry.surround.core

import java.io.File

/**
 * What the range estimator said about one ping period.
 *
 * @param period number of the ping period within the recording, counted from 1.
 * @param directDb level of the direct path relative to what was sent.
 * @param distanceM the nearest obstacle, or null when the estimator found none.
 * @param levelDb level of that obstacle's echo relative to the direct path.
 * @param noiseDb the noise level the estimator worked with, relative to the direct path.
 */
class PingRange(
    val period: Int,
    val directDb: Double,
    val distanceM: Double?,
    val levelDb: Double?,
    val noiseDb: Double,
)

/**
 * The range of a whole recording.
 *
 * @param pings ping periods analysed; the warm-up is not among them.
 * @param found how many of them gave a distance.
 * @param distanceM the median of those distances. It is null when half of the pings or fewer
 * gave one: the recording then says "nothing within reach".
 * @param lowM the 5th percentile of the distances, and [highM] the 95th.
 * @param levelDb the median echo level of the pings that gave a distance.
 * @param noiseDb the median noise level of all pings.
 */
class RangeSummary(
    val pings: Int,
    val found: Int,
    val distanceM: Double?,
    val lowM: Double?,
    val highM: Double?,
    val levelDb: Double?,
    val noiseDb: Double?,
) {
    fun toJson(): Map<String, Any?> = linkedMapOf(
        "estimator" to RangeAnalyser.ESTIMATOR,
        "pings" to pings,
        "found" to found,
        "distance_m" to distanceM,
        "distance_p05_m" to lowM,
        "distance_p95_m" to highM,
        "level_db" to levelDb,
        "noise_db" to noiseDb,
    )

    companion object {
        fun fromJson(j: Map<String, Any?>) = RangeSummary(
            pings = j.int("pings") ?: 0,
            found = j.int("found") ?: 0,
            distanceM = j.num("distance_m"),
            lowM = j.num("distance_p05_m"),
            highM = j.num("distance_p95_m"),
            levelDb = j.num("level_db"),
            noiseDb = j.num("noise_db"),
        )

        fun of(pings: List<PingRange>): RangeSummary {
            val distances = pings.mapNotNull { it.distanceM }.sorted()
            val levels = pings.mapNotNull { it.levelDb }.sorted()
            val noise = pings.map { it.noiseDb }.sorted()
            val reports = distances.size * 2 > pings.size
            return RangeSummary(
                pings = pings.size,
                found = distances.size,
                distanceM = if (reports) median(distances) else null,
                lowM = if (reports) percentile(distances, 0.05) else null,
                highM = if (reports) percentile(distances, 0.95) else null,
                levelDb = if (reports) median(levels) else null,
                noiseDb = if (noise.isEmpty()) null else median(noise),
            )
        }

        private fun median(sorted: List<Double>): Double {
            val n = sorted.size
            return if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2
        }

        /** The value at the nearest rank, so it is always one of the measurements. */
        private fun percentile(sorted: List<Double>, p: Double): Double =
            sorted[Math.round(p * (sorted.size - 1)).toInt()]
    }
}

/**
 * Turns the echo profiles of a recording into its range: one [PingRange] per ping period from
 * the frozen prototype estimator, and the mean echo profile.
 *
 * The app runs it while it records and stores what it found. The command-line tool runs it
 * again over the stored samples, and the two results are compared. That comparison is the
 * second half of Gate G0.
 *
 * @param warmupPeriods ping periods at the start of the recording that are left out: the
 * loudspeaker amplifier has not reached its level yet.
 */
class RangeAnalyser(val sampleRate: Int, val profileLength: Int, val warmupPeriods: Int) {
    private val estimator = PrototypeRange(sampleRate, profileLength)
    private val power = DoubleArray(profileLength)

    val pings = ArrayList<PingRange>()

    /** Range covered by one profile sample, in metres. */
    val binM: Double get() = estimator.binM

    /** Takes the profile of ping period [period]; returns null for a period inside the warm-up. */
    fun push(period: Int, directDb: Double, profile: EchoProfile): PingRange? {
        if (period <= warmupPeriods) return null
        for (i in 0 until profileLength) power[i] += profile.power(i)
        val result = estimator.push(profile)
        val ping = PingRange(period, directDb, result.distanceM, result.levelDb, result.noiseDb)
        pings.add(ping)
        return ping
    }

    /** Mean echo power per profile sample over the analysed pings, in dB relative to the direct path. */
    fun meanLevelDb(): DoubleArray {
        val n = maxOf(1, pings.size)
        return DoubleArray(profileLength) { 10 * StrictMath.log10(power[it] / n + 1e-16) }
    }

    fun summary(): RangeSummary = RangeSummary.of(pings)

    companion object {
        /** The only estimator so far: [PrototypeRange], frozen as the browser prototype had it. */
        const val ESTIMATOR = "prototype"

        /** An analyser for the profiles that [tracker] produces, or null if its signal gives none. */
        fun forTracker(tracker: IntegrityTracker, warmupPeriods: Int): RangeAnalyser? =
            tracker.profiler?.let { RangeAnalyser(tracker.sampleRate, it.profileLength, warmupPeriods) }
    }
}

/**
 * How far two analyses of one recording are apart: the one the phone stored and the one
 * computed again from the stored samples.
 *
 * @param pings ping periods that both analyses hold.
 * @param unmatched ping periods that only one of them holds.
 * @param detectionDiffers ping periods where one found an obstacle and the other did not.
 * @param distanceM the largest difference in distance, and likewise [levelDb] and [noiseDb].
 * @param profileDb the largest difference between the two mean profiles, or null if one is missing.
 */
class Agreement(
    val pings: Int,
    val unmatched: Int,
    val detectionDiffers: Int,
    val distanceM: Double,
    val levelDb: Double,
    val noiseDb: Double,
    val profileDb: Double?,
) {
    /** True when every number is equal to the last bit. */
    val identical: Boolean
        get() = unmatched == 0 && detectionDiffers == 0 && distanceM == 0.0 && levelDb == 0.0 && noiseDb == 0.0 &&
            (profileDb == null || profileDb == 0.0)

    /** True when the two agree within the tolerances of the implementation plan. */
    val withinTolerance: Boolean
        get() = unmatched == 0 && detectionDiffers == 0 && distanceM <= DISTANCE_TOLERANCE_M &&
            levelDb <= LEVEL_TOLERANCE_DB && noiseDb <= LEVEL_TOLERANCE_DB

    companion object {
        const val DISTANCE_TOLERANCE_M = 1e-4
        const val LEVEL_TOLERANCE_DB = 0.01
    }
}

object Ranging {
    /** Runs the range analysis over the stored samples of [recording]. */
    fun analyse(recording: Recording): RangeAnalyser {
        val meta = recording.meta
        val spec = meta.signal
        val data = recording.rx()
        val tracker = IntegrityTracker(spec, data.info.sampleRate)
        val n = spec.periodSamples
        val analyser = RangeAnalyser.forTracker(tracker, meta.integrity.warmupFrames / n)
            ?: throw IllegalArgumentException("${meta.id} holds a ${spec.kind.name.lowercase()} signal, which gives no echo profile")
        val x = data.channel(0)
        val block = FloatArray(n)
        var offset = 0
        while (offset + n <= x.size) {
            System.arraycopy(x, offset, block, 0, n)
            tracker.push(block)?.let { analyser.push(tracker.blocks, tracker.gainDb, it) }
            offset += n
        }
        return analyser
    }

    fun compare(
        phone: List<PingRange>,
        computer: List<PingRange>,
        phoneProfile: DoubleArray? = null,
        computerProfile: DoubleArray? = null,
    ): Agreement {
        val other = computer.associateBy { it.period }
        var both = 0
        var detection = 0
        var distance = 0.0
        var level = 0.0
        var noise = 0.0
        for (a in phone) {
            val b = other[a.period] ?: continue
            both++
            if ((a.distanceM == null) != (b.distanceM == null)) detection++
            if (a.distanceM != null && b.distanceM != null) distance = maxOf(distance, Math.abs(a.distanceM - b.distanceM))
            if (a.levelDb != null && b.levelDb != null) level = maxOf(level, Math.abs(a.levelDb - b.levelDb))
            noise = maxOf(noise, Math.abs(a.noiseDb - b.noiseDb))
        }
        var profile: Double? = null
        if (phoneProfile != null && computerProfile != null) {
            var worst = if (phoneProfile.size == computerProfile.size) 0.0 else Double.POSITIVE_INFINITY
            for (i in 0 until minOf(phoneProfile.size, computerProfile.size)) {
                worst = maxOf(worst, Math.abs(phoneProfile[i] - computerProfile[i]))
            }
            profile = worst
        }
        return Agreement(both, phone.size + computer.size - 2 * both, detection, distance, level, noise, profile)
    }
}

/**
 * The two files in which the app stores its own range analysis. Numbers are written in full,
 * so reading a file gives back exactly the values that were computed.
 */
object RangeFiles {
    const val PINGS_HEADER = "period,direct_db,distance_m,level_db,noise_db"
    const val PROFILE_HEADER = "range_m,level_db"

    fun writePings(file: File, pings: List<PingRange>) {
        file.bufferedWriter().use { w ->
            w.write(PINGS_HEADER)
            w.write("\n")
            for (p in pings) {
                w.write("${p.period},${p.directDb},${p.distanceM ?: ""},${p.levelDb ?: ""},${p.noiseDb}\n")
            }
        }
    }

    fun readPings(file: File): List<PingRange> {
        val out = ArrayList<PingRange>()
        file.useLines { lines ->
            for (line in lines.drop(1)) {
                val f = line.split(',')
                if (f.size < 5) continue
                val period = f[0].toIntOrNull() ?: continue
                out.add(
                    PingRange(
                        period, f[1].toDoubleOrNull() ?: Double.NaN, f[2].toDoubleOrNull(), f[3].toDoubleOrNull(),
                        f[4].toDoubleOrNull() ?: Double.NaN,
                    ),
                )
            }
        }
        return out
    }

    fun writeProfile(file: File, binM: Double, levelDb: DoubleArray) {
        file.bufferedWriter().use { w ->
            w.write(PROFILE_HEADER)
            w.write("\n")
            for (i in levelDb.indices) w.write("${i * binM},${levelDb[i]}\n")
        }
    }

    /** The levels of a stored profile, one per profile sample. */
    fun readProfile(file: File): DoubleArray {
        val out = ArrayList<Double>()
        file.useLines { lines ->
            for (line in lines.drop(1)) {
                val f = line.split(',')
                if (f.size >= 2) f[1].toDoubleOrNull()?.let { out.add(it) }
            }
        }
        return out.toDoubleArray()
    }
}
