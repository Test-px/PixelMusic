// NativeFlacRenderer.kt

package com.saurav.pixelmusic.audiolab.audio.flac

import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.TraceUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.decoder.CryptoConfig
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DecoderAudioRenderer

/** audio pass's native mode decodes flac itself with libflac; any other time it steps aside and the phone's own decoder takes flac */
@UnstableApi
internal open class NativeFlacRenderer(
    eventHandler: Handler?,
    eventListener: AudioRendererEventListener?,
    audioSink: AudioSink,
    private val enabled: () -> Boolean,
) : DecoderAudioRenderer<NativeFlacDecoder>(eventHandler, eventListener, audioSink) {

    protected open fun onSourceFormat(format: Format) {}

    override fun getName() = "NativeFlacRenderer"

    override fun supportsFormatInternal(format: Format): Int {
        if (!MimeTypes.AUDIO_FLAC.equals(format.sampleMimeType, ignoreCase = true)) return C.FORMAT_UNSUPPORTED_TYPE
        if (!enabled() || !NativeFlac.loaded) return C.FORMAT_UNSUPPORTED_TYPE
        val header = FlacHeader.of(format.initializationData) ?: return C.FORMAT_UNSUPPORTED_SUBTYPE
        if (!sinkSupportsFormat(header.pcmFormat)) return C.FORMAT_UNSUPPORTED_SUBTYPE
        if (format.cryptoType != C.CRYPTO_TYPE_NONE) return C.FORMAT_UNSUPPORTED_DRM
        return C.FORMAT_HANDLED
    }

    override fun createDecoder(format: Format, cryptoConfig: CryptoConfig?): NativeFlacDecoder {
        onSourceFormat(format)
        val header = FlacHeader.of(format.initializationData) ?: throw NativeFlacException("this song has no FLAC header")
        TraceUtil.beginSection("createNativeFlacDecoder")
        try {
            return NativeFlacDecoder(BufferCount, format.maxInputSize, header)
        } finally {
            TraceUtil.endSection()
        }
    }

    override fun getOutputFormat(decoder: NativeFlacDecoder): Format = Util.getPcmFormat(decoder.encoding, decoder.channels, decoder.sampleRate)

    private companion object {
        const val BufferCount = 16
    }
}
