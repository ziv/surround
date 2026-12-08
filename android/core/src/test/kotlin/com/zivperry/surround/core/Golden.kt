package com.zivperry.surround.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads the files that `src/test/golden/generate.mjs` wrote from the browser prototype. */
internal object Golden {
    const val SAMPLE_RATE = 48_000
    const val PERIOD = 4096

    private fun buffer(name: String): ByteBuffer {
        val stream = Golden::class.java.getResourceAsStream("/golden/$name")
            ?: error("golden file $name is missing; run src/test/golden/generate.mjs")
        return ByteBuffer.wrap(stream.use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN)
    }

    fun floats(name: String): FloatArray {
        val b = buffer(name).asFloatBuffer()
        return FloatArray(b.remaining()).also { b.get(it) }
    }

    fun doubles(name: String): DoubleArray {
        val b = buffer(name).asDoubleBuffer()
        return DoubleArray(b.remaining()).also { b.get(it) }
    }
}
