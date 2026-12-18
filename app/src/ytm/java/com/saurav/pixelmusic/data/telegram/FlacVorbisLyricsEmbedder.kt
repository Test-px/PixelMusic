package com.saurav.pixelmusic.data.telegram

import com.saurav.pixelmusic.data.model.Lyrics
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

data class FormattedFlacLyrics(
    val syncedOrPlain: String,
    val plainOnly: String
)

/**
 * Pure-Kotlin FLAC metadata writer that embeds Vorbis Comments (`LYRICS`, `UNSYNCEDLYRICS`,
 * plus basic `TITLE`/`ARTIST`/`ALBUM` tags if missing) into a FLAC file without re-encoding
 * audio frames or disturbing `STREAMINFO`, `SEEKTABLE`, or `PICTURE` blocks.
 */
object FlacVorbisLyricsEmbedder {
    private const val TAG = "FlacLyricsEmbedder"
    private const val BLOCK_TYPE_VORBIS_COMMENT = 4
    private const val BLOCK_TYPE_PADDING = 1

    fun formatLyricsForFlac(lyrics: Lyrics): FormattedFlacLyrics? {
        val syncedLines = lyrics.synced?.filter { it.line.isNotBlank() }.orEmpty()
        val plainLines = lyrics.plain?.filter { it.isNotBlank() }.orEmpty()

        val lrcText = if (syncedLines.isNotEmpty()) {
            syncedLines.joinToString("\n") { line ->
                val ms = line.time.coerceAtLeast(0)
                val minutes = ms / 60_000
                val seconds = (ms % 60_000) / 1000
                val centis = (ms % 1000) / 10
                String.format(Locale.US, "[%02d:%02d.%02d]%s", minutes, seconds, centis, line.line.trim())
            }
        } else {
            null
        }

        val plainText = when {
            plainLines.isNotEmpty() -> plainLines.joinToString("\n") { it.trim() }
            syncedLines.isNotEmpty() -> syncedLines.joinToString("\n") { it.line.trim() }
            else -> null
        }

        val primary = lrcText ?: plainText ?: return null
        return FormattedFlacLyrics(
            syncedOrPlain = primary,
            plainOnly = plainText ?: primary
        )
    }

