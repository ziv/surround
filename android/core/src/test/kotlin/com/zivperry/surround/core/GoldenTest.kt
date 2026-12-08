package com.zivperry.surround.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Kotlin core against the browser prototype: same input, same output.
 * The expected values were computed by the prototype's own JavaScript.
 *
 * The comparison is exact. The port keeps the prototype's order of operations and its 32-bit
 * tables, and both use the same reference implementation of sine, cosine and logarithm, so
 * every number agrees to the last bit.
 */
class GoldenTest {
    @Test
    fun chirpMatchesThePrototype() {
        val expected = Golden.floats("chirp.f32")
        val spec = SignalSpec.PROTOTYPE
        val got = Signals.linearChirp(Golden.SAMPLE_RATE, spec.f0Hz, spec.f1Hz, spec.durationS)
        assertEquals(expected.size, got.size)
        var worst = 0f
        for (i in expected.indices) worst = maxOf(worst, Math.abs(expected[i] - got[i]))
        println("golden chirp: largest difference $worst")
        assertTrue("chirp differs from the prototype by $worst", worst == 0f)
    }

    @Test
    fun wallHalfAMetreAway() = scenario("wall", expectFound = true)

    @Test
    fun wallInsideTheOwnEchoZone() = scenario("near", expectFound = true)

    @Test
    fun openSpace() = scenario("clear", expectFound = false)

    private fun scenario(name: String, expectFound: Boolean) {
        val chirp = Golden.floats("chirp.f32")
        val input = Golden.floats("$name.input.f32")
        val expectedProfile = Golden.doubles("$name.profile.f64")
        val expectedRange = Golden.doubles("$name.range.f64")
        val n = Golden.PERIOD
        val periods = input.size / n
        assertEquals(periods * 4, expectedRange.size)

        val profiler = EchoProfiler(chirp, n, Golden.SAMPLE_RATE)
        val ranger = PrototypeRange(Golden.SAMPLE_RATE, profiler.profileLength)
        var last: EchoProfile? = null
        var lastResult: RangeResult? = null
        var worstDistance = 0.0
        var worstLevel = 0.0

        for (p in 0 until periods) {
            val profile = profiler.push(input.copyOfRange(p * n, (p + 1) * n))
            assertEquals("period $p: profile present", expectedRange[p * 4] == 1.0, profile != null)
            if (profile == null) continue
            val result = ranger.push(profile)
            val distance = expectedRange[p * 4 + 1]
            val level = expectedRange[p * 4 + 2]
            assertEquals("period $p: something found", !distance.isNaN(), result.distanceM != null)
            result.distanceM?.let {
                worstDistance = maxOf(worstDistance, Math.abs(it - distance))
                assertEquals("period $p: distance", distance, it, 0.0)
            }
            result.levelDb?.let {
                worstLevel = maxOf(worstLevel, Math.abs(it - level))
                assertEquals("period $p: level", level, it, 0.0)
            }
            assertEquals("period $p: noise", expectedRange[p * 4 + 3], result.noiseDb, 0.0)
            last = profile
            lastResult = result
        }

        val profile = assertNotNull2(last)
        val m = profiler.profileLength
        assertEquals(2 * m, expectedProfile.size)
        var worstProfile = 0.0
        for (i in 0 until m) {
            worstProfile = maxOf(
                worstProfile,
                Math.abs(expectedProfile[i] - profile.re[i]),
                Math.abs(expectedProfile[m + i] - profile.im[i]),
            )
        }
        println("golden $name: largest difference profile $worstProfile, distance $worstDistance m, level $worstLevel dB")
        assertTrue("profile differs from the prototype by $worstProfile", worstProfile == 0.0)
        assertEquals(expectFound, assertNotNull2(lastResult).distanceM != null)
        assertEquals(0, profiler.resyncs)
    }

    private fun <T> assertNotNull2(value: T?): T {
        assertNotNull(value)
        return value!!
    }
}
