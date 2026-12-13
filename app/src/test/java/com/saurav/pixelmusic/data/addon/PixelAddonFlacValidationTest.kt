package com.saurav.pixelmusic.data.addon

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PixelAddonFlacValidationTest {

    @Test
    fun flacIsDetectedFromFormatOrMimeType() {
        assertTrue(PixelAddonClient.declaresFlac("flac", null))
        assertTrue(PixelAddonClient.declaresFlac(null, "audio/flac"))
        assertTrue(PixelAddonClient.declaresFlac("FLAC", "application/octet-stream"))
        assertFalse(PixelAddonClient.declaresFlac("m4a", "audio/mp4"))
        assertFalse(PixelAddonClient.declaresFlac("lossless", "audio/mp4"))
    }

    @Test
    fun onlyNativeFlacMarkerPassesFlacSignatureCheck() {
        val flacHeader = byteArrayOf(
            'f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()
        )
        val m4aHeader = byteArrayOf(
            0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(),
            'y'.code.toByte(), 'p'.code.toByte()
        )

        assertTrue(PixelAddonClient.hasFlacSignature(flacHeader, flacHeader.size))
        assertFalse(PixelAddonClient.hasFlacSignature(m4aHeader, m4aHeader.size))
        assertFalse(PixelAddonClient.hasFlacSignature(flacHeader, 3))
    }
}
