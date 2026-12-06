package com.tryliner.mobile.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tryliner.mobile.core.model.MiniPlayerStyle
import com.tryliner.mobile.core.model.RepeatMode
import com.tryliner.mobile.core.player.AudioMath
import com.tryliner.mobile.core.player.EqPresetCategory
import com.tryliner.mobile.ui.AppRoute
import com.tryliner.mobile.ui.LinerViewModel
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerIcons
import com.tryliner.mobile.ui.shaders.KawarpBackground
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme
import kotlinx.coroutines.launch

/**
 * 1:1 port of `src/features/player/ui/MiniPlayer.tsx` adapted for mobile touch ergonomics.
 */
@Composable
fun MiniPlayerBar(
    viewModel: LinerViewModel,
    modifier: Modifier = Modifier,
) {
    val colors = LinerTheme.colors
    val player by viewModel.playerState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val likedIds by viewModel.likedIds.collectAsState()
    val track = player.currentTrack ?: return

    val isLiked = track.id in likedIds
    val progress = if (player.durationMs > 0L) (player.positionMs.toFloat() / player.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val shape = if (settings.miniPlayerStyle == MiniPlayerStyle.ROUNDED) CircleShape else RoundedCornerShape(LinerRadii.xl3)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(66.dp)
            .clip(shape)
            .background(colors.bgPrimary)
            .border(0.5.dp, colors.borderTertiary, shape)
            .clickable { viewModel.openFullscreen() },
    ) {
        // Slim top progress indicator
        Canvas(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(2.5.dp),
        ) {
            drawRect(color = colors.fill)
            drawRect(
                color = colors.accentBrand,
                size = Size(size.width * progress, size.height),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 8.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CoverImage(
                url = track.coverUrl,
                coverSigner = viewModel.container.coverSigner,
                shape = if (settings.miniPlayerStyle == MiniPlayerStyle.ROUNDED) CircleShape else RoundedCornerShape(LinerRadii.control),
                modifier = Modifier.size(50.dp),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                LinerText(
                    text = track.title,
                    color = colors.textPrimary,
                    style = LinerTheme.type.title.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (track.explicit == true) ExplicitBadge()
                    LinerText(
                        text = track.artistLine,
                        color = colors.textTertiary,
                        style = LinerTheme.type.body,
                        maxLines = 1,
                    )
                }
            }

            if (!track.isLocal) {
                LinerIconButton(onClick = { viewModel.toggleTrackLike(track) }, size = 34.dp) {
                    LinerIcons.Heart(
                        filled = isLiked,
                        tint = if (isLiked) colors.accentBrandText else colors.textSecondary,
                        size = 19.dp,
                    )
                }
            }

            LinerIconButton(
                onClick = { viewModel.container.playerEngine.togglePlayPause() },
                size = 36.dp,
                background = colors.btnPrimaryBg,
                shape = CircleShape,
            ) {
                LinerIcons.PlayPauseMorph(
                    isPlaying = player.isPlaying,
                    tint = colors.btnPrimaryText,
                    size = 16.dp,
                )
            }

            LinerIconButton(onClick = { viewModel.container.playerEngine.skipNext() }, size = 32.dp) {
                LinerIcons.SkipNext(tint = colors.textSecondary, size = 19.dp)
            }
        }
    }
}

/**
 * 1:1 port of `src/features/player/ui/FullscreenPlayer.tsx` with:
 * - Live AGSL Kawarp shader background
 * - Floating Top Notch pill (lyrics provider switcher, timing offset, report dialog)
 * - Landscape 2-column split (Cover+Controls | CanvasLyricsView) & Portrait toggleable view
 * - Equalizer (10-band DSP), Speed/Pitch/Reverb, Queue, and Stats for Nerds sheets
 */
@Composable
fun FullscreenPlayerScreen(
    viewModel: LinerViewModel,
    isLandscape: Boolean,
) {
    val fullscreenOpen by viewModel.fullscreenOpen.collectAsState()
    val player by viewModel.playerState.collectAsState()
    val lyrics by viewModel.lyricsState.collectAsState()
    val likedIds by viewModel.likedIds.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val colors = LinerTheme.colors
    val scope = rememberCoroutineScope()

    var showLyricsPortrait by remember { mutableStateOf(false) }
    var eqSheetOpen by remember { mutableStateOf(false) }
    var speedSheetOpen by remember { mutableStateOf(false) }
    var queueSheetOpen by remember { mutableStateOf(false) }
    var statsOpen by remember { mutableStateOf(false) }
    var reportOpen by remember { mutableStateOf(false) }

    AnimatedVisibility(
        visible = fullscreenOpen && player.currentTrack != null,
        enter = slideInVertically(spring(stiffness = 380f, dampingRatio = 0.88f)) { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
    ) {
        val track = player.currentTrack ?: return@AnimatedVisibility
        val isLiked = track.id in likedIds
        val eqActive = AudioMath.isEqActive(player.isEqEnabled, player.eqGains)
        val speedActive = player.playbackRate != 1f || player.pitchSemitones != 0f || player.isReverbEnabled

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            // 1. Live Kawarp AGSL Shader Background
            KawarpBackground(
                coverUrl = track.coverUrl,
                isPlaying = player.isPlaying,
                modifier = Modifier.fillMaxSize(),
            )
            // 40% dark atmospheric scrim (exact `bg-black/40` from FullscreenPlayer.tsx)
            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)))

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                // ---- Top Notch Bar ----
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LinerIconButton(
                        onClick = { viewModel.closeFullscreen() },
                        size = 36.dp,
                        background = Color.Black.copy(alpha = 0.36f),
                        shape = RoundedCornerShape(LinerRadii.lg),
                    ) {
                        LinerIcons.ChevronDown(tint = Color.White, size = 18.dp)
                    }

                    // Floating Lyrics Notch Pill
                    if (lyrics.hasLyrics || lyrics.loading || lyrics.instrumental) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(LinerRadii.xl2))
                                .background(Color.Black.copy(alpha = 0.40f))
                                .border(0.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(LinerRadii.xl2))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            when {
                                lyrics.loading -> LinerText("Loading lyrics...", color = Color.White.copy(alpha = 0.78f), style = LinerTheme.type.caption)
                                lyrics.instrumental -> LinerText("Instrumental", color = Color.White.copy(alpha = 0.78f), style = LinerTheme.type.caption)
                                else -> {
                                    // Provider cycle pill
                                    val providers = lyrics.availableProviders
                                    val currentProv = lyrics.selectedProvider ?: "Lyrics"
                                    LinerText(
                                        text = currentProv.replaceFirstChar { it.uppercase() },
                                        color = Color.White,
                                        style = LinerTheme.type.caption.copy(fontWeight = FontWeight.SemiBold),
                                        modifier = Modifier.clickable {
                                            if (providers.size > 1) {
                                                val idx = (providers.indexOf(currentProv) + 1) % providers.size
                                                viewModel.container.lyricsRepository.selectProvider(providers[idx], track.durationMs)
                                            }
                                        },
                                    )
                                    // Timing offset steppers
                                    LinerText(
                                        text = "-0.1s",
                                        color = Color.White.copy(alpha = 0.7f),
                                        style = LinerTheme.type.mono,
                                        modifier = Modifier.clickable { viewModel.container.lyricsRepository.adjustOffsetMs(-100L) },
                                    )
                                    if (lyrics.offsetMs != 0L) {
                                        LinerText(
                                            text = "%+.1fs".format(lyrics.offsetMs / 1000f),
                                            color = colors.accentBrand,
                                            style = LinerTheme.type.mono,
                                            modifier = Modifier.clickable { viewModel.container.lyricsRepository.resetOffset() },
                                        )
                                    }
                                    LinerText(
                                        text = "+0.1s",
                                        color = Color.White.copy(alpha = 0.7f),
                                        style = LinerTheme.type.mono,
                                        modifier = Modifier.clickable { viewModel.container.lyricsRepository.adjustOffsetMs(100L) },
                                    )
                                    LinerText(
                                        text = "!",
                                        color = Color.White.copy(alpha = 0.65f),
                                        style = LinerTheme.type.caption.copy(fontWeight = FontWeight.Bold),
                                        modifier = Modifier.clickable { reportOpen = true },
                                    )
                                }
                            }
                        }
                    }

                    LinerIconButton(
                        onClick = { statsOpen = true },
                        size = 36.dp,
                        background = Color.Black.copy(alpha = 0.36f),
                        shape = RoundedCornerShape(LinerRadii.lg),
                    ) {
                        LinerIcons.ActivityStats(tint = Color.White.copy(alpha = 0.85f), size = 18.dp)
                    }
                }

                Spacer(Modifier.height(10.dp))

                // ---- Main Content: Desktop 2-Column Split in Landscape, Toggleable in Portrait ----
                if (isLandscape) {
                    Row(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(0.46f).fillMaxHeight(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            FullscreenCoverAndControls(
                                viewModel = viewModel,
                                track = track,
                                isLiked = isLiked,
                                compact = true,
                            )
                        }
                        Box(modifier = Modifier.weight(0.54f).fillMaxHeight()) {
                            if (lyrics.hasLyrics) {
                                CanvasLyricsView(
                                    parsed = lyrics.effectiveParsed,
                                    positionMs = player.positionMs,
                                    onSeekTo = { viewModel.container.playerEngine.seekTo(it) },
                                    fontScale = settings.lyricsFontScale,
                                )
                            } else {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    LinerText(
                                        text = if (lyrics.instrumental) "Instrumental track" else if (lyrics.loading) "Fetching synced lyrics..." else "No lyrics available",
                                        color = Color.White.copy(alpha = 0.55f),
                                        style = LinerTheme.type.label,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    AnimatedContent(
                        targetState = showLyricsPortrait,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        label = "portrait_lyrics_toggle",
                    ) { lyricsMode ->
                        if (lyricsMode) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                // Compact header strip for lyrics mode
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    CoverImage(
                                        url = track.coverUrl,
                                        coverSigner = viewModel.container.coverSigner,
                                        modifier = Modifier.size(48.dp).clickable { showLyricsPortrait = false },
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        LinerText(track.title, color = Color.White, style = LinerTheme.type.title, maxLines = 1)
                                        LinerText(track.artistLine, color = Color.White.copy(alpha = 0.65f), style = LinerTheme.type.caption, maxLines = 1)
                                    }
                                    LinerIconButton(
                                        onClick = { viewModel.container.playerEngine.togglePlayPause() },
                                        size = 38.dp,
                                        background = Color.White,
                                        shape = CircleShape,
                                    ) {
                                        LinerIcons.PlayPauseMorph(isPlaying = player.isPlaying, tint = Color.Black, size = 16.dp)
                                    }
                                }
                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    if (lyrics.hasLyrics) {
                                        CanvasLyricsView(
                                            parsed = lyrics.effectiveParsed,
                                            positionMs = player.positionMs,
                                            onSeekTo = { viewModel.container.playerEngine.seekTo(it) },
                                            fontScale = settings.lyricsFontScale,
                                        )
                                    } else {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            LinerText(
                                                text = if (lyrics.instrumental) "Instrumental" else if (lyrics.loading) "Loading lyrics..." else "No lyrics found",
                                                color = Color.White.copy(alpha = 0.6f),
                                                style = LinerTheme.type.label,
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.SpaceEvenly,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                FullscreenCoverAndControls(
                                    viewModel = viewModel,
                                    track = track,
                                    isLiked = isLiked,
                                    compact = false,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // ---- Bottom Utility Dock (Lyrics, EQ, Speed/Reverb, Radio, Queue) ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LinerRadii.xl3))
                        .background(Color.Black.copy(alpha = 0.34f))
                        .border(0.5.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(LinerRadii.xl3))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isLandscape) {
                        UtilityDockItem("Lyrics", active = showLyricsPortrait, onClick = { showLyricsPortrait = !showLyricsPortrait }) {
                            LinerIcons.Lyrics(tint = if (showLyricsPortrait) colors.accentBrand else Color.White.copy(alpha = 0.8f))
                        }
                    }
                    UtilityDockItem("EQ", active = eqActive, onClick = { eqSheetOpen = true }) {
                        LinerIcons.Equalizer(tint = if (eqActive) colors.accentBrand else Color.White.copy(alpha = 0.8f))
                    }
                    UtilityDockItem("Speed", active = speedActive, onClick = { speedSheetOpen = true }) {
                        LinerIcons.Speed(tint = if (speedActive) colors.accentBrand else Color.White.copy(alpha = 0.8f))
                    }
                    UtilityDockItem("Radio", active = false, onClick = {
                        scope.launch {
                            viewModel.showToast("Starting radio from ${track.title}...")
                            viewModel.container.playerEngine.startRadioFromTrack(track)
                        }
                    }) {
                        LinerIcons.Radio(tint = Color.White.copy(alpha = 0.8f))
                    }
                    UtilityDockItem("Queue", active = queueSheetOpen, onClick = { queueSheetOpen = true }) {
                        LinerIcons.Queue(tint = if (queueSheetOpen) colors.accentBrand else Color.White.copy(alpha = 0.8f))
                    }
                }
            }

            // ---- Modals inside Fullscreen Player ----
            LinerModalOverlay(visible = eqSheetOpen, onDismiss = { eqSheetOpen = false }) {
                EqualizerSheet(viewModel = viewModel, onClose = { eqSheetOpen = false })
            }
            LinerModalOverlay(visible = speedSheetOpen, onDismiss = { speedSheetOpen = false }) {
                SpeedPitchSheet(viewModel = viewModel, onClose = { speedSheetOpen = false })
            }
            LinerModalOverlay(visible = queueSheetOpen, onDismiss = { queueSheetOpen = false }) {
                QueueSheetDialog(viewModel = viewModel, onClose = { queueSheetOpen = false })
            }
            LinerModalOverlay(visible = statsOpen, onDismiss = { statsOpen = false }) {
                StatsForNerdsDialog(viewModel = viewModel, onClose = { statsOpen = false })
            }
            LinerModalOverlay(visible = reportOpen, onDismiss = { reportOpen = false }) {
                ReportLyricsDialog(
                    onDismiss = { reportOpen = false },
                    onSubmit = { reason, note ->
                        reportOpen = false
                        scope.launch {
                            val ok = viewModel.container.lyricsRepository.reportCurrentLyrics(track, reason, note)
                            viewModel.showToast(if (ok) "Lyrics issue reported" else "Could not send report", !ok)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun FullscreenCoverAndControls(
    viewModel: LinerViewModel,
    track: com.tryliner.mobile.core.model.Track,
    isLiked: Boolean,
    compact: Boolean,
) {
    val player by viewModel.playerState.collectAsState()
    val colors = LinerTheme.colors
    val artScale by animateFloatAsState(
        targetValue = if (player.isPlaying) 1.0f else 0.93f,
        animationSpec = spring(stiffness = 280f, dampingRatio = 0.78f),
        label = "art_scale",
    )

    val durMs = player.durationMs.coerceAtLeast(track.durationMs ?: 0L)
    var seekingFrac by remember { mutableStateOf<Float?>(null) }
    val posFrac = seekingFrac ?: if (durMs > 0L) (player.positionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f) else 0f
    val bufFrac = if (durMs > 0L) (player.bufferedPositionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f) else 0f

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp),
    ) {
        CoverImage(
            url = track.coverUrl,
            coverSigner = viewModel.container.coverSigner,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .size(if (compact) 190.dp else 300.dp)
                .scale(artScale),
        )

        // Track Title + Artist + Like
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                LinerText(
                    text = track.title,
                    color = Color.White,
                    style = LinerTheme.type.heading.copy(fontSize = if (compact) 17.sp else 20.sp),
                    maxLines = 1,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.clickable {
                        track.primaryArtistId?.let { aid ->
                            viewModel.navigate(AppRoute.ArtistRoute(aid, track.artistLine))
                        }
                    },
                ) {
                    if (track.explicit == true) ExplicitBadge()
                    LinerText(
                        text = track.artistLine,
                        color = Color.White.copy(alpha = 0.72f),
                        style = LinerTheme.type.label,
                        maxLines = 1,
                    )
                }
            }
            if (!track.isLocal) {
                LinerIconButton(onClick = { viewModel.toggleTrackLike(track) }, size = 40.dp) {
                    LinerIcons.Heart(
                        filled = isLiked,
                        tint = if (isLiked) colors.accentBrand else Color.White.copy(alpha = 0.8f),
                        size = 22.dp,
                    )
                }
            }
        }

        // Timeline Slider + Timestamps
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            LinerSlider(
                value = posFrac,
                bufferedValue = bufFrac,
                onValueChange = { seekingFrac = it },
                onValueChangeFinished = {
                    val f = seekingFrac ?: return@LinerSlider
                    seekingFrac = null
                    viewModel.container.playerEngine.seekTo((f * durMs).toLong())
                },
                activeColor = Color.White,
                trackColor = Color.White.copy(alpha = 0.20f),
                bufferedColor = Color.White.copy(alpha = 0.34f),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LinerText(
                    text = formatDurationMs((posFrac * durMs).toLong()),
                    color = Color.White.copy(alpha = 0.65f),
                    style = LinerTheme.type.mono,
                )
                LinerText(
                    text = formatDurationMs(durMs),
                    color = Color.White.copy(alpha = 0.65f),
                    style = LinerTheme.type.mono,
                )
            }
        }

        // Transport Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LinerIconButton(
                onClick = { viewModel.container.playerEngine.setShuffle(!player.shuffle) },
                size = 42.dp,
            ) {
                LinerIcons.Shuffle(
                    tint = if (player.shuffle) colors.accentBrand else Color.White.copy(alpha = 0.65f),
                    size = 20.dp,
                )
            }
            LinerIconButton(onClick = { viewModel.container.playerEngine.skipPrevious() }, size = 48.dp) {
                LinerIcons.SkipPrev(tint = Color.White, size = 26.dp)
            }
            LinerIconButton(
                onClick = { viewModel.container.playerEngine.togglePlayPause() },
                size = 62.dp,
                background = Color.White,
                shape = CircleShape,
            ) {
                LinerIcons.PlayPauseMorph(isPlaying = player.isPlaying, tint = Color.Black, size = 24.dp)
            }
            LinerIconButton(onClick = { viewModel.container.playerEngine.skipNext() }, size = 48.dp) {
                LinerIcons.SkipNext(tint = Color.White, size = 26.dp)
            }
            LinerIconButton(onClick = { viewModel.container.playerEngine.cycleRepeatMode() }, size = 42.dp) {
                LinerIcons.Repeat(
                    isOne = player.repeatMode == RepeatMode.ONE,
                    tint = if (player.repeatMode != RepeatMode.OFF) colors.accentBrand else Color.White.copy(alpha = 0.65f),
                    size = 20.dp,
                )
            }
        }

        player.error?.let { err ->
            LinerText(err, color = Color(0xFFFF8A8A), style = LinerTheme.type.caption, maxLines = 2)
        }
    }
}

@Composable
private fun UtilityDockItem(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(LinerRadii.control))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        icon()
        LinerText(
            text = label,
            color = if (active) LinerTheme.colors.accentBrand else Color.White.copy(alpha = 0.72f),
            style = LinerTheme.type.caption.copy(fontSize = 10.sp),
        )
    }
}

