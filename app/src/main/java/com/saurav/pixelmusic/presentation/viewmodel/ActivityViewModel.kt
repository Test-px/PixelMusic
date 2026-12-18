package com.saurav.pixelmusic.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.saurav.pixelmusic.BuildConfig
import com.saurav.pixelmusic.data.backup.AutoBackupManager
import com.saurav.pixelmusic.data.backup.AutoBackupStatus
import com.saurav.pixelmusic.edition.ActivityCategory
import com.saurav.pixelmusic.edition.ActivityFeedItem
import com.saurav.pixelmusic.edition.EditionHooks
import com.saurav.pixelmusic.edition.MuzoQuotaStatus
import com.saurav.pixelmusic.edition.SuggestedArtistItem
import com.saurav.pixelmusic.utils.InAppUpdater
import com.saurav.pixelmusic.utils.UpdateState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ActivityUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isSignedIn: Boolean = true,
    val selectedCategory: ActivityCategory = ActivityCategory.ALL,
    val muzoQuota: MuzoQuotaStatus? = null,
    val updateState: UpdateState? = null,
    val backupStatus: AutoBackupStatus = AutoBackupStatus(),
    val newItems: List<ActivityFeedItem> = emptyList(),
    val earlierItems: List<ActivityFeedItem> = emptyList(),
    val suggestedArtists: List<SuggestedArtistItem> = emptyList(),
    val subscribingArtistIds: Set<String> = emptySet(),
    val deletingItemIds: Set<String> = emptySet(),
    val errorMessage: String? = null
) {
    val hasNewerAppUpdate: Boolean
        get() {
            val state = updateState as? UpdateState.Available ?: return false
            return InAppUpdater.isNewerVersion(state.versionName, BuildConfig.VERSION_NAME)
        }
}

