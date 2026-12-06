package com.tryliner.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tryliner.mobile.AppRoute
import com.tryliner.mobile.LinerAppController
import com.tryliner.mobile.core.model.ImportedPlaylistPreview
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerIcon
import com.tryliner.mobile.ui.icons.LinerVectorIcon
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(
    controller: LinerAppController,
    bottomInsetDp: Dp,
    initialTab: String = "All",
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val lib by controller.library.collectAsState()
    val player by controller.playerEngine.state.collectAsState()
    val likedIds by controller.likedTrackIds.collectAsState()
    val localTracks by controller.localTracks.collectAsState()
    val cachedTracks by controller.cachedTracks.collectAsState()
    val savedOffline by controller.savedOfflineTracks.collectAsState()

    val tabs = listOf("All", "Playlists", "Liked", "Albums", "Artists", "Offline")
    var selectedTab by remember(initialTab) { mutableStateOf(if (initialTab in tabs) initialTab else tabs.first()) }
    var createModalOpen by remember { mutableStateOf(false) }
    var importModalOpen by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize().background(colors.bgPrimary)) {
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
                    BasicText(
                        "Library",
                        style = typo.heading.copy(color = colors.textPrimary, fontSize = 24.sp),
                        modifier = Modifier.weight(1f),
                    )
                    LinerButton(
                        onClick = { importModalOpen = true },
                        variant = LinerButtonVariant.SECONDARY,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        LinerVectorIcon(LinerIcon.DOWNLOAD, tint = colors.textPrimary, size = 15.dp)
                        Spacer(Modifier.width(6.dp))
                        BasicText("Import", style = typo.caption.copy(color = colors.textPrimary, fontWeight = FontWeight.Medium))
                    }
                    LinerButton(
                        onClick = { createModalOpen = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        LinerVectorIcon(LinerIcon.PLUS, tint = colors.btnPrimaryText, size = 15.dp)
                        Spacer(Modifier.width(5.dp))
                        BasicText("New", style = typo.caption.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
                    }
                }
            }

            item(key = "lib_tabs") {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
                    item {
                        LinerPillTabs(
                            items = tabs,
                            selected = selectedTab,
                            labelOf = { it },
                            onSelect = { selectedTab = it },
                        )
                    }
                }
            }

            // Smart Collection Tiles (All & Offline tabs)
            if (selectedTab == "All" || selectedTab == "Offline") {
                item(key = "smart_cards") {
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (selectedTab == "All") {
                                SmartLibraryTile(
                                    title = "Liked Songs",
                                    subtitle = "${lib.likedTracks.size} tracks",
                                    accent = colors.accentBrand,
                                    onClick = { selectedTab = "Liked" },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            SmartLibraryTile(
                                title = "Saved Offline",
                                subtitle = "${savedOffline.size} downloads",
                                accent = Color(0xFF508BFF),
                                onClick = { controller.navigate(AppRoute.SavedOffline) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SmartLibraryTile(
                                title = "Cached Songs",
                                subtitle = "${cachedTracks.size} cached",
                                accent = Color(0xFFCAFFE9),
                                onClick = { controller.navigate(AppRoute.CachedTracks) },
                                modifier = Modifier.weight(1f),
                            )
                            SmartLibraryTile(
                                title = "Local Files",
                                subtitle = "${localTracks.size} device tracks",
                                accent = Color(0xFFFBCAFF),
                                onClick = { controller.navigate(AppRoute.LocalTracks) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            // Playlists section
            if (selectedTab == "All" || selectedTab == "Playlists") {
                if (lib.playlists.isNotEmpty() || lib.savedPlaylists.isNotEmpty()) {
                    item(key = "pl_heading") {
                        SectionHeading("Playlists", modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                    }
                } else if (selectedTab == "Playlists") {
                    item { EmptyStateMessage("No playlists yet", "Create a playlist or import one from Spotify, YouTube, SoundCloud, Deezer, or Apple Music.") }
                }
                items(lib.playlists, key = { "upl_${it.id}" }) { pl ->
                    LibraryEntityRow(
                        title = pl.title,
                        subtitle = "${pl.trackCount} tracks • ${if (pl.isPublic) "Public" else "Private"}",
                        coverUrl = pl.coverUrl ?: pl.coverUrls.firstOrNull(),
                        coverSigner = controller.container.coverSigner,
                        onClick = { controller.navigate(AppRoute.UserPlaylistDetail(pl.id)) },
                    )
                }
                items(lib.savedPlaylists, key = { "spl_${it.id}" }) { sp ->
                    LibraryEntityRow(
                        title = sp.snapshot?.title ?: "Saved Playlist",
                        subtitle = sp.snapshot?.author ?: "Saved Playlist",
                        coverUrl = sp.snapshot?.cover?.url,
                        coverSigner = controller.container.coverSigner,
                        onClick = { controller.navigate(AppRoute.CatalogPlaylist(sp.id)) },
                    )
                }
            }

            // Liked tracks tab
            if (selectedTab == "Liked") {
                if (lib.likedTracks.isEmpty()) {
                    item {
                        EmptyStateMessage("No liked songs yet", "Tap the heart on any song to save it to your library.")
                    }
                } else {
                    items(lib.likedTracks, key = { "like_${it.id}" }) { track ->
                        TrackRow(
                            track = track,
                            isPlaying = player.isPlaying,
                            isCurrent = player.currentTrack?.id == track.id,
                            isLiked = track.id in likedIds,
                            coverSigner = controller.container.coverSigner,
                            onClick = {
                                controller.playerEngine.playTrack(
                                    track = track,
                                    queue = lib.likedTracks,
                                    contextLabel = "library:likes",
                                )
                            },
                            onLikeClick = { controller.toggleLike(track) },
                            onMoreClick = { controller.openTrackMenu(track) },
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }

            // Saved Albums
            if (selectedTab == "All" || selectedTab == "Albums") {
                if (lib.savedAlbums.isNotEmpty()) {
                    item(key = "alb_heading") {
                        SectionHeading("Albums", modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                    }
                    items(lib.savedAlbums, key = { "salb_${it.id}" }) { alb ->
                        LibraryEntityRow(
                            title = alb.snapshot?.title ?: "Album",
                            subtitle = alb.snapshot?.artists?.joinToString(", ") { it.name } ?: alb.snapshot?.author.orEmpty(),
                            coverUrl = alb.snapshot?.cover?.url,
                            coverSigner = controller.container.coverSigner,
                            onClick = { controller.navigate(AppRoute.Album(alb.id)) },
                        )
                    }
                } else if (selectedTab == "Albums") {
                    item { EmptyStateMessage("No saved albums", "Save albums to find them quickly here.") }
                }
            }

            // Saved Artists
            if (selectedTab == "All" || selectedTab == "Artists") {
                if (lib.savedArtists.isNotEmpty()) {
                    item(key = "art_heading") {
                        SectionHeading("Artists", modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                    }
                    items(lib.savedArtists, key = { "sart_${it.id}" }) { art ->
                        LibraryEntityRow(
                            title = art.snapshot?.name ?: "Artist",
                            subtitle = "Artist",
                            coverUrl = art.snapshot?.cover?.url,
                            coverSigner = controller.container.coverSigner,
                            isCircle = true,
                            onClick = { controller.navigate(AppRoute.ArtistDetail(art.id, art.snapshot?.name, art.snapshot?.cover?.url)) },
                        )
                    }
                } else if (selectedTab == "Artists") {
                    item { EmptyStateMessage("No followed artists", "Follow artists to see them here.") }
                }
            }
        }

        if (createModalOpen) {
            CreatePlaylistDialog(
                onDismiss = { createModalOpen = false },
                onCreate = { title, desc, isPublic ->
                    createModalOpen = false
                    controller.createPlaylist(title, desc, isPublic)
                },
            )
        }

        if (importModalOpen) {
            ImportPlaylistDialog(
                onDismiss = { importModalOpen = false },
                onParse = { url -> controller.container.catalogService.parseExternalPlaylist(url) },
                onCommit = { preview ->
                    importModalOpen = false
                    controller.importExternalPlaylist(preview)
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
    val typo = LinerTheme.typography
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(LinerRadii.Xl2))
            .background(colors.bgElevated)
            .border(0.75.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.Xl2))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(LinerRadii.Control))
                .background(accent.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center,
        ) {
            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(accent))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                title,
                style = typo.label.copy(color = colors.textPrimary, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                subtitle,
                style = typo.caption.copy(color = colors.textTertiary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
    val typo = LinerTheme.typography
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
            cornerRadius = LinerRadii.Control,
            circle = isCircle,
            modifier = Modifier.size(50.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                title,
                style = typo.title.copy(color = colors.textPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                BasicText(
                    subtitle,
                    style = typo.caption.copy(color = colors.textTertiary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun EmptyStateMessage(title: String, subtitle: String) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(title, style = typo.title.copy(color = colors.textPrimary))
        BasicText(subtitle, style = typo.body.copy(color = colors.textTertiary))
    }
}

@Composable
fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String?, Boolean) -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    var title by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var isPublic by remember { mutableStateOf(false) }

    LinerDialog(onDismiss = onDismiss, title = "Create Playlist") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LinerTextInput(value = title, onValueChange = { title = it }, placeholder = "Playlist name")
            LinerTextInput(value = desc, onValueChange = { desc = it }, placeholder = "Description (optional)")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    BasicText("Public playlist", style = typo.label.copy(color = colors.textPrimary))
                    BasicText("Anyone on Liner can open and copy it", style = typo.caption.copy(color = colors.textTertiary))
                }
                LinerToggleSwitch(checked = isPublic, onCheckedChange = { isPublic = it })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                LinerButton(onClick = onDismiss, variant = LinerButtonVariant.SECONDARY, modifier = Modifier.weight(1f)) {
                    BasicText("Cancel", style = typo.label.copy(color = colors.textPrimary))
                }
                LinerButton(
                    onClick = { onCreate(title, desc.takeIf { it.isNotBlank() }, isPublic) },
                    enabled = title.trim().isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) {
                    BasicText("Create", style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
                }
            }
        }
    }
}

@Composable
fun ImportPlaylistDialog(
    onDismiss: () -> Unit,
    onParse: suspend (String) -> ImportedPlaylistPreview,
    onCommit: (ImportedPlaylistPreview) -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<ImportedPlaylistPreview?>(null) }

    LinerDialog(onDismiss = onDismiss, title = "Import Playlist") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicText(
                "Paste a YouTube, SoundCloud, Spotify, Deezer, or Apple Music playlist URL.",
                style = typo.caption.copy(color = colors.textSecondary),
            )
            LinerTextInput(value = url, onValueChange = { url = it; error = null }, placeholder = "https://...")

            error?.let {
                BasicText(it, style = typo.caption.copy(color = colors.accentPrimary))
            }

            preview?.let { pv ->
                val matched = pv.tracks.count { it.matchedTrack != null }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LinerRadii.Item))
                        .background(colors.fill)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BasicText(pv.title, style = typo.title.copy(color = colors.textPrimary))
                    BasicText(
                        "${pv.source.label} • $matched / ${pv.tracks.size} tracks matched",
                        style = typo.caption.copy(color = colors.accentBrandText),
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                LinerButton(onClick = onDismiss, variant = LinerButtonVariant.SECONDARY, modifier = Modifier.weight(1f)) {
                    BasicText("Cancel", style = typo.label.copy(color = colors.textPrimary))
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
                        BasicText(
                            if (loading) "Analyzing..." else "Analyze",
                            style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold),
                        )
                    }
                } else {
                    LinerButton(
                        onClick = { onCommit(preview!!) },
                        modifier = Modifier.weight(1f),
                    ) {
                        BasicText("Import Tracks", style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        }
    }
}
