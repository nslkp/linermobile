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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.tryliner.mobile.AppRoute
import com.tryliner.mobile.LinerAppController
import com.tryliner.mobile.core.model.SearchFilter
import com.tryliner.mobile.core.model.SearchResultItem
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerIcon
import com.tryliner.mobile.ui.icons.LinerVectorIcon
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme

/**
 * 1:1 port of Liner Desktop's spring-animated Search Island (`AppFrame.tsx` + `SearchResultsList.tsx`).
 */
@Composable
fun SearchOverlay(controller: LinerAppController) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val search by controller.search.collectAsState()
    val player by controller.playerEngine.state.collectAsState()
    val likedIds by controller.likedTrackIds.collectAsState()

    AnimatedVisibility(
        visible = search.open,
        enter = fadeIn(spring(stiffness = 520f, dampingRatio = 0.9f)) +
            scaleIn(initialScale = 0.96f, animationSpec = spring(stiffness = 520f, dampingRatio = 0.9f)),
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
                        onValueChange = { controller.updateSearchQuery(it) },
                        placeholder = "Search songs, artists, albums, users...",
                        leading = { LinerVectorIcon(LinerIcon.SEARCH, tint = colors.textSecondary, size = 18.dp) },
                        trailing = {
                            if (search.query.isNotEmpty()) {
                                LinerIconButton(
                                    icon = LinerIcon.CLOSE,
                                    onClick = { controller.updateSearchQuery("") },
                                    tint = colors.textTertiary,
                                    size = 26.dp,
                                    iconSize = 14.dp,
                                )
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    LinerIconButton(
                        icon = LinerIcon.CLOSE,
                        onClick = { controller.closeSearch() },
                        tint = colors.textPrimary,
                        containerColor = colors.fill,
                        size = 42.dp,
                        iconSize = 18.dp,
                    )
                }

                // Filter Pills
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        LinerPillTabs(
                            items = SearchFilter.entries,
                            selected = search.filter,
                            labelOf = {
                                when (it) {
                                    SearchFilter.ALL -> "All"
                                    SearchFilter.TRACKS -> "Songs"
                                    SearchFilter.ARTISTS -> "Artists"
                                    SearchFilter.ALBUMS -> "Albums"
                                    SearchFilter.PLAYLISTS -> "Playlists"
                                    SearchFilter.USERS -> "Users"
                                }
                            },
                            onSelect = { controller.updateSearchFilter(it) },
                        )
                    }
                }

                // Results / History Island
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LinerRadii.Xl2))
                        .background(colors.bgPanel)
                        .border(0.75.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.Xl2)),
                ) {
                    when {
                        search.query.isBlank() -> {
                            LazyColumn(contentPadding = PaddingValues(12.dp)) {
                                if (search.history.isEmpty()) {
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
                                            BasicText("Recent searches", style = typo.caption.copy(color = colors.textSecondary))
                                            BasicText(
                                                "Clear",
                                                style = typo.caption.copy(color = colors.accentBrandText),
                                                modifier = Modifier.clickable { controller.clearSearchHistory() },
                                            )
                                        }
                                    }
                                    items(search.history, key = { "hist_${it.id}_${it.type}" }) { h ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(modifier = Modifier.weight(1f)) {
                                                LibraryEntityRow(
                                                    title = h.title,
                                                    subtitle = "${h.type.replaceFirstChar { it.uppercase() }} • ${h.subtitle}",
                                                    coverUrl = h.coverUrl,
                                                    coverSigner = controller.container.coverSigner,
                                                    isCircle = h.type == "artist" || h.type == "profile",
                                                    onClick = {
                                                        when (h.type) {
                                                            "artist" -> controller.navigate(AppRoute.ArtistDetail(h.id, h.title, h.coverUrl))
                                                            "album" -> controller.navigate(AppRoute.Album(h.id))
                                                            "playlist" -> controller.navigate(AppRoute.CatalogPlaylist(h.id))
                                                            "user_playlist" -> controller.navigate(AppRoute.UserPlaylistDetail(h.id))
                                                            "profile" -> controller.navigate(AppRoute.Profile(h.id))
                                                            else -> controller.updateSearchQuery(h.title)
                                                        }
                                                    },
                                                )
                                            }
                                            LinerIconButton(
                                                icon = LinerIcon.CLOSE,
                                                onClick = { controller.removeSearchHistoryItem(h.id) },
                                                tint = colors.textTertiary,
                                                size = 32.dp,
                                                iconSize = 14.dp,
                                                modifier = Modifier.padding(end = 8.dp),
                                            )
                                        }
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
                                            isPlaying = player.isPlaying,
                                            isCurrent = player.currentTrack?.id == item.track.id,
                                            isLiked = item.track.id in likedIds,
                                            coverSigner = controller.container.coverSigner,
                                            onClick = {
                                                controller.recordSearchSelection(item)
                                                val allTracks = search.results.filterIsInstance<SearchResultItem.TrackHit>().map { it.track }
                                                controller.playerEngine.playTrack(
                                                    track = item.track,
                                                    queue = allTracks.ifEmpty { listOf(item.track) },
                                                    contextLabel = "search:${search.query}",
                                                )
                                            },
                                            onLikeClick = { controller.toggleLike(item.track) },
                                            onMoreClick = { controller.openTrackMenu(item.track) },
                                            modifier = Modifier.padding(horizontal = 6.dp),
                                        )
                                        is SearchResultItem.ArtistHit -> LibraryEntityRow(
                                            title = item.name,
                                            subtitle = item.subtitle ?: "Artist",
                                            coverUrl = item.cover?.url,
                                            coverSigner = controller.container.coverSigner,
                                            isCircle = true,
                                            onClick = {
                                                controller.recordSearchSelection(item)
                                                controller.navigate(AppRoute.ArtistDetail(item.id, item.name, item.cover?.url))
                                            },
                                        )
                                        is SearchResultItem.AlbumHit -> LibraryEntityRow(
                                            title = item.title,
                                            subtitle = "Album • ${item.artists.joinToString(", ") { it.name }}",
                                            coverUrl = item.cover?.url,
                                            coverSigner = controller.container.coverSigner,
                                            onClick = {
                                                controller.recordSearchSelection(item)
                                                controller.navigate(AppRoute.Album(item.id))
                                            },
                                        )
                                        is SearchResultItem.PlaylistHit -> LibraryEntityRow(
                                            title = item.title,
                                            subtitle = "Playlist • ${item.author ?: "Liner"}",
                                            coverUrl = item.cover?.url,
                                            coverSigner = controller.container.coverSigner,
                                            onClick = {
                                                controller.recordSearchSelection(item)
                                                if (item.isUserPlaylist) {
                                                    controller.navigate(AppRoute.UserPlaylistDetail(item.id))
                                                } else {
                                                    controller.navigate(AppRoute.CatalogPlaylist(item.id))
                                                }
                                            },
                                        )
                                        is SearchResultItem.ProfileHit -> LibraryEntityRow(
                                            title = item.profile.displayName ?: item.profile.username ?: "User",
                                            subtitle = item.profile.username?.let { "@$it" } ?: "Profile",
                                            coverUrl = item.profile.avatarUrl,
                                            coverSigner = controller.container.coverSigner,
                                            isCircle = true,
                                            onClick = {
                                                controller.recordSearchSelection(item)
                                                controller.navigate(AppRoute.Profile(item.profile.username ?: item.profile.id))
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
