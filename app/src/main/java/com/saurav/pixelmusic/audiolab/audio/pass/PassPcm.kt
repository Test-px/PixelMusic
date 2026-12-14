// PassPcm.kt

package com.saurav.pixelmusic.audiolab.audio.pass

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import com.saurav.pixelmusic.data.service.player.AudioDecoderPolicy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@UnstableApi
internal object PassPcm {

    val Encodings = setOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT)

    fun bytesPerSample(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_24BIT -> 3
        else -> 4
    }

    fun sourceBits(encoding: Int, source: Format?): Int =
        AudioDecoderPolicy.sourceBitDepth(source) ?: sourceBits(encoding, source?.pcmEncoding)

    fun sourceBits(encoding: Int, fileEncoding: Int?): Int = when (fileEncoding) {
        C.ENCODING_PCM_16BIT -> 16
        C.ENCODING_PCM_24BIT -> 24
        C.ENCODING_PCM_32BIT -> 32
        else -> when (encoding) {
            C.ENCODING_PCM_16BIT -> 16
            C.ENCODING_PCM_32BIT -> 32
            else -> 24
        }
    }

    fun convert(
        input: ByteBuffer,
        encoding: Int,
        channels: Int,
        sourceBits: Int,
        outBits: Int,
        output: ByteBuffer,
        muted: Boolean,
        meter: SampleMeter? = null,
        gain: Float = 1f,
        dither: Tpdf? = null,
    ): Boolean {
        input.order(ByteOrder.LITTLE_ENDIAN)
        output.order(ByteOrder.LITTLE_ENDIAN)
        val inBytes = bytesPerSample(encoding)
        val samples = minOf(input.remaining() / (inBytes * channels), output.remaining() / (outBits / 8 * channels)) * channels
        val floatScale = (1L shl (minOf(sourceBits, 24) - 1)).toDouble()
        val floatShift = 32 - minOf(sourceBits, 24)
        val ceiling = SampleMeter.ceilingFor(minOf(sourceBits, containerBits(encoding)))
        var channel = 0
        var exact = true
        repeat(samples) {
            val sample = when (encoding) {
                C.ENCODING_PCM_16BIT -> input.short.toInt() shl 16
                C.ENCODING_PCM_24BIT -> {
                    val low = input.get().toInt() and 0xff
                    val mid = input.get().toInt() and 0xff
                    val high = input.get().toInt()
                    ((high shl 16) or (mid shl 8) or low) shl 8
                }
                C.ENCODING_PCM_32BIT -> input.int
                else -> {
                    val value = input.float.toDouble()
                    if (!value.isFinite()) {
                        0
                    } else {
                        val step = (value * floatScale).roundToLong().coerceIn(-floatScale.toLong(), floatScale.toLong() - 1)
                        if (exact && abs(value * floatScale - step) > 1e-3) exact = false
                        step.toInt() shl floatShift
                    }
                }
            }
            meter?.take(sample, channel, ceiling)
            if (++channel == channels) channel = 0
            val out = when {
                muted || gain <= 0f -> 0
                gain < 1f && dither != null -> turnedDown(sample, gain, outBits, dither)
                else -> sample
            }
            put(output, out, outBits)
        }
        return exact
    }

    private fun turnedDown(sample: Int, gain: Float, outBits: Int, dither: Tpdf): Int {
        val depth = minOf(outBits, 24)
        val shift = 32 - depth
        val step = ((sample shr shift) * gain + dither.next()).roundToInt().coerceIn(-(1 shl (depth - 1)), (1 shl (depth - 1)) - 1)
        return step shl shift
    }

    fun toPlanes(input: ByteBuffer, encoding: Int, channels: Int, sourceBits: Int, frames: Int, planes: Array<FloatArray>, meter: SampleMeter?) {
        input.order(ByteOrder.LITTLE_ENDIAN)
        val depth = minOf(sourceBits, 24)
        val floatScale = (1L shl (depth - 1)).toDouble()
        val ceiling = SampleMeter.ceilingFor(minOf(sourceBits, containerBits(encoding)))
        for (i in 0 until frames) {
            for (c in 0 until channels) {
                val value: Float
                val sample: Int
                when (encoding) {
                    C.ENCODING_PCM_16BIT -> {
                        sample = input.short.toInt() shl 16
                        value = (sample / FullScale).toFloat()
                    }
                    C.ENCODING_PCM_24BIT -> {
                        val low = input.get().toInt() and 0xff
                        val mid = input.get().toInt() and 0xff
                        val high = input.get().toInt()
                        sample = ((high shl 16) or (mid shl 8) or low) shl 8
                        value = (sample / FullScale).toFloat()
                    }
                    C.ENCODING_PCM_32BIT -> {
                        sample = input.int
                        value = (sample / FullScale).toFloat()
                    }
                    else -> {
                        val read = input.float
                        value = if (read.isFinite()) read else 0f
                        val step = (value * floatScale).roundToLong().coerceIn(-floatScale.toLong(), floatScale.toLong() - 1)
                        sample = step.toInt() shl (32 - depth)
                    }
                }
                meter?.take(sample, c, ceiling)
                planes[c][i] = value
            }
        }
    }

    fun fromPlanes(planes: Array<FloatArray>, frames: Int, channels: Int, outBits: Int, output: ByteBuffer, muted: Boolean, dither: Tpdf, gain: Float = 1f) {
        output.order(ByteOrder.LITTLE_ENDIAN)
        val depth = minOf(outBits, 24)
        val scale = (1L shl (depth - 1)).toFloat() * gain
        val low = -(1 shl (depth - 1))
        val high = (1 shl (depth - 1)) - 1
        for (i in 0 until frames) {
            for (c in 0 until channels) {
                val v = planes[c][i]
                val step = if (muted || gain <= 0f || !v.isFinite()) 0 else (v * scale + dither.next()).roundToInt().coerceIn(low, high)
                put(output, step shl (32 - depth), outBits)
            }
        }
    }

    class Tpdf {
        private var state = 0x2545F491

        fun next(): Float {
            state = state xor (state shl 13)
            state = state xor (state ushr 17)
            state = state xor (state shl 5)
            return ((state and 0xFFFF) - ((state ushr 16) and 0xFFFF)) / 65536f
        }
    }

    private const val FullScale = 2147483648.0

    private fun containerBits(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT -> 16
        C.ENCODING_PCM_32BIT -> 32
        else -> 24
    }

    private fun put(output: ByteBuffer, sample: Int, bits: Int) {
        when (bits) {
            16 -> output.putShort((sample shr 16).toShort())
            24 -> {
                output.put((sample shr 8).toByte())
                output.put((sample shr 16).toByte())
                output.put((sample shr 24).toByte())
            }
            else -> output.putInt(sample)
        }
    }
}
