package com.zivperry.surround.core

/**
 * The high-pass filter that walking and outdoor recordings pass through before they are stored,
 * so that no conversation is kept. It removes everything below 5.5 kHz by at least 78 dB and
 * leaves everything above 6.5 kHz unchanged, which is below every candidate sonar band.
 *
 * It is a linear-phase filter: every frequency is delayed by the same [delay] samples, so echo
 * ranges are unaffected. [process] removes that delay, and output sample i lines up with input
 * sample i. After [finish] the output is exactly as long as the input.
 *
 * Design: a windowed-sinc low-pass with a Kaiser window, subtracted from a unit impulse.
 */
class PrivacyFilter(
    val sampleRate: Int,
    val cutoffHz: Double = CUTOFF_HZ,
    taps: Int = TAPS,
    attenuationDb: Double = ATTENUATION_DB,
) {
    val coefficients: FloatArray
    val delay: Int = (taps - 1) / 2

    private val n = taps
    private val history = FloatArray(2 * taps)
    private var position = 0
    private var toSkip = delay

    init {
        require(taps % 2 == 1) { "the filter needs an odd number of taps, got $taps" }
        require(cutoffHz > 0 && cutoffHz < sampleRate / 2.0) { "a cutoff of $cutoffHz Hz does not fit $sampleRate Hz" }
        val beta = 0.1102 * (attenuationDb - 8.7)
        val fc = cutoffHz / sampleRate
        val low = DoubleArray(taps)
        var sum = 0.0
        for (i in 0 until taps) {
            val m = i - delay
            val sinc = if (m == 0) 2 * fc else StrictMath.sin(2 * Math.PI * fc * m) / (Math.PI * m)
            val r = m.toDouble() / delay
            val window = besselI0(beta * StrictMath.sqrt(1 - r * r)) / besselI0(beta)
            low[i] = sinc * window
            sum += low[i]
        }
        coefficients = FloatArray(taps) { i -> ((if (i == delay) 1.0 else 0.0) - low[i] / sum).toFloat() }
    }

    /**
     * Filters [count] samples of [input] into [output] and returns how many it wrote. The first
     * call writes [delay] fewer samples than it read; [finish] delivers them at the end.
     */
    fun process(input: FloatArray, count: Int, output: FloatArray): Int {
        var written = 0
        val h = coefficients
        for (i in 0 until count) {
            val x = input[i]
            history[position] = x
            history[position + n] = x
            position++
            if (position == n) position = 0
            if (toSkip > 0) {
                toSkip--
                continue
            }
            // history[position .. position + n - 1] holds the last n inputs, oldest first.
            var acc = 0f
            var j = position
            for (k in n - 1 downTo 0) acc += h[k] * history[j++]
            output[written++] = acc
        }
        return written
    }

    /**
     * Writes the last [delay] samples, for which the input after the end counts as silence, and
     * returns how many it wrote. [output] must hold at least [delay] samples.
     */
    fun finish(output: FloatArray): Int = process(FloatArray(delay), delay, output)

    /** Gain of the filter at [frequencyHz], in dB. */
    fun responseDb(frequencyHz: Double): Double {
        var re = 0.0
        var im = 0.0
        val w = 2 * Math.PI * frequencyHz / sampleRate
        for (k in coefficients.indices) {
            re += coefficients[k] * StrictMath.cos(w * k)
            im -= coefficients[k] * StrictMath.sin(w * k)
        }
        return 10 * StrictMath.log10(re * re + im * im + 1e-30)
    }

    companion object {
        const val CUTOFF_HZ = 6000.0
        const val TAPS = 255
        const val ATTENUATION_DB = 80.0

        /** Modified Bessel function of the first kind, order zero, by its power series. */
        private fun besselI0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            var k = 1
            while (term > sum * 1e-17) {
                term *= (x / (2 * k)) * (x / (2 * k))
                sum += term
                k++
            }
            return sum
        }
    }
}
