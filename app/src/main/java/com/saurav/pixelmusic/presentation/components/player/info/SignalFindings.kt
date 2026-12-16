package com.saurav.pixelmusic.presentation.components.player.info

import androidx.annotation.StringRes
import androidx.media3.common.C
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.audiolab.AudioOutputs
import com.saurav.pixelmusic.audiolab.AudioPassMode
import com.saurav.pixelmusic.audiolab.audio.StreamFacts
import com.saurav.pixelmusic.audiolab.audio.pass.AudioPass
import com.saurav.pixelmusic.audiolab.audio.pass.usesAAudio
import kotlin.math.roundToInt

/** below this the phone's or Pixel Music's volume counts as turned down */
internal const val FullVolume = 0.999f

/** how a stage or a check reads at a glance: fine, a plain fact, worth a look, or breaking the chain */
enum class SignalTone { GOOD, NEUTRAL, WARN, BAD }

/** what audio pass is doing for the song, next to the stats the cards already read */
data class PassFacts(
    val status: AudioPass.Status = AudioPass.Status.Off,
    /** the phone's music volume from 0 to 1, only read while an aaudio exclusive stream plays */
    val androidVolume: Float? = null,
    /** direct usb's own volume on the dac, or the one Pixel Music sets on bit-perfect output */
    val dacVolumeDb: Double? = null,
)

/** each part of the road the check looks at */
enum class SignalAspect(@StringRes val label: Int) {
    PATH(R.string.signal_check_path),
    PASSTHROUGH(R.string.audiopass_stat_label),
    SOURCE(R.string.signal_check_source),
    SAMPLES(R.string.signal_check_samples),
    DECODER(R.string.signal_check_decoder),
    RESAMPLING(R.string.signal_check_resampling),
    EFFECTS(R.string.signal_check_effects),
    VOLUME(R.string.signal_check_volume),
    DITHER(R.string.signal_check_dither),
    CLIPPING(R.string.signal_check_clipping),
    PEAK(R.string.signal_check_peak),
}

