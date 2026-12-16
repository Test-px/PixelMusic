package com.saurav.pixelmusic.data.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistTransitionDao {
    @Upsert
    suspend fun upsert(transition: PlaylistTransition)

    @Query("SELECT * FROM playlist_transition WHERE playlistId = :playlistId")
    fun observeForPlaylist(playlistId: String): Flow<List<PlaylistTransition>>

    @Query("SELECT * FROM playlist_transition WHERE playlistId = :playlistId AND fromSongId = :fromSongId AND toSongId = :toSongId LIMIT 1")
    suspend fun getForPair(playlistId: String, fromSongId: String, toSongId: String): PlaylistTransition?

    @Query("DELETE FROM playlist_transition WHERE playlistId = :playlistId AND fromSongId = :fromSongId AND toSongId = :toSongId")
    suspend fun deletePair(playlistId: String, fromSongId: String, toSongId: String)
}
