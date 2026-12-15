package com.saurav.pixelmusic.audiolab.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.saurav.pixelmusic.audiolab.AudioFxService
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Applies the user's Exponential Volume curve and max volume cap smoothly in PCM space.
 * Combines with Android's STREAM_MUSIC volume so that the resulting net response follows
 * `limit * v^exponent` (giving finer low-volume control without clicks or zipper noise).
 */
@UnstableApi
class VolumeCurveAudioProcessor(private val service: AudioFxService) : BaseAudioProcessor() {
    private var smoothedGain = 1f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        if (inputAudioFormat.channelCount <= 0) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val byteCount = input.remaining()
        if (byteCount == 0) return

        val rate = inputAudioFormat.sampleRate
        val channels = inputAudioFormat.channelCount
        val targetGain = computeTargetGain()

        if (rate <= 0 || channels <= 0 || (targetGain >= 0.9999f && smoothedGain >= 0.9999f)) {
            smoothedGain = targetGain
            val output = replaceOutputBuffer(byteCount)
            output.put(input)
            output.flip()
            return
        }

        val smoothingStep = 1f / (rate * SmoothingSeconds).coerceAtLeast(1f)
        val output = replaceOutputBuffer(byteCount).order(ByteOrder.nativeOrder())

        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> {
                val frameBytes = channels * 2
                val frameCount = byteCount / frameBytes
                repeat(frameCount) {
                    smoothedGain = approach(smoothedGain, targetGain, smoothingStep)
                    val g = smoothedGain
                    repeat(channels) {
                        val sample = input.short.toInt()
                        val scaled = (sample * g).roundToInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        output.putShort(scaled.toShort())
                    }
                }
            }
            C.ENCODING_PCM_FLOAT -> {
                val frameBytes = channels * 4
                val frameCount = byteCount / frameBytes
                repeat(frameCount) {
                    smoothedGain = approach(smoothedGain, targetGain, smoothingStep)
                    val g = smoothedGain
                    repeat(channels) {
                        val sample = input.float
                        output.putFloat((sample * g).coerceIn(-1f, 1f))
                    }
                }
            }
        }
        if (input.hasRemaining()) {
            output.put(input)
        }
        output.flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        smoothedGain = computeTargetGain()
    }

    override fun onReset() {
        smoothedGain = 1f
    }

    private fun computeTargetGain(): Float {
        val curve = service.volumeCurve
        if (!curve.enabled) return 1f
        val v = service.systemVolumeFraction.coerceIn(0f, 1f)
        if (v <= 0.001f) return 0f
        return (curve.gain(v) / v).coerceIn(0f, 1f)
    }

    private fun approach(current: Float, target: Float, step: Float): Float = when {
        abs(target - current) <= step -> target
        target > current -> current + step
        else -> current - step
    }

    private companion object {
        const val SmoothingSeconds = 0.04f
    }
}
