package com.saurav.pixelmusic.edition

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.presentation.viewmodel.SettingsViewModel
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OfflineEditionUiBridge @Inject constructor() : EditionUiBridge {
    override fun registerYtmRoutes(
        builder: NavGraphBuilder,
        navController: NavHostController,
        playerViewModel: PlayerViewModel,
        paddingValues: PaddingValues
    ) = Unit

    override fun registerSetupAuthRoute(
        builder: NavGraphBuilder,
        setupNavController: NavHostController
    ) = Unit

    @Composable
    override fun PixelJamSheetHost(
        playerViewModel: PlayerViewModel,
        onDismiss: () -> Unit
    ) = Unit

    @Composable
    override fun MusicRecognitionOverlayHost(
        visible: Boolean,
        onDismiss: () -> Unit,
        onSongRecognized: (Song) -> Unit
    ) = Unit

    @Composable
    override fun ExpandableAccountCardHost(
        navController: NavController,
        settingsViewModel: SettingsViewModel
    ) = Unit

    @Composable
    override fun AdvancedTokenLoginDialogHost(
        showDialog: Boolean,
        useAuthViewModel: Boolean,
        onDismiss: () -> Unit,
        onTokenSaved: (String) -> Unit
    ) = Unit

    @Composable
    override fun HomeFavoriteArtistReleasesHost(
        navController: NavController,
        playerViewModel: PlayerViewModel
    ) = Unit

    @Composable
    override fun DailyMixGenSheetHost(
        playerViewModel: PlayerViewModel,
        showSheet: Boolean,
        onDismiss: () -> Unit
    ) = Unit

    @Composable
    override fun HomeQuickPicksHost(
        navController: NavController,
        playerViewModel: PlayerViewModel,
        displayMode: com.saurav.pixelmusic.data.preferences.QuickPicksDisplayMode,
        sectionStyle: com.saurav.pixelmusic.data.preferences.QuickPicksSectionStyle,
        notInterestedSongIds: Set<String>,
        onOpenSongInfo: (Song) -> Unit
    ) = Unit
}
