package com.tryliner.mobile.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.tryliner.mobile.core.model.SearchFilter
import com.tryliner.mobile.core.model.SearchResultItem
import com.tryliner.mobile.ui.AppRoute
import com.tryliner.mobile.ui.LinerViewModel
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerIcons
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme

/**
 * 1:1 port of Liner Desktop's spring-animated Search Island (`AppFrame.tsx` + `SearchResultsList.tsx`).
 */
@Composable
fun SearchOverlay(viewModel: LinerViewModel) {
    val colors = LinerTheme.colors
    val search by viewModel.searchState.collectAsState()
    val history by viewModel.searchHistory.collectAsState()
    val player by viewModel.playerState.collectAsState()
    val likedIds by viewModel.likedIds.collectAsState()

    AnimatedVisibility(
        visible = search.open,
        enter = fadeIn(spring(stiffness = 520f, dampingRatio = 0.9f)) + scaleIn(initialScale = 0.96f, animationSpec = spring(stiffness = 520f, dampingRatio = 0.9f)),
        exit = fadeOut() + scaleOut(targetScale = 0.97f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.bgOverlay)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Search Bar Island
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LinerTextInput(
                        value = search.query,
                        onValueChange = { viewModel.updateSearchQuery(it) },
                        placeholder = "Search songs, artists, albums, users...",
                        leading = { LinerIcons.Search(tint = colors.textSecondary, size = 18.dp) },
                        trailing = {
                            if (search.query.isNotEmpty()) {
                                LinerIconButton(onClick = { viewModel.updateSearchQuery("") }, size = 26.dp) {
                                    LinerIcons.Close(tint = colors.textTertiary, size = 14.dp)
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    LinerIconButton(onClick = { viewModel.closeSearch() }, background = colors.fill, size = 40.dp) {
                        LinerIcons.Close(tint = colors.textPrimary, size = 18.dp)
                    }
                }

                // Filter Pills
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        LinerPillTabs(
                            labels = listOf("All", "Songs", "Artists", "Albums", "Playlists", "Users"),
                            selectedIndex = SearchFilter.entries.indexOf(search.filter),
                            onSelect = { viewModel.updateSearchFilter(SearchFilter.entries[it]) },
                        )
                    }
                }

                // Results / History Island
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LinerRadii.xl2))
                        .background(colors.bgPanel)
                        .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.xl2)),
                ) {
                    when {
                        search.query.isBlank() -> {
                            LazyColumn(contentPadding = PaddingValues(12.dp)) {
                                if (history.isEmpty()) {
                                    item {
                                        EmptyStateMessage(
                                            "Search YouTube Music, SoundCloud & Liner",
                                            "Find tracks, artists, albums, public playlists, and friends.",
                                        )
                                    }
                                } else {
                                    item {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            LinerText("Recent searches", color = colors.textSecondary, style = LinerTheme.type.caption)
                                            LinerText(
                                                "Clear",
                                                color = colors.accentBrandText,
                                                style = LinerTheme.type.caption,
                                                modifier = Modifier.clickable { viewModel.clearSearchHistory() },
                                            )
                                        }
                                    }
                                    items(history, key = { "hist_${it.id}_${it.type}" }) { h ->
                                        LibraryEntityRow(
                                            title = h.title,
                                            subtitle = "${h.type.replaceFirstChar { it.uppercase() }} • ${h.subtitle}",
                                            coverUrl = h.coverUrl,
                                            coverSigner = viewModel.container.coverSigner,
                                            isCircle = h.type == "artist" || h.type == "profile",
                                            onClick = {
                                                when (h.type) {
                                                    "artist" -> viewModel.navigate(AppRoute.ArtistRoute(h.id, h.title))
                                                    "album" -> viewModel.navigate(AppRoute.AlbumRoute(h.id, h.title))
                                                    "playlist" -> viewModel.navigate(AppRoute.CatalogPlaylistRoute(h.id, h.title))
                                                    "user_playlist" -> viewModel.navigate(AppRoute.UserPlaylistRoute(h.id, h.title))
                                                    "profile" -> viewModel.navigate(AppRoute.ProfileRoute(h.id))
                                                    else -> viewModel.updateSearchQuery(h.title)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        search.loading && search.results.isEmpty() -> {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                repeat(6) { LinerSkeletonBox(modifier = Modifier.fillMaxWidth().height(54.dp)) }
                            }
                        }
                        search.results.isEmpty() -> {
                            EmptyStateMessage("No results for \"${search.query}\"", "Try another keyword or switch filter.")
                        }
                        else -> {
                            LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                                items(search.results, key = { "${it::class.simpleName}_${it.id}" }) { item ->
                                    when (item) {
                                        is SearchResultItem.TrackHit -> TrackRow(
                                            track = item.track,
                                            isPlaying = player.currentTrack?.id == item.track.id,
                                            isLiked = item.track.id in likedIds,
                                            coverSigner = viewModel.container.coverSigner,
                                            onClick = {
                                                viewModel.recordSearchHistory(item)
                                                val allTracks = search.results.filterIsInstance<SearchResultItem.TrackHit>().map { it.track }
                                                viewModel.container.playerEngine.playTrack(
                                                    track = item.track,
                                                    queue = allTracks.ifEmpty { listOf(item.track) },
                                                    contextName = "search:${search.query}",
                                                )
                                            },
                                            onToggleLike = { viewModel.toggleTrackLike(item.track) },
                                            onMoreClick = { viewModel.openTrackMenu(item.track) },
                                            modifier = Modifier.padding(horizontal = 6.dp),
                                        )
                                        is SearchResultItem.ArtistHit -> LibraryEntityRow(
                                            title = item.name,
                                            subtitle = item.subtitle ?: "Artist",
                                            coverUrl = item.cover?.url,
                                            coverSigner = viewModel.container.coverSigner,
                                            isCircle = true,
                                            onClick = {
                                                viewModel.recordSearchHistory(item)
                                                viewModel.navigate(AppRoute.ArtistRoute(item.id, item.name))
                                            },
                                        )
                                        is SearchResultItem.AlbumHit -> LibraryEntityRow(
                                            title = item.title,
                                            subtitle = "Album • ${item.artists.joinToString(", ") { it.name }}",
                                            coverUrl = item.cover?.url,
                                            coverSigner = viewModel.container.coverSigner,
                                            onClick = {
                                                viewModel.recordSearchHistory(item)
                                                viewModel.navigate(AppRoute.AlbumRoute(item.id, item.title))
                                            },
                                        )
                                        is SearchResultItem.PlaylistHit -> LibraryEntityRow(
                                            title = item.title,
                                            subtitle = "Playlist • ${item.author ?: "Liner"}",
                                            coverUrl = item.cover?.url,
                                            coverSigner = viewModel.container.coverSigner,
                                            onClick = {
                                                viewModel.recordSearchHistory(item)
                                                if (item.isUserPlaylist) {
                                                    viewModel.navigate(AppRoute.UserPlaylistRoute(item.id, item.title))
                                                } else {
                                                    viewModel.navigate(AppRoute.CatalogPlaylistRoute(item.id, item.title))
                                                }
                                            },
                                        )
                                        is SearchResultItem.ProfileHit -> LibraryEntityRow(
                                            title = item.profile.displayName ?: item.profile.username ?: "User",
                                            subtitle = item.profile.username?.let { "@$it" } ?: "Profile",
                                            coverUrl = item.profile.avatarUrl,
                                            coverSigner = viewModel.container.coverSigner,
                                            isCircle = true,
                                            onClick = {
                                                viewModel.recordSearchHistory(item)
                                                viewModel.navigate(AppRoute.ProfileRoute(item.profile.username ?: item.profile.id))
                                            },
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
