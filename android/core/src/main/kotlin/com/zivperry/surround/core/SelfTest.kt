package com.zivperry.surround.core

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale

class Check(val name: String, val passed: Boolean, val detail: String)

/**
 * @param digest a fingerprint of the numbers the core produced on fixed synthetic input.
 * The phone and the computer run the same code; equal digests mean bit-identical output.
 */
class SelfTestReport(val checks: List<Check>, val digest: String) {
    val passed: Boolean get() = checks.all { it.passed }
}

/**
 * Checks the core against synthetic input with known answers. It runs anywhere the core
 * runs, so the app and the command-line tool can both show it.
 */
object SelfTest {
    private const val SAMPLE_RATE = 48_000
    private const val WALL_DELAY = 140 // samples; 0.5002 m
    private const val PINGS = 8

    fun run(): SelfTestReport {
        val checks = ArrayList<Check>()
        val digest = MessageDigest.getInstance("SHA-256")

        checks += fftMatchesDirectTransform()

        val spec = SignalSpec.PROTOTYPE
        val chirp = Signals.reference(spec, SAMPLE_RATE)
        val wallRangeM = WALL_DELAY * Acoustics.SPEED_OF_SOUND / (2.0 * SAMPLE_RATE)
        val wallGain = Synthetic.wallGain(wallRangeM)

        // A wall half a metre away.
        run {
            val synthetic = Synthetic(chirp, spec.periodSamples, seed = 1)
            val profiler = EchoProfiler(chirp, spec.periodSamples, SAMPLE_RATE)
            val ranger = PrototypeRange(SAMPLE_RATE, profiler.profileLength)
            var profile: EchoProfile? = null
            var result: RangeResult? = null
            repeat(PINGS) {
                val p = profiler.push(synthetic.period(listOf(Arrival(WALL_DELAY, wallGain))))
                if (p != null) {
                    profile = p
                    result = ranger.push(p)
                }
            }
            val last = profile
            val found = result

            checks += Check(
                "profile: direct path is exactly 1",
                last != null && last.re[0] == 1.0 && last.im[0] == 0.0,
                if (last == null) "no profile" else "re = ${last.re[0]}, im = ${last.im[0]}",
            )

            val expectedDb = 20 * StrictMath.log10(wallGain)
            val gotDb = last?.levelDb(WALL_DELAY)
            checks += Check(
                "profile: echo level within 0.5 dB",
                gotDb != null && Math.abs(gotDb - expectedDb) <= 0.5,
                "expected ${fmt(expectedDb, 2)} dB, got ${gotDb?.let { fmt(it, 2) } ?: "none"} dB",
            )

            val distance = found?.distanceM
            checks += Check(
                "range: wall at ${fmt(wallRangeM, 4)} m within 2 mm",
                distance != null && Math.abs(distance - wallRangeM) <= 0.002,
                if (distance == null) "nothing found" else "got ${fmt(distance, 4)} m",
            )

            checks += Check(
                "integrity: direct path never moved",
                profiler.resyncs == 0 && profiler.directIndex == Synthetic.DIRECT_DELAY,
                "index ${profiler.directIndex}, shifts: ${profiler.resyncs}",
            )

            if (last != null) {
                digest.update(bytes(last.re))
                digest.update(bytes(last.im))
            }
            if (found != null) {
                digest.update(bytes(doubleArrayOf(found.distanceM ?: Double.NaN, found.levelDb ?: Double.NaN, found.noiseDb)))
            }
        }

        // Nothing in front of the phone.
        run {
            val synthetic = Synthetic(chirp, spec.periodSamples, seed = 2)
            val profiler = EchoProfiler(chirp, spec.periodSamples, SAMPLE_RATE)
            val ranger = PrototypeRange(SAMPLE_RATE, profiler.profileLength)
            var result: RangeResult? = null
            repeat(PINGS) {
                val p = profiler.push(synthetic.period(emptyList()))
                if (p != null) result = ranger.push(p)
            }
            val found = result
            checks += Check(
                "range: open space reports nothing",
                found != null && found.distanceM == null,
                when {
                    found == null -> "no result"
                    found.distanceM == null -> "nothing found, noise ${fmt(found.noiseDb, 1)} dB"
                    else -> "found ${fmt(found.distanceM, 4)} m"
                },
            )
            if (found != null) digest.update(bytes(doubleArrayOf(found.noiseDb)))
        }

        // A dropped block shifts the direct path and must be counted.
        run {
            val synthetic = Synthetic(chirp, spec.periodSamples, seed = 3)
            val profiler = EchoProfiler(chirp, spec.periodSamples, SAMPLE_RATE)
            repeat(4) { profiler.push(synthetic.period(emptyList())) }
            profiler.push(synthetic.period(emptyList(), directDelay = Synthetic.DIRECT_DELAY - 96))
            checks += Check(
                "integrity: a lost block is counted",
                profiler.resyncs == 1,
                "shifts counted: ${profiler.resyncs}",
            )
        }

        val hex = digest.digest().joinToString("") { String.format(Locale.ROOT, "%02x", it) }.substring(0, 16)
        return SelfTestReport(checks, hex)
    }

    private fun fftMatchesDirectTransform(): Check {
        val n = 64
        var state = 12345L
        fun next(): Double {
            state = state * 6364136223846793005L + 1442695040888963407L
            return (state ushr 11).toDouble() / (1L shl 53).toDouble() - 0.5
        }
        val xr = DoubleArray(n) { next() }
        val xi = DoubleArray(n) { next() }
        val re = xr.copyOf()
        val im = xi.copyOf()
        Fft.transform(re, im)
        var worst = 0.0
        for (k in 0 until n) {
            var sr = 0.0
            var si = 0.0
            for (t in 0 until n) {
                // k·t is reduced first, so the reference itself stays accurate at large angles.
                val ang = -2 * Math.PI * ((k * t) % n) / n
                val c = StrictMath.cos(ang)
                val s = StrictMath.sin(ang)
                sr += xr[t] * c - xi[t] * s
                si += xr[t] * s + xi[t] * c
            }
            worst = maxOf(worst, Math.abs(sr - re[k]), Math.abs(si - im[k]))
        }
        return Check("fft: matches the direct transform", worst < 1e-12, "largest difference ${String.format(Locale.ROOT, "%.1e", worst)}")
    }

    private fun bytes(values: DoubleArray): ByteArray {
        val buffer = ByteBuffer.allocate(values.size * 8)
        for (v in values) buffer.putDouble(v)
        return buffer.array()
    }

    // Locale.ROOT, so the text is the same on a phone set to any language.
    private fun fmt(v: Double, digits: Int): String = String.format(Locale.ROOT, "%.${digits}f", v)
}
