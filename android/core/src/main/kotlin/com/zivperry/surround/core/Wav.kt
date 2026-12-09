package com.zivperry.surround.core

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class WavEncoding(val bytesPerSample: Int, val formatTag: Int, val label: String) {
    PCM16(2, 1, "16-bit"),
    FLOAT32(4, 3, "float"),
}

/**
 * @param frames samples per channel.
 * @param complete false when the header's sizes were never filled in, which means the writer was
 * not closed; [frames] then comes from the file length.
 */
class WavInfo(
    val sampleRate: Int,
    val channels: Int,
    val encoding: WavEncoding,
    val frames: Long,
    val dataOffset: Long,
    val complete: Boolean,
) {
    val seconds: Double get() = frames.toDouble() / sampleRate
}

/** A whole WAV file in memory, samples interleaved by channel and scaled to ±1. */
class WavData(val info: WavInfo, val samples: FloatArray) {
    fun channel(index: Int): FloatArray {
        val c = info.channels
        require(index in 0 until c) { "the file has $c channels, asked for channel $index" }
        if (c == 1) return samples
        return FloatArray(samples.size / c) { samples[it * c + index] }
    }
}

/**
 * Writes a WAV file block by block. The sizes in the header are filled in by [close]; a file that
 * was never closed can still be read, and [WavInfo.complete] says so.
 */
class WavWriter(file: File, val sampleRate: Int, val channels: Int, val encoding: WavEncoding) : Closeable {
    private val out = RandomAccessFile(file, "rw")
    private val buffer = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
    private val headerBytes: Int
    private var samplesWritten = 0L
    private var closed = false

    val framesWritten: Long get() = samplesWritten / channels

    init {
        out.setLength(0)
        val header = header(0)
        headerBytes = header.size
        out.write(header)
    }

    fun write(samples: FloatArray, offset: Int = 0, count: Int = samples.size) {
        check(!closed) { "the WAV writer is closed" }
        for (i in offset until offset + count) {
            if (buffer.remaining() < 4) flush()
            when (encoding) {
                WavEncoding.FLOAT32 -> buffer.putFloat(samples[i])
                WavEncoding.PCM16 -> buffer.putShort(Wav.toPcm16(samples[i]))
            }
        }
        samplesWritten += count
    }

    override fun close() {
        if (closed) return
        closed = true
        flush()
        out.seek(0)
        out.write(header(samplesWritten))
        out.close()
    }

    private fun flush() {
        out.write(buffer.array(), 0, buffer.position())
        buffer.clear()
    }

    private fun header(samples: Long): ByteArray {
        val float = encoding == WavEncoding.FLOAT32
        val dataBytes = samples * encoding.bytesPerSample
        val fmtBytes = if (float) 18 else 16
        val size = 12 + 8 + fmtBytes + (if (float) 12 else 0) + 8
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt((size - 8 + dataBytes).toInt())
        b.put("WAVE".toByteArray(Charsets.US_ASCII))
        b.put("fmt ".toByteArray(Charsets.US_ASCII)).putInt(fmtBytes)
        b.putShort(encoding.formatTag.toShort()).putShort(channels.toShort())
        b.putInt(sampleRate).putInt(sampleRate * channels * encoding.bytesPerSample)
        b.putShort((channels * encoding.bytesPerSample).toShort()).putShort((encoding.bytesPerSample * 8).toShort())
        if (float) {
            // A float file carries an extension size of zero and a "fact" chunk with the frame count.
            b.putShort(0)
            b.put("fact".toByteArray(Charsets.US_ASCII)).putInt(4).putInt((samples / channels).toInt())
        }
        b.put("data".toByteArray(Charsets.US_ASCII)).putInt(dataBytes.toInt())
        return b.array()
    }
}

object Wav {
    /** Rounds to the nearest 16-bit step; samples captured as 16-bit come back unchanged. */
    fun toPcm16(v: Float): Short {
        val scaled = Math.round(v * 32768f)
        return scaled.coerceIn(-32768, 32767).toShort()
    }

    fun write(file: File, samples: FloatArray, sampleRate: Int, channels: Int, encoding: WavEncoding) {
        WavWriter(file, sampleRate, channels, encoding).use { it.write(samples) }
    }

    fun info(file: File): WavInfo = RandomAccessFile(file, "r").use { info(it, file) }

    /** Reads up to [maxFrames] frames starting at [firstFrame]. */
    fun read(file: File, firstFrame: Long = 0, maxFrames: Long = Long.MAX_VALUE): WavData {
        RandomAccessFile(file, "r").use { raf ->
            val info = info(raf, file)
            val frames = minOf(maxFrames, info.frames - firstFrame).coerceAtLeast(0)
            val count = Math.toIntExact(frames * info.channels)
            val bytes = ByteArray(count * info.encoding.bytesPerSample)
            raf.seek(info.dataOffset + firstFrame * info.channels * info.encoding.bytesPerSample)
            raf.readFully(bytes)
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val samples = FloatArray(count)
            when (info.encoding) {
                WavEncoding.FLOAT32 -> b.asFloatBuffer().get(samples)
                WavEncoding.PCM16 -> for (i in 0 until count) samples[i] = b.getShort() / 32768f
            }
            return WavData(info, samples)
        }
    }

    private fun info(raf: RandomAccessFile, file: File): WavInfo {
        val length = raf.length()
        val head = ByteArray(12)
        require(length >= 12) { "${file.name} is too short to be a WAV file" }
        raf.readFully(head)
        require(String(head, 0, 4, Charsets.US_ASCII) == "RIFF" && String(head, 8, 4, Charsets.US_ASCII) == "WAVE") {
            "${file.name} is not a WAV file"
        }
        var encoding: WavEncoding? = null
        var channels = 0
        var sampleRate = 0
        var position = 12L
        val chunk = ByteArray(8)
        while (position + 8 <= length) {
            raf.seek(position)
            raf.readFully(chunk)
            val id = String(chunk, 0, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(chunk, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
            val body = position + 8
            if (id == "fmt ") {
                val fmt = ByteArray(16)
                raf.readFully(fmt)
                val b = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                val tag = b.getShort().toInt() and 0xffff
                channels = b.getShort().toInt()
                sampleRate = b.getInt()
                b.getInt()
                b.getShort()
                val bits = b.getShort().toInt()
                encoding = when {
                    tag == 1 && bits == 16 -> WavEncoding.PCM16
                    tag == 3 && bits == 32 -> WavEncoding.FLOAT32
                    else -> throw IllegalArgumentException("${file.name}: format $tag with $bits bits is not supported")
                }
            } else if (id == "data") {
                val enc = encoding ?: throw IllegalArgumentException("${file.name}: the data comes before the format")
                val available = length - body
                // A size of zero with data after it means the writer was never closed.
                val complete = size in 1..available || (size == 0L && available == 0L)
                val bytes = if (complete) size else available
                return WavInfo(sampleRate, channels, enc, bytes / (enc.bytesPerSample * channels), body, complete)
            }
            position = body + size + (size and 1)
        }
        throw IllegalArgumentException("${file.name} has no data chunk")
    }
}
