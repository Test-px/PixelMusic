package com.saurav.pixelmusic.audiolab.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

@UnstableApi
class AudioSpectrum {

    @Volatile private var lastAskedNs = 0L

    private var sampleRate = 0
    private var channels = 0
    private var encoding = C.ENCODING_INVALID
    @Volatile private var streamOffsetUs = 0L

    private val pending = FloatArray(FftSize)
    private var filled = 0
    private var pendingStartUs = Long.MIN_VALUE

    private val re = FloatArray(FftSize)
    private val im = FloatArray(FftSize)
    private val hann = FloatArray(FftSize) { i -> (0.5 - 0.5 * cos(2.0 * PI * i / (FftSize - 1))).toFloat() }
    private val cosTable = FloatArray(FftSize / 2) { i -> cos(2.0 * PI * i / FftSize).toFloat() }
    private val sinTable = FloatArray(FftSize / 2) { i -> sin(2.0 * PI * i / FftSize).toFloat() }
    private val reversed = IntArray(FftSize).also { table ->
        val bits = log2(FftSize.toDouble()).toInt()
        for (i in table.indices) table[i] = Integer.reverse(i) ushr (32 - bits)
    }

    private var bandsFor = 0
    private val bandLo = FloatArray(Bands)
    private val bandHi = FloatArray(Bands)
    private val bandTilt = FloatArray(Bands)

    private val lock = Any()
    private val times = LongArray(History) { Long.MIN_VALUE }
    private val frames = Array(History) { FloatArray(Bands) }
    private var head = 0

    fun configure(format: Format) {
        synchronized(lock) { clear() }
        if (format.sampleMimeType != MimeTypes.AUDIO_RAW) {
            encoding = C.ENCODING_INVALID
            return
        }
        sampleRate = format.sampleRate
        channels = format.channelCount
        encoding = format.pcmEncoding
    }

    fun onStreamOffset(offsetUs: Long) { streamOffsetUs = offsetUs }

    fun flush() {
        synchronized(lock) { clear() }
    }

    fun onBuffer(buffer: ByteBuffer, presentationTimeUs: Long) {
        if (System.nanoTime() - lastAskedNs > ListenWindowNs) {
            filled = 0
            pendingStartUs = Long.MIN_VALUE
            return
        }
        val rate = sampleRate
        val ch = channels
        val bytes = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> return
        }
        if (rate <= 0 || ch <= 0) return
        if (bandsFor != rate) placeBands(rate)

