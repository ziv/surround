package com.zivperry.surround.core

/** One arrival in a synthetic recording: [delaySamples] after the direct path, at [gainRelDirect] times its amplitude. */
class Arrival(val delaySamples: Int, val gainRelDirect: Double)

/**
 * Builds microphone periods with known content, so the processing can be checked without a
 * phone. It mirrors the simulator of the prototype (`startSim` in `core.js`): a direct path,
 * two small arrivals just after it that stand for ringing and the phone body, any number of
 * echoes, and uniform noise.
 *
 * The noise comes from a fixed generator, so every run gives the same samples on every machine.
 */
class Synthetic(
    private val reference: FloatArray,
    private val periodSamples: Int,
    seed: Long = 1,
) {
    private var state = seed

    /** Uniform in [0, 1), from a 64-bit linear congruential generator. */
    private fun nextUniform(): Double {
        state = state * 6364136223846793005L + 1442695040888963407L
        return (state ushr 11).toDouble() / (1L shl 53).toDouble()
    }

    private fun add(x: FloatArray, delay: Int, gain: Double) {
        for (i in reference.indices) {
            val j = (delay + i) % periodSamples
            x[j] = (x[j] + gain * reference[i]).toFloat()
        }
    }

    fun period(
        echoes: List<Arrival>,
        directDelay: Int = DIRECT_DELAY,
        directGain: Double = DIRECT_GAIN,
        noiseAmplitude: Double = NOISE_AMPLITUDE,
        ringing: Boolean = true,
    ): FloatArray {
        val x = FloatArray(periodSamples)
        for (i in x.indices) x[i] = ((nextUniform() - 0.5) * 2 * noiseAmplitude).toFloat()
        add(x, directDelay, directGain)
        if (ringing) {
            add(x, directDelay + 9, directGain * 0.05)
            add(x, directDelay + 31, directGain * 0.015)
        }
        for (e in echoes) add(x, directDelay + e.delaySamples, directGain * e.gainRelDirect)
        return x
    }

    companion object {
        const val DIRECT_DELAY = 700
        const val DIRECT_GAIN = 0.4
        const val NOISE_AMPLITUDE = 1e-3

        /** The gain of a wall at [rangeM] metres under the calibrated law: −28 dB at 1 m, falling as 1/r. */
        fun wallGain(rangeM: Double): Double =
            StrictMath.pow(10.0, PrototypeRange.WALL_AT_1M_DB / 20.0) / rangeM
    }
}
