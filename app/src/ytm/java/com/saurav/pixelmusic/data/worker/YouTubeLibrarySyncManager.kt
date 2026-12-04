package com.saurav.pixelmusic.data.worker

import android.content.Context
import android.util.Log
import com.saurav.pixelmusic.data.database.AlbumEntity
import com.saurav.pixelmusic.data.database.ArtistEntity
import com.saurav.pixelmusic.data.database.FavoritesDao
import com.saurav.pixelmusic.data.database.FavoritesEntity
import com.saurav.pixelmusic.data.database.MusicDao
import com.saurav.pixelmusic.data.database.youtube.AppDatabase
import com.saurav.pixelmusic.data.model.youtube.PlaylistInfo
import com.saurav.pixelmusic.data.remote.youtube.toNativeSong
import com.saurav.pixelmusic.data.remote.youtube.upgradeThumbnailUrlToHighQuality
import com.saurav.pixelmusic.data.repository.MusicRepository
import com.saurav.pixelmusic.presentation.viewmodel.SearchStateHolder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import saurav.shru.pixelmusic.innertube.YouTube
import saurav.shru.pixelmusic.innertube.models.AlbumItem
import saurav.shru.pixelmusic.innertube.models.ArtistItem
import saurav.shru.pixelmusic.innertube.models.PlaylistItem
import saurav.shru.pixelmusic.innertube.models.SongItem
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.absoluteValue

/**
 * Syncs YouTube library data (subscribed artists, liked songs, user albums) into the local
 * Room database so the Library paging flows can display them in the UI.
 *
 * Call [syncNow] once per app session; it is a no-op if the user is not logged in to YouTube.
 */
