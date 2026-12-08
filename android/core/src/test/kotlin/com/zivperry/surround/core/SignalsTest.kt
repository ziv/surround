package com.zivperry.surround.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalsTest {
    private val sampleRate = 48_000

    @Test
    fun prototypeChirpHasTheExpectedShape() {
        val spec = SignalSpec.PROTOTYPE
        val chirp = Signals.reference(spec, sampleRate)
        assertEquals(1440, chirp.size)
        assertEquals(0f, chirp.first(), 0f)
        assertEquals(0f, chirp.last(), 1e-6f)
        assertTrue(chirp.all { Math.abs(it) <= 1f })
        assertTrue("the envelope reaches full scale", chirp.maxOf { Math.abs(it) } > 0.95f)
    }

    @Test
    fun compressedChirpIsAsNarrowAsItsBandwidthAllows() {
        // The chirp's power spectrum is close to a squared Hann window over 8 kHz, whose
        // inverse transform is 1.9 / bandwidth wide at half power: 11.6 samples at 48 kHz.
        val spec = SignalSpec.PROTOTYPE
        val chirp = Signals.reference(spec, sampleRate)
        val profiler = EchoProfiler(chirp, spec.periodSamples, sampleRate)
        val (re, im) = profiler.matchedFilter(chirp.copyOf(spec.periodSamples))
        val power = DoubleArray(spec.periodSamples) { re[it] * re[it] + im[it] * im[it] }
        assertEquals("a signal matched with itself peaks at 1", 1.0, power[0], 1e-6)
        assertEquals(0, power.indices.maxByOrNull { power[it] })
        val aboveHalf = power.count { it >= 0.5 }
        assertTrue("half-power width was $aboveHalf samples", aboveHalf in 9..14)
    }

    @Test
    fun sweepStaysInsideItsBand() {
        val f0 = 1_000.0
        val f1 = 8_000.0
        val sweep = Signals.exponentialSweep(sampleRate, f0, f1, 1.0)
        assertEquals(sampleRate, sweep.size)
        assertEquals(0f, sweep.first(), 0f)
        assertEquals(0f, sweep.last(), 1e-6f)
        assertTrue(sweep.all { Math.abs(it) <= 1f })

        val n = 65_536
        val re = DoubleArray(n) { if (it < sweep.size) sweep[it].toDouble() else 0.0 }
        val im = DoubleArray(n)
        Fft.transform(re, im)
        var inBand = 0.0
        var total = 0.0
        for (k in 0 until n / 2) {
            val p = re[k] * re[k] + im[k] * im[k]
            val f = k.toDouble() * sampleRate / n
            total += p
            if (f in f0 * 0.98..f1 * 1.02) inBand += p
        }
        assertTrue("only ${inBand / total} of the energy is in the band", inBand / total > 0.99)
    }

    @Test
    fun sweepSpendsEqualTimePerOctave() {
        // Three octaves in three seconds: each second holds one octave, so the number of
        // zero crossings doubles from one second to the next.
        val sweep = Signals.exponentialSweep(sampleRate, 1_000.0, 8_000.0, 3.0, fadeS = 0.0)
        fun crossings(second: Int): Int {
            var c = 0
            for (i in second * sampleRate + 1 until (second + 1) * sampleRate) {
                if ((sweep[i - 1] < 0f) != (sweep[i] < 0f)) c++
            }
            return c
        }
        val first = crossings(0)
        assertEquals(2.0, crossings(1).toDouble() / first, 0.01)
        assertEquals(4.0, crossings(2).toDouble() / first, 0.02)
    }

    @Test
    fun toneLandsOnItsFrequency() {
        val n = 4096
        val tone = Signals.tone(sampleRate, 6_000.0, n.toDouble() / sampleRate, fadeS = 0.0)
        assertEquals(n, tone.size)
        val re = DoubleArray(n) { tone[it].toDouble() }
        val im = DoubleArray(n)
        Fft.transform(re, im)
        val peak = (0 until n / 2).maxByOrNull { re[it] * re[it] + im[it] * im[it] }
        assertEquals(512, peak) // 6 kHz · 4096 / 48 kHz
    }

    @Test
    fun renderPutsTheSignalAtTheStartOfThePeriod() {
        val spec = SignalSpec.PROTOTYPE
        val period = Signals.render(spec, sampleRate)
        assertEquals(4096, period.size)
        assertEquals(0.8, spec.amplitude, 1e-12)
        val peak = period.maxOf { Math.abs(it) }
        assertTrue("peak was $peak", peak > 0.76f && peak <= 0.8f + 1e-6f)
        assertTrue("silence after the chirp", (1440 until 4096).all { period[it] == 0f })
    }

    @Test
    fun silenceIsSilent() {
        val period = Signals.render(SignalSpec(SignalKind.SILENCE, periodSamples = 1024), sampleRate)
        assertEquals(1024, period.size)
        assertTrue(period.all { it == 0f })
    }

    @Test
    fun rejectsSignalsThatCannotBePlayed() {
        val tooLong = SignalSpec.PROTOTYPE.copy(durationS = 0.1)
        assertThrows(IllegalArgumentException::class.java) { Signals.render(tooLong, sampleRate) }
        val aboveNyquist = SignalSpec.PROTOTYPE.copy(f1Hz = 30_000.0)
        assertThrows(IllegalArgumentException::class.java) { Signals.render(aboveNyquist, sampleRate) }
        assertThrows(IllegalArgumentException::class.java) { Signals.exponentialSweep(sampleRate, 0.0, 8_000.0, 1.0) }
    }
}