    fun embedLyrics(
        flacFile: File,
        title: String?,
        artist: String?,
        album: String?,
        lyrics: Lyrics
    ): Boolean {
        val formatted = formatLyricsForFlac(lyrics) ?: return false
        if (!flacFile.isFile || flacFile.length() < 64L) return false

        val tempOut = File(flacFile.parentFile, "${flacFile.name}.tagged.tmp")
        return try {
            FileInputStream(flacFile).use { input ->
                val magic = ByteArray(4)
                if (input.read(magic) != 4 ||
                    magic[0] != 'f'.code.toByte() ||
                    magic[1] != 'L'.code.toByte() ||
                    magic[2] != 'a'.code.toByte() ||
                    magic[3] != 'C'.code.toByte()
                ) {
                    return false
                }

                val preservedBlocks = mutableListOf<Pair<Int, ByteArray>>()
                var existingVendor = "PixelMusic"
                val existingComments = mutableListOf<Pair<String, String>>()

                var isLast = false
                val header = ByteArray(4)
                while (!isLast) {
                    if (readFully(input, header) != 4) return false
                    val b0 = header[0].toInt() and 0xFF
                    isLast = (b0 and 0x80) != 0
                    val blockType = b0 and 0x7F
                    val length = ((header[1].toInt() and 0xFF) shl 16) or
                        ((header[2].toInt() and 0xFF) shl 8) or
                        (header[3].toInt() and 0xFF)

                    val payload = ByteArray(length)
                    if (length > 0 && readFully(input, payload) != length) return false

                    when (blockType) {
                        BLOCK_TYPE_VORBIS_COMMENT -> {
                            parseVorbisComments(payload)?.let { (vendor, comments) ->
                                if (vendor.isNotBlank()) existingVendor = vendor
                                existingComments.addAll(comments)
                            }
                        }
                        BLOCK_TYPE_PADDING -> {
                            // Drop old padding; we keep the metadata section tight
                        }
                        else -> {
                            preservedBlocks.add(blockType to payload)
                        }
                    }
                }

                // Merge Vorbis comments cleanly
                val mergedComments = existingComments
                    .filterNot { (k, _) ->
                        k.equals("LYRICS", ignoreCase = true) ||
                            k.equals("UNSYNCEDLYRICS", ignoreCase = true)
                    }
                    .toMutableList()

                val existingKeys = mergedComments.map { it.first.uppercase(Locale.ROOT) }.toSet()
                if (!title.isNullOrBlank() && "TITLE" !in existingKeys) {
                    mergedComments.add("TITLE" to title.trim())
                }
                if (!artist.isNullOrBlank() && "ARTIST" !in existingKeys) {
                    mergedComments.add("ARTIST" to artist.trim())
                }
                if (!album.isNullOrBlank() && "ALBUM" !in existingKeys) {
                    mergedComments.add("ALBUM" to album.trim())
                }

                mergedComments.add("LYRICS" to formatted.syncedOrPlain)
                if (formatted.plainOnly != formatted.syncedOrPlain) {
                    mergedComments.add("UNSYNCEDLYRICS" to formatted.plainOnly)
                }

                val vorbisPayload = buildVorbisCommentBlock(existingVendor, mergedComments)
                // FLAC metadata block max length is 2^24 - 1 (~16 MB)
                if (vorbisPayload.size > 0x00FFFFFF) return false

                val allBlocks = preservedBlocks + (BLOCK_TYPE_VORBIS_COMMENT to vorbisPayload)

                FileOutputStream(tempOut).use { output ->
                    output.write(magic)
                    allBlocks.forEachIndexed { idx, (blockType, payload) ->
                        val lastBit = if (idx == allBlocks.lastIndex) 0x80 else 0x00
                        val len = payload.size
                        output.write(lastBit or (blockType and 0x7F))
                        output.write((len ushr 16) and 0xFF)
                        output.write((len ushr 8) and 0xFF)
                        output.write(len and 0xFF)
                        output.write(payload)
                    }
                    // Stream remaining audio frames byte-for-byte
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                    }
                    output.flush()
                }
            }

            if (tempOut.isFile && tempOut.length() > flacFile.length() / 2L) {
                if (!tempOut.renameTo(flacFile)) {
                    tempOut.copyTo(flacFile, overwrite = true)
                    tempOut.delete()
                }
                Timber.tag(TAG).i("Embedded lyrics (%d chars) into FLAC %s", formatted.syncedOrPlain.length, flacFile.name)
                true
            } else {
                tempOut.delete()
                false
            }
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Failed to embed lyrics into FLAC %s", flacFile.name)
            runCatching { tempOut.delete() }
            false
        }
    }

    private fun parseVorbisComments(payload: ByteArray): Pair<String, List<Pair<String, String>>>? {
        return runCatching {
            val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
            if (buf.remaining() < 4) return null
            val vendorLen = buf.int
            if (vendorLen < 0 || vendorLen > buf.remaining()) return null
            val vendorBytes = ByteArray(vendorLen)
            buf.get(vendorBytes)
            val vendor = String(vendorBytes, Charsets.UTF_8)

            if (buf.remaining() < 4) return vendor to emptyList()
            val count = buf.int
            if (count < 0 || count > 4096) return vendor to emptyList()
            val list = mutableListOf<Pair<String, String>>()
            repeat(count) {
                if (buf.remaining() < 4) return@repeat
                val entryLen = buf.int
                if (entryLen <= 0 || entryLen > buf.remaining()) return@repeat
                val entryBytes = ByteArray(entryLen)
                buf.get(entryBytes)
                val entry = String(entryBytes, Charsets.UTF_8)
                val eq = entry.indexOf('=')
                if (eq > 0) {
                    list.add(entry.substring(0, eq) to entry.substring(eq + 1))
                }
            }
            vendor to list
        }.getOrNull()
    }

    private fun buildVorbisCommentBlock(
        vendor: String,
        comments: List<Pair<String, String>>
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeLeInt(value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
        }

        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        writeLeInt(vendorBytes.size)
        out.write(vendorBytes)

        writeLeInt(comments.size)
        comments.forEach { (k, v) ->
            val entryBytes = "${k.uppercase(Locale.ROOT)}=$v".toByteArray(Charsets.UTF_8)
            writeLeInt(entryBytes.size)
            out.write(entryBytes)
        }
        return out.toByteArray()
    }

    private fun readFully(input: FileInputStream, dest: ByteArray): Int {
        var total = 0
        while (total < dest.size) {
            val n = input.read(dest, total, dest.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }
}
