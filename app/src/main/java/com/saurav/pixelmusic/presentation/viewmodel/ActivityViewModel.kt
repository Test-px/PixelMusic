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
    private val editionHooks: EditionHooks,
    private val autoBackupManager: AutoBackupManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(ActivityUiState())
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
        refresh(initial = true)
    }

    fun selectCategory(category: ActivityCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun refresh(initial: Boolean = false) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = initial && it.newItems.isEmpty() && it.earlierItems.isEmpty(),
                    isRefreshing = !initial,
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
                    _uiState.update { current ->
                        current.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isSignedIn = signedIn,
                            muzoQuota = quota,
                            updateState = update ?: current.updateState,
                            newItems = feed?.newItems ?: emptyList(),
                            earlierItems = feed?.earlierItems ?: emptyList(),
                            suggestedArtists = emptyList(),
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

        _uiState.update { state ->
            state.copy(
                deletingItemIds = state.deletingItemIds + item.id,
                newItems = state.newItems.filterNot { it.id == item.id },
                earlierItems = state.earlierItems.filterNot { it.id == item.id }
            )
        }

        viewModelScope.launch {
            val success = runCatching {
                editionHooks.deleteActivityNotification(item)
            }.getOrDefault(false)

            _uiState.update { state ->
                if (success) {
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
                state.copy(
                    subscribingArtistIds = state.subscribingArtistIds - artist.id,
                    suggestedArtists = if (success) {
                        state.suggestedArtists.map { item ->
                            if (item.id == artist.id) item.copy(isSubscribed = targetSubscribe) else item
                        }
                    } else {
                        state.suggestedArtists
                    }
                )
            }
        }
    }
}