/** what one look found, how it reads, and the points it takes off the score */
enum class SignalFinding(val aspect: SignalAspect, val tone: SignalTone, val cost: Int) {
    PATH_BIT_PERFECT_USB(SignalAspect.PATH, SignalTone.GOOD, 0),
    PATH_DIRECT_USB(SignalAspect.PATH, SignalTone.GOOD, 0),
    PATH_DIRECT_LIBUSB(SignalAspect.PATH, SignalTone.GOOD, 0),
    PATH_AAUDIO_USB(SignalAspect.PATH, SignalTone.GOOD, 0),
    PATH_AAUDIO_DAC(SignalAspect.PATH, SignalTone.GOOD, 0),
    PATH_MIXER_BIT_PERFECT(SignalAspect.PATH, SignalTone.WARN, 10),
    PATH_MIXER_SONG_RATE(SignalAspect.PATH, SignalTone.WARN, 20),
    PATH_MIXER(SignalAspect.PATH, SignalTone.WARN, 25),
    PATH_BLUETOOTH(SignalAspect.PATH, SignalTone.BAD, 40),
    PATH_CASTING(SignalAspect.PATH, SignalTone.WARN, 30),
    PASSTHROUGH_NOTE(SignalAspect.PASSTHROUGH, SignalTone.NEUTRAL, 0),
    SOURCE_LOSSLESS(SignalAspect.SOURCE, SignalTone.GOOD, 0),
    SOURCE_LOSSY(SignalAspect.SOURCE, SignalTone.WARN, 20),
    SAMPLES_EXACT(SignalAspect.SAMPLES, SignalTone.GOOD, 0),
    SAMPLES_UNTOUCHED(SignalAspect.SAMPLES, SignalTone.GOOD, 0),
    SAMPLES_ROUNDED(SignalAspect.SAMPLES, SignalTone.WARN, 10),
    SAMPLES_RESHAPED(SignalAspect.SAMPLES, SignalTone.WARN, 15),
    SAMPLES_CONVERTED(SignalAspect.SAMPLES, SignalTone.NEUTRAL, 0),
    DECODER_EXACT(SignalAspect.DECODER, SignalTone.GOOD, 0),
    DECODER_CUT(SignalAspect.DECODER, SignalTone.WARN, 15),
    DECODER_RESHAPED(SignalAspect.DECODER, SignalTone.WARN, 15),
    SRC_BYPASSED(SignalAspect.RESAMPLING, SignalTone.GOOD, 0),
    SRC_PIXEL_MUSIC(SignalAspect.RESAMPLING, SignalTone.WARN, 8),
    SRC_ANDROID(SignalAspect.RESAMPLING, SignalTone.WARN, 20),
    SRC_STRETCH(SignalAspect.RESAMPLING, SignalTone.WARN, 25),
    SRC_UNKNOWN(SignalAspect.RESAMPLING, SignalTone.NEUTRAL, 0),
    EFFECTS_NONE(SignalAspect.EFFECTS, SignalTone.GOOD, 0),
    EFFECTS_ON(SignalAspect.EFFECTS, SignalTone.WARN, 15),
    VOLUME_DAC(SignalAspect.VOLUME, SignalTone.GOOD, 0),
    VOLUME_DAC_LEVEL(SignalAspect.VOLUME, SignalTone.GOOD, 0),
    VOLUME_FIXED(SignalAspect.VOLUME, SignalTone.NEUTRAL, 0),
    VOLUME_FULL(SignalAspect.VOLUME, SignalTone.GOOD, 0),
    VOLUME_ANDROID_SCALES(SignalAspect.VOLUME, SignalTone.WARN, 15),
    VOLUME_PIXEL_MUSIC(SignalAspect.VOLUME, SignalTone.WARN, 10),
    VOLUME_NORMALIZED(SignalAspect.VOLUME, SignalTone.WARN, 5),
    VOLUME_MIXER(SignalAspect.VOLUME, SignalTone.NEUTRAL, 0),
    DITHERED(SignalAspect.DITHER, SignalTone.WARN, 5),
    CLIPPING_CLEAN(SignalAspect.CLIPPING, SignalTone.GOOD, 0),
    CLIPPING_IN_RECORDING(SignalAspect.CLIPPING, SignalTone.NEUTRAL, 0),
    PEAK(SignalAspect.PEAK, SignalTone.NEUTRAL, 0),
}

/** one finding, with the numbers or names its words need */
data class SignalFound(val finding: SignalFinding, val args: List<Any> = emptyList())

/** the score out of 100 and what each look found, in the order the card lists them */
data class SignalVerdict(val score: Int, val found: List<SignalFound>)

/** what happens to the song's rate on its way out */
sealed interface Resampling {
    data object Bypassed : Resampling
    data class PixelMusic(val from: Int, val to: Int) : Resampling
    data class Android(val from: Int, val to: Int) : Resampling
    data object Stretch : Resampling
    data object Unknown : Resampling
}

/** the facts the chain and the check both lean on, worked out once */
internal class SignalRead(val input: StatsInput, val pass: PassFacts) {
    val details = input.details
    val effects = input.effects
    val playing = pass.status as? AudioPass.Status.Playing
    val codec = input.facts?.codec ?: StreamFacts.codecOf(details.sampleMime, details.codecs)
    val lossless = codec in LosslessCodecs
    val sourceRate = details.sampleRate ?: input.facts?.sampleRate ?: input.youtubeFormat?.sampleRate
    val sourceBits = details.sourceBitDepth?.takeIf { lossless }
    val casting = input.castingTo != null
    val bluetooth = input.device?.kind == AudioOutputs.Kind.BLUETOOTH

    val cutTo16 = lossless && (sourceBits ?: 0) > 16 && details.decodedEncoding == C.ENCODING_PCM_16BIT