/**
 * 1:1 port of `EqualizerPicker.tsx` — 10-band interactive Canvas vertical sliders,
 * automatic anti-clipping preamp indicator, 24 exact desktop presets across Enhance/Genre/Accent,
 * and custom preset saving.
 */
@Composable
fun EqualizerSheet(viewModel: LinerViewModel, onClose: () -> Unit) {
    val colors = LinerTheme.colors
    val player by viewModel.playerState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    var selectedCategory by remember { mutableIntStateOf(0) }
    var customName by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .padding(16.dp)
            .widthIn(max = 440.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinerRadii.panel))
            .background(colors.bgPanel)
            .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.panel))
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                LinerText("10-Band Equalizer", style = LinerTheme.type.heading)
                val preamp = AudioMath.eqPreampDb(player.eqGains)
                LinerText(
                    "Auto preamp: %.1f dB • Q = 1.4".format(preamp),
                    color = colors.textTertiary,
                    style = LinerTheme.type.caption,
                )
            }
            LinerToggleSwitch(
                checked = player.isEqEnabled,
                onCheckedChange = { viewModel.container.playerEngine.setEqualizer(it, player.eqGains) },
            )
            Spacer(Modifier.width(8.dp))
            LinerIconButton(onClick = onClose, size = 30.dp) {
                LinerIcons.Close(tint = colors.textSecondary, size = 16.dp)
            }
        }

        // 10-band vertical interactive sliders
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(170.dp)
                .clip(RoundedCornerShape(LinerRadii.item))
                .background(colors.bgElevated)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            AudioMath.EQ_BANDS_HZ.forEachIndexed { bandIdx, hz ->
                val gain = player.eqGains.getOrElse(bandIdx) { 0f }
                VerticalEqBandSlider(
                    freqLabel = AudioMath.formatEqFrequency(hz),
                    gainDb = gain,
                    enabled = player.isEqEnabled,
                    onGainChange = { newGain ->
                        val next = player.eqGains.toMutableList().apply { this[bandIdx] = newGain }
                        viewModel.container.playerEngine.setEqualizer(true, next)
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }

        // Preset category selector
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LinerPillTabs(
                labels = EqPresetCategory.entries.map { it.label },
                selectedIndex = selectedCategory,
                onSelect = { selectedCategory = it },
            )
            LinerButton(
                onClick = { viewModel.container.playerEngine.setEqualizer(player.isEqEnabled, AudioMath.FLAT_EQ) },
                variant = LinerButtonVariant.GHOST,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                LinerText("Flat", color = colors.textSecondary, style = LinerTheme.type.caption)
            }
        }

        val catPresets = AudioMath.EQ_PRESETS.filter { it.category == EqPresetCategory.entries[selectedCategory] }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(catPresets, key = { it.id }) { preset ->
                val active = player.eqGains == preset.gains
                LinerButton(
                    onClick = { viewModel.container.playerEngine.setEqualizer(true, preset.gains) },
                    variant = if (active) LinerButtonVariant.PRIMARY else LinerButtonVariant.SECONDARY,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    LinerText(
                        preset.label,
                        color = if (active) colors.btnPrimaryText else colors.textPrimary,
                        style = LinerTheme.type.caption,
                    )
                }
            }
        }

        // Custom presets save row
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            LinerTextInput(
                value = customName,
                onValueChange = { customName = it.take(AudioMath.EQ_PRESET_NAME_MAX) },
                placeholder = "Save current as preset...",
                modifier = Modifier.weight(1f),
            )
            LinerButton(
                onClick = {
                    viewModel.container.playerEngine.saveCustomEqPreset(customName)
                    customName = ""
                },
                enabled = customName.isNotBlank(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            ) {
                LinerText("Save", color = colors.btnPrimaryText, style = LinerTheme.type.caption.copy(fontWeight = FontWeight.SemiBold))
            }
        }

        if (settings.eqCustomPresets.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(settings.eqCustomPresets, key = { it.id }) { cp ->
                    LinerButton(
                        onClick = { viewModel.container.playerEngine.setEqualizer(true, cp.gains) },
                        variant = LinerButtonVariant.SECONDARY,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        LinerText(cp.name, style = LinerTheme.type.caption)
                    }
                }
            }
        }
    }
}

