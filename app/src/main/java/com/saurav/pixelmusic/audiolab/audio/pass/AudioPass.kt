// AudioPass.kt

package com.saurav.pixelmusic.audiolab.audio.pass

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.saurav.pixelmusic.audiolab.AudioOutputs
import com.saurav.pixelmusic.audiolab.AudioPassMode
import com.saurav.pixelmusic.audiolab.audio.SincResampler
import com.saurav.pixelmusic.audiolab.audio.UsbDacReader
import com.saurav.pixelmusic.data.service.player.AudioDecoderPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.log10

class AudioPass(context: Context, private val outputs: AudioOutputs) {

    sealed interface Status {
        data object Off : Status
        data object Waiting : Status
        data class Playing(
            val mode: AudioPassMode,
            val device: String,
            val sampleRate: Int,
            val bits: Int,
            val sourceBits: Int,
            val lossless: Boolean,
            val exact: Boolean,
            val bufferFrames: Long = 0,
            val libusb: Boolean = false,
            val via: AudioPassMode = mode,
            val resampledFrom: Int? = null,
        ) : Status
        data class Fell(val mode: AudioPassMode, val sampleRate: Int, val sourceBits: Int) : Status
    }

    data class DacVolume(val minDb: Double, val maxDb: Double, val currentDb: Double)

    data class Levels(val peakDbfs: Float?, val clips: Int)

    enum class Skip { Busy, Format, Lossy, Decoded16, FellBefore, NoDac, NoUsbAccess, DacCantPlay }

    private val audio = context.getSystemService(AudioManager::class.java)
    internal val usb = UsbDacAccess(context) { bump() }

    private val _status = MutableStateFlow<Status>(Status.Off)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _skip = MutableStateFlow<Skip?>(null)
    val skip: StateFlow<Skip?> = _skip.asStateFlow()

    private val _dacVolume = MutableStateFlow<DacVolume?>(null)
    val dacVolume: StateFlow<DacVolume?> = _dacVolume.asStateFlow()

    private val _levels = MutableStateFlow<Levels?>(null)
    val levels: StateFlow<Levels?> = _levels.asStateFlow()

    val usbPermitted: StateFlow<Boolean?> get() = usb.permitted

    @Volatile private var enabled = false
    @Volatile var mode: AudioPassMode = AudioPassMode.Default
        private set
    @Volatile private var blocked = true
    @Volatile private var allowFixedVolume = false
    @Volatile private var driver = UsbDriver.PIXEL_MUSIC
    @Volatile private var everyRate = false

    @Volatile var generation = 0
        private set

    private var owner: Any? = null
    private var active: PassTransport? = null
    private var activeVia: AudioPassMode? = null
    private val failed = HashSet<String>()
    private val routeFailed = HashSet<String>()
    @Volatile private var directReleasedAt = 0L
    private val remembered = HashMap<String, Double>()
    @Volatile private var softVolumeDb: Double? = null
    private val volumeWork = Executors.newSingleThreadExecutor { Thread(it, "AudioPassVolume").apply { isDaemon = true } }
    private val pendingVolume = AtomicReference<Double?>(null)
    private val volumeListeners = mutableListOf<WeakReference<() -> Unit>>()

    init {
        usb.onDetached = { id -> synchronized(this) { (active as? UsbPass)?.takeIf { it.usbDeviceId == id }?.markUnplugged() } }
    }

    fun start() = usb.start()

    fun release() {
        usb.stop()
        volumeWork.shutdown()
    }

    @Synchronized
    fun update(enabled: Boolean, mode: AudioPassMode, blocked: Boolean, allowFixedVolume: Boolean, driver: UsbDriver = UsbDriver.PIXEL_MUSIC, everyRate: Boolean = false) {
        if (enabled == this.enabled && mode == this.mode && blocked == this.blocked && allowFixedVolume == this.allowFixedVolume && driver == this.driver && everyRate == this.everyRate) return
        if (mode != this.mode || allowFixedVolume != this.allowFixedVolume || driver != this.driver || everyRate != this.everyRate) {
            failed.clear()
            routeFailed.clear()
        }
        this.driver = driver
        this.everyRate = everyRate
        _skip.value = null
        this.enabled = enabled
        this.mode = mode
        this.blocked = blocked
        this.allowFixedVolume = allowFixedVolume
        if (engaged && (mode == AudioPassMode.DIRECT_USB || (mode == AudioPassMode.NATIVE && nativeWantsDirect()))) usb.requestPermission()
        if (owner == null) _status.value = if (engaged) Status.Waiting else Status.Off
        bump()
    }

    fun requestUsbPermission() = usb.requestPermission()

    private fun bump() {
        generation++
    }

