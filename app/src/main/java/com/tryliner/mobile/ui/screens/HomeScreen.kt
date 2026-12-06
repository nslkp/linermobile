package com.tryliner.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tryliner.mobile.core.model.*
import com.tryliner.mobile.core.player.AudioMath
import com.tryliner.mobile.ui.AppRoute
import com.tryliner.mobile.ui.LinerViewModel
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerIcons
import com.tryliner.mobile.ui.shaders.AnimatedWaveGlyph
import com.tryliner.mobile.ui.shaders.MyWaveBackdropView
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme

@Composable
fun HomeScreen(
    viewModel: LinerViewModel,
    bottomInsetDp: androidx.compose.ui.unit.Dp,
) {
    val colors = LinerTheme.colors
    val home by viewModel.homeState.collectAsState()
    val player by viewModel.playerState.collectAsState()
    val likedIds by viewModel.likedIds.collectAsState()
    val settings by viewModel.settings.collectAsState()
    var waveSettingsOpen by remember { mutableStateOf(false) }

    val isWaveActive = AudioMath.isWaveContext(player.playbackContext)
    val wavePlaying = isWaveActive && (player.isPlaying || player.isLoading)

    Box(modifier = Modifier.fillMaxSize().background(colors.bgSurface)) {
        MyWaveBackdropView(
            modifier = Modifier
                .fillMaxWidth()
                .height(380.dp)
                .align(Alignment.TopCenter),
        )

        if (home.loading && home.dailyMixes.isEmpty() && home.listeningNow.isEmpty() && home.popularAlbums.isEmpty()) {
            HomeSkeleton()
        } else {
            val nothingLoaded = home.dailyMixes.isEmpty() &&
                home.popularAlbums.isEmpty() &&
                home.listeningNow.isEmpty() &&
                home.recentlyPlayed.isEmpty() &&
                home.mostListened.isEmpty() &&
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
                        onPlayToggle = { viewModel.startOrToggleMyWave() },
                        onOpenSettings = {
                            viewModel.loadWaveStyles()
                            waveSettingsOpen = true
                        },
                    )
                }

                if (nothingLoaded && !home.loading) {
                    item(key = "home_retry") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            LinerText("Could not load your feed", style = LinerTheme.type.title)
                            LinerText(
                                "Check your connection or tap retry to reload Home.",
                                color = colors.textSecondary,
                                style = LinerTheme.type.body,
                            )
                            LinerButton(
                                onClick = { viewModel.refreshHome() },
                                variant = LinerButtonVariant.SECONDARY,
                            ) {
                                LinerText("Try again")
                            }
                        }
                    }
                }

                // ---- Your Daily Mixes ----
                if (home.dailyMixes.isNotEmpty()) {
                    item(key = "mixes_heading") {
                        SectionHeading("Your Mixes", modifier = Modifier.padding(top = 8.dp))
                    }
                    item(key = "mixes_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(home.dailyMixes, key = { it.id }) { mix ->
                                DailyMixCard(
                                    mix = mix,
                                    coverSigner = viewModel.container.coverSigner,
                                    onClick = {
                                        if (mix.tracks.isNotEmpty()) {
                                            viewModel.container.playerEngine.playTrack(
                                                track = mix.tracks.first(),
                                                queue = mix.tracks,
                                                contextName = "playlist:daily-mix-${mix.id}",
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
                        SectionHeading("Popular Albums", modifier = Modifier.padding(top = 22.dp))
                    }
                    item(key = "popular_albums_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(home.popularAlbums, key = { it.id }) { album ->
                                MediaCard(
                                    title = album.title,
                                    subtitle = album.artist.ifBlank {
                                        album.artists?.joinToString(", ") { it.name }.orEmpty()
                                    },
                                    coverUrl = album.coverUrl,
                                    coverSigner = viewModel.container.coverSigner,
                                    onClick = { viewModel.navigate(AppRoute.AlbumRoute(album.id, album.title)) },
                                )
                            }
                        }
                    }
                }

                // ---- What Everyone's On (24h Trending) ----
                if (home.listeningNow.isNotEmpty()) {
                    item(key = "listening_now_heading") {
                        SectionHeading("What Everyone's On", modifier = Modifier.padding(top = 22.dp))
                    }
                    items(home.listeningNow.take(8), key = { "now_${it.track.id}" }) { pop ->
                        TrackRow(
                            track = pop.track,
                            isPlaying = player.currentTrack?.id == pop.track.id,
                            isLiked = pop.track.id in likedIds,
                            coverSigner = viewModel.container.coverSigner,
                            onClick = {
                                viewModel.container.playerEngine.playTrack(
                                    track = pop.track,
                                    queue = home.listeningNow.map { it.track },
                                    contextName = "explore:trending",
                                )
                            },
                            onToggleLike = { viewModel.toggleTrackLike(pop.track) },
                            onMoreClick = { viewModel.openTrackMenu(pop.track) },
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                }

                // ---- Jump Back In (Recently Played) ----
                if (home.recentlyPlayed.isNotEmpty()) {
                    item(key = "recent_heading") {
                        SectionHeading("Jump Back In", modifier = Modifier.padding(top = 22.dp))
                    }
                    item(key = "recent_row") {
                        val uniqueRecent = remember(home.recentlyPlayed) {
                            home.recentlyPlayed.distinctBy { it.track.id }
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(uniqueRecent, key = { "rec_${it.id}" }) { entry ->
                                MediaCard(
                                    title = entry.track.title,
                                    subtitle = entry.track.artistLine,
                                    coverUrl = entry.track.coverUrl,
                                    coverSigner = viewModel.container.coverSigner,
                                    onClick = {
                                        viewModel.container.playerEngine.playTrack(
                                            track = entry.track,
                                            queue = uniqueRecent.map { it.track },
                                            contextName = "library:recent",
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                // ---- Most Listened (All-Time) ----
                if (home.mostListened.isNotEmpty()) {
                    item(key = "most_listened_heading") {
                        SectionHeading("Most Listened", modifier = Modifier.padding(top = 22.dp))
                    }
                    item(key = "most_listened_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(home.mostListened, key = { "top_${it.track.id}" }) { pop ->
                                MediaCard(
                                    title = pop.track.title,
                                    subtitle = pop.track.artistLine,
                                    coverUrl = pop.track.coverUrl,
                                    coverSigner = viewModel.container.coverSigner,
                                    onClick = {
                                        viewModel.container.playerEngine.playTrack(
                                            track = pop.track,
                                            queue = home.mostListened.map { it.track },
                                            contextName = "explore:popular",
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
                        SectionHeading("Most Saved", modifier = Modifier.padding(top = 22.dp))
                    }
                    item(key = "most_saved_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(home.mostSaved, key = { "saved_${it.id}" }) { item ->
                                MediaCard(
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    coverUrl = item.coverUrl,
                                    coverSigner = viewModel.container.coverSigner,
                                    onClick = {
                                        if (item.type == "playlist") {
                                            viewModel.navigate(AppRoute.CatalogPlaylistRoute(item.id, item.title))
                                        } else {
                                            viewModel.navigate(AppRoute.AlbumRoute(item.id, item.title))
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---- Wave Settings Modal ----
        LinerModalOverlay(
            visible = waveSettingsOpen,
            onDismiss = { waveSettingsOpen = false },
        ) {
            WaveSettingsDialog(
                styles = home.waveStyles,
                selectedStyleId = settings.waveStyleId,
                selectedDiscovery = settings.waveDiscovery,
                onApply = { styleId, discovery ->
                    waveSettingsOpen = false
                    viewModel.startOrToggleMyWave(styleId, discovery)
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
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        AnimatedWaveGlyph(
            playing = wavePlaying,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(width = 180.dp, height = 150.dp)
                .clickable(onClick = onOpenSettings),
        )

        Column(
            modifier = Modifier.align(Alignment.CenterStart),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            LinerText(
                text = "My",
                color = colors.textPrimary,
                style = LinerTheme.type.display.copy(
                    fontSize = 44.sp,
                    lineHeight = 42.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-1).sp,
                ),
            )
            LinerText(
                text = "Wave",
                color = colors.accentBrandText,
                style = LinerTheme.type.display.copy(
                    fontSize = 68.sp,
                    lineHeight = 64.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-2).sp,
                ),
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LinerButton(
                    onClick = onPlayToggle,
                    enabled = !starting,
                    shape = RoundedCornerShape(LinerRadii.xl2),
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                ) {
                    LinerIcons.PlayPauseMorph(
                        isPlaying = wavePlaying,
                        tint = colors.btnPrimaryText,
                        size = 16.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    LinerText(
                        text = if (starting) "Starting..." else if (wavePlaying) "Pause" else "Play",
                        color = colors.btnPrimaryText,
                        style = LinerTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
                LinerButton(
                    onClick = onOpenSettings,
                    variant = LinerButtonVariant.GLASS,
                    shape = RoundedCornerShape(LinerRadii.xl2),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    LinerIcons.Settings(tint = colors.textPrimary, size = 18.dp)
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
    val coverUrl = mix.tracks.firstOrNull()?.coverUrl
    Box(
        modifier = Modifier
            .size(width = 166.dp, height = 196.dp)
            .clip(RoundedCornerShape(LinerRadii.xl2))
            .background(colors.bgElevated)
            .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.xl2))
            .clickable(onClick = onClick),
    ) {
        CoverImage(
            url = coverUrl,
            coverSigner = coverSigner,
            shape = RoundedCornerShape(LinerRadii.xl2),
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
            LinerText(
                text = mix.title,
                color = Color.White,
                style = LinerTheme.type.title,
                maxLines = 1,
            )
            LinerText(
                text = mix.clusterArtists.take(3).joinToString(", "),
                color = Color.White.copy(alpha = 0.72f),
                style = LinerTheme.type.caption,
                maxLines = 2,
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
    var styleId by remember(selectedStyleId) { mutableStateOf(selectedStyleId) }
    var discovery by remember(selectedDiscovery) { mutableStateOf(selectedDiscovery) }

    Column(
        modifier = Modifier
            .padding(20.dp)
            .widthIn(max = 400.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinerRadii.panel))
            .background(colors.bgPanel)
            .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.panel))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            LinerText("Configure My Wave", style = LinerTheme.type.heading, modifier = Modifier.weight(1f))
            LinerIconButton(onClick = onClose, size = 32.dp) {
                LinerIcons.Close(tint = colors.textSecondary, size = 16.dp)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LinerText("Discovery", color = colors.textSecondary, style = LinerTheme.type.caption)
            LinerPillTabs(
                labels = WaveDiscovery.entries.map { it.label },
                selectedIndex = WaveDiscovery.entries.indexOf(discovery),
                onSelect = { discovery = WaveDiscovery.entries[it] },
            )
        }

        if (styles.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinerText("Vibe / Style", color = colors.textSecondary, style = LinerTheme.type.caption)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        val active = styleId == null
                        LinerButton(
                            onClick = { styleId = null },
                            variant = if (active) LinerButtonVariant.PRIMARY else LinerButtonVariant.SECONDARY,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            LinerText(
                                "Default",
                                color = if (active) colors.btnPrimaryText else colors.textPrimary,
                                style = LinerTheme.type.caption,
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
                            LinerText(
                                st.displayTitle,
                                color = if (active) colors.btnPrimaryText else colors.textPrimary,
                                style = LinerTheme.type.caption,
                            )
                        }
                    }
                }
            }
        }

        LinerButton(
            onClick = { onApply(styleId, discovery) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            LinerText(
                "Apply & Play Wave",
                color = colors.btnPrimaryText,
                style = LinerTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
            )
        }
    }
}

@Composable
fun SectionHeading(title: String, modifier: Modifier = Modifier) {
    LinerText(
        text = title,
        style = LinerTheme.type.heading,
        modifier = modifier.padding(horizontal = 20.dp, vertical = 10.dp),
    )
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
                LinerSkeletonBox(modifier = Modifier.size(width = 150.dp, height = 180.dp))
            }
        }
        LinerSkeletonBox(modifier = Modifier.width(160.dp).height(20.dp))
        repeat(4) {
            LinerSkeletonBox(modifier = Modifier.fillMaxWidth().height(54.dp))
        }
    }
}