@HiltViewModel
class ActivityViewModel @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val editionHooks: EditionHooks,
    private val autoBackupManager: AutoBackupManager
) : ViewModel() {

    private companion object {
        const val CACHE_TTL_MS = 5L * 60L * 60L * 1000L // 5 hours
        const val PREFS_NAME = "activity_notifications_state"
        const val KEY_CLEARED_FEED_IDS = "user_dismissed_feed_ids_v2"
        const val KEY_CLEARED_ARTIST_IDS = "user_dismissed_artist_ids_v2"

        @Volatile var cachedNewItems: List<ActivityFeedItem> = emptyList()
        @Volatile var cachedEarlierItems: List<ActivityFeedItem> = emptyList()
        @Volatile var cachedSuggestedArtists: List<SuggestedArtistItem> = emptyList()
        @Volatile var cachedQuota: MuzoQuotaStatus? = null
        @Volatile var cachedSignedIn: Boolean? = null
        @Volatile var cachedAtMs: Long = 0L

        fun hasCacheFor(signedIn: Boolean): Boolean =
            cachedAtMs > 0L && cachedSignedIn == signedIn

        fun isFreshFor(signedIn: Boolean): Boolean =
            hasCacheFor(signedIn) && (System.currentTimeMillis() - cachedAtMs) < CACHE_TTL_MS
    }

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
    }

    private fun loadClearedFeedIds(): Set<String> =
        prefs.getStringSet(KEY_CLEARED_FEED_IDS, emptySet())?.toSet().orEmpty()

    private fun loadClearedArtistIds(): Set<String> =
        prefs.getStringSet(KEY_CLEARED_ARTIST_IDS, emptySet())?.toSet().orEmpty()

    private val initialSignedIn = editionHooks.hasYoutubeLoginCookie()
    private val hasWarmCache = hasCacheFor(initialSignedIn)
    private val initialClearedFeed = loadClearedFeedIds()
    private val initialClearedArtists = loadClearedArtistIds()

    private val _uiState = MutableStateFlow(
        if (hasWarmCache) {
            ActivityUiState(
                isLoading = false,
                isSignedIn = initialSignedIn,
                muzoQuota = cachedQuota,
                newItems = cachedNewItems.filterNot { it.id in initialClearedFeed },
                earlierItems = cachedEarlierItems.filterNot { it.id in initialClearedFeed },
                suggestedArtists = cachedSuggestedArtists.filterNot { it.id in initialClearedArtists }
            )
        } else {
            ActivityUiState(isSignedIn = initialSignedIn)
        }
    )
    val uiState: StateFlow<ActivityUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            autoBackupManager.statusFlow.collect { status ->
                _uiState.update { it.copy(backupStatus = status) }
            }
        }
        viewModelScope.launch {
            InAppUpdater.latestUpdateState.collect { updateState ->
                if (updateState != null) {
                    _uiState.update { it.copy(updateState = updateState) }
                }
            }
        }
        if (!isFreshFor(initialSignedIn)) {
            refresh(initial = !hasWarmCache, silent = hasWarmCache)
        }
    }

    fun selectCategory(category: ActivityCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    /**
     * Marks recommendation and new-release items that were shown without user interaction
     * as cleared so they won't reappear on the next open of the Top Notification Sheet.
     */
    fun markUnreactedFeedItemsCleared(feedItemIds: Set<String>, artistIds: Set<String>) {
        if (feedItemIds.isEmpty() && artistIds.isEmpty()) return
        val updatedFeedCleared = (loadClearedFeedIds() + feedItemIds).toList().takeLast(400).toSet()
        val updatedArtistCleared = (loadClearedArtistIds() + artistIds).toList().takeLast(120).toSet()
        prefs.edit()
            .putStringSet(KEY_CLEARED_FEED_IDS, updatedFeedCleared)
            .putStringSet(KEY_CLEARED_ARTIST_IDS, updatedArtistCleared)
            .apply()

        val filteredNew = _uiState.value.newItems.filterNot { it.id in feedItemIds }
        val filteredEarlier = _uiState.value.earlierItems.filterNot { it.id in feedItemIds }
        val filteredArtists = _uiState.value.suggestedArtists.filterNot { it.id in artistIds }
        cachedNewItems = filteredNew
        cachedEarlierItems = filteredEarlier
        cachedSuggestedArtists = filteredArtists

        _uiState.update {
            it.copy(
                newItems = filteredNew,
                earlierItems = filteredEarlier,
                suggestedArtists = filteredArtists
            )
        }
    }

    fun dismissFeedNotificationLocally(item: ActivityFeedItem) {
        markUnreactedFeedItemsCleared(setOf(item.id), emptySet())
        if (item.deleteToken != null) {
            viewModelScope.launch {
                runCatching { editionHooks.deleteActivityNotification(item) }
            }
        }
    }

    fun clearAllFeedNotifications() {
        val current = _uiState.value
        val feedIds = (current.newItems + current.earlierItems).map { it.id }.toSet()
        markUnreactedFeedItemsCleared(feedIds, emptySet())
    }

    fun refresh(initial: Boolean = false, silent: Boolean = false) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = initial && it.newItems.isEmpty() && it.earlierItems.isEmpty() && it.suggestedArtists.isEmpty(),
                    isRefreshing = !initial && !silent,
                    errorMessage = null
                )
            }
            runCatching {
                coroutineScope {
                    val quotaDeferred = async {
                        runCatching { editionHooks.fetchMuzoQuotaStatus() }.getOrNull()
                    }
                    val updateDeferred = async {
                        runCatching {
                            InAppUpdater.latestUpdateState.value
                                ?: InAppUpdater.checkForUpdate(BuildConfig.VERSION_NAME)
                        }.getOrNull()
                    }
                    val feedDeferred = async {
                        runCatching { editionHooks.fetchActivityFeed() }.getOrNull()
                    }

                    val quota = quotaDeferred.await()
                    val update = updateDeferred.await()
                    val feed = feedDeferred.await()

                    val signedIn = editionHooks.hasYoutubeLoginCookie()
                    val clearedFeed = loadClearedFeedIds()
                    val clearedArtists = loadClearedArtistIds()
                    val newItems = (feed?.newItems ?: emptyList()).filterNot { it.id in clearedFeed }
                    val earlierItems = (feed?.earlierItems ?: emptyList()).filterNot { it.id in clearedFeed }
                    val suggestedArtists = (feed?.suggestedArtists ?: emptyList()).filterNot { it.id in clearedArtists }

                    cachedNewItems = newItems
                    cachedEarlierItems = earlierItems
                    cachedSuggestedArtists = suggestedArtists
                    cachedQuota = quota
                    cachedSignedIn = signedIn
                    cachedAtMs = System.currentTimeMillis()

                    _uiState.update { current ->
                        current.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isSignedIn = signedIn,
                            muzoQuota = quota,
                            updateState = update ?: current.updateState,
                            newItems = newItems,
                            earlierItems = earlierItems,
                            suggestedArtists = suggestedArtists,
                            errorMessage = null
                        )
                    }
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = err.message ?: "Could not load activity"
                    )
                }
            }
        }
    }

    fun deleteNotification(item: ActivityFeedItem) {
        if (item.id in _uiState.value.deletingItemIds) return
        val wasInNew = _uiState.value.newItems.any { it.id == item.id }
        val prevNew = _uiState.value.newItems
        val prevEarlier = _uiState.value.earlierItems

        val updatedNew = prevNew.filterNot { it.id == item.id }
        val updatedEarlier = prevEarlier.filterNot { it.id == item.id }
        _uiState.update { state ->
            state.copy(
                deletingItemIds = state.deletingItemIds + item.id,
                newItems = updatedNew,
                earlierItems = updatedEarlier
            )
        }

        viewModelScope.launch {
            val success = runCatching {
                editionHooks.deleteActivityNotification(item)
            }.getOrDefault(false)

            _uiState.update { state ->
                if (success) {
                    cachedNewItems = updatedNew
                    cachedEarlierItems = updatedEarlier
                    state.copy(deletingItemIds = state.deletingItemIds - item.id)
                } else {
                    state.copy(
                        deletingItemIds = state.deletingItemIds - item.id,
                        newItems = if (wasInNew) prevNew else state.newItems,
                        earlierItems = if (!wasInNew) prevEarlier else state.earlierItems
                    )
                }
            }
        }
    }

    fun toggleSubscribeArtist(artist: SuggestedArtistItem) {
        if (artist.id in _uiState.value.subscribingArtistIds) return
        val targetSubscribe = !artist.isSubscribed
        viewModelScope.launch {
            _uiState.update { it.copy(subscribingArtistIds = it.subscribingArtistIds + artist.id) }
            val success = runCatching {
                editionHooks.subscribeYoutubeChannelResult(artist.id, targetSubscribe)
            }.getOrDefault(false)
            _uiState.update { state ->
                val updatedArtists = if (success) {
                    state.suggestedArtists.map { item ->
                        if (item.id == artist.id) item.copy(isSubscribed = targetSubscribe) else item
                    }
                } else {
                    state.suggestedArtists
                }
                if (success) {
                    cachedSuggestedArtists = updatedArtists
                }
                state.copy(
                    subscribingArtistIds = state.subscribingArtistIds - artist.id,
                    suggestedArtists = updatedArtists
                )
            }
        }
    }
}
