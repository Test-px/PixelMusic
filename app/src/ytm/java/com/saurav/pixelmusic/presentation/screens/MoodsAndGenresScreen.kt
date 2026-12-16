@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package com.saurav.pixelmusic.presentation.screens

import android.content.res.Configuration
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.saurav.pixelmusic.data.cache.BrowseScreenCache
import com.saurav.pixelmusic.presentation.components.ExpressiveHeroCollageHeader
import com.saurav.pixelmusic.presentation.components.MiniPlayerHeight
import com.saurav.pixelmusic.presentation.components.expressiveTapColorWave
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafely
import com.saurav.pixelmusic.ui.blur.ProgressiveStatusBarHeaderBackdrop
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import saurav.shru.pixelmusic.innertube.YouTube

data class MoodCategoryItem(
    val name: String,
    val color: Color,
    val browseId: String = "FEmusic_moods_and_genre_category",
    val params: String? = null
)

private val FOR_YOU_MOODS = listOf(
    MoodCategoryItem("Romance", Color(0xFFE53935)),
    MoodCategoryItem("Feel good", Color(0xFF43A047)),
    MoodCategoryItem("Hindi", Color(0xFFFDD835)),
    MoodCategoryItem("Party", Color(0xFF8E24AA)),
    MoodCategoryItem("Desi hip-hop", Color(0xFFFB8C00)),
    MoodCategoryItem("Commute", Color(0xFFFDD835))
)

private val MOODS_AND_MOMENTS = listOf(
    MoodCategoryItem("Chill", Color(0xFF1E88E5)),
    MoodCategoryItem("Commute", Color(0xFFFBC02D)),
    MoodCategoryItem("Energize", Color(0xFFFDD835)),
    MoodCategoryItem("Feel good", Color(0xFF43A047)),
    MoodCategoryItem("Focus", Color(0xFF00897B)),
    MoodCategoryItem("Gaming", Color(0xFF3949AB)),
    MoodCategoryItem("Party", Color(0xFF8E24AA)),
    MoodCategoryItem("Romance", Color(0xFFE53935)),
    MoodCategoryItem("Sad", Color(0xFF5E35B1)),
    MoodCategoryItem("Sleep", Color(0xFF546E7A))
)

