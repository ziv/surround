package com.zivperry.surround.core

/** Physical constants shared by the core. */
object Acoustics {
    /** Speed of sound in air at about 20 °C, in metres per second. The prototype used the same value. */
    const val SPEED_OF_SOUND = 343.0
}

enum class SignalKind { CHIRP, SWEEP, TONE, SILENCE }

/**
 * A test signal, described by parameters only. [Signals.render] turns it into the exact
 * samples to play, so a recording can always be traced back to what was sent.
 *
 * @param kind CHIRP is a linear chirp with a Hann envelope; SWEEP is an exponential sine sweep.
 * @param f0Hz start frequency. For TONE it is the tone frequency and [f1Hz] is ignored.
 * @param durationS length of the signal itself, which starts at sample 0 of the period.
 * @param periodSamples length of one loop of the playback buffer, in samples.
 * @param amplitudeDbfs peak level relative to full scale; 0 is the loudest the format allows.
 * @param repeats how many periods to play; 0 means until stopped.
 */
data class SignalSpec(
    val kind: SignalKind,
    val f0Hz: Double = 0.0,
    val f1Hz: Double = 0.0,
    val durationS: Double = 0.0,
    val periodSamples: Int,
    val amplitudeDbfs: Double = 0.0,
    val repeats: Int = 0,
) {
    /** Linear peak amplitude, 1.0 at full scale. */
    val amplitude: Double get() = StrictMath.pow(10.0, amplitudeDbfs / 20.0)

    companion object {
        /** The signal of the browser prototype: 10–18 kHz, 30 ms, one ping per 4096 samples, amplitude 0.8. */
        val PROTOTYPE = SignalSpec(
            kind = SignalKind.CHIRP,
            f0Hz = 10_000.0,
            f1Hz = 18_000.0,
            durationS = 0.03,
            periodSamples = 4096,
            amplitudeDbfs = 20 * StrictMath.log10(0.8),
        )
    }
}

object Signals {
    /**
     * Linear chirp with a Hann envelope and peak 1. The taper keeps range sidelobes low.
     * Ported from `makeChirp` in the prototype.
     */
    fun linearChirp(sampleRate: Int, f0Hz: Double, f1Hz: Double, durationS: Double): FloatArray {
        val n = sampleCount(sampleRate, durationS)
        require(n >= 2) { "a chirp of $durationS s at $sampleRate Hz has fewer than two samples" }
        val out = FloatArray(n)
        val k = (f1Hz - f0Hz) / durationS
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            val w = 0.5 - 0.5 * StrictMath.cos((2 * Math.PI * i) / (n - 1))
            out[i] = (w * StrictMath.sin(2 * Math.PI * (f0Hz * t + 0.5 * k * t * t))).toFloat()
        }
        return out
    }

    /**
     * Exponential sine sweep with peak 1 and a short raised-cosine fade at each end.
     * Its harmonics separate in time after deconvolution, which the response measurement uses.
     */
    fun exponentialSweep(
        sampleRate: Int,
        f0Hz: Double,
        f1Hz: Double,
        durationS: Double,
        fadeS: Double = defaultFade(durationS),
    ): FloatArray {
        require(f0Hz > 0 && f1Hz > f0Hz) { "a sweep needs 0 < f0 < f1, got $f0Hz and $f1Hz" }
        val n = sampleCount(sampleRate, durationS)
        val out = FloatArray(n)
        val l = durationS / StrictMath.log(f1Hz / f0Hz)
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            val phase = 2 * Math.PI * f0Hz * l * (StrictMath.exp(t / l) - 1)
            out[i] = StrictMath.sin(phase).toFloat()
        }
        applyFades(out, sampleCount(sampleRate, fadeS))
        return out
    }

    /** Sine tone with peak 1 and a short raised-cosine fade at each end. */
    fun tone(sampleRate: Int, fHz: Double, durationS: Double, fadeS: Double = defaultFade(durationS)): FloatArray {
        val n = sampleCount(sampleRate, durationS)
        val out = FloatArray(n)
        for (i in 0 until n) {
            out[i] = StrictMath.sin(2 * Math.PI * fHz * i / sampleRate).toFloat()
        }
        applyFades(out, sampleCount(sampleRate, fadeS))
        return out
    }

    /** The signal at peak 1, without the period padding. This is the matched-filter reference. */
    fun reference(spec: SignalSpec, sampleRate: Int): FloatArray {
        require(spec.kind == SignalKind.SILENCE || spec.kind == SignalKind.TONE || spec.f1Hz <= sampleRate / 2.0) {
            "f1 = ${spec.f1Hz} Hz is above half the sample rate $sampleRate Hz"
        }
        return when (spec.kind) {
            SignalKind.CHIRP -> linearChirp(sampleRate, spec.f0Hz, spec.f1Hz, spec.durationS)
            SignalKind.SWEEP -> exponentialSweep(sampleRate, spec.f0Hz, spec.f1Hz, spec.durationS)
            SignalKind.TONE -> tone(sampleRate, spec.f0Hz, spec.durationS)
            SignalKind.SILENCE -> FloatArray(0)
        }
    }

    /** One period of the playback buffer: the signal at its amplitude, then silence. */
    fun render(spec: SignalSpec, sampleRate: Int): FloatArray {
        val ref = reference(spec, sampleRate)
        require(ref.size <= spec.periodSamples) {
            "the signal has ${ref.size} samples but the period has only ${spec.periodSamples}"
        }
        val out = FloatArray(spec.periodSamples)
        val a = spec.amplitude
        for (i in ref.indices) out[i] = (a * ref[i]).toFloat()
        return out
    }

    private fun sampleCount(sampleRate: Int, seconds: Double): Int = Math.round(seconds * sampleRate).toInt()

    private fun defaultFade(durationS: Double): Double = minOf(0.01, durationS / 10)

    private fun applyFades(x: FloatArray, fadeSamples: Int) {
        val f = minOf(fadeSamples, x.size / 2)
        for (i in 0 until f) {
            val w = (0.5 - 0.5 * StrictMath.cos(Math.PI * i / f)).toFloat()
            x[i] *= w
            x[x.size - 1 - i] *= w
        }
    }
}
