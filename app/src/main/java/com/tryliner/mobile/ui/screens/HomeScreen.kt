package com.tryliner.mobile.ui.screens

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tryliner.mobile.AppRoute
import com.tryliner.mobile.LinerAppController
import com.tryliner.mobile.core.model.*
import com.tryliner.mobile.core.player.AudioMath
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerIcon
import com.tryliner.mobile.ui.icons.LinerVectorIcon
import com.tryliner.mobile.ui.icons.PlayPauseMorphIcon
import com.tryliner.mobile.ui.shaders.MyWaveBackdropView
import com.tryliner.mobile.ui.shaders.WaveGlyphCanvas
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme

@Composable
fun HomeScreen(
    controller: LinerAppController,
    bottomInsetDp: Dp,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val home by controller.home.collectAsState()
    val player by controller.playerEngine.state.collectAsState()
    val likedIds by controller.likedTrackIds.collectAsState()
    val settings by controller.container.settingsStore.state.collectAsState()
    val session by controller.session.collectAsState()
    var waveSettingsOpen by remember { mutableStateOf(false) }

    val isWaveActive = AudioMath.isWaveContext(player.playbackContext)
    val wavePlaying = isWaveActive && (player.isPlaying || player.isLoading)

    Box(modifier = Modifier.fillMaxSize().background(colors.bgPrimary)) {
        MyWaveBackdropView(
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp)
                .align(Alignment.TopCenter),
        )

        if (home.loading && !home.loadedOnce && session != null) {
            HomeSkeleton()
        } else {
            val nothingLoaded = home.dailyMixes.isEmpty() &&
                home.popularAlbums.isEmpty() &&
                home.listeningNow.isEmpty() &&
                home.recentlyPlayed.isEmpty() &&
                home.popularAllTime.isEmpty() &&
                home.mostSaved.isEmpty()

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = bottomInsetDp + 24.dp),
            ) {
                // ---- My Wave Hero ----
                item(key = "my_wave_hero") {
                    MyWaveHeroSection(
                        wavePlaying = wavePlaying || home.waveStarting,
                        starting = home.waveStarting,
                        onPlayToggle = { controller.startOrToggleMyWave() },
                        onOpenSettings = {
                            controller.loadWaveStyles()
                            waveSettingsOpen = true
                        },
                    )
                }

                if (session == null) {
                    item(key = "guest_banner") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 14.dp)
                                .clip(RoundedCornerShape(LinerRadii.Panel))
                                .background(colors.bgElevated)
                                .border(0.75.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.Panel))
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            BasicText(
                                text = "Browsing in Catalog & Local Mode",
                                style = typo.title.copy(color = colors.textPrimary),
                            )
                            BasicText(
                                text = "Search YouTube Music & SoundCloud, stream with 10-band EQ & synced lyrics, or import local files. Sign in to unlock My Wave, Daily Mixes, and cloud playlists.",
                                style = typo.body.copy(color = colors.textSecondary),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                LinerButton(onClick = { controller.openSearch() }) {
                                    LinerVectorIcon(LinerIcon.SEARCH, colors.btnPrimaryText, 15.dp)
                                    Spacer(Modifier.width(6.dp))
                                    BasicText("Search Catalog", style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
                                }
                                LinerButton(
                                    onClick = { controller.exitGuestMode() },
                                    variant = LinerButtonVariant.SECONDARY,
                                ) {
                                    BasicText("Sign In", style = typo.label.copy(color = colors.textPrimary))
                                }
                            }
                        }
                    }
                } else if (nothingLoaded && !home.loading) {
                    item(key = "home_retry") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            BasicText("Could not load your feed", style = typo.title.copy(color = colors.textPrimary))
                            BasicText(
                                home.error ?: "Check your connection or tap retry to reload Home.",
                                style = typo.body.copy(color = colors.textSecondary),
                            )
                            LinerButton(
                                onClick = { controller.refreshHome() },
                                variant = LinerButtonVariant.SECONDARY,
                            ) {
                                BasicText("Try again", style = typo.label.copy(color = colors.textPrimary))
                            }
                        }
                    }
                }

                // ---- Your Daily Mixes ----
                if (home.dailyMixes.isNotEmpty()) {
                    item(key = "mixes_heading") {
                        SectionHeading("Your Mixes", modifier = Modifier.padding(top = 10.dp, bottom = 10.dp))
                    }
                    item(key = "mixes_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(home.dailyMixes, key = { it.id }) { mix ->
                                DailyMixCard(
                                    mix = mix,
                                    coverSigner = controller.container.coverSigner,
                                    onClick = {
                                        if (mix.tracks.isNotEmpty()) {
                                            controller.playerEngine.playTrack(
                                                track = mix.tracks.first(),
                                                queue = mix.tracks,
                                                contextLabel = "playlist:daily-mix-${mix.id}",
                                                contextCover = mix.tracks.first().coverUrl,
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                // ---- Popular Albums ----
                if (home.popularAlbums.isNotEmpty()) {
                    item(key = "popular_albums_heading") {
                        SectionHeading("Popular Albums", modifier = Modifier.padding(top = 22.dp, bottom = 10.dp))
                    }
                    item(key = "popular_albums_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(home.popularAlbums, key = { it.id }) { album ->
                                MediaCard(
                                    title = album.title,
                                    subtitle = album.artist.ifBlank {
                                        album.artists?.joinToString(", ") { it.name }.orEmpty()
                                    },
                                    coverUrl = album.coverUrl,
                                    coverSigner = controller.container.coverSigner,
                                    onClick = { controller.navigate(AppRoute.Album(album.id)) },
                                )
                            }
                        }
                    }
                }

                // ---- What Everyone's On (24h Trending) ----
                if (home.listeningNow.isNotEmpty()) {
                    item(key = "listening_now_heading") {
                        SectionHeading("What Everyone's On", modifier = Modifier.padding(top = 22.dp, bottom = 8.dp))
                    }
                    items(home.listeningNow.take(8), key = { "now_${it.track.id}" }) { pop ->
                        TrackRow(
                            track = pop.track,
                            isPlaying = player.isPlaying,
                            isCurrent = player.currentTrack?.id == pop.track.id,
                            isLiked = pop.track.id in likedIds,
                            coverSigner = controller.container.coverSigner,
                            onClick = {
                                controller.playerEngine.playTrack(
                                    track = pop.track,
                                    queue = home.listeningNow.map { it.track },
                                    contextLabel = "explore:trending",
                                )
                            },
                            onLikeClick = { controller.toggleLike(pop.track) },
                            onMoreClick = { controller.openTrackMenu(pop.track) },
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }

                // ---- Jump Back In (Recently Played) ----
                if (home.recentlyPlayed.isNotEmpty()) {
                    item(key = "recent_heading") {
                        SectionHeading("Jump Back In", modifier = Modifier.padding(top = 22.dp, bottom = 10.dp))
                    }
                    item(key = "recent_row") {
                        val uniqueRecent = remember(home.recentlyPlayed) {
                            home.recentlyPlayed.distinctBy { it.track.id }
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(uniqueRecent, key = { "rec_${it.id}" }) { entry ->
                                MediaCard(
                                    title = entry.track.title,
                                    subtitle = entry.track.artistLine,
                                    coverUrl = entry.track.coverUrl,
                                    coverSigner = controller.container.coverSigner,
                                    onClick = {
                                        controller.playerEngine.playTrack(
                                            track = entry.track,
                                            queue = uniqueRecent.map { it.track },
                                            contextLabel = "library:recent",
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                // ---- Most Listened (All-Time) ----
                if (home.popularAllTime.isNotEmpty()) {
                    item(key = "most_listened_heading") {
                        SectionHeading("Most Listened", modifier = Modifier.padding(top = 22.dp, bottom = 10.dp))
                    }
                    item(key = "most_listened_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(home.popularAllTime, key = { "top_${it.track.id}" }) { pop ->
                                MediaCard(
                                    title = pop.track.title,
                                    subtitle = pop.track.artistLine,
                                    coverUrl = pop.track.coverUrl,
                                    coverSigner = controller.container.coverSigner,
                                    onClick = {
                                        controller.playerEngine.playTrack(
                                            track = pop.track,
                                            queue = home.popularAllTime.map { it.track },
                                            contextLabel = "explore:popular",
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                // ---- Most Saved ----
                if (home.mostSaved.isNotEmpty()) {
                    item(key = "most_saved_heading") {
                        SectionHeading("Most Saved", modifier = Modifier.padding(top = 22.dp, bottom = 10.dp))
                    }
                    item(key = "most_saved_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(home.mostSaved, key = { "saved_${it.id}" }) { item ->
                                MediaCard(
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    coverUrl = item.coverUrl,
                                    coverSigner = controller.container.coverSigner,
                                    onClick = {
                                        if (item.type == "playlist") {
                                            controller.navigate(AppRoute.CatalogPlaylist(item.id))
                                        } else {
                                            controller.navigate(AppRoute.Album(item.id))
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---- Wave Settings Dialog ----
        if (waveSettingsOpen) {
            WaveSettingsDialog(
                styles = home.waveStyles,
                selectedStyleId = settings.waveStyleId,
                selectedDiscovery = settings.waveDiscovery,
                onApply = { styleId, discovery ->
                    waveSettingsOpen = false
                    controller.startOrToggleMyWave(styleId, discovery)
                },
                onClose = { waveSettingsOpen = false },
            )
        }
    }
}

@Composable
private fun MyWaveHeroSection(
    wavePlaying: Boolean,
    starting: Boolean,
    onPlayToggle: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        WaveGlyphCanvas(
            playing = wavePlaying,
            tint = colors.accentBrandText,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(width = 164.dp, height = 136.dp)
                .clickable(onClick = onOpenSettings),
        )

        Column(
            modifier = Modifier.align(Alignment.CenterStart),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            BasicText(
                text = "My",
                style = typo.heroLine1.copy(color = colors.textPrimary),
            )
            BasicText(
                text = "Wave",
                style = typo.heroLine2.copy(color = colors.accentBrandText),
            )
            Spacer(Modifier.height(14.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LinerButton(
                    onClick = onPlayToggle,
                    enabled = !starting,
                    cornerRadius = LinerRadii.Xl2,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 11.dp),
                ) {
                    PlayPauseMorphIcon(
                        isPlaying = wavePlaying,
                        tint = colors.btnPrimaryText,
                        size = 15.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    BasicText(
                        text = if (starting) "Starting..." else if (wavePlaying) "Pause" else "Play",
                        style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold),
                    )
                }
                LinerButton(
                    onClick = onOpenSettings,
                    variant = LinerButtonVariant.GLASS,
                    cornerRadius = LinerRadii.Xl2,
                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 11.dp),
                ) {
                    LinerVectorIcon(LinerIcon.SETTINGS, tint = colors.textPrimary, size = 18.dp)
                }
            }
        }
    }
}

@Composable
private fun DailyMixCard(
    mix: DailyMix,
    coverSigner: com.tryliner.mobile.core.crypto.CoverSigner,
    onClick: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val coverUrl = mix.tracks.firstOrNull()?.coverUrl
    Box(
        modifier = Modifier
            .size(width = 166.dp, height = 196.dp)
            .clip(RoundedCornerShape(LinerRadii.Xl2))
            .background(colors.bgElevated)
            .border(0.75.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.Xl2))
            .clickable(onClick = onClick),
    ) {
        CoverImage(
            url = coverUrl,
            coverSigner = coverSigner,
            cornerRadius = LinerRadii.Xl2,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.5f to Color.Black.copy(alpha = 0.25f),
                        1f to Color.Black.copy(alpha = 0.85f),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                text = mix.title,
                style = typo.title.copy(color = Color.White),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                text = mix.clusterArtists.take(3).joinToString(", "),
                style = typo.caption.copy(color = Color.White.copy(alpha = 0.75f)),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WaveSettingsDialog(
    styles: List<WaveStyle>,
    selectedStyleId: String?,
    selectedDiscovery: WaveDiscovery,
    onApply: (String?, WaveDiscovery) -> Unit,
    onClose: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    var styleId by remember(selectedStyleId) { mutableStateOf(selectedStyleId) }
    var discovery by remember(selectedDiscovery) { mutableStateOf(selectedDiscovery) }

    LinerDialog(onDismiss = onClose, title = "Configure My Wave") {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText("Discovery", style = typo.caption.copy(color = colors.textSecondary))
                LinerPillTabs(
                    items = WaveDiscovery.entries,
                    selected = discovery,
                    labelOf = { it.label },
                    onSelect = { discovery = it },
                )
            }

            if (styles.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BasicText("Vibe / Style", style = typo.caption.copy(color = colors.textSecondary))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            val active = styleId == null
                            LinerButton(
                                onClick = { styleId = null },
                                variant = if (active) LinerButtonVariant.PRIMARY else LinerButtonVariant.SECONDARY,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                BasicText(
                                    "Default",
                                    style = typo.caption.copy(color = if (active) colors.btnPrimaryText else colors.textPrimary),
                                )
                            }
                        }
                        items(styles, key = { it.id }) { st ->
                            val active = styleId == st.id
                            LinerButton(
                                onClick = { styleId = st.id },
                                variant = if (active) LinerButtonVariant.PRIMARY else LinerButtonVariant.SECONDARY,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                BasicText(
                                    st.displayTitle,
                                    style = typo.caption.copy(color = if (active) colors.btnPrimaryText else colors.textPrimary),
                                )
                            }
                        }
                    }
                }
            }

            LinerButton(
                onClick = { onApply(styleId, discovery) },
                modifier = Modifier.fillMaxWidth().height(44.dp),
            ) {
                BasicText(
                    "Apply & Play Wave",
                    style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

@Composable
private fun HomeSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        LinerSkeletonBox(modifier = Modifier.width(190.dp).height(96.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LinerSkeletonBox(modifier = Modifier.width(120.dp).height(42.dp))
            LinerSkeletonBox(modifier = Modifier.width(48.dp).height(42.dp))
        }
        Spacer(Modifier.height(8.dp))
        LinerSkeletonBox(modifier = Modifier.width(130.dp).height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(3) {
                LinerSkeletonBox(modifier = Modifier.size(width = 148.dp, height = 180.dp))
            }
        }
        LinerSkeletonBox(modifier = Modifier.width(160.dp).height(20.dp))
        repeat(4) {
            LinerSkeletonBox(modifier = Modifier.fillMaxWidth().height(54.dp))
        }
    }
}