    val reshaped = lossless && (
        (sourceRate != null && details.decodedSampleRate != null && details.decodedSampleRate != sourceRate) ||
            (details.channels != null && details.decodedChannels != null && details.decodedChannels != details.channels)
        )

    val androidScales = playing?.via?.usesAAudio == true && (pass.androidVolume ?: 1f) < FullVolume

    val pixelMusicScales = playing?.via == AudioPassMode.BIT_PERFECT && (pass.dacVolumeDb ?: 0.0) < 0.0

    val effectsOn = effects.equalizerBands != null || effects.spatial || effects.mono || effects.reverb || effects.loudness ||
        effects.volumeCurve || effects.transitions != null || effects.skipSilence || effects.haptics

    val resampling: Resampling = when {
        playing != null -> playing.resampledFrom?.let { Resampling.PixelMusic(it, playing.sampleRate) } ?: Resampling.Bypassed
        effects.speed != 1f || effects.pitch != 1f -> Resampling.Stretch
        details.resampledFrom != null && details.resampledTo != null -> Resampling.PixelMusic(details.resampledFrom, details.resampledTo)
        else -> {
            val inRate = details.decodedSampleRate ?: details.sampleRate
            val outRate = mixerOutRate(input)
            when {
                inRate == null || outRate == null -> Resampling.Unknown
                outRate != inRate -> Resampling.Android(inRate, outRate)
                else -> Resampling.Bypassed
            }
        }
    }

    fun path(): SignalFound {
        val p = playing
        val finding = when {
            p != null -> when (p.via) {
                AudioPassMode.BIT_PERFECT -> SignalFinding.PATH_BIT_PERFECT_USB
                AudioPassMode.DIRECT_USB -> if (p.libusb) SignalFinding.PATH_DIRECT_LIBUSB else SignalFinding.PATH_DIRECT_USB
                AudioPassMode.EXCLUSIVE_USB -> SignalFinding.PATH_AAUDIO_USB
                AudioPassMode.EXCLUSIVE_DAC -> SignalFinding.PATH_AAUDIO_DAC
                AudioPassMode.SONG_RATE, AudioPassMode.NATIVE -> SignalFinding.PATH_MIXER_SONG_RATE
            }
            casting -> return SignalFound(SignalFinding.PATH_CASTING, listOf(input.castingTo.orEmpty()))
            bluetooth -> SignalFinding.PATH_BLUETOOTH
            input.mixer?.bitPerfect == true -> SignalFinding.PATH_MIXER_BIT_PERFECT
            input.mixer != null -> SignalFinding.PATH_MIXER_SONG_RATE
            else -> SignalFinding.PATH_MIXER
        }
        return SignalFound(finding)
    }

    fun volume(): SignalFound {
        val p = playing
        if (p != null) {
            return when (p.via) {
                AudioPassMode.BIT_PERFECT -> if (pixelMusicScales) {
                    SignalFound(SignalFinding.VOLUME_PIXEL_MUSIC, listOf(percent(AudioPass.levelOf(AudioPass.SoftVolume.copy(currentDb = pass.dacVolumeDb ?: 0.0)))))
                } else {
                    SignalFound(SignalFinding.VOLUME_DAC)
                }
                AudioPassMode.DIRECT_USB -> pass.dacVolumeDb?.let { SignalFound(SignalFinding.VOLUME_DAC_LEVEL, listOf(it)) }
                    ?: SignalFound(SignalFinding.VOLUME_FIXED)
                AudioPassMode.EXCLUSIVE_USB, AudioPassMode.EXCLUSIVE_DAC ->
                    if (androidScales) SignalFound(SignalFinding.VOLUME_ANDROID_SCALES, listOf(percent(pass.androidVolume ?: 1f)))
                    else SignalFound(SignalFinding.VOLUME_FULL)
                AudioPassMode.SONG_RATE, AudioPassMode.NATIVE -> SignalFound(SignalFinding.VOLUME_MIXER)
            }
        }
        return when {
            input.playerVolume < FullVolume -> SignalFound(SignalFinding.VOLUME_PIXEL_MUSIC, listOf(percent(input.playerVolume)))
            effects.normalize -> SignalFound(SignalFinding.VOLUME_NORMALIZED)
            input.mixer?.bitPerfect == true -> SignalFound(SignalFinding.VOLUME_DAC)
            else -> SignalFound(SignalFinding.VOLUME_MIXER)
        }
    }

