package com.saurav.pixelmusic.data.addon

/**
 * Health check outcome for a single audio add-on or built-in lossless provider.
 */
data class SourceHealthResult(
    val ok: Boolean,
    val latencyMs: Long,
    val message: String
)

/**
 * Modular provider contract for lossless audio sources (built-in or custom add-ons).
 */
interface AudioSourceProvider {
    fun supports(source: AddonSource): Boolean
    suspend fun searchTracks(source: AddonSource, query: String): List<AddonSearchTrack>?
    suspend fun fetchStream(source: AddonSource, youtubeId: String, trackId: String): AddonStreamResult?
    suspend fun healthCheck(source: AddonSource): SourceHealthResult
}