    val engaged: Boolean get() = enabled && mode.exclusive && Build.VERSION.SDK_INT >= mode.minSdk && !blocked

    private val takesLossy: Boolean get() = mode == AudioPassMode.DIRECT_USB || mode == AudioPassMode.NATIVE

    val nativeDecoding: Boolean get() = enabled && mode == AudioPassMode.NATIVE

    fun wantsFloat(source: Format?): Boolean =
        engaged && (takesLossy || isLossless(source)) && AudioDecoderPolicy.shouldRequestFloat(source)

    @Synchronized
    internal fun canTake(format: Format, source: Format?, requester: Any): Boolean {
        if (!engaged) return false
        val skip = skipFor(format, source, requester)
        if (skip != _skip.value && skip != null) Timber.tag("AudioPass").i("$mode left a ${format.sampleRate} Hz song to android: $skip")
        _skip.value = skip
        return skip == null
    }

    private fun skipFor(format: Format, source: Format?, requester: Any): Skip? {
        if (owner != null && owner !== requester) return Skip.Busy
        if (format.sampleMimeType != MimeTypes.AUDIO_RAW || format.channelCount !in 1..2 || format.sampleRate <= 0) return Skip.Format
        if (format.pcmEncoding !in PassPcm.Encodings) return Skip.Format
        if (!takesLossy && !isLossless(source)) return Skip.Lossy
        val bits = PassPcm.sourceBits(format.pcmEncoding, source)
        if (format.pcmEncoding == C.ENCODING_PCM_16BIT && bits > 16) return Skip.Decoded16
        if (key(format.sampleRate, format.channelCount, bits) in failed) return Skip.FellBefore
        val rate = format.sampleRate
        val channels = format.channelCount
        return when (mode) {
            AudioPassMode.SONG_RATE -> Skip.Format
            AudioPassMode.BIT_PERFECT -> {
                val output = usbOutput() ?: return Skip.NoDac
                Skip.DacCantPlay.takeIf {
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || MixerPass.pick(audio, output, rate, channels, bits) == null
                }
            }
            AudioPassMode.EXCLUSIVE_USB -> when {
                usbOutput() == null -> Skip.NoDac
                ExclusivePass.containerFor(bits) == null -> Skip.DacCantPlay
                else -> null
            }
            AudioPassMode.EXCLUSIVE_DAC -> when {
                wiredOutput() == null -> Skip.NoDac
                ExclusivePass.containerFor(bits) == null -> Skip.DacCantPlay
                else -> null
            }
            AudioPassMode.DIRECT_USB -> {
                val device = usb.device() ?: return Skip.NoDac
                if (!usb.hasPermission(device)) return Skip.NoUsbAccess
                val dac = usb.dac(device) ?: return Skip.NoUsbAccess
                Skip.DacCantPlay.takeIf { UsbAudioDescriptors.plans(dac, rate, channels, bits).isEmpty() }
            }
            AudioPassMode.NATIVE -> when {
                nativeRoutes(rate, channels, bits).isNotEmpty() -> null
                usbOutput() == null && usb.device() == null -> Skip.NoDac
                usb.device()?.let { !usb.hasPermission(it) } == true -> Skip.NoUsbAccess
                else -> Skip.DacCantPlay
            }
        }
    }

    @Synchronized
    internal fun outputRate(format: Format, source: Format?): Int {
        if (mode != AudioPassMode.NATIVE) return format.sampleRate
        val bits = PassPcm.sourceBits(format.pcmEncoding, source)
        return nativeRoutes(format.sampleRate, format.channelCount, bits).firstOrNull()?.rate ?: format.sampleRate
    }

