package com.saurav.pixelmusic.presentation.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.scale
import com.saurav.pixelmusic.data.remote.youtube.toNativeSong
import com.saurav.pixelmusic.presentation.components.subcomps.ExpressiveSelectionOverlayBadge
import com.saurav.pixelmusic.presentation.components.subcomps.rememberCardSelectionAnimState
import com.saurav.pixelmusic.presentation.components.subcomps.selectionBorder
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import saurav.shru.pixelmusic.innertube.models.YTItem
import saurav.shru.pixelmusic.innertube.models.SongItem
import saurav.shru.pixelmusic.innertube.models.AlbumItem

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FavoriteArtistReleasesSection(
    releases: List<YTItem>,
    onSongClick: (SongItem) -> Unit,
    onAlbumClick: (AlbumItem) -> Unit,
    modifier: Modifier = Modifier,
    isSelectionMode: Boolean = false,
    selectedSongIds: Set<String> = emptySet(),
    getSelectionIndex: (String) -> Int? = { null },
    onSongLongPress: ((SongItem) -> Unit)? = null
) {
    if (releases.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "New Releases from Fav Artists",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 20.dp)
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(releases) { item ->
                when (item) {
                    is SongItem -> {
                        val nativeId = remember(item.id) { item.toNativeSong().id }
                        val isSelected = selectedSongIds.contains(nativeId)
                        ArtistReleaseCard(
                            title = item.title,
                            subtitle = "Song • ${item.artists.joinToString { it.name }}",
                            imageUrl = item.thumbnail,
                            isSelected = isSelected,
                            selectionIndex = if (isSelected) getSelectionIndex(nativeId) else null,
                            onClick = {
                                if (isSelectionMode && onSongLongPress != null) {
                                    onSongLongPress(item)
                                } else {
                                    onSongClick(item)
                                }
                            },
                            onLongClick = onSongLongPress?.let { { it(item) } }
                        )
                    }
                    is AlbumItem -> {
                        ArtistReleaseCard(
                            title = item.title,
                            subtitle = "Album • ${item.artists?.joinToString { it.name } ?: ""}",
                            imageUrl = item.thumbnail,
                            onClick = { onAlbumClick(item) }
                        )
                    }
                    else -> {}
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArtistReleaseCard(
    title: String,
    subtitle: String,
    imageUrl: String?,
    onClick: () -> Unit,
    isSelected: Boolean = false,
    selectionIndex: Int? = null,
    onLongClick: (() -> Unit)? = null
) {
    val selectionAnim = rememberCardSelectionAnimState(isSelected = isSelected, targetScale = 0.96f)
    val artShape = remember { RoundedCornerShape(16.dp) }
    Column(
        modifier = Modifier
            .width(120.dp)
            .scale(selectionAnim.scale)
            .clip(artShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(120.dp)
                .selectionBorder(selectionAnim, artShape)
                .clip(artShape)
        ) {
            SmartImage(
                model = imageUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            ExpressiveSelectionOverlayBadge(
                isSelected = isSelected,
                selectionIndex = selectionIndex,
                shape = artShape,
                iconSize = 26.dp,
                modifier = Modifier.fillMaxSize()
            )
        }

        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )

        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