@Singleton
class YouTubeLibrarySyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val musicDao: MusicDao,
    private val favoritesDao: FavoritesDao,
    private val musicRepository: MusicRepository,
) {

    companion object {
        private const val TAG = "YTLibSync"
        private const val LIKED_SONGS_PLAYLIST = "LM"
        private const val BROWSE_SUBSCRIPTIONS = "FEmusic_library_corpus_artists"
        private const val BROWSE_LIBRARY_SONGS = "FEmusic_liked_videos"
        private const val BROWSE_LIBRARY_ALBUMS = "FEmusic_liked_albums"
        private const val BROWSE_LIBRARY_PLAYLISTS = "FEmusic_liked_playlists"
        private const val BROWSE_SAVED_PODCASTS = "FEmusic_library_non_music_audio_list"
    }

    /**
     * Performs a full YouTube library sync (artists, liked songs, library songs, saved albums, playlists).
     * Runs on IO dispatcher; safe to call from any coroutine.
     */
    suspend fun syncNow() = withContext(Dispatchers.IO) {
        try {
            syncSubscribedArtists()
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Failed to sync subscribed artists")
        }
        try {
            syncLikedSongs()
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Failed to sync liked songs")
        }
        try {
            syncLibrarySongs()
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Failed to sync library songs")
        }
        try {
            syncSavedAlbums()
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Failed to sync saved albums")
        }
        try {
            syncLibraryPlaylists()
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Failed to sync library playlists")
        }
        try {
            syncSavedPodcasts()
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Failed to sync saved podcasts")
        }
    }

    // ---------------------------------------------------------------------------
    // Subscribed artists
    // ---------------------------------------------------------------------------

    private suspend fun syncSubscribedArtists() {
        Timber.tag(TAG).d("Syncing subscribed artists from YouTube…")
        val allArtistItems = mutableListOf<ArtistItem>()

        // Fetch first page
        val firstPage = YouTube.library(BROWSE_SUBSCRIPTIONS).getOrNull()
        if (firstPage == null) {
            Timber.tag(TAG).d("No subscriptions page returned (user may not be logged in)")
            return
        }

        allArtistItems += firstPage.items.filterIsInstance<ArtistItem>()

        // Fetch continuation pages (YouTube returns them in batches)
        var continuation = firstPage.continuation
        while (continuation != null) {
            val next = YouTube.libraryContinuation(continuation).getOrNull() ?: break
            allArtistItems += next.items.filterIsInstance<ArtistItem>()
            continuation = next.continuation
        }

        if (allArtistItems.isEmpty()) {
            Timber.tag(TAG).d("No subscribed artists found")
            return
        }

        // Convert to ArtistEntity and insert (IGNORE conflict = keep existing track_count)
        val entities = allArtistItems.mapNotNull { item ->
            val id = ytArtistId(item.title)
            ArtistEntity(
                id = id,
                name = item.title,
                trackCount = 0,
                imageUrl = item.thumbnail,
                channelId = item.id // browse id like UC…
            )
        }

        musicDao.insertArtistsIgnoreConflicts(entities)
        Timber.tag(TAG).d("Synced ${entities.size} subscribed artists to DB")
    }

    // ---------------------------------------------------------------------------
    // Liked songs
    // ---------------------------------------------------------------------------

    suspend fun syncLikedSongs() = withContext(Dispatchers.IO) {
        Timber.tag(TAG).d("Syncing liked songs from YouTube playlist LM…")
        val allSongItems = mutableListOf<SongItem>()

        val firstPage = YouTube.playlist(LIKED_SONGS_PLAYLIST).getOrNull()
        if (firstPage == null) {
            Timber.tag(TAG).d("Could not load liked songs playlist (not logged in?)")
            return@withContext
        }

        allSongItems += firstPage.songs

        // Fetch all continuation pages (each has ~100 songs)
        var continuation = firstPage.songsContinuation ?: firstPage.continuation
        while (continuation != null) {
            val next = YouTube.playlistContinuation(continuation).getOrNull() ?: break
            allSongItems += next.songs
            continuation = next.continuation
        }

        if (allSongItems.isEmpty()) {
            Timber.tag(TAG).d("No liked songs found")
            return@withContext
        }

        Timber.tag(TAG).d("Found ${allSongItems.size} liked songs, syncing to DB…")

        // For each liked song: insert the song skeleton into the songs table,
        // then mark it as favourite in the favorites table.
        val songs = allSongItems.map { it.toNativeSong() }
        musicRepository.insertYoutubeSongs(songs)

        val baseTimestamp = System.currentTimeMillis()
        val favoriteEntities = songs.mapIndexedNotNull { index, song ->
            val songIdStr = song.youtubeId ?: return@mapIndexedNotNull null
            val numericId = ytSongId(songIdStr)
            FavoritesEntity(
                songId = numericId,
                isFavorite = true,
                timestamp = baseTimestamp - index
            )
        }

        if (favoriteEntities.isNotEmpty()) {
            favoritesDao.insertAll(favoriteEntities)
            Timber.tag(TAG).d("Marked ${favoriteEntities.size} songs as liked in DB")
        }
    }

    // ---------------------------------------------------------------------------
    // Stable ID helpers (must match MusicRepositoryImpl)
    // ---------------------------------------------------------------------------

    private fun ytSongId(youtubeId: String): Long =
        -(15_000_000_000_000L + youtubeId.hashCode().toLong().absoluteValue)

    private suspend fun syncLibrarySongs() {
        val firstPage = YouTube.library(BROWSE_LIBRARY_SONGS).getOrNull() ?: return
        val items = mutableListOf<SongItem>()
        items += firstPage.items.filterIsInstance<SongItem>()
        var continuation = firstPage.continuation
        var pages = 0
        while (continuation != null && pages < 5) {
            pages++
            val next = YouTube.libraryContinuation(continuation).getOrNull() ?: break
            items += next.items.filterIsInstance<SongItem>()
            continuation = next.continuation
        }
        if (items.isNotEmpty()) {
            musicRepository.insertYoutubeSongs(items.map { it.toNativeSong() })
            Timber.tag(TAG).d("Synced ${items.size} library songs to DB")
        }
    }

    private suspend fun syncSavedAlbums() {
        val firstPage = YouTube.library(BROWSE_LIBRARY_ALBUMS).getOrNull() ?: return
        val items = mutableListOf<AlbumItem>()
        items += firstPage.items.filterIsInstance<AlbumItem>()
        var continuation = firstPage.continuation
        var pages = 0
        while (continuation != null && pages < 5) {
            pages++
            val next = YouTube.libraryContinuation(continuation).getOrNull() ?: break
            items += next.items.filterIsInstance<AlbumItem>()
            continuation = next.continuation
        }
        if (items.isEmpty()) return
        val now = System.currentTimeMillis()
        val entities = items.map { item ->
            val albumId = ytAlbumId(item.title)
            val artistName = item.artists?.joinToString(", ") { it.name }.orEmpty().ifBlank { "Various Artists" }
            SearchStateHolder.albumIdMap[albumId] = item.browseId
            SearchStateHolder.albumNameMap[albumId] = item.title to artistName
            AlbumEntity(
                id = albumId,
                title = item.title,
                artistName = artistName,
                artistId = ytArtistId(artistName),
                albumArtUriString = upgradeThumbnailUrlToHighQuality(item.thumbnail),
                songCount = 0,
                dateAdded = now,
                year = item.year ?: 0
            )
        }
        musicDao.insertAlbumsIgnoreConflicts(entities)
        Timber.tag(TAG).d("Synced ${entities.size} saved albums to DB")
    }

    private suspend fun syncLibraryPlaylists() {
        val firstPage = YouTube.library(BROWSE_LIBRARY_PLAYLISTS).getOrNull() ?: return
        val items = mutableListOf<PlaylistItem>()
        items += firstPage.items.filterIsInstance<PlaylistItem>()
        var continuation = firstPage.continuation
        var pages = 0
        while (continuation != null && pages < 5) {
            pages++
            val next = YouTube.libraryContinuation(continuation).getOrNull() ?: break
            items += next.items.filterIsInstance<PlaylistItem>()
            continuation = next.continuation
        }
        if (items.isEmpty()) return
        val repo = AppDatabase.getInstance(context).playlistRepository()
        items.forEach { item ->
            val cleanId = item.id.removePrefix("VL")
            if (cleanId.isNotBlank() && cleanId != "LM" && cleanId != "SE") {
                val existing = repo.getPlaylistById(cleanId)
                if (existing == null) {
                    repo.insertPlaylist(
                        PlaylistInfo(
                            id = cleanId,
                            title = item.title,
                            coverHref = upgradeThumbnailUrlToHighQuality(item.thumbnail).orEmpty()
                        )
                    )
                }
            }
        }
        Timber.tag(TAG).d("Synced ${items.size} library playlists")
    }

    private suspend fun syncSavedPodcasts() {
        val firstPage = YouTube.library(BROWSE_SAVED_PODCASTS).getOrNull() ?: return
        val items = mutableListOf<PlaylistItem>()
        items += firstPage.items.filterIsInstance<PlaylistItem>()
        var continuation = firstPage.continuation
        var pages = 0
        while (continuation != null && pages < 3) {
            pages++
            val next = YouTube.libraryContinuation(continuation).getOrNull() ?: break
            items += next.items.filterIsInstance<PlaylistItem>()
            continuation = next.continuation
        }
        if (items.isEmpty()) return
        val repo = AppDatabase.getInstance(context).playlistRepository()
        items.forEach { item ->
            val cleanId = item.id.removePrefix("VL")
            if (cleanId.isNotBlank()) {
                val existing = repo.getPlaylistById(cleanId)
                if (existing == null) {
                    repo.insertPlaylist(
                        PlaylistInfo(
                            id = cleanId,
                            title = item.title,
                            coverHref = upgradeThumbnailUrlToHighQuality(item.thumbnail).orEmpty()
                        )
                    )
                }
            }
        }
        Timber.tag(TAG).d("Synced ${items.size} saved podcasts")
    }

    private fun ytAlbumId(title: String): Long =
        -(16_000_000_000_000L + title.lowercase().hashCode().toLong().absoluteValue)

    private fun ytArtistId(name: String): Long =
        -(17_000_000_000_000L + name.lowercase().hashCode().toLong().absoluteValue)
}
