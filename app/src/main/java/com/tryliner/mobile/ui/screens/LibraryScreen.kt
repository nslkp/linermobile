package com.tryliner.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tryliner.mobile.core.model.ImportedPlaylistPreview
import com.tryliner.mobile.ui.AppRoute
import com.tryliner.mobile.ui.LinerViewModel
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerIcons
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(
    viewModel: LinerViewModel,
    bottomInsetDp: Dp,
) {
    val colors = LinerTheme.colors
    val lib by viewModel.libraryState.collectAsState()
    val player by viewModel.playerState.collectAsState()
    val likedIds by viewModel.likedIds.collectAsState()
    val localTracks by viewModel.localTracks.collectAsState()
    val cachedAudio by viewModel.cachedAudioEntities.collectAsState()
    val savedOffline by viewModel.savedOfflineEntities.collectAsState()
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("All", "Playlists", "Liked", "Albums", "Artists", "Offline")

    var createModalOpen by remember { mutableStateOf(false) }
    var importModalOpen by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize().background(colors.bgSurface)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 12.dp, bottom = bottomInsetDp + 24.dp),
        ) {
            item(key = "lib_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LinerText("Library", style = LinerTheme.type.display, modifier = Modifier.weight(1f))
                    LinerButton(
                        onClick = { importModalOpen = true },
                        variant = LinerButtonVariant.SECONDARY,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        LinerIcons.Download(tint = colors.textPrimary, size = 15.dp)
                        Spacer(Modifier.width(6.dp))
                        LinerText("Import", style = LinerTheme.type.caption)
                    }
                    LinerButton(
                        onClick = { createModalOpen = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        LinerIcons.Plus(tint = colors.btnPrimaryText, size = 15.dp)
                        Spacer(Modifier.width(5.dp))
                        LinerText("New", color = colors.btnPrimaryText, style = LinerTheme.type.caption.copy(fontWeight = FontWeight.SemiBold))
                    }
                }
            }

            item(key = "lib_tabs") {
                androidx.compose.foundation.lazy.LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                ) {
                    item {
                        LinerPillTabs(
                            labels = tabs,
                            selectedIndex = selectedTab,
                            onSelect = { selectedTab = it },
                        )
                    }
                }
            }

            // Quick Smart Collection Cards (All & Offline tabs)
            if (selectedTab == 0 || selectedTab == 5) {
                item(key = "smart_cards") {
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (selectedTab == 0) {
                                SmartLibraryTile(
                                    title = "Liked Songs",
                                    subtitle = "${lib.likedTracks.size} tracks",
                                    accent = colors.accentBrand,
                                    onClick = { selectedTab = 2 },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            SmartLibraryTile(
                                title = "Saved Offline",
                                subtitle = "${savedOffline.size} downloads",
                                accent = Color(0xFF508BFF),
                                onClick = { viewModel.navigate(AppRoute.SavedLikes) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SmartLibraryTile(
                                title = "Cached Songs",
                                subtitle = "${cachedAudio.size} cached",
                                accent = Color(0xFFCAFFE9),
                                onClick = { viewModel.navigate(AppRoute.CachedTracks) },
                                modifier = Modifier.weight(1f),
                            )
                            SmartLibraryTile(
                                title = "Local Files",
                                subtitle = "${localTracks.size} device tracks",
                                accent = Color(0xFFFBCAFF),
                                onClick = { viewModel.navigate(AppRoute.LocalTracks) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            // Playlists section
            if (selectedTab == 0 || selectedTab == 1) {
                if (lib.playlists.isNotEmpty() || lib.savedPlaylists.isNotEmpty()) {
                    item(key = "pl_heading") { SectionHeading("Playlists") }
                }
                items(lib.playlists, key = { "upl_${it.id}" }) { pl ->
                    LibraryEntityRow(
                        title = pl.title,
                        subtitle = "${pl.trackCount} tracks • ${if (pl.isPublic) "Public" else "Private"}",
                        coverUrl = pl.coverUrl ?: pl.coverUrls.firstOrNull(),
                        coverSigner = viewModel.container.coverSigner,
                        onClick = { viewModel.navigate(AppRoute.UserPlaylistRoute(pl.id, pl.title)) },
                    )
                }
                items(lib.savedPlaylists, key = { "spl_${it.id}" }) { sp ->
                    LibraryEntityRow(
                        title = sp.snapshot?.title ?: "Saved Playlist",
                        subtitle = sp.snapshot?.author ?: "Saved Playlist",
                        coverUrl = sp.snapshot?.cover?.url,
                        coverSigner = viewModel.container.coverSigner,
                        onClick = { viewModel.navigate(AppRoute.CatalogPlaylistRoute(sp.id, sp.snapshot?.title)) },
                    )
                }
            }

            // Liked tracks tab
            if (selectedTab == 2) {
                if (lib.likedTracks.isEmpty()) {
                    item {
                        EmptyStateMessage("No liked songs yet", "Tap the heart on any song to save it to your library.")
                    }
                } else {
                    items(lib.likedTracks, key = { "like_${it.track.id}" }) { item ->
                        TrackRow(
                            track = item.track,
                            isPlaying = player.currentTrack?.id == item.track.id,
                            isLiked = item.track.id in likedIds,
                            coverSigner = viewModel.container.coverSigner,
                            onClick = {
                                viewModel.container.playerEngine.playTrack(
                                    track = item.track,
                                    queue = lib.likedTracks.map { it.track },
                                    contextName = "library:likes",
                                )
                            },
                            onToggleLike = { viewModel.toggleTrackLike(item.track) },
                            onMoreClick = { viewModel.openTrackMenu(item.track) },
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                }
            }

            // Saved Albums
            if (selectedTab == 0 || selectedTab == 3) {
                if (lib.savedAlbums.isNotEmpty()) {
                    item(key = "alb_heading") { SectionHeading("Albums") }
                    items(lib.savedAlbums, key = { "salb_${it.id}" }) { alb ->
                        LibraryEntityRow(
                            title = alb.snapshot?.title ?: "Album",
                            subtitle = alb.snapshot?.artists?.joinToString(", ") { it.name } ?: alb.snapshot?.author.orEmpty(),
                            coverUrl = alb.snapshot?.cover?.url,
                            coverSigner = viewModel.container.coverSigner,
                            onClick = { viewModel.navigate(AppRoute.AlbumRoute(alb.id, alb.snapshot?.title)) },
                        )
                    }
                } else if (selectedTab == 3) {
                    item { EmptyStateMessage("No saved albums", "Save albums to find them quickly here.") }
                }
            }

            // Saved Artists
            if (selectedTab == 0 || selectedTab == 4) {
                if (lib.savedArtists.isNotEmpty()) {
                    item(key = "art_heading") { SectionHeading("Artists") }
                    items(lib.savedArtists, key = { "sart_${it.id}" }) { art ->
                        LibraryEntityRow(
                            title = art.snapshot?.name ?: "Artist",
                            subtitle = "Artist",
                            coverUrl = art.snapshot?.cover?.url,
                            coverSigner = viewModel.container.coverSigner,
                            isCircle = true,
                            onClick = { viewModel.navigate(AppRoute.ArtistRoute(art.id, art.snapshot?.name)) },
                        )
                    }
                } else if (selectedTab == 4) {
                    item { EmptyStateMessage("No followed artists", "Follow artists to see them here.") }
                }
            }
        }

        // Create Playlist Modal
        LinerModalOverlay(visible = createModalOpen, onDismiss = { createModalOpen = false }) {
            CreatePlaylistDialog(
                onDismiss = { createModalOpen = false },
                onCreate = { title, desc, isPublic ->
                    createModalOpen = false
                    viewModel.createPlaylist(title, desc, isPublic)
                },
            )
        }

        // Import Playlist Modal (Spotify / YouTube / SoundCloud / Deezer / Apple Music)
        LinerModalOverlay(visible = importModalOpen, onDismiss = { importModalOpen = false }) {
            ImportPlaylistDialog(
                onDismiss = { importModalOpen = false },
                onParse = { url -> viewModel.container.catalogService.parseImportPlaylist(url) },
                onCommit = { preview ->
                    importModalOpen = false
                    scope.launch {
                        val trackIds = preview.tracks.mapNotNull { it.matchedTrack?.id }
                        if (trackIds.isEmpty()) {
                            viewModel.showToast("No matching tracks found to import", isError = true)
                            return@launch
                        }
                        viewModel.createPlaylist(preview.title, preview.description, false) { pl ->
                            scope.launch {
                                runCatching {
                                    viewModel.container.endpoints.addPlaylistTracks(pl.id, trackIds)
                                    viewModel.refreshLibrary()
                                    viewModel.showToast("Imported ${trackIds.size} tracks into ${pl.title}")
                                }
                            }
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun SmartLibraryTile(
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinerTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(LinerRadii.xl2))
            .background(colors.bgElevated)
            .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.xl2))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(LinerRadii.control))
                .background(accent.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center,
        ) {
            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(accent))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            LinerText(title, style = LinerTheme.type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
            LinerText(subtitle, color = colors.textTertiary, style = LinerTheme.type.caption, maxLines = 1)
        }
    }
}

@Composable
fun LibraryEntityRow(
    title: String,
    subtitle: String,
    coverUrl: String?,
    coverSigner: com.tryliner.mobile.core.crypto.CoverSigner,
    onClick: () -> Unit,
    isCircle: Boolean = false,
) {
    val colors = LinerTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoverImage(
            url = coverUrl,
            coverSigner = coverSigner,
            shape = if (isCircle) CircleShape else RoundedCornerShape(LinerRadii.control),
            modifier = Modifier.size(50.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            LinerText(title, style = LinerTheme.type.title, maxLines = 1)
            if (subtitle.isNotBlank()) {
                LinerText(subtitle, color = colors.textTertiary, style = LinerTheme.type.caption, maxLines = 1)
            }
        }
    }
}

@Composable
fun EmptyStateMessage(title: String, subtitle: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LinerText(title, style = LinerTheme.type.title)
        LinerText(subtitle, color = LinerTheme.colors.textTertiary, style = LinerTheme.type.body)
    }
}

@Composable
private fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String?, Boolean) -> Unit,
) {
    val colors = LinerTheme.colors
    var title by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var isPublic by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .padding(20.dp)
            .widthIn(max = 400.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinerRadii.panel))
            .background(colors.bgPanel)
            .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.panel))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LinerText("Create Playlist", style = LinerTheme.type.heading)
        LinerTextInput(value = title, onValueChange = { title = it }, placeholder = "Playlist name")
        LinerTextInput(value = desc, onValueChange = { desc = it }, placeholder = "Description (optional)")
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                LinerText("Public playlist", style = LinerTheme.type.label)
                LinerText("Anyone on Liner can open and copy it", color = colors.textTertiary, style = LinerTheme.type.caption)
            }
            LinerToggleSwitch(checked = isPublic, onCheckedChange = { isPublic = it })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LinerButton(onClick = onDismiss, variant = LinerButtonVariant.SECONDARY, modifier = Modifier.weight(1f)) {
                LinerText("Cancel")
            }
            LinerButton(
                onClick = { onCreate(title, desc.takeIf { it.isNotBlank() }, isPublic) },
                enabled = title.trim().isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) {
                LinerText("Create", color = colors.btnPrimaryText, style = LinerTheme.type.label.copy(fontWeight = FontWeight.SemiBold))
            }
        }
    }
}

