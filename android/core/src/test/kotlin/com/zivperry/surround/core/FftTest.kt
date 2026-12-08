package com.zivperry.surround.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class FftTest {
    @Test
    fun matchesTheDirectTransform() {
        val n = 64
        val random = Random(7)
        val xr = DoubleArray(n) { random.nextDouble() - 0.5 }
        val xi = DoubleArray(n) { random.nextDouble() - 0.5 }
        val re = xr.copyOf()
        val im = xi.copyOf()
        Fft.transform(re, im)
        for (k in 0 until n) {
            var sr = 0.0
            var si = 0.0
            for (t in 0 until n) {
                val ang = -2 * Math.PI * ((k * t) % n) / n
                sr += xr[t] * Math.cos(ang) - xi[t] * Math.sin(ang)
                si += xr[t] * Math.sin(ang) + xi[t] * Math.cos(ang)
            }
            assertEquals("re[$k]", sr, re[k], 1e-12)
            assertEquals("im[$k]", si, im[k], 1e-12)
        }
    }

    @Test
    fun impulseHasAFlatSpectrum() {
        val re = DoubleArray(16).also { it[0] = 1.0 }
        val im = DoubleArray(16)
        Fft.transform(re, im)
        for (k in re.indices) {
            assertEquals(1.0, re[k], 1e-15)
            assertEquals(0.0, im[k], 1e-15)
        }
    }

    @Test
    fun transformingTwiceReversesAndScales() {
        val n = 32
        val random = Random(11)
        val x = DoubleArray(n) { random.nextDouble() }
        val re = x.copyOf()
        val im = DoubleArray(n)
        Fft.transform(re, im)
        Fft.transform(re, im)
        for (i in 0 until n) {
            assertEquals(n * x[(n - i) % n], re[i], 1e-11)
            assertEquals(0.0, im[i], 1e-11)
        }
    }

    @Test
    fun rejectsLengthsThatAreNotAPowerOfTwo() {
        assertTrue(Fft.isPowerOfTwo(4096))
        assertFalse(Fft.isPowerOfTwo(0))
        assertFalse(Fft.isPowerOfTwo(4000))
        assertThrows(IllegalArgumentException::class.java) { Fft.transform(DoubleArray(12), DoubleArray(12)) }
        assertThrows(IllegalArgumentException::class.java) { Fft.transform(DoubleArray(8), DoubleArray(16)) }
    }
}
