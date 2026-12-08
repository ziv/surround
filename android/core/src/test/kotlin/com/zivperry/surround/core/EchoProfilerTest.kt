package com.zivperry.surround.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoProfilerTest {
    private val sampleRate = 48_000
    private val spec = SignalSpec.PROTOTYPE
    private val chirp = Signals.reference(spec, sampleRate)

    private fun profiler() = EchoProfiler(chirp, spec.periodSamples, sampleRate)

    private fun synthetic(seed: Long = 1) = Synthetic(chirp, spec.periodSamples, seed)

    @Test
    fun firstTwoPeriodsAreSkipped() {
        val p = profiler()
        val s = synthetic()
        assertNull(p.push(s.period(emptyList())))
        assertNull(p.push(s.period(emptyList())))
        assertNotNull(p.push(s.period(emptyList())))
        assertEquals(3, p.periods)
    }

    @Test
    fun directPathIsTheReference() {
        val p = profiler()
        val s = synthetic()
        var profile: EchoProfile? = null
        repeat(4) { profile = p.push(s.period(emptyList())) }
        val last = profile!!
        assertEquals(1.0, last.re[0], 0.0)
        assertEquals(0.0, last.im[0], 0.0)
        assertEquals(Synthetic.DIRECT_DELAY, p.directIndex)
        assertEquals(Synthetic.DIRECT_GAIN, p.directGain, 0.01)
        assertEquals(2240, p.profileLength)
        assertEquals(2240, last.size)
        assertTrue(p.inputPeak > 0.3 && p.inputPeak < 0.5)
    }

    @Test
    fun echoAppearsAtItsDelayAndLevel() {
        val delay = 140 // 0.5002 m
        val gain = 0.08
        val p = profiler()
        val s = synthetic()
        var profile: EchoProfile? = null
        repeat(4) { profile = p.push(s.period(listOf(Arrival(delay, gain)))) }
        val last = profile!!
        val peak = (100..180).maxByOrNull { last.power(it) }
        assertEquals(delay, peak)
        assertEquals(20 * Math.log10(gain), last.levelDb(delay), 0.5)
        assertEquals(0.5002, delay * p.binMetres, 1e-4)
    }

    @Test
    fun aShiftOfTheDirectPathIsCounted() {
        val p = profiler()
        val s = synthetic()
        repeat(4) { p.push(s.period(emptyList())) }
        assertEquals(0, p.resyncs)

        // One sample of jitter is tolerated, as in the prototype.
        val jitter = p.push(s.period(emptyList(), directDelay = Synthetic.DIRECT_DELAY + 1))!!
        assertFalse(jitter.resynced)
        assertEquals(0, p.resyncs)

        // A lost block is not.
        val lost = p.push(s.period(emptyList(), directDelay = Synthetic.DIRECT_DELAY - 96))!!
        assertTrue(lost.resynced)
        assertEquals(1, p.resyncs)
        assertEquals(Synthetic.DIRECT_DELAY - 96, p.directIndex)
    }

    @Test
    fun peakPositionFollowsTheDirectPath() {
        val p = profiler()
        val s = synthetic()
        repeat(3) { p.push(s.period(emptyList(), ringing = false)) }
        assertEquals(Synthetic.DIRECT_DELAY.toDouble(), p.peakPosition, 0.02)
        p.push(s.period(emptyList(), directDelay = Synthetic.DIRECT_DELAY + 1, ringing = false))
        assertEquals(Synthetic.DIRECT_DELAY + 1.0, p.peakPosition, 0.02)
    }

    @Test
    fun silenceGivesNoProfile() {
        val p = profiler()
        repeat(3) { assertNull(p.push(FloatArray(spec.periodSamples))) }
    }

    @Test
    fun rejectsBadSizes() {
        assertThrows(IllegalArgumentException::class.java) { EchoProfiler(chirp, 4000, sampleRate) }
        assertThrows(IllegalArgumentException::class.java) { EchoProfiler(chirp, 1024, sampleRate) }
        assertThrows(IllegalArgumentException::class.java) { EchoProfiler(FloatArray(16), 4096, sampleRate) }
        val p = profiler()
        repeat(2) { p.push(FloatArray(spec.periodSamples)) }
        assertThrows(IllegalArgumentException::class.java) { p.push(FloatArray(100)) }
    }
}