private val GENRES = listOf(
    MoodCategoryItem("Bollywood", Color(0xFFFBC02D)),
    MoodCategoryItem("Pop", Color(0xFFD81B60)),
    MoodCategoryItem("Hip-Hop", Color(0xFFF4511E)),
    MoodCategoryItem("Rock", Color(0xFFD32F2F)),
    MoodCategoryItem("Electronic", Color(0xFF00ACC1)),
    MoodCategoryItem("Classical", Color(0xFF6D4C41)),
    MoodCategoryItem("Jazz", Color(0xFFFFB300)),
    MoodCategoryItem("Folk", Color(0xFF7CB342)),
    MoodCategoryItem("Metal", Color(0xFF424242)),
    MoodCategoryItem("Punjabi", Color(0xFFFB8C00)),
    MoodCategoryItem("Tamil", Color(0xFF1E88E5)),
    MoodCategoryItem("Telugu", Color(0xFF00897B)),
    MoodCategoryItem("Bengali", Color(0xFF00897B)),
    MoodCategoryItem("Indie", Color(0xFF43A047))
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MoodsAndGenresScreen(
    navController: NavController,
    onBackClick: () -> Unit
) {
    val listState = rememberLazyListState()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pullRefreshState = rememberPullToRefreshState()
    var isRefreshing by remember { mutableStateOf(false) }
    var remoteSections by remember {
        mutableStateOf(BrowseScreenCache.peekMoodsAndGenres())
    }

    fun loadMoodsAndGenres(refresh: Boolean = false) {
        scope.launch {
            if (!refresh) {
                val cached = BrowseScreenCache.getMoodsAndGenres(context)
                if (!cached.isNullOrEmpty()) {
                    remoteSections = cached
                    return@launch
                }
            }
            if (refresh) isRefreshing = true
            val res = withContext(Dispatchers.IO) {
                YouTube.moodsAndGenres().getOrNull()
            }
            if (!res.isNullOrEmpty()) {
                remoteSections = res
                BrowseScreenCache.putMoodsAndGenres(context, res)
            }
            isRefreshing = false
        }
    }

    LaunchedEffect(Unit) {
        loadMoodsAndGenres(refresh = false)
    }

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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
    ) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { loadMoodsAndGenres(refresh = true) },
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
            Row(modifier = Modifier.fillMaxSize()) {
                if (isLandscape) {
                    ExpressiveHeroCollageHeader(
                        title = "Moods & Genres",
                        subtitle = "Explore music by vibe",
                        songs = emptyList(),
                        showCollage = false,
                        isLandscapeFullHeight = true,
                        bottomContentPadding = MiniPlayerHeight + navBarBottom + 20.dp,
                        modifier = Modifier
                            .weight(0.45f)
                            .fillMaxHeight(),
                        trailingAction = {
                            IconButton(
                                onClick = { loadMoodsAndGenres(refresh = true) },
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
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(
                        top = if (isLandscape) statusBarTop + 12.dp else 0.dp,
                        bottom = navBarBottom + MiniPlayerHeight + 32.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    if (!isLandscape) {
                        item(key = "mg_hero_header") {
                            ExpressiveHeroCollageHeader(
                                title = "Moods & Genres",
                                subtitle = "Explore music by vibe",
                                songs = emptyList(),
                                showCollage = false,
                                headerHeight = 230.dp,
                                trailingAction = {
                                    IconButton(
                                        onClick = { loadMoodsAndGenres(refresh = true) },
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

                    val sections = remoteSections
                    if (!sections.isNullOrEmpty()) {
                        sections.forEachIndexed { sIndex, section ->
                            item(key = "remote_section_title_$sIndex") {
                                Text(
                                    text = section.title,
                                    fontFamily = GoogleSansRounded,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 20.dp)
                                )
                            }

                            val mappedItems = section.items.map { item ->
                                val color = item.stripeColor?.let { Color(it.toInt()) }
                                    ?: when (sIndex % 4) {
                                        0 -> Color(0xFFE53935)
                                        1 -> Color(0xFF43A047)
                                        2 -> Color(0xFFFDD835)
                                        else -> Color(0xFF8E24AA)
                                    }
                                MoodCategoryItem(
                                    name = item.title,
                                    color = color,
                                    browseId = item.browseId,
                                    params = item.params
                                )
                            }

                            item(key = "remote_section_grid_$sIndex") {
                                MoodGridSection(
                                    items = mappedItems,
                                    onItemClick = { mood ->
                                        navController.navigateSafely(
                                            Screen.MoodDetail.createRoute(
                                                title = mood.name,
                                                browseId = mood.browseId,
                                                params = mood.params
                                            )
                                        )
                                    }
                                )
                            }
                        }
                    } else {
                        item(key = "for_you_title") {
                            Text(
                                text = "For you",
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            )
                        }

                        item(key = "for_you_grid") {
                            MoodGridSection(
                                items = FOR_YOU_MOODS,
                                onItemClick = { mood ->
                                    navController.navigateSafely(
                                        Screen.MoodDetail.createRoute(
                                            title = mood.name,
                                            browseId = mood.browseId,
                                            params = mood.params
                                        )
                                    )
                                }
                            )
                        }

                        item(key = "moods_moments_title") {
                            Text(
                                text = "Moods & moments",
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            )
                        }

                        item(key = "moods_moments_grid") {
                            MoodGridSection(
                                items = MOODS_AND_MOMENTS,
                                onItemClick = { mood ->
                                    navController.navigateSafely(
                                        Screen.MoodDetail.createRoute(
                                            title = mood.name,
                                            browseId = mood.browseId,
                                            params = mood.params
                                        )
                                    )
                                }
                            )
                        }

                        item(key = "genres_title") {
                            Text(
                                text = "Genres",
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            )
                        }

                        item(key = "genres_grid") {
                            MoodGridSection(
                                items = GENRES,
                                onItemClick = { mood ->
                                    navController.navigateSafely(
                                        Screen.MoodDetail.createRoute(
                                            title = mood.name,
                                            browseId = mood.browseId,
                                            params = mood.params
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }

        ProgressiveStatusBarHeaderBackdrop(
            extraHeight = 64.dp,
            alpha = com.saurav.pixelmusic.presentation.components.rememberHeroTopScrimAlpha(listState),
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

@Composable
private fun MoodGridSection(
    items: List<MoodCategoryItem>,
    onItemClick: (MoodCategoryItem) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val pairs = items.chunked(2)
        pairs.forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                pair.forEach { mood ->
                    MoodPillCard(
                        mood = mood,
                        modifier = Modifier.weight(1f),
                        onClick = { onItemClick(mood) }
                    )
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MoodPillCard(
    mood: MoodCategoryItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val cardShape = RoundedCornerShape(14.dp)

    Surface(
        onClick = onClick,
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
        modifier = modifier
            .height(54.dp)
            .expressiveTapColorWave(
                waveColor = mood.color.copy(alpha = 0.28f),
                shape = cardShape
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(26.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(mood.color)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = mood.name,
                fontFamily = GoogleSansRounded,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