@Composable
private fun VerticalEqBandSlider(
    freqLabel: String,
    gainDb: Float,
    enabled: Boolean,
    onGainChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinerTheme.colors
    var heightPx by remember { mutableFloatStateOf(1f) }
    val norm = ((gainDb - AudioMath.EQ_MIN_DB) / (AudioMath.EQ_MAX_DB - AudioMath.EQ_MIN_DB)).coerceIn(0f, 1f)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LinerText(
            text = if (gainDb >= 0) "+${gainDb.toInt()}" else "${gainDb.toInt()}",
            color = if (enabled && gainDb != 0f) colors.accentBrandText else colors.textTertiary,
            style = LinerTheme.type.mono.copy(fontSize = 9.sp),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .width(26.dp)
                .onSizeChanged { heightPx = it.height.toFloat().coerceAtLeast(1f) }
                .pointerInput(Unit) {
                    detectVerticalDragGestures { change, _ ->
                        change.consume()
                        val frac = (1f - change.position.y / heightPx).coerceIn(0f, 1f)
                        val db = AudioMath.EQ_MIN_DB + frac * (AudioMath.EQ_MAX_DB - AudioMath.EQ_MIN_DB)
                        onGainChange(AudioMath.clampEqGain(db))
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val trackW = 4.dp.toPx()
                val midY = size.height / 2f
                val knobY = size.height * (1f - norm)

                drawRoundRect(
                    color = colors.fillStrong,
                    topLeft = Offset(cx - trackW / 2f, 0f),
                    size = Size(trackW, size.height),
                    cornerRadius = CornerRadius(trackW / 2f),
                )
                val activeTop = minOf(midY, knobY)
                val activeH = kotlin.math.abs(knobY - midY)
                drawRoundRect(
                    color = if (enabled) colors.accentBrand else colors.textTertiary,
                    topLeft = Offset(cx - trackW / 2f, activeTop),
                    size = Size(trackW, activeH),
                    cornerRadius = CornerRadius(trackW / 2f),
                )
                drawCircle(
                    color = if (enabled) Color.White else colors.textTertiary,
                    radius = 5.5.dp.toPx(),
                    center = Offset(cx, knobY),
                )
            }
        }
        LinerText(freqLabel, color = colors.textTertiary, style = LinerTheme.type.mono.copy(fontSize = 9.sp))
    }
}

