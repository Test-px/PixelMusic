package com.saurav.pixelmusic.data.addon

data class AddonManifest(
    val id: String,
    val name: String,
    val version: String,
    val resources: List<String>,
    val defaultSettings: Map<String, String> = emptyMap()
)

data class AddonSource(
    val storageKey: String,
    val id: String,
    val name: String,
    val version: String,
    val resources: List<String>,
    val rootUrl: String,
    val defaultSettings: Map<String, String> = emptyMap(),
    val enabled: Boolean = true,
    val addedAtMs: Long = System.currentTimeMillis(),
    val isBuiltIn: Boolean = false
)

data class AddonSearchTrack(
    val id: String,
    val title: String,
    val artist: String? = null,
    val artists: List<String> = emptyList(),
    val album: String? = null,
    val durationSec: Int? = null,
    val format: String? = null,
    val isrc: String? = null,
    val streamUrl: String? = null
)

data class AddonStreamResult(
    val playableUri: String,
    val mimeType: String?,
    val format: String?,
    val bitDepth: Int?,
    val sampleRate: Int?,
    val bitrate: Int?,
    val headers: Map<String, String> = emptyMap(),
    val sourceId: String,
    val sourceName: String,
    val isDashManifest: Boolean = false
)

enum class AddSourceStatus {
    ADDED,
    UPDATED,
    ALREADY_ADDED
}

data class AddSourceOutcome(
    val source: AddonSource,
    val status: AddSourceStatus,
    val detail: String? = null
)
