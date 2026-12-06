package com.tryliner.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tryliner.mobile.AppRoute
import com.tryliner.mobile.LinerAppController
import com.tryliner.mobile.core.model.*
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerIcon
import com.tryliner.mobile.ui.icons.LinerVectorIcon
import com.tryliner.mobile.ui.icons.PlayPauseMorphIcon
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme

@Composable
fun UserPlaylistDetailScreen(
    playlistId: String,
    controller: LinerAppController,
    onBack: () -> Unit,
    onTrackMenu: (Track) -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val player by controller.playerEngine.state.collectAsState()
    val likedIds by controller.likedTrackIds.collectAsState()
    val session by controller.container.apiClient.session.collectAsState()

    var details by remember(playlistId) { mutableStateOf<PlaylistDetails?>(null) }
    var loading by remember(playlistId) { mutableStateOf(true) }
    var error by remember(playlistId) { mutableStateOf<String?>(null) }
    var searchFilter by remember { mutableStateOf("") }
    var editOpen by remember { mutableStateOf(false) }

    LaunchedEffect(playlistId) {
        loading = true
        error = null
        runCatching { controller.container.endpoints.readUserPlaylist(playlistId).first }
            .onSuccess { details = it; loading = false }
            .onFailure { error = it.message; loading = false }
    }

    val pl = details?.playlist
    val items = details?.items.orEmpty()
    val tracks = remember(items) { items.map { it.track } }
    val filteredItems = remember(items, searchFilter) {
        if (searchFilter.isBlank()) items
        else items.filter {
            it.track.title.contains(searchFilter, ignoreCase = true) ||
                it.track.artistLine.contains(searchFilter, ignoreCase = true)
        }
    }
    val isOwner = pl != null && session?.user?.id == pl.ownerId

    EntityScaffold(
        coverUrl = pl?.coverUrl ?: pl?.coverUrls?.firstOrNull() ?: tracks.firstOrNull()?.coverUrl,
        title = pl?.title ?: "Playlist",
        subtitle = buildString {
            details?.owner?.displayName?.let { append(it); append(" • ") }
            append("${tracks.size} tracks")
            if (pl != null) append(if (pl.isPublic) " • Public" else " • Private")
        },
        loading = loading,
        error = error,
        coverSigner = controller.container.coverSigner,
        onBack = onBack,
        actions = {
            LinerButton(
                onClick = {
                    if (tracks.isNotEmpty()) {
                        controller.playerEngine.playTrack(tracks.first(), tracks, "playlist:$playlistId", pl?.coverUrl)
                    }
                },
                enabled = tracks.isNotEmpty(),
            ) {
                PlayPauseMorphIcon(isPlaying = false, tint = colors.btnPrimaryText, size = 14.dp)
                Spacer(Modifier.width(6.dp))
                BasicText("Play", style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
            }
            LinerButton(
                onClick = {
                    if (tracks.isNotEmpty()) {
                        val shuffled = tracks.shuffled()
                        controller.playerEngine.playTrack(shuffled.first(), shuffled, "playlist:$playlistId", pl?.coverUrl)
                    }
                },
                variant = LinerButtonVariant.SECONDARY,
                enabled = tracks.isNotEmpty(),
            ) {
                LinerVectorIcon(LinerIcon.SHUFFLE, colors.textPrimary, 15.dp)
                Spacer(Modifier.width(6.dp))
                BasicText("Shuffle", style = typo.label.copy(color = colors.textPrimary))
            }
            if (isOwner) {
                LinerIconButton(
                    icon = LinerIcon.EDIT,
                    onClick = { editOpen = true },
                    containerColor = colors.fill,
                    tint = colors.textPrimary,
                )
            } else if (pl != null) {
                LinerIconButton(
                    icon = LinerIcon.PLUS,
                    onClick = { controller.copyPlaylist(pl.id) },
                    containerColor = colors.fill,
                    tint = colors.textPrimary,
                )
            }
        },
        content = {
            item(key = "pl_search") {
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    LinerTextInput(
                        value = searchFilter,
                        onValueChange = { searchFilter = it },
                        placeholder = "Search in playlist...",
                        leading = { LinerVectorIcon(LinerIcon.SEARCH, colors.textTertiary, 15.dp) },
                    )
                }
            }
            itemsIndexed(filteredItems, key = { _, item -> item.id }) { idx, item ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrackRow(
                        track = item.track,
                        isPlaying = player.isPlaying,
                        isCurrent = player.currentTrack?.id == item.track.id,
                        isLiked = item.track.id in likedIds,
                        indexNumber = idx + 1,
                        coverSigner = controller.container.coverSigner,
                        onClick = {
                            controller.playerEngine.playTrack(item.track, tracks, "playlist:$playlistId", pl?.coverUrl)
                        },
                        onLikeClick = { controller.toggleLike(item.track) },
                        onMoreClick = { onTrackMenu(item.track) },
                        modifier = Modifier.weight(1f),
                    )
                    if (isOwner) {
                        LinerIconButton(
                            icon = LinerIcon.CLOSE,
                            onClick = {
                                controller.removeTrackFromPlaylist(playlistId, item.id) {
                                    details = details?.copy(items = details?.items.orEmpty().filterNot { it.id == item.id })
                                }
                            },
                            tint = colors.textTertiary,
                            size = 30.dp,
                            iconSize = 14.dp,
                        )
                    }
                }
            }
        },
    )

    if (editOpen && pl != null) {
        var newTitle by remember { mutableStateOf(pl.title) }
        var newDesc by remember { mutableStateOf(pl.description.orEmpty()) }
        var isPublic by remember { mutableStateOf(pl.isPublic) }
        LinerDialog(onDismiss = { editOpen = false }, title = "Edit Playlist") {
            LinerTextInput(newTitle, { newTitle = it }, "Title")
            Spacer(Modifier.height(10.dp))
            LinerTextInput(newDesc, { newDesc = it }, "Description")
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText("Public", style = typo.label.copy(color = colors.textPrimary))
                LinerToggleSwitch(isPublic, { isPublic = it })
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LinerButton(
                    onClick = {
                        editOpen = false
                        controller.deletePlaylist(pl.id) { onBack() }
                    },
                    variant = LinerButtonVariant.DANGER,
                    modifier = Modifier.weight(1f),
                ) {
                    BasicText("Delete", style = typo.label.copy(color = colors.accentPrimary))
                }
                LinerButton(
                    onClick = {
                        editOpen = false
                        controller.updatePlaylist(pl.id, newTitle, newDesc, isPublic) { updated ->
                            details = details?.copy(playlist = updated)
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    BasicText("Save", style = typo.label.copy(color = colors.btnPrimaryText))
                }
            }
        }
    }
}