/**
 * 1:1 port of `SpeedPitchPicker.tsx` — Speed, Pitch semitones, Pitch-Link, Schroeder Reverb,
 * Presets (Slowed + Reverb, Nightcore, Normal), and Per-track override.
 */
@Composable
fun SpeedPitchSheet(viewModel: LinerViewModel, onClose: () -> Unit) {
    val colors = LinerTheme.colors
    val player by viewModel.playerState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val hasOverride = player.currentTrack?.id?.let { it in settings.trackAudioOverrides } == true

    Column(
        modifier = Modifier
            .padding(16.dp)
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinerRadii.panel))
            .background(colors.bgPanel)
            .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.panel))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            LinerText("Speed, Pitch & Reverb", style = LinerTheme.type.heading, modifier = Modifier.weight(1f))
            LinerButton(
                onClick = { viewModel.container.playerEngine.resetSpeedAndPitch() },
                variant = LinerButtonVariant.GHOST,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                LinerText("Reset", color = colors.accentBrandText, style = LinerTheme.type.caption)
            }
            LinerIconButton(onClick = onClose, size = 30.dp) {
                LinerIcons.Close(tint = colors.textSecondary, size = 16.dp)
            }
        }

        // Quick effect presets
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                LinerButton(
                    onClick = {
                        viewModel.container.playerEngine.setPitchLinked(true)
                        viewModel.container.playerEngine.setPlaybackRate(0.84f)
                        viewModel.container.playerEngine.setReverb(true, 0.45f)
                    },
                    variant = LinerButtonVariant.SECONDARY,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                ) { LinerText("Slowed + Reverb", style = LinerTheme.type.caption) }
            }
            item {
                LinerButton(
                    onClick = {
                        viewModel.container.playerEngine.setPitchLinked(true)
                        viewModel.container.playerEngine.setPlaybackRate(1.22f)
                        viewModel.container.playerEngine.setReverb(false)
                    },
                    variant = LinerButtonVariant.SECONDARY,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                ) { LinerText("Sped Up / Nightcore", style = LinerTheme.type.caption) }
            }
            item {
                LinerButton(
                    onClick = { viewModel.container.playerEngine.resetSpeedAndPitch() },
                    variant = LinerButtonVariant.SECONDARY,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                ) { LinerText("1.0x Original", style = LinerTheme.type.caption) }
            }
        }

        // Speed slider (0.5x - 2.0x)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LinerText("Speed", style = LinerTheme.type.label)
                LinerText("%.2fx".format(player.playbackRate), color = colors.accentBrandText, style = LinerTheme.type.mono)
            }
            LinerSlider(
                value = ((player.playbackRate - 0.5f) / 1.5f).coerceIn(0f, 1f),
                onValueChange = { viewModel.container.playerEngine.setPlaybackRate(0.5f + it * 1.5f) },
            )
        }

        // Pitch slider (-12 to +12 semitones)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LinerText("Pitch", style = LinerTheme.type.label)
                LinerText("%+.1f st".format(player.pitchSemitones), color = colors.accentBrandText, style = LinerTheme.type.mono)
            }
            LinerSlider(
                value = ((player.pitchSemitones + 12f) / 24f).coerceIn(0f, 1f),
                onValueChange = { viewModel.container.playerEngine.setPitchSemitones(-12f + it * 24f) },
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            LinerText("Link pitch to speed (vinyl)", style = LinerTheme.type.body)
            LinerToggleSwitch(
                checked = player.isPitchLinked,
                onCheckedChange = { viewModel.container.playerEngine.setPitchLinked(it) },
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            LinerText("Spatial Reverb", style = LinerTheme.type.body)
            LinerToggleSwitch(
                checked = player.isReverbEnabled,
                onCheckedChange = { viewModel.container.playerEngine.setReverb(it) },
            )
        }

        if (player.isReverbEnabled) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    LinerText("Reverb Wet Mix", color = colors.textSecondary, style = LinerTheme.type.caption)
                    LinerText("${(player.reverbLevel * 100).toInt()}%", color = colors.accentBrandText, style = LinerTheme.type.mono)
                }
                LinerSlider(
                    value = player.reverbLevel,
                    onValueChange = { viewModel.container.playerEngine.setReverb(true, it) },
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            LinerText("Remember for this track", style = LinerTheme.type.body)
            LinerToggleSwitch(
                checked = hasOverride,
                onCheckedChange = { viewModel.container.playerEngine.toggleTrackAudioOverride(it) },
            )
        }
    }
}