        val startUs = presentationTimeUs - streamOffsetUs
        val frameCount = buffer.remaining() / (bytes * ch)
        val expected = if (pendingStartUs == Long.MIN_VALUE) Long.MIN_VALUE else pendingStartUs + filled * 1_000_000L / rate
        if (expected == Long.MIN_VALUE || kotlin.math.abs(startUs - expected) > 80_000L) {
            filled = 0
            pendingStartUs = startUs
        }
        val base = buffer.position()
        val frameBytes = bytes * ch
        for (f in 0 until frameCount) {
            var sum = 0f
            val at = base + f * frameBytes
            for (c in 0 until ch) {
                val i = at + c * bytes
                sum += when (encoding) {
                    C.ENCODING_PCM_16BIT -> buffer.getShort(i) / 32768f
                    C.ENCODING_PCM_FLOAT -> buffer.getFloat(i)
                    C.ENCODING_PCM_32BIT -> buffer.getInt(i) / 2147483648f
                    else -> ((buffer.get(i).toInt() and 0xFF) or ((buffer.get(i + 1).toInt() and 0xFF) shl 8) or (buffer.get(i + 2).toInt() shl 16)) / 8388608f
                }
            }
            pending[filled++] = sum / ch
            if (filled == FftSize) {
                analyse(pendingStartUs + (FftSize / 2) * 1_000_000L / rate)
                System.arraycopy(pending, Hop, pending, 0, FftSize - Hop)
                filled = FftSize - Hop
                pendingStartUs += Hop * 1_000_000L / rate
            }
        }
    }

    fun read(positionMs: Long, out: FloatArray): Boolean {
        lastAskedNs = System.nanoTime()
        java.util.Arrays.fill(out, 0f)
        synchronized(lock) {
            var before = -1
            var after = -1
            for (i in 0 until History) {
                val t = times[i]
                if (t == Long.MIN_VALUE) continue
                if (t <= positionMs && (before < 0 || t > times[before])) before = i
                if (t >= positionMs && (after < 0 || t < times[after])) after = i
            }
            val a = if (before >= 0) before else after
            val b = if (after >= 0) after else before
            if (a < 0 || b < 0) return false
            if (positionMs - times[a] > StaleMs && times[b] - positionMs > StaleMs) return false
            val span = (times[b] - times[a]).toFloat()
            val t = if (span > 0f) ((positionMs - times[a]) / span).coerceIn(0f, 1f) else 0f
            val fa = frames[a]
            val fb = frames[b]
            for (k in out.indices) {
                val x = if (out.size == 1) 0f else k * (Bands - 1f) / (out.size - 1f)
                val i0 = x.toInt().coerceAtMost(Bands - 1)
                val i1 = (i0 + 1).coerceAtMost(Bands - 1)
                val u = x - i0
                val va = fa[i0] + (fa[i1] - fa[i0]) * u
                val vb = fb[i0] + (fb[i1] - fb[i0]) * u
                out[k] = va + (vb - va) * t
            }
            return true
        }
    }

    private fun clear() {
        java.util.Arrays.fill(times, Long.MIN_VALUE)
        head = 0
        filled = 0
        pendingStartUs = Long.MIN_VALUE
    }

    private fun placeBands(rate: Int) {
        bandsFor = rate
        val binHz = rate.toFloat() / FftSize
        val high = minOf(HighHz, rate / 2f * 0.95f)
        val ratio = (high / LowHz).toDouble()
        for (b in 0 until Bands) {
            val lo = LowHz * ratio.pow(b.toDouble() / Bands).toFloat()
            val hi = LowHz * ratio.pow((b + 1.0) / Bands).toFloat()
            bandLo[b] = lo / binHz
            bandHi[b] = hi / binHz
            val centre = sqrt(lo * hi)
            bandTilt[b] = 3.5f * (ln(centre / 1000f) / ln(2f))
        }
    }

    private fun analyse(centreUs: Long) {
        for (i in 0 until FftSize) {
            val j = reversed[i]
            re[j] = pending[i] * hann[i]
            im[j] = 0f
        }
        fft()
        val frame: FloatArray
        synchronized(lock) {
            times[head] = Long.MIN_VALUE
            frame = frames[head]
        }
        val scale = 4f / FftSize
        for (b in 0 until Bands) {
            val lo = bandLo[b]
            val hi = bandHi[b]
            var peak = 0f
            if (hi - lo < 1f) {
                val x = (lo + hi) / 2f
                val i0 = x.toInt().coerceIn(1, FftSize / 2 - 2)
                val u = x - i0
                peak = magnitude(i0) * (1f - u) + magnitude(i0 + 1) * u
            } else {
                val from = lo.toInt().coerceIn(1, FftSize / 2 - 1)
                val to = hi.toInt().coerceIn(from, FftSize / 2 - 1)
                for (i in from..to) peak = maxOf(peak, magnitude(i))
            }
            val db = 20f * log10((peak * scale).coerceAtLeast(1e-6f)) + bandTilt[b]
            frame[b] = ((db - FloorDb) / (CeilingDb - FloorDb)).coerceIn(0f, 1f)
        }
        synchronized(lock) {
            times[head] = centreUs / 1000L
            head = (head + 1) % History
        }
    }

    private fun magnitude(i: Int): Float = sqrt(re[i] * re[i] + im[i] * im[i])

    private fun fft() {
        var size = 2
        while (size <= FftSize) {
            val half = size / 2
            val step = FftSize / size
            var start = 0
            while (start < FftSize) {
                var k = 0
                for (j in start until start + half) {
                    val c = cosTable[k]
                    val s = -sinTable[k]
                    val l = j + half
                    val tr = re[l] * c - im[l] * s
                    val ti = re[l] * s + im[l] * c
                    re[l] = re[j] - tr
                    im[l] = im[j] - ti
                    re[j] += tr
                    im[j] += ti
                    k += step
                }
                start += size
            }
            size *= 2
        }
    }

    companion object {
        const val Bands = 40
        private const val FftSize = 2048
        private const val Hop = 1024
        private const val History = 160
        private const val ListenWindowNs = 1_500_000_000L
        private const val StaleMs = 250L
        private const val LowHz = 45f
        private const val HighHz = 15_000f
        private const val FloorDb = -62f
        private const val CeilingDb = -6f
    }
}