    private fun nativeRoutes(rate: Int, channels: Int, bits: Int): List<NativeRoute> {
        val exact = ArrayList<NativeRoute>()
        val converted = ArrayList<NativeRoute>()
        fun offer(via: AudioPassMode, rates: Collection<Int>?, takes: (Int) -> Boolean) {
            if (rates?.contains(rate) ?: takes(rate)) exact += NativeRoute(via, rate)
            val pool = rates ?: RateChoice.Standard.filter { it < rate && takes(it) }
            RateChoice.nearest(rate, pool) { canConvert(rate, it, channels) }?.let { converted += NativeRoute(via, it) }
        }
        val output = usbOutput()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && output != null) {
            offer(AudioPassMode.BIT_PERFECT, MixerPass.rates(audio, output, channels, bits)) { false }
        }
        usb.device()?.takeIf { usb.hasPermission(it) }?.let { usb.dac(it) }?.let { dac ->
            offer(AudioPassMode.DIRECT_USB, null) { UsbAudioDescriptors.plans(dac, it, channels, bits).isNotEmpty() }
        }
        if (output != null && Build.VERSION.SDK_INT >= AudioPassMode.EXCLUSIVE_USB.minSdk && ExclusivePass.containerFor(bits) != null) {
            offer(AudioPassMode.EXCLUSIVE_USB, output.sampleRates.toList().takeIf { it.isNotEmpty() }) { true }
        }
        return (exact + converted).filter { routeKey(it, rate, channels, bits) !in routeFailed }
    }

    private fun canConvert(from: Int, to: Int, channels: Int): Boolean = SincResampler.create(from, to, channels) != null

    private fun nativeWantsDirect(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        val output = usbOutput() ?: return true
        return MixerPass.rates(audio, output, 2, 16).isEmpty()
    }

    private fun routeKey(route: NativeRoute, rate: Int, channels: Int, bits: Int): String {
        val device = if (route.via == AudioPassMode.DIRECT_USB) usb.device()?.deviceId else usbOutput()?.id
        return "${route.via}/$device/${route.rate}/$rate/$channels/$bits"
    }

    @Synchronized
    internal fun open(format: Format, source: Format?, requester: Any): PassTransport {
        if (owner != null && owner !== requester) throw PassFailure("another player holds the output")
        val rate = format.sampleRate
        val channels = format.channelCount
        val bits = PassPcm.sourceBits(format.pcmEncoding, source)
        val transport = if (mode == AudioPassMode.NATIVE) {
            openNative(rate, channels, bits)
        } else {
            openVia(mode, rate, channels, bits).also { activeVia = mode }
        }
        owner = requester
        active = transport
        publishVolume()
        return transport
    }

    private fun openNative(rate: Int, channels: Int, bits: Int): PassTransport {
        val routes = nativeRoutes(rate, channels, bits)
        var last: PassFailure? = null
        for (route in routes) {
            try {
                return openVia(route.via, route.rate, channels, bits).also { activeVia = route.via }
            } catch (failure: PassFailure) {
                routeFailed += routeKey(route, rate, channels, bits)
                Timber.tag("AudioPass").i("native mode couldn't open ${route.via} at ${route.rate} Hz: ${failure.message}")
                last = failure
            }
        }
        throw last ?: PassFailure("no way to the dac for $rate Hz ${bits}-bit")
    }

    private fun openVia(via: AudioPassMode, rate: Int, channels: Int, bits: Int): PassTransport = when (via) {
        AudioPassMode.SONG_RATE, AudioPassMode.NATIVE -> throw PassFailure("$via isn't one output")
        AudioPassMode.BIT_PERFECT -> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) throw PassFailure("needs android 14")
            val device = usbOutput() ?: throw PassFailure("no usb dac")
            outputs.releaseMixer()
            MixerPass.open(audio, device, rate, channels, bits, softVolumeDb ?: phoneVolumeDb(audio))
        }
        AudioPassMode.EXCLUSIVE_USB -> ExclusivePass.open(usbOutput() ?: throw PassFailure("no usb dac"), rate, channels, bits)
        AudioPassMode.EXCLUSIVE_DAC -> ExclusivePass.open(wiredOutput() ?: throw PassFailure("no headphones"), rate, channels, bits)
        AudioPassMode.DIRECT_USB -> {
            val manager = usb.manager ?: throw PassFailure("no usb")
            val device = usb.device() ?: throw PassFailure("no usb dac")
            val dac = usb.dac(device) ?: throw PassFailure("no usb access")
            UsbPass.open(manager, device, dac, rate, channels, bits, allowFixedVolume, remembered[dacKey(device.vendorId, device.productId)], driver, everyRate)
        }
    }

    @Synchronized
    internal fun release(requester: Any) {
        if (owner !== requester) return
        if (active is UsbPass) directReleasedAt = SystemClock.elapsedRealtime()
        owner = null
        active = null
        activeVia = null
        _dacVolume.value = null
        _levels.value = null
        notifyVolume()
        _status.value = if (engaged) Status.Waiting else Status.Off
    }

    @Synchronized
    internal fun failed(format: Format, source: Format?, why: String) {
        val bits = PassPcm.sourceBits(format.pcmEncoding, source)
        failed += key(format.sampleRate, format.channelCount, bits)
        Timber.tag("AudioPass").i("$mode fell back for ${format.sampleRate} Hz ${bits}-bit: $why")
        _status.value = Status.Fell(mode, format.sampleRate, bits)
    }

    internal fun playing(transport: PassTransport, sourceBits: Int, source: Format?, exact: Boolean, songRate: Int = transport.sampleRate) {
        val via = activeVia ?: mode
        _status.value = Status.Playing(
            mode, transport.deviceName, transport.sampleRate, transport.bits, sourceBits, isLossless(source), exact,
            bufferFrames = transport.capacityFrames,
            libusb = via == AudioPassMode.DIRECT_USB && driver == UsbDriver.LIBUSB,
            via = via,
            resampledFrom = songRate.takeIf { it != transport.sampleRate },
        )
    }

    internal fun measured(peak: Long, clips: Int) {
        val db = if (peak > 0) (20 * log10(peak / FullScale)).toFloat() else null
        _levels.value = Levels(db, clips)
    }

    fun holdsNormal(): Boolean {
        val at = directReleasedAt
        if (at == 0L) return false
        if (SystemClock.elapsedRealtime() - at > HandBackMs || usbOutput() != null) {
            directReleasedAt = 0L
            return false
        }
        return true
    }

    fun setDacVolume(db: Double) {
        if (pendingVolume.getAndSet(db) != null) return
        volumeWork.execute {
            val target = pendingVolume.getAndSet(null) ?: return@execute
            val pass = synchronized(this) { active } ?: return@execute
            runCatching { pass.setOwnVolume(target) }
                .onSuccess { if (it) publishVolume() }
                .onFailure { Timber.tag("AudioPass").w(it, "dac volume change failed") }
        }
    }

    fun stepDacVolume(up: Boolean) {
        val volume = _dacVolume.value ?: return
        setDacVolume(dbAt(volume, (levelOf(volume) + if (up) 1f / VolumeSteps else -1f / VolumeSteps).coerceIn(0f, 1f)))
    }

    fun setDacLevel(level: Float) {
        val volume = _dacVolume.value ?: return
        setDacVolume(dbAt(volume, level.coerceIn(0f, 1f)))
    }

    @Synchronized
    fun addVolumeListener(listener: () -> Unit) {
        volumeListeners.removeAll { it.get() == null }
        volumeListeners += WeakReference(listener)
    }

    @Synchronized
    private fun publishVolume() {
        val pass = active
        val volume = pass?.ownVolume
        _dacVolume.value = volume
        if (pass is UsbPass) {
            usb.device()?.let { remembered[dacKey(it.vendorId, it.productId)] = volume?.currentDb ?: return@let }
        } else if (volume != null) {
            softVolumeDb = volume.currentDb
        }
        notifyVolume()
    }

    private fun phoneVolumeDb(audio: AudioManager): Double {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return dbAt(SoftVolume, audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max)
    }

    private fun notifyVolume() {
        val listeners = synchronized(this) { volumeListeners.mapNotNull { it.get() } }
        listeners.forEach { it() }
    }

    private fun usbOutput(): AudioDeviceInfo? = audio?.let(UsbDacReader::usbOutput)

    private fun wiredOutput(): AudioDeviceInfo? =
        runCatching { audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.toList() }.getOrNull().orEmpty()
            .firstOrNull { it.isSink && AudioOutputs.kindOf(it.type) == AudioOutputs.Kind.WIRED }

    private fun key(rate: Int, channels: Int, bits: Int): String {
        val device = when (mode) {
            AudioPassMode.DIRECT_USB -> usb.device()?.deviceId
            AudioPassMode.EXCLUSIVE_DAC -> wiredOutput()?.id
            AudioPassMode.NATIVE -> usbOutput()?.id ?: usb.device()?.deviceId
            else -> usbOutput()?.id
        }
        return "$mode/$device/$rate/$channels/$bits"
    }

    companion object {
        private const val HandBackMs = 3_000L
        const val VolumeSteps = 16
        private const val FullScale = 2147483648.0
        private const val FloorDb = -80.0
        val SoftVolume = DacVolume(FloorDb, 0.0, 0.0)
        private val LosslessTypes = setOf(MimeTypes.AUDIO_FLAC, MimeTypes.AUDIO_ALAC, MimeTypes.AUDIO_RAW, MimeTypes.AUDIO_WAV)

        fun isLossless(source: Format?): Boolean = source?.sampleMimeType in LosslessTypes

        private fun dacKey(vendor: Int, product: Int) = "$vendor:$product"

        fun levelOf(volume: DacVolume): Float {
            val floor = maxOf(volume.minDb, FloorDb)
            if (volume.currentDb <= floor || volume.maxDb <= floor) return 0f
            return ((volume.currentDb - floor) / (volume.maxDb - floor)).toFloat().coerceIn(0f, 1f)
        }

        fun dbAt(volume: DacVolume, level: Float): Double {
            if (level <= 0f) return volume.minDb
            val floor = maxOf(volume.minDb, FloorDb)
            return floor + level * (volume.maxDb - floor)
        }
    }
}

internal data class NativeRoute(val via: AudioPassMode, val rate: Int)

val AudioPassMode.usesAAudio: Boolean
    get() = this == AudioPassMode.EXCLUSIVE_USB || this == AudioPassMode.EXCLUSIVE_DAC