@Composable
fun QueueSheetDialog(viewModel: LinerViewModel, onClose: () -> Unit) {
    val colors = LinerTheme.colors
    val player by viewModel.playerState.collectAsState()
    val likedIds by viewModel.likedIds.collectAsState()

    Column(
        modifier = Modifier
            .padding(16.dp)
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .fillMaxHeight(0.76f)
            .clip(RoundedCornerShape(LinerRadii.panel))
            .background(colors.bgPanel)
            .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.panel))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                LinerText("Up Next", style = LinerTheme.type.heading)
                LinerText(
                    "${player.queue.size} tracks in queue",
                    color = colors.textTertiary,
                    style = LinerTheme.type.caption,
                )
            }
            LinerIconButton(onClick = onClose, size = 32.dp) {
                LinerIcons.Close(tint = colors.textSecondary, size = 16.dp)
            }
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            itemsIndexed(player.queue, key = { idx, t -> "${t.id}_$idx" }) { idx, track ->
                TrackRow(
                    track = track,
                    isPlaying = idx == player.currentIndex,
                    isLiked = track.id in likedIds,
                    coverSigner = viewModel.container.coverSigner,
                    indexBadge = idx + 1,
                    onClick = { viewModel.container.playerEngine.jumpToQueueIndex(idx) },
                    onMoreClick = if (idx != player.currentIndex) {
                        { viewModel.container.playerEngine.removeFromQueue(idx) }
                    } else null,
                )
            }
        }
    }
}

