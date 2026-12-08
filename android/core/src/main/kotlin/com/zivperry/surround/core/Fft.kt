package com.zivperry.surround.core

/**
 * In-place radix-2 FFT, ported from the browser prototype (`prechecks/public/fft.js`).
 *
 * Sine and cosine come from [StrictMath], so the phone and the computer use the same
 * twiddle factors and give the same output for the same input.
 */
object Fft {
    fun isPowerOfTwo(n: Int): Boolean = n > 0 && (n and (n - 1)) == 0

    /** Forward transform of the complex sequence [re] + i·[im]. The length must be a power of two. */
    fun transform(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        require(im.size == n) { "re and im differ in length: $n and ${im.size}" }
        require(isPowerOfTwo(n)) { "length $n is not a power of two" }

        // Bit-reversal permutation.
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }

        var len = 2
        while (len <= n) {
            val ang = (-2 * Math.PI) / len
            val wr = StrictMath.cos(ang)
            val wi = StrictMath.sin(ang)
            val half = len shr 1
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until half) {
                    val a = i + k
                    val b = a + half
                    val xr = re[b] * cr - im[b] * ci
                    val xi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                    val t = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = t
                }
                i += len
            }
            len = len shl 1
        }
    }
}
