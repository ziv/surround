package com.zivperry.surround.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrototypeRangeTest {
    private val sampleRate = 48_000
    private val spec = SignalSpec.PROTOTYPE
    private val chirp = Signals.reference(spec, sampleRate)
    private val binM = Acoustics.SPEED_OF_SOUND / (2.0 * sampleRate)

    /** Runs eight pings with the given echoes and returns the last result. */
    private fun measure(echoes: List<Arrival>, seed: Long = 1): RangeResult {
        val synthetic = Synthetic(chirp, spec.periodSamples, seed)
        val profiler = EchoProfiler(chirp, spec.periodSamples, sampleRate)
        val ranger = PrototypeRange(sampleRate, profiler.profileLength)
        var result: RangeResult? = null
        repeat(8) {
            val profile = profiler.push(synthetic.period(echoes))
            if (profile != null) result = ranger.push(profile)
        }
        return result!!
    }

    @Test
    fun ownEchoTableIsInterpolated() {
        assertEquals(-4.0, PrototypeRange.ownLevelAt(0.0), 0.0)
        assertEquals(-4.0, PrototypeRange.ownLevelAt(0.03), 0.0)
        assertEquals(-7.0, PrototypeRange.ownLevelAt(0.04), 1e-9)
        assertEquals(-60.0, PrototypeRange.ownLevelAt(0.35), 0.0)
        assertEquals(-60.0, PrototypeRange.ownLevelAt(2.0), 0.0)
    }

    @Test
    fun findsAWallWithinTwoMillimetres() {
        for (delay in intArrayOf(56, 100, 140, 210, 270)) { // 0.20 m to 0.96 m
            val rangeM = delay * binM
            val result = measure(listOf(Arrival(delay, Synthetic.wallGain(rangeM))))
            val distance = result.distanceM
            assertNotNull("nothing found at $rangeM m", distance)
            assertEquals("wall at $rangeM m", rangeM, distance!!, 0.002)
            assertEquals(20 * Math.log10(Synthetic.wallGain(rangeM)), result.levelDb!!, 0.5)
        }
    }

    @Test
    fun reportsTheNearestOfTwoWalls() {
        val near = 100
        val far = 220
        val result = measure(
            listOf(Arrival(far, Synthetic.wallGain(far * binM)), Arrival(near, Synthetic.wallGain(near * binM))),
        )
        assertEquals(near * binM, result.distanceM!!, 0.002)
    }

    @Test
    fun openSpaceReportsNothing() {
        val result = measure(emptyList())
        assertNull(result.distanceM)
        assertNull(result.levelDb)
        assertTrue("noise was ${result.noiseDb} dB", result.noiseDb < -60)
    }

    @Test
    fun ignoresAnEchoFarWeakerThanAWall() {
        val delay = 140
        val weak = Synthetic.wallGain(delay * binM) * Math.pow(10.0, -20.0 / 20.0) // 20 dB below a wall
        assertNull(measure(listOf(Arrival(delay, weak))).distanceM)
    }

    @Test
    fun ignoresWhatLiesBeyondOneMetre() {
        val delay = 420 // 1.5 m
        assertNull(measure(listOf(Arrival(delay, Synthetic.wallGain(delay * binM)))).distanceM)
    }

    @Test
    fun resetForgetsEarlierPings() {
        val synthetic = Synthetic(chirp, spec.periodSamples, 5)
        val profiler = EchoProfiler(chirp, spec.periodSamples, sampleRate)
        val ranger = PrototypeRange(sampleRate, profiler.profileLength)
        val wall = listOf(Arrival(140, Synthetic.wallGain(140 * binM)))
        repeat(6) { profiler.push(synthetic.period(wall))?.let { ranger.push(it) } }
        ranger.reset()
        val result = ranger.push(profiler.push(synthetic.period(emptyList()))!!)
        assertNull("the wall from before the reset was still reported", result.distanceM)
    }
}
