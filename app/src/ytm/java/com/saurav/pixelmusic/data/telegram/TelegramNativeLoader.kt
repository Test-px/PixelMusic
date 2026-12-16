package com.saurav.pixelmusic.data.telegram

import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton

sealed class TdlibDownloadState {
    data object Idle : TdlibDownloadState()
    data object CheckingManifest : TdlibDownloadState()
    data class Downloading(val bytesRead: Long, val totalBytes: Long) : TdlibDownloadState() {
        val progress: Float
            get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    }
    data object VerifyingAndExtracting : TdlibDownloadState()
    data object Ready : TdlibDownloadState()
    data class Error(val message: String) : TdlibDownloadState()
}

@Singleton
class TelegramNativeLoader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefsStore: TelegramPreferencesStore
) {
    private val loadMutex = Mutex()
    @Volatile
    private var librariesLoaded = false

    private val _downloadState = MutableStateFlow<TdlibDownloadState>(TdlibDownloadState.Idle)
    val downloadState: StateFlow<TdlibDownloadState> = _downloadState.asStateFlow()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    private fun supportedAbi(): String? {
        val supported = setOf("arm64-v8a", "armeabi-v7a")
        return Build.SUPPORTED_ABIS.firstOrNull { it in supported }
    }

    private fun abiDir(abi: String): File =
        File(File(context.filesDir, "tdlib"), abi)

    fun isInstalled(): Boolean {
        val abi = supportedAbi() ?: return false
        val dir = abiDir(abi)
        return LOAD_ORDER.all { name ->
            val f = File(dir, name)
            f.isFile && f.length() > 1024L
        }
    }

    fun isLoaded(): Boolean = librariesLoaded

    suspend fun ensureLoaded(): Result<Unit> = loadMutex.withLock {
        if (librariesLoaded) {
            _downloadState.value = TdlibDownloadState.Ready
            return@withLock Result.success(Unit)
        }

        val abi = supportedAbi()
            ?: return@withLock Result.failure(IllegalStateException("Unsupported device ABI: ${Build.SUPPORTED_ABIS.joinToString()}"))

        return@withLock withContext(Dispatchers.IO) {
            try {
                if (!isInstalled()) {
                    downloadAndExtract(abi)
                }
                loadNativeLibraries(abi)
                librariesLoaded = true
                _downloadState.value = TdlibDownloadState.Ready
                Result.success(Unit)
            } catch (t: Throwable) {
                Timber.tag(TAG).e(t, "Failed to load TDLib native libraries")
                _downloadState.value = TdlibDownloadState.Error(t.message ?: "Failed to download Telegram engine")
                Result.failure(t)
            }
        }
    }

    private fun downloadAndExtract(abi: String) {
        _downloadState.value = TdlibDownloadState.CheckingManifest

        val manifestReq = Request.Builder()
            .url(MANIFEST_URL)
            .header("Accept", "application/json")
            .build()

        val manifestJson = httpClient.newCall(manifestReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("TDLib manifest fetch failed (HTTP ${resp.code})")
            }
            JSONObject(resp.body?.string() ?: throw IllegalStateException("Empty TDLib manifest"))
        }

        val version = manifestJson.optString("version", "")
        val abisObj = manifestJson.optJSONObject("abis")
            ?: throw IllegalStateException("TDLib manifest missing abis")
        val abiObj = abisObj.optJSONObject(abi)
            ?: throw IllegalStateException("No TDLib binary published for $abi")

        val downloadUrl = abiObj.optString("download_url", "")
            .ifBlank { "$WORKER_BASE_URL/tdlib/download?abi=$abi" }
        val expectedGzSha = abiObj.optString("gz_sha256", "")
        val expectedGzSize = abiObj.optLong("gz_size", 0L)
        val libsMeta = abiObj.optJSONObject("libs")

        val tempGz = File(context.cacheDir, "tdlib_${abi}_download.tar.gz")
        val targetDir = abiDir(abi)
        val stagingDir = File(context.filesDir, "tdlib/${abi}_staging")

        try {
            if (tempGz.exists()) tempGz.delete()
            if (stagingDir.exists()) stagingDir.deleteRecursively()
            stagingDir.mkdirs()

            _downloadState.value = TdlibDownloadState.Downloading(0L, expectedGzSize)

            val binReq = Request.Builder().url(downloadUrl).build()
            val digest = MessageDigest.getInstance("SHA-256")

            httpClient.newCall(binReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("TDLib download failed (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IllegalStateException("Empty TDLib download body")
                val total = body.contentLength().takeIf { it > 0L } ?: expectedGzSize
                var readTotal = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempGz).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var lastEmit = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n <= 0) break
                            output.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            readTotal += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 80L || readTotal == total) {
                                _downloadState.value = TdlibDownloadState.Downloading(readTotal, total)
                                lastEmit = now
                            }
                        }
                    }
                }
            }

            _downloadState.value = TdlibDownloadState.VerifyingAndExtracting

            if (expectedGzSha.isNotBlank()) {
                val actualGzSha = digest.digest().toHexString()
                if (!actualGzSha.equals(expectedGzSha, ignoreCase = true)) {
                    throw SecurityException("TDLib archive checksum mismatch")
                }
            }

            extractTarGz(tempGz, stagingDir)

            // Verify each extracted .so and mark read-only (required on Android 14+ dynamic code loading)
            for (libName in LOAD_ORDER) {
                val outFile = File(stagingDir, libName)
                if (!outFile.isFile || outFile.length() < 1024L) {
                    throw IllegalStateException("Missing extracted library: $libName")
                }
                val expectedFileSha = libsMeta?.optJSONObject(libName)?.optString("sha256", "")
                if (!expectedFileSha.isNullOrBlank()) {
                    val actualSha = sha256OfFile(outFile)
                    if (!actualSha.equals(expectedFileSha, ignoreCase = true)) {
                        throw SecurityException("Checksum mismatch for $libName")
                    }
                }
                outFile.setWritable(false, false)
                outFile.setReadable(true, false)
            }

            if (targetDir.exists()) targetDir.deleteRecursively()
            targetDir.parentFile?.mkdirs()
            if (!stagingDir.renameTo(targetDir)) {
                stagingDir.copyRecursively(targetDir, overwrite = true)
                stagingDir.deleteRecursively()
            }

            // Ensure read-only flag persists on final files
            for (libName in LOAD_ORDER) {
                val finalFile = File(targetDir, libName)
                finalFile.setWritable(false, false)
                finalFile.setReadable(true, false)
            }

            if (version.isNotBlank()) {
                prefsStore.setInstalledTdlibVersion(version)
            }
        } finally {
            if (tempGz.exists()) tempGz.delete()
            if (stagingDir.exists()) stagingDir.deleteRecursively()
        }
    }

    @Suppress("UnsafeDynamicallyLoadedCode")
    private fun loadNativeLibraries(abi: String) {
        val dir = abiDir(abi)
        for (libName in LOAD_ORDER) {
            val file = File(dir, libName)
            if (!file.isFile) {
                throw IllegalStateException("Missing TDLib library: ${file.name}")
            }
            file.setWritable(false, false)
            System.load(file.absolutePath)
        }
    }

    /**
     * Minimal POSIX ustar tar.gz extractor (avoids adding external archive dependencies).
     */
    private fun extractTarGz(gzFile: File, destDir: File) {
        GZIPInputStream(BufferedInputStream(FileInputStream(gzFile), 64 * 1024)).use { gis ->
            val header = ByteArray(512)
            val copyBuf = ByteArray(64 * 1024)
            while (true) {
                val read = readFully(gis, header, 512)
                if (read < 512) break
                if (header.all { it == 0.toByte() }) break

                val rawName = header.copyOfRange(0, 100)
                    .takeWhile { it != 0.toByte() }
                    .toByteArray()
                    .toString(Charsets.UTF_8)
                    .trim()
                val sizeOctal = header.copyOfRange(124, 136)
                    .takeWhile { it != 0.toByte() }
                    .toByteArray()
                    .toString(Charsets.US_ASCII)
                    .trim()
                val fileSize = sizeOctal.toLongOrNull(8) ?: 0L
                val typeFlag = header[156].toInt().toChar()

                val safeName = File(rawName).name
                val isAllowedLib = safeName in LOAD_ORDER && (typeFlag == '0' || typeFlag == '\u0000')

                if (isAllowedLib && fileSize > 0L) {
                    val outFile = File(destDir, safeName)
                    FileOutputStream(outFile).use { fos ->
                        var remaining = fileSize
                        while (remaining > 0L) {
                            val chunk = minOf(copyBuf.size.toLong(), remaining).toInt()
                            val n = gis.read(copyBuf, 0, chunk)
                            if (n <= 0) throw IllegalStateException("Unexpected EOF extracting $safeName")
                            fos.write(copyBuf, 0, n)
                            remaining -= n
                        }
                    }
                } else if (fileSize > 0L) {
                    skipFully(gis, fileSize)
                }

                val pad = ((512L - (fileSize % 512L)) % 512L)
                if (pad > 0L) {
                    skipFully(gis, pad)
                }
            }
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray, len: Int): Int {
        var total = 0
        while (total < len) {
            val n = input.read(buf, total, len - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun skipFully(input: InputStream, bytes: Long) {
        var remaining = bytes
        val sink = ByteArray(8192)
        while (remaining > 0L) {
            val n = input.read(sink, 0, minOf(sink.size.toLong(), remaining).toInt())
            if (n <= 0) break
            remaining -= n
        }
    }

    private fun sha256OfFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().toHexString()
    }

    private fun ByteArray.toHexString(): String =
        joinToString("") { "%02x".format(it) }

    companion object {
        private const val TAG = "TelegramNativeLoader"
        private const val WORKER_BASE_URL = "https://pixelmusic-updater.atappu805.workers.dev"
        private const val MANIFEST_URL = "$WORKER_BASE_URL/tdlib/manifest"
        private val LOAD_ORDER = listOf("libcryptox.so", "libsslx.so", "libtdjni.so")
    }
}
