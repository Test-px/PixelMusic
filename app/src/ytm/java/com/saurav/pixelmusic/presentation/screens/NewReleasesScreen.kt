@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package com.saurav.pixelmusic.presentation.screens

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavController
import com.saurav.pixelmusic.data.cache.BrowseScreenCache
import com.saurav.pixelmusic.presentation.components.ExpressiveGroupedCardSpacing
import com.saurav.pixelmusic.presentation.components.ExpressiveHeroCollageHeader
import com.saurav.pixelmusic.presentation.components.MiniPlayerHeight
import com.saurav.pixelmusic.presentation.components.SmartImage
import com.saurav.pixelmusic.presentation.components.expressiveGroupedCardShape
import com.saurav.pixelmusic.presentation.components.expressiveTapColorWave
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafely
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.ui.blur.ProgressiveStatusBarHeaderBackdrop
import com.saurav.pixelmusic.ui.modifiers.scrollMotionBlur
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import saurav.shru.pixelmusic.innertube.YouTube

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun NewReleasesScreen(
    navController: NavController,
    playerViewModel: PlayerViewModel,
    onBackClick: () -> Unit
) {
    var albums by remember {
        mutableStateOf(BrowseScreenCache.peekNewReleases().orEmpty())
    }
    var isLoading by remember { mutableStateOf(albums.isEmpty()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val pullRefreshState = rememberPullToRefreshState()
    val isMotionBlurEnabled by playerViewModel.userPreferencesRepository.uiMotionBlurEnabledFlow
        .collectAsStateWithLifecycle(initialValue = false)

    fun loadReleases(refresh: Boolean = false) {
        scope.launch {
            if (!refresh) {
                val cached = BrowseScreenCache.getNewReleases(context)
                if (!cached.isNullOrEmpty()) {
                    albums = cached
                    isLoading = false
                    return@launch
                }
            }
            if (refresh) isRefreshing = true else isLoading = true
            error = null
            val result = withContext(Dispatchers.IO) {
                YouTube.newReleaseAlbums().getOrNull()
            }
            if (result != null) {
                albums = result
                BrowseScreenCache.putNewReleases(context, result)
            } else {
                error = "Failed to load new releases"
            }
            isLoading = false
            isRefreshing = false
        }
    }

    LaunchedEffect(Unit) {
        loadReleases(refresh = false)
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val surfaceColor = MaterialTheme.colorScheme.surface
    val primaryColor = MaterialTheme.colorScheme.primary
    val backgroundBrush = remember(surfaceColor, primaryColor) {
        Brush.verticalGradient(
            colors = listOf(
                primaryColor.copy(alpha = 0.20f),
                surfaceColor.copy(alpha = 0.58f),
                surfaceColor
            ),
            endY = 1000f
        )
    }

    val subtitleText = when {
        isLoading && albums.isEmpty() -> "Fetching from YouTube..."
        albums.isNotEmpty() -> "${albums.size} fresh releases from YouTube"
        else -> "Fresh albums & singles"
    }
    val heroArt = albums.firstOrNull()?.thumbnail

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
    ) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { loadReleases(refresh = true) },
            state = pullRefreshState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    state = pullRefreshState,
                    isRefreshing = isRefreshing,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = statusBarTop + 12.dp)
                )
            }
        ) {
            when {
                isLoading && albums.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        ContainedLoadingIndicator()
                    }
                }

                error != null && albums.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = error ?: "Unknown error",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = { loadReleases(refresh = false) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Retry")
                        }
                    }
                }

                else -> {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (isLandscape) {
                            ExpressiveHeroCollageHeader(
                                title = "New Releases",
                                subtitle = subtitleText,
                                songs = emptyList(),
                                artworkUriOverride = heroArt,
                                isLandscapeFullHeight = true,
                                bottomContentPadding = MiniPlayerHeight + navBarBottom + 20.dp,
                                modifier = Modifier
                                    .weight(0.45f)
                                    .fillMaxHeight(),
                                trailingAction = {
                                    IconButton(
                                        onClick = { loadReleases(refresh = true) },
                                        modifier = Modifier.size(34.dp),
                                        enabled = !isRefreshing
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = "Refresh",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            )
                        }

                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(if (isLandscape) 0.55f else 1f)
                                .fillMaxHeight()
                                .scrollMotionBlur(listState, enabled = isMotionBlurEnabled),
                            contentPadding = PaddingValues(
                                top = if (isLandscape) statusBarTop + 12.dp else 0.dp,
                                bottom = navBarBottom + MiniPlayerHeight + 28.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            if (!isLandscape) {
                                item(key = "nr_hero_header") {
                                    val parallaxOffset by remember {
                                        derivedStateOf {
                                            if (listState.firstVisibleItemIndex == 0) {
                                                listState.firstVisibleItemScrollOffset * 0.45f
                                            } else {
                                                0f
                                            }
                                        }
                                    }
                                    val collageAlpha by remember {
                                        derivedStateOf {
                                            (1f - (listState.firstVisibleItemScrollOffset / 520f)).coerceIn(0f, 1f)
                                        }
                                    }
                                    ExpressiveHeroCollageHeader(
                                        title = "New Releases",
                                        subtitle = subtitleText,
                                        songs = emptyList(),
                                        artworkUriOverride = heroArt,
                                        headerHeight = 310.dp,
                                        parallaxOffset = parallaxOffset,
                                        collageAlpha = collageAlpha,
                                        trailingAction = {
                                            IconButton(
                                                onClick = { loadReleases(refresh = true) },
                                                modifier = Modifier.size(34.dp),
                                                enabled = !isRefreshing
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Refresh,
                                                    contentDescription = "Refresh",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    )
                                }
                            }

                            // Featured Highlights Shelf
                            if (albums.size >= 2) {
                                item(key = "featured_shelf") {
                                    val hero1 = albums[0]
                                    val hero2 = albums[1]
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Card(
                                            onClick = { navController.navigateSafely(Screen.AlbumDetail.createRoute(hero1.browseId)) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(204.dp),
                                            shape = RoundedCornerShape(18.dp),
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                                        ) {
                                            Box(modifier = Modifier.fillMaxSize()) {
                                                SmartImage(
                                                    model = hero1.thumbnail,
                                                    contentDescription = hero1.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(
                                                            Brush.verticalGradient(
                                                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                                                            )
                                                        )
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp),
                                                    color = MaterialTheme.colorScheme.primaryContainer,
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .padding(top = 12.dp)
                                                ) {
                                                    Text(
                                                        text = "RELEASED",
                                                        fontFamily = GoogleSansRounded,
                                                        fontWeight = FontWeight.Black,
                                                        fontSize = 10.sp,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        letterSpacing = 1.5.sp,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                    )
                                                }
                                                Column(
                                                    modifier = Modifier
                                                        .align(Alignment.BottomStart)
                                                        .padding(12.dp)
                                                ) {
                                                    Text(
                                                        text = hero1.title,
                                                        fontFamily = GoogleSansRounded,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 14.sp,
                                                        color = Color.White,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = hero1.artists?.firstOrNull()?.name ?: "New Release",
                                                        fontSize = 11.sp,
                                                        color = Color.White.copy(alpha = 0.82f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }

                                        Card(
                                            onClick = { navController.navigateSafely(Screen.AlbumDetail.createRoute(hero2.browseId)) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(204.dp),
                                            shape = RoundedCornerShape(18.dp),
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                                        ) {
                                            Box(modifier = Modifier.fillMaxSize()) {
                                                SmartImage(
                                                    model = hero2.thumbnail,
                                                    contentDescription = hero2.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(
                                                            Brush.verticalGradient(
                                                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                                                            )
                                                        )
                                                )
                                                Column(
                                                    modifier = Modifier
                                                        .align(Alignment.BottomStart)
                                                        .padding(12.dp)
                                                ) {
                                                    Text(
                                                        text = hero2.title,
                                                        fontFamily = GoogleSansRounded,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 14.sp,
                                                        color = Color.White,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = hero2.artists?.firstOrNull()?.name ?: "New Release Mix",
                                                        fontSize = 11.sp,
                                                        color = Color.White.copy(alpha = 0.82f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Albums & singles horizontal carousel
                            if (albums.size > 2) {
                                item(key = "albums_header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Albums & singles",
                                            fontFamily = GoogleSansRounded,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.titleLarge,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                item(key = "albums_carousel") {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        items(albums.drop(2).take(12), key = { "album_h_${it.browseId}" }) { album ->
                                            Column(
                                                modifier = Modifier
                                                    .width(142.dp)
                                                    .clickable { navController.navigateSafely(Screen.AlbumDetail.createRoute(album.browseId)) }
                                            ) {
                                                SmartImage(
                                                    model = album.thumbnail,
                                                    contentDescription = album.title,
                                                    contentScale = ContentScale.Crop,
                                                    shape = RoundedCornerShape(16.dp),
                                                    modifier = Modifier.size(142.dp)
                                                )
                                                Spacer(modifier = Modifier.height(6.dp))
                                                Text(
                                                    text = album.title,
                                                    fontFamily = GoogleSansRounded,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "Album • ${album.artists?.firstOrNull()?.name ?: ""}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // More to explore expressive grouped list
                            if (albums.size > 14) {
                                item(key = "more_header") {
                                    Text(
                                        text = "More to explore",
                                        fontFamily = GoogleSansRounded,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 20.dp)
                                    )
                                }

                                item(key = "more_to_explore_group") {
                                    val moreAlbums = remember(albums) { albums.drop(14) }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp),
                                        verticalArrangement = Arrangement.spacedBy(ExpressiveGroupedCardSpacing)
                                    ) {
                                        moreAlbums.forEachIndexed { index, album ->
                                            val cardShape = expressiveGroupedCardShape(index, moreAlbums.size)
                                            Surface(
                                                onClick = { navController.navigateSafely(Screen.AlbumDetail.createRoute(album.browseId)) },
                                                shape = cardShape,
                                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .expressiveTapColorWave(
                                                        waveColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                                                        shape = cardShape
                                                    )
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    SmartImage(
                                                        model = album.thumbnail,
                                                        contentDescription = album.title,
                                                        contentScale = ContentScale.Crop,
                                                        shape = RoundedCornerShape(10.dp),
                                                        modifier = Modifier.size(54.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(14.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = album.title,
                                                            fontFamily = GoogleSansRounded,
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = album.artists?.firstOrNull()?.name ?: "Album",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        ProgressiveStatusBarHeaderBackdrop(
            extraHeight = 64.dp,
            scrimColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        FilledTonalIconButton(
            onClick = onBackClick,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f),
                contentColor = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 14.dp, top = 8.dp)
                .size(42.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back"
            )
        }
    }
}