@Composable
fun AlbumDetailScreen(
    albumId: String,
    controller: LinerAppController,
    onBack: () -> Unit,
    onTrackMenu: (Track) -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val player by controller.playerEngine.state.collectAsState()
    val likedIds by controller.likedTrackIds.collectAsState()
    val lib by controller.libraryState.collectAsState()

    var album by remember(albumId) { mutableStateOf<AlbumDetails?>(null) }
    var loading by remember(albumId) { mutableStateOf(true) }
    var error by remember(albumId) { mutableStateOf<String?>(null) }

    LaunchedEffect(albumId) {
        loading = true
        error = null
        runCatching { controller.container.catalogService.getAlbum(albumId) }
            .onSuccess { album = it; loading = false }
            .onFailure { error = it.message; loading = false }
    }

    val saved = lib.savedAlbums.any { it.id == albumId }
    val tracks = album?.tracks.orEmpty()

    EntityScaffold(
        coverUrl = album?.cover?.url,
        title = album?.title ?: "Album",
        subtitle = buildString {
            album?.artistLine?.takeIf { it.isNotBlank() }?.let { append(it) }
            album?.year?.let { append(" • $it") }
            if (tracks.isNotEmpty()) append(" • ${tracks.size} songs")
        },
        loading = loading,
        error = error,
        coverSigner = controller.container.coverSigner,
        onBack = onBack,
        actions = {
            LinerButton(
                onClick = {
                    if (tracks.isNotEmpty()) {
                        controller.playerEngine.playTrack(tracks.first(), tracks, "album:$albumId", album?.cover?.url)
                    }
                },
                enabled = tracks.isNotEmpty(),
            ) {
                PlayPauseMorphIcon(false, colors.btnPrimaryText, 14.dp)
                Spacer(Modifier.width(6.dp))
                BasicText("Play", style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
            }
            LinerButton(
                onClick = { controller.toggleSaveCollection("albums", albumId, saved) },
                variant = LinerButtonVariant.SECONDARY,
            ) {
                LinerVectorIcon(if (saved) LinerIcon.CHECK else LinerIcon.PLUS, colors.textPrimary, 15.dp)
                Spacer(Modifier.width(6.dp))
                BasicText(if (saved) "Saved" else "Save", style = typo.label.copy(color = colors.textPrimary))
            }
        },
        content = {
            itemsIndexed(tracks, key = { idx, t -> "${t.id}:$idx" }) { idx, t ->
                TrackRow(
                    track = t,
                    isPlaying = player.isPlaying,
                    isCurrent = player.currentTrack?.id == t.id,
                    isLiked = t.id in likedIds,
                    indexNumber = idx + 1,
                    coverSigner = controller.container.coverSigner,
                    onClick = { controller.playerEngine.playTrack(t, tracks, "album:$albumId", album?.cover?.url) },
                    onLikeClick = { controller.toggleLike(t) },
                    onMoreClick = { onTrackMenu(t) },
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        },
    )
}

@Composable
fun CatalogPlaylistDetailScreen(
    playlistId: String,
    controller: LinerAppController,
    onBack: () -> Unit,
    onTrackMenu: (Track) -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val player by controller.playerEngine.state.collectAsState()
    val likedIds by controller.likedTrackIds.collectAsState()
    val lib by controller.libraryState.collectAsState()

    var playlist by remember(playlistId) { mutableStateOf<CatalogPlaylistDetails?>(null) }
    var loading by remember(playlistId) { mutableStateOf(true) }
    var error by remember(playlistId) { mutableStateOf<String?>(null) }

    LaunchedEffect(playlistId) {
        loading = true
        runCatching { controller.container.catalogService.getPlaylist(playlistId) }
            .onSuccess { playlist = it; loading = false }
            .onFailure { error = it.message; loading = false }
    }

    val saved = lib.savedPlaylists.any { it.id == playlistId }
    val tracks = playlist?.tracks.orEmpty()

    EntityScaffold(
        coverUrl = playlist?.cover?.url,
        title = playlist?.title ?: "Playlist",
        subtitle = buildString {
            playlist?.author?.let { append(it); append(" • ") }
            append("${tracks.size} songs")
        },
        loading = loading,
        error = error,
        coverSigner = controller.container.coverSigner,
        onBack = onBack,
        actions = {
            LinerButton(
                onClick = {
                    if (tracks.isNotEmpty()) {
                        controller.playerEngine.playTrack(tracks.first(), tracks, "playlist:$playlistId", playlist?.cover?.url)
                    }
                },
                enabled = tracks.isNotEmpty(),
            ) {
                PlayPauseMorphIcon(false, colors.btnPrimaryText, 14.dp)
                Spacer(Modifier.width(6.dp))
                BasicText("Play", style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
            }
            LinerButton(
                onClick = { controller.toggleSaveCollection("playlists", playlistId, saved) },
                variant = LinerButtonVariant.SECONDARY,
            ) {
                LinerVectorIcon(if (saved) LinerIcon.CHECK else LinerIcon.PLUS, colors.textPrimary, 15.dp)
                Spacer(Modifier.width(6.dp))
                BasicText(if (saved) "Saved" else "Save", style = typo.label.copy(color = colors.textPrimary))
            }
        },
        content = {
            itemsIndexed(tracks, key = { idx, t -> "${t.id}:$idx" }) { idx, t ->
                TrackRow(
                    track = t,
                    isPlaying = player.isPlaying,
                    isCurrent = player.currentTrack?.id == t.id,
                    isLiked = t.id in likedIds,
                    indexNumber = idx + 1,
                    coverSigner = controller.container.coverSigner,
                    onClick = { controller.playerEngine.playTrack(t, tracks, "playlist:$playlistId", playlist?.cover?.url) },
                    onLikeClick = { controller.toggleLike(t) },
                    onMoreClick = { onTrackMenu(t) },
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        },
    )
}

@Composable
fun ArtistDetailScreen(
    artistId: String,
    controller: LinerAppController,
    onBack: () -> Unit,
    onTrackMenu: (Track) -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val player by controller.playerEngine.state.collectAsState()
    val likedIds by controller.likedTrackIds.collectAsState()
    val lib by controller.libraryState.collectAsState()

    var artist by remember(artistId) { mutableStateOf<ArtistDetails?>(null) }
    var loading by remember(artistId) { mutableStateOf(true) }
    var error by remember(artistId) { mutableStateOf<String?>(null) }

    LaunchedEffect(artistId) {
        loading = true
        runCatching { controller.container.catalogService.getArtist(artistId) }
            .onSuccess { artist = it; loading = false }
            .onFailure { error = it.message; loading = false }
    }

    val followed = lib.savedArtists.any { it.id == artistId }
    val tracks = artist?.tracks.orEmpty()

    EntityScaffold(
        coverUrl = artist?.cover?.url,
        title = artist?.name ?: "Artist",
        subtitle = artist?.monthlyListeners ?: "Artist",
        circleCover = true,
        loading = loading,
        error = error,
        coverSigner = controller.container.coverSigner,
        onBack = onBack,
        actions = {
            LinerButton(
                onClick = {
                    if (tracks.isNotEmpty()) {
                        controller.playerEngine.playTrack(tracks.first(), tracks, "artist:$artistId", artist?.cover?.url)
                    }
                },
                enabled = tracks.isNotEmpty(),
            ) {
                PlayPauseMorphIcon(false, colors.btnPrimaryText, 14.dp)
                Spacer(Modifier.width(6.dp))
                BasicText("Play Top", style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
            }
            LinerButton(
                onClick = { controller.toggleSaveCollection("artists", artistId, followed) },
                variant = LinerButtonVariant.SECONDARY,
            ) {
                LinerVectorIcon(if (followed) LinerIcon.CHECK else LinerIcon.PLUS, colors.textPrimary, 15.dp)
                Spacer(Modifier.width(6.dp))
                BasicText(if (followed) "Following" else "Follow", style = typo.label.copy(color = colors.textPrimary))
            }
        },
        content = {
            if (tracks.isNotEmpty()) {
                item(key = "top_tracks_hdr") {
                    SectionHeading("Top Tracks", modifier = Modifier.padding(top = 6.dp, bottom = 6.dp))
                }
                itemsIndexed(tracks.take(15), key = { idx, t -> "${t.id}:$idx" }) { idx, t ->
                    TrackRow(
                        track = t,
                        isPlaying = player.isPlaying,
                        isCurrent = player.currentTrack?.id == t.id,
                        isLiked = t.id in likedIds,
                        indexNumber = idx + 1,
                        coverSigner = controller.container.coverSigner,
                        onClick = { controller.playerEngine.playTrack(t, tracks, "artist:$artistId", artist?.cover?.url) },
                        onLikeClick = { controller.toggleLike(t) },
                        onMoreClick = { onTrackMenu(t) },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
            val albums = artist?.albums.orEmpty()
            if (albums.isNotEmpty()) {
                item(key = "artist_albums") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 14.dp)) {
                        SectionHeading("Albums")
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(albums, key = { it.id }) { rel ->
                                MediaCard(
                                    title = rel.title,
                                    subtitle = rel.year?.toString() ?: "Album",
                                    coverUrl = rel.cover?.url,
                                    coverSigner = controller.container.coverSigner,
                                    onClick = { controller.navigate(AppRoute.Album(rel.id)) },
                                )
                            }
                        }
                    }
                }
            }
            val singles = artist?.singles.orEmpty()
            if (singles.isNotEmpty()) {
                item(key = "artist_singles") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 14.dp)) {
                        SectionHeading("Singles & EPs")
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(singles, key = { it.id }) { rel ->
                                MediaCard(
                                    title = rel.title,
                                    subtitle = rel.year?.toString() ?: rel.releaseType.uppercase(),
                                    coverUrl = rel.cover?.url,
                                    coverSigner = controller.container.coverSigner,
                                    onClick = { controller.navigate(AppRoute.Album(rel.id)) },
                                )
                            }
                        }
                    }
                }
            }
            artist?.bio?.takeIf { it.isNotBlank() }?.let { bio ->
                item(key = "artist_bio") {
                    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                        BasicText("About", style = typo.heading.copy(color = colors.textPrimary))
                        Spacer(Modifier.height(6.dp))
                        BasicText(bio, style = typo.body.copy(color = colors.textSecondary), maxLines = 8, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
    )
}

enum class OfflineCollectionKind { LOCAL, CACHED, SAVED }

@Composable
fun OfflineTracksScreen(
    kind: OfflineCollectionKind,
    controller: LinerAppController,
    onBack: () -> Unit,
    onPickLocalFiles: () -> Unit,
    onTrackMenu: (Track) -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val player by controller.playerEngine.state.collectAsState()
    val likedIds by controller.likedTrackIds.collectAsState()
    val localTracks by controller.localTracks.collectAsState()
    val cachedTracks by controller.cachedTracksResolved.collectAsState()
    val savedTracks by controller.savedOfflineTracksResolved.collectAsState()

    val (title, tracks) = when (kind) {
        OfflineCollectionKind.LOCAL -> "Local Files" to localTracks
        OfflineCollectionKind.CACHED -> "Cached Songs" to cachedTracks
        OfflineCollectionKind.SAVED -> "Saved Offline" to savedTracks
    }

    Column(modifier = Modifier.fillMaxSize().background(colors.bgPrimary)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LinerIconButton(LinerIcon.BACK, onClick = onBack, tint = colors.textPrimary)
            Column(modifier = Modifier.weight(1f)) {
                BasicText(title, style = typo.heading.copy(color = colors.textPrimary))
                BasicText("${tracks.size} tracks available offline", style = typo.caption.copy(color = colors.textTertiary))
            }
            if (kind == OfflineCollectionKind.LOCAL) {
                LinerButton(
                    onClick = onPickLocalFiles,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    LinerVectorIcon(LinerIcon.PLUS, colors.btnPrimaryText, 14.dp)
                    Spacer(Modifier.width(5.dp))
                    BasicText("Import Audio", style = typo.body.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
                }
            }
        }

        if (tracks.isNotEmpty()) {
            Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LinerButton(
                    onClick = { controller.playerEngine.playTrack(tracks.first(), tracks, "offline:${kind.name.lowercase()}") },
                ) {
                    PlayPauseMorphIcon(false, colors.btnPrimaryText, 14.dp)
                    Spacer(Modifier.width(6.dp))
                    BasicText("Play All", style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
                }
                if (kind == OfflineCollectionKind.LOCAL) {
                    LinerButton(
                        onClick = { controller.clearAllLocalTracks() },
                        variant = LinerButtonVariant.DANGER,
                    ) {
                        BasicText("Remove All", style = typo.label.copy(color = colors.accentPrimary))
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        ) {
            if (tracks.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LinerVectorIcon(
                            icon = when (kind) {
                                OfflineCollectionKind.LOCAL -> LinerIcon.FOLDER
                                OfflineCollectionKind.CACHED -> LinerIcon.CACHE
                                OfflineCollectionKind.SAVED -> LinerIcon.DOWNLOAD
                            },
                            tint = colors.textTertiary,
                            size = 34.dp,
                        )
                        BasicText(
                            text = when (kind) {
                                OfflineCollectionKind.LOCAL -> "Import MP3, FLAC, M4A, OGG, or WAV files from your device."
                                OfflineCollectionKind.CACHED -> "Tracks you play are automatically cached here for instant replay."
                                OfflineCollectionKind.SAVED -> "Use 'Save Offline' from any track menu to keep songs offline."
                            },
                            style = typo.body.copy(color = colors.textSecondary),
                        )
                    }
                }
            } else {
                itemsIndexed(tracks, key = { idx, t -> "${t.id}:$idx" }) { idx, track ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrackRow(
                            track = track,
                            isPlaying = player.isPlaying,
                            isCurrent = player.currentTrack?.id == track.id,
                            isLiked = track.id in likedIds,
                            indexNumber = idx + 1,
                            coverSigner = controller.container.coverSigner,
                            onClick = { controller.playerEngine.playTrack(track, tracks, "offline:${kind.name.lowercase()}") },
                            onLikeClick = if (!track.isLocal) ({ controller.toggleLike(track) }) else null,
                            onMoreClick = { onTrackMenu(track) },
                            modifier = Modifier.weight(1f),
                        )
                        LinerIconButton(
                            icon = LinerIcon.CLOSE,
                            onClick = {
                                when (kind) {
                                    OfflineCollectionKind.LOCAL -> controller.removeLocalTrack(track.id)
                                    OfflineCollectionKind.CACHED -> controller.removeCachedTrack(track.id)
                                    OfflineCollectionKind.SAVED -> controller.removeSavedOfflineTrack(track.id)
                                }
                            },
                            tint = colors.textTertiary,
                            size = 30.dp,
                            iconSize = 14.dp,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(132.dp)) }
        }
    }
}

@Composable
private fun EntityScaffold(
    coverUrl: String?,
    title: String,
    subtitle: String,
    loading: Boolean,
    error: String?,
    coverSigner: com.tryliner.mobile.core.crypto.CoverSigner,
    onBack: () -> Unit,
    circleCover: Boolean = false,
    actions: @Composable RowScope.() -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography

    Box(modifier = Modifier.fillMaxSize().background(colors.bgPrimary)) {
        // Subtle ambient cover glow at top matching `PageCoverBackdrop.tsx`
        if (!coverUrl.isNullOrBlank() && colors.isDark) {
            Box(modifier = Modifier.fillMaxWidth().height(260.dp)) {
                CoverImage(
                    url = coverUrl,
                    cornerRadius = 0.dp,
                    coverSigner = coverSigner,
                    modifier = Modifier.fillMaxSize().blur(44.dp),
                )
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.35f),
                            0.7f to colors.bgPrimary.copy(alpha = 0.88f),
                            1f to colors.bgPrimary,
                        ),
                    ),
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 148.dp),
        ) {
            item(key = "entity_header") {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    LinerIconButton(
                        icon = LinerIcon.BACK,
                        onClick = onBack,
                        tint = colors.textPrimary,
                        containerColor = colors.bgGlass,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CoverImage(
                            url = coverUrl,
                            cornerRadius = LinerRadii.Item,
                            circle = circleCover,
                            coverSigner = coverSigner,
                            modifier = Modifier.size(116.dp),
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            BasicText(
                                text = title,
                                style = typo.heading.copy(color = colors.textPrimary, fontSize = 21.sp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            BasicText(
                                text = subtitle,
                                style = typo.body.copy(color = colors.textSecondary),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        actions()
                    }
                }
            }

            if (loading) {
                items(6) {
                    LinerSkeletonBox(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).height(52.dp),
                        cornerRadius = LinerRadii.Item,
                    )
                }
            } else if (error != null) {
                item {
                    BasicText(
                        text = error,
                        style = typo.body.copy(color = colors.accentPrimary),
                        modifier = Modifier.padding(20.dp),
                    )
                }
            } else {
                content()
            }
        }
    }
}