@Composable
fun StatsForNerdsDialog(viewModel: LinerViewModel, onClose: () -> Unit) {
    val colors = LinerTheme.colors
    val s = viewModel.playerState.collectAsState().value.stats

    Column(
        modifier = Modifier
            .padding(20.dp)
            .widthIn(max = 380.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinerRadii.panel))
            .background(colors.bgPanel)
            .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.panel))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LinerText("Stats for Nerds", style = LinerTheme.type.heading, modifier = Modifier.weight(1f))
            LinerIconButton(onClick = onClose, size = 30.dp) {
                LinerIcons.Close(tint = colors.textSecondary, size = 16.dp)
            }
        }
        val rows = listOf(
            "Track ID" to s.trackId,
            "Video ID" to (s.resolvedVideoId ?: "—"),
            "Stream Source" to s.streamSource,
            "Codec / MIME" to "${s.codec.uppercase()} (${s.mimeType})",
            "Bitrate" to if (s.bitrateKbps > 0) "${s.bitrateKbps} kbps" else "Direct / Local",
            "Buffer Ahead" to "${s.bufferAheadMs / 1000.0} s",
            "Disk Cache" to if (s.isCached) "Hit (Local)" else "Streaming",
            "DSP Chain" to buildString {
                if (s.eqActive) append("10-Band EQ ")
                if (s.reverbActive) append("Reverb ")
                if (isEmpty()) append("Bit-exact bypass")
            },
            "Rate / Pitch" to "%.2fx / %+.1f st".format(s.playbackRate, s.pitchSemitones),
        )
        rows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LinerText(k, color = colors.textTertiary, style = LinerTheme.type.caption)
                LinerText(v, color = colors.textPrimary, style = LinerTheme.type.mono, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ReportLyricsDialog(
    onDismiss: () -> Unit,
    onSubmit: (String, String?) -> Unit,
) {
    val colors = LinerTheme.colors
    val reasons = listOf("out_of_sync" to "Out of sync", "wrong_words" to "Wrong words", "wrong_song" to "Wrong song")
    var selected by remember { mutableStateOf("out_of_sync") }
    var note by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .padding(20.dp)
            .widthIn(max = 380.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinerRadii.panel))
            .background(colors.bgPanel)
            .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.panel))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LinerText("Report Lyrics Issue", style = LinerTheme.type.heading)
        reasons.forEach { (code, label) ->
            val active = selected == code
            LinerButton(
                onClick = { selected = code },
                variant = if (active) LinerButtonVariant.PRIMARY else LinerButtonVariant.SECONDARY,
                modifier = Modifier.fillMaxWidth(),
            ) {
                LinerText(label, color = if (active) colors.btnPrimaryText else colors.textPrimary)
            }
        }
        LinerTextInput(value = note, onValueChange = { note = it }, placeholder = "Optional note...")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LinerButton(onClick = onDismiss, variant = LinerButtonVariant.SECONDARY, modifier = Modifier.weight(1f)) {
                LinerText("Cancel")
            }
            LinerButton(onClick = { onSubmit(selected, note.takeIf { it.isNotBlank() }) }, modifier = Modifier.weight(1f)) {
                LinerText("Submit", color = colors.btnPrimaryText)
            }
        }
    }
}
