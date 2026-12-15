package com.saurav.pixelmusic.audiolab.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import com.saurav.pixelmusic.data.service.player.AudioDecoderPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

data class StreamFacts(
    val codec: String? = null,
    val sampleRate: Int? = null,
) {
    companion object {
        fun codecOf(sampleMime: String?, codecs: String?): String? {
            val c = codecs?.lowercase().orEmpty()
            val m = sampleMime?.lowercase().orEmpty()
            return when {
                "flac" in m || "flac" in c -> "FLAC"
                "alac" in m || "alac" in c -> "ALAC"
                "opus" in m || "opus" in c -> "Opus"
                "vorbis" in m -> "Vorbis"
                "mp4a.40" in c || "aac" in m || "mp4a" in m -> "AAC"
                "mpeg" in m || "mp3" in c -> "MP3"
                "wav" in m || "raw" in m -> "PCM"
                else -> sampleMime?.substringAfter('/')?.uppercase()
            }
        }
    }
}

data class StreamDetails(
    val sampleMime: String? = null,
    val codecs: String? = null,
    val sampleRate: Int? = null,
    val sourceBitDepth: Int? = null,
    val channels: Int? = null,
    val decodedEncoding: Int = C.ENCODING_INVALID,
    val decodedSampleRate: Int? = null,
    val decodedChannels: Int? = null,
    val resampledFrom: Int? = null,
    val resampledTo: Int? = null,
    val dithered: Boolean = false,
)

@UnstableApi
@Singleton
class StreamInspector @Inject constructor() {
    private val _details = MutableStateFlow(StreamDetails())
    val details: StateFlow<StreamDetails> = _details.asStateFlow()

    fun onSourceFormat(format: Format) {
        _details.update {
            it.copy(
                sampleMime = format.sampleMimeType,
                codecs = format.codecs,
                sampleRate = format.sampleRate.takeIf { r -> r > 0 },
                sourceBitDepth = AudioDecoderPolicy.sourceBitDepth(format),
                channels = format.channelCount.takeIf { c -> c > 0 },
            )
        }
    }

    fun onSinkConfigured(format: Format) {
        _details.update {
            it.copy(
                decodedEncoding = format.pcmEncoding,
                decodedSampleRate = format.sampleRate.takeIf { r -> r > 0 },
                decodedChannels = format.channelCount.takeIf { c -> c > 0 },
            )
        }
    }

    fun onProcessing(resampler: SincResampler?, dithered: Boolean) {
        _details.update {
            it.copy(
                resampledFrom = resampler?.inRate,
                resampledTo = resampler?.outRate,
                dithered = dithered,
            )
        }
    }

    fun reset() {
        _details.value = StreamDetails()
    }
}