    private fun percent(level: Float): Int = (level * 100).roundToInt()
}

internal fun findSignal(input: StatsInput, pass: PassFacts, levels: AudioPass.Levels?): SignalVerdict {
    val read = SignalRead(input, pass)
    val found = ArrayList<SignalFound>()
    fun add(finding: SignalFinding, vararg args: Any) {
        found += SignalFound(finding, args.toList())
    }
    fun source() {
        val codec = read.codec ?: return
        when {
            !read.lossless -> add(SignalFinding.SOURCE_LOSSY, codec)
            read.sourceBits != null -> add(SignalFinding.SOURCE_LOSSLESS, read.sourceBits)
            else -> add(SignalFinding.SOURCE_LOSSLESS)
        }
    }

    val playing = read.playing
    when {
        playing != null -> {
            found += read.path()
            source()
            add(
                when {
                    playing.resampledFrom != null -> SignalFinding.SAMPLES_CONVERTED
                    !read.lossless -> SignalFinding.SAMPLES_UNTOUCHED
                    read.reshaped -> SignalFinding.SAMPLES_RESHAPED
                    !playing.exact -> SignalFinding.SAMPLES_ROUNDED
                    else -> SignalFinding.SAMPLES_EXACT
                },
            )
            when (val rs = read.resampling) {
                is Resampling.PixelMusic -> add(SignalFinding.SRC_PIXEL_MUSIC, rs.from, rs.to)
                else -> add(SignalFinding.SRC_BYPASSED)
            }
            add(SignalFinding.EFFECTS_NONE)
            found += read.volume()
            levels?.let {
                if (it.clips == 0) add(SignalFinding.CLIPPING_CLEAN) else add(SignalFinding.CLIPPING_IN_RECORDING, it.clips)
                it.peakDbfs?.let { db -> add(SignalFinding.PEAK, db) }
            }
        }
        read.casting -> {
            found += read.path()
            source()
        }
        else -> {
            found += read.path()
            input.passthrough?.let { add(SignalFinding.PASSTHROUGH_NOTE, it.second) }
            source()
            if (read.lossless && read.details.decodedEncoding != C.ENCODING_INVALID) {
                add(
                    when {
                        read.cutTo16 -> SignalFinding.DECODER_CUT
                        read.reshaped -> SignalFinding.DECODER_RESHAPED
                        else -> SignalFinding.DECODER_EXACT
                    },
                )
            }
            when (val rs = read.resampling) {
                Resampling.Bypassed -> add(SignalFinding.SRC_BYPASSED)
                is Resampling.PixelMusic -> add(SignalFinding.SRC_PIXEL_MUSIC, rs.from, rs.to)
                is Resampling.Android -> add(SignalFinding.SRC_ANDROID, rs.from, rs.to)
                Resampling.Stretch -> add(SignalFinding.SRC_STRETCH)
                Resampling.Unknown -> add(SignalFinding.SRC_UNKNOWN)
            }
            add(if (read.effectsOn) SignalFinding.EFFECTS_ON else SignalFinding.EFFECTS_NONE)
            found += read.volume()
            if (read.details.dithered) add(SignalFinding.DITHERED)
        }
    }
    val score = (100 - found.sumOf { it.finding.cost }).coerceIn(0, 100)
    return SignalVerdict(score, found)
}