@Composable
private fun ImportPlaylistDialog(
    onDismiss: () -> Unit,
    onParse: suspend (String) -> ImportedPlaylistPreview,
    onCommit: (ImportedPlaylistPreview) -> Unit,
) {
    val colors = LinerTheme.colors
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<ImportedPlaylistPreview?>(null) }

    Column(
        modifier = Modifier
            .padding(20.dp)
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinerRadii.panel))
            .background(colors.bgPanel)
            .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.panel))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LinerText("Import Playlist", style = LinerTheme.type.heading)
        LinerText(
            "Paste a YouTube, SoundCloud, Spotify, Deezer, or Apple Music playlist URL.",
            color = colors.textSecondary,
            style = LinerTheme.type.caption,
        )
        LinerTextInput(value = url, onValueChange = { url = it; error = null }, placeholder = "https://...")

        error?.let { LinerText(it, color = colors.accentPrimary, style = LinerTheme.type.caption) }

        preview?.let { pv ->
            val matched = pv.tracks.count { it.matchedTrack != null }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(LinerRadii.item))
                    .background(colors.fill)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LinerText(pv.title, style = LinerTheme.type.title)
                LinerText(
                    "${pv.source.label} • $matched / ${pv.tracks.size} tracks matched",
                    color = colors.accentBrandText,
                    style = LinerTheme.type.caption,
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LinerButton(onClick = onDismiss, variant = LinerButtonVariant.SECONDARY, modifier = Modifier.weight(1f)) {
                LinerText("Cancel")
            }
            if (preview == null) {
                LinerButton(
                    onClick = {
                        loading = true
                        error = null
                        scope.launch {
                            runCatching { onParse(url.trim()) }
                                .onSuccess { preview = it }
                                .onFailure { error = it.message ?: "Failed to parse link" }
                            loading = false
                        }
                    },
                    enabled = url.trim().startsWith("http") && !loading,
                    modifier = Modifier.weight(1f),
                ) {
                    LinerText(
                        if (loading) "Analyzing..." else "Analyze",
                        color = colors.btnPrimaryText,
                        style = LinerTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            } else {
                LinerButton(
                    onClick = { onCommit(preview!!) },
                    modifier = Modifier.weight(1f),
                ) {
                    LinerText("Import Tracks", color = colors.btnPrimaryText, style = LinerTheme.type.label.copy(fontWeight = FontWeight.SemiBold))
                }
            }
        }
    }
}
