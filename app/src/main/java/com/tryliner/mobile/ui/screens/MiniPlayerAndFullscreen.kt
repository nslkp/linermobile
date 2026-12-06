package com.tryliner.mobile.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tryliner.mobile.LinerAppController
import com.tryliner.mobile.core.model.MiniPlayerStyle
import com.tryliner.mobile.core.model.RepeatMode
import com.tryliner.mobile.core.player.AudioMath
import com.tryliner.mobile.core.player.EqPresetCategory
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.*
import com.tryliner.mobile.ui.shaders.KawarpBackground
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme

/**
 * Pixel-faithful mobile adaptation of `MiniPlayer.tsx` (`66dp` height, rounded-16dp or pill style,
 * 50dp crossfading cover, track title/artist/explicit badge, heart like, morphing Play/Pause + skip,
 * slim top progress bar).
 */
@Composable
fun MiniPlayerBar(
    controller: LinerAppController,
    onOpenFullscreen: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val player by controller.playerEngine.state.collectAsState()
    val settings by controller.container.settingsStore.state.collectAsState()
    val likedIds by controller.likedTrackIds.collectAsState()

    val track = player.currentTrack ?: return
    val isLiked = track.id in likedIds
    val progress = if (player.durationMs > 0L) (player.positionMs.toFloat() / player.durationMs).coerceIn(0f, 1f) else 0f
    val shape = if (settings.miniPlayerStyle == MiniPlayerStyle.ROUNDED) CircleShape else RoundedCornerShape(LinerRadii.Xl3)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(66.dp)
            .clip(shape)
            .background(colors.surfaceGlass)
            .border(0.75.dp, colors.borderTertiary.copy(alpha = 0.7f), shape)
            .clickable(onClick = onOpenFullscreen),
    ) {
        // Slim top progress indicator
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .align(Alignment.TopCenter),
        ) {
            drawRect(colors.fillStrong)
            drawRect(colors.accentBrand, size = Size(size.width * progress, size.height))
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CoverImage(
                url = track.coverUrl,
                cornerRadius = if (settings.miniPlayerStyle == MiniPlayerStyle.ROUNDED) 25.dp else LinerRadii.Control,
                coverSigner = controller.container.coverSigner,
                modifier = Modifier.size(48.dp),
            )

            Column(modifier = Modifier.weight(1f)) {
                MarqueeText(
                    text = track.title,
                    style = typo.title.copy(color = colors.textPrimary, fontWeight = FontWeight.Medium),
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (track.explicit == true) {
                        ExplicitBadge(background = colors.fillStrong, contentColor = colors.textSecondary)
                    }
                    BasicText(
                        text = track.artistLine,
                        style = typo.caption.copy(color = colors.textTertiary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!track.isLocal) {
                LinerIconButton(
                    icon = if (isLiked) LinerIcon.HEART_FILLED else LinerIcon.HEART_OUTLINE,
                    tint = if (isLiked) colors.accentBrandText else colors.textSecondary,
                    onClick = { controller.toggleLike(track) },
                    size = 32.dp,
                    iconSize = 18.dp,
                )
            }

            LinerIconButton(
                icon = LinerIcon.QUEUE,
                tint = colors.textSecondary,
                onClick = onOpenQueue,
                size = 32.dp,
                iconSize = 17.dp,
            )

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.btnPrimaryBg)
                    .clickable { controller.playerEngine.togglePlayPause() },
                contentAlignment = Alignment.Center,
            ) {
                PlayPauseMorphIcon(
                    isPlaying = player.isPlaying,
                    tint = colors.btnPrimaryText,
                    size = 16.dp,
                )
            }

            LinerIconButton(
                icon = LinerIcon.SKIP_NEXT,
                tint = colors.textPrimary,
                onClick = { controller.playerEngine.skipNext() },
                size = 32.dp,
                iconSize = 18.dp,
            )
        }
    }
}

/**
 * 1:1 port of `FullscreenPlayer.tsx`:
 * - Always dark theme with live Kawarp AGSL shader background
 * - Top Notch glass pill with Lyrics provider switcher, offset stepper, and Report Lyrics
 * - Landscape / Tablet: 2-column split (Cover + Controls left, Word-Level Canvas Lyrics right)
 * - Portrait: Swipe/toggle between Cover Art + Controls and Word-Level Canvas Lyrics
 * - Embedded sheets for Queue, 10-band Equalizer, Speed/Pitch/Reverb, and Stats for Nerds
 */
@Composable
fun FullscreenPlayerScreen(
    controller: LinerAppController,
    onClose: () -> Unit,
) {
    val typo = LinerTheme.typography
    val player by controller.playerEngine.state.collectAsState()
    val lyrics by controller.container.lyricsRepository.state.collectAsState()
    val settings by controller.container.settingsStore.state.collectAsState()
    val likedIds by controller.likedTrackIds.collectAsState()
    val config = LocalConfiguration.current
    val isLandscape = config.screenWidthDp >= 700

    val track = player.currentTrack
    if (track == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    var showLyricsPortrait by remember { mutableStateOf(false) }
    var eqOpen by remember { mutableStateOf(false) }
    var speedOpen by remember { mutableStateOf(false) }
    var queueOpen by remember { mutableStateOf(false) }
    var statsOpen by remember { mutableStateOf(false) }
    var reportOpen by remember { mutableStateOf(false) }

    val isLiked = track.id in likedIds
    val eqActive = AudioMath.isEqActive(player.isEqEnabled, player.eqGains)
    val speedActive = player.playbackRate != 1.0f || player.pitchSemitones != 0f || player.isReverbEnabled

    var seekOverride by remember { mutableStateOf<Float?>(null) }
    val durationMs = player.durationMs.coerceAtLeast(track.durationMs ?: 0L).coerceAtLeast(1L)
    val currentFraction = seekOverride ?: (player.positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    val displayedPosMs = seekOverride?.let { (it * durationMs).toLong() } ?: player.positionMs

    val coverScale by animateFloatAsState(
        targetValue = if (player.isPlaying) 1.0f else 0.92f,
        animationSpec = spring(stiffness = 280f, dampingRatio = 0.72f),
        label = "coverScale",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Live AGSL Kawarp Domain Warp Background
        KawarpBackground(
            coverUrl = track.coverUrl,
            coverSigner = controller.container.coverSigner,
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Top Notch Bar (Close button + Lyrics Provider/Offset/Status Notch)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LinerIconButton(
                    icon = LinerIcon.DOWN,
                    onClick = onClose,
                    tint = Color.White,
                    containerColor = Color.Black.copy(alpha = 0.35f),
                    size = 34.dp,
                    iconSize = 18.dp,
                )

                // Center Glass Notch matching `FullscreenTopNotch.tsx`
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.42f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val statusLabel = when {
                        lyrics.loading -> "Loading lyrics..."
                        lyrics.instrumental -> "Instrumental"
                        lyrics.hasLyrics -> lyrics.selectedProvider?.uppercase() ?: "SYNCED LYRICS"
                        else -> "No lyrics"
                    }
                    BasicText(
                        text = statusLabel,
                        style = typo.caption.copy(color = Color.White.copy(alpha = 0.88f), fontWeight = FontWeight.Medium),
                    )
                    if (lyrics.availableProviders.size > 1) {
                        BasicText(
                            text = "Switch",
                            style = typo.caption.copy(color = Color(0xFFDCF4CA), fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.clickable {
                                val list = lyrics.availableProviders
                                val idx = list.indexOf(lyrics.selectedProvider)
                                val next = list[(idx + 1) % list.size]
                                controller.container.lyricsRepository.selectProvider(next, track.durationMs)
                            },
                        )
                    }
                    if (lyrics.hasLyrics) {
                        BasicText(
                            text = "-0.1s",
                            style = typo.mono.copy(color = Color.White.copy(alpha = 0.72f)),
                            modifier = Modifier.clickable { controller.container.lyricsRepository.adjustOffsetMs(-100L) },
                        )
                        if (lyrics.offsetMs != 0L) {
                            BasicText(
                                text = "${if (lyrics.offsetMs > 0) "+" else ""}${lyrics.offsetMs}ms",
                                style = typo.mono.copy(color = Color(0xFFDCF4CA)),
                                modifier = Modifier.clickable { controller.container.lyricsRepository.resetOffset() },
                            )
                        }
                        BasicText(
                            text = "+0.1s",
                            style = typo.mono.copy(color = Color.White.copy(alpha = 0.72f)),
                            modifier = Modifier.clickable { controller.container.lyricsRepository.adjustOffsetMs(100L) },
                        )
                    }
                }

                LinerIconButton(
                    icon = LinerIcon.ACTIVITY,
                    onClick = { statsOpen = true },
                    tint = Color.White.copy(alpha = 0.8f),
                    containerColor = Color.Black.copy(alpha = 0.35f),
                    size = 34.dp,
                    iconSize = 17.dp,
                )
            }

            // Main Body: Landscape 2-column (Cover left, Lyrics right) vs Portrait (toggle Cover / Lyrics)
            if (isLandscape) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(0.95f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        CoverImage(
                            url = track.coverUrl,
                            cornerRadius = LinerRadii.Xl3,
                            coverSigner = controller.container.coverSigner,
                            modifier = Modifier
                                .sizeIn(maxWidth = 280.dp, maxHeight = 280.dp)
                                .aspectRatio(1f)
                                .scale(coverScale),
                        )
                        Spacer(Modifier.height(16.dp))
                        FullscreenControlsBlock(
                            controller = controller,
                            trackTitle = track.title,
                            trackArtist = track.artistLine,
                            isExplicit = track.explicit == true,
                            isLocal = track.isLocal,
                            isLiked = isLiked,
                            isPlaying = player.isPlaying,
                            shuffle = player.shuffle,
                            repeatMode = player.repeatMode,
                            progress = currentFraction,
                            positionMs = displayedPosMs,
                            durationMs = durationMs,
                            eqActive = eqActive,
                            speedActive = speedActive,
                            showLyricsToggle = false,
                            lyricsShown = true,
                            onSeekChange = { seekOverride = it },
                            onSeekFinished = {
                                seekOverride?.let { controller.playerEngine.seekTo((it * durationMs).toLong()) }
                                seekOverride = null
                            },
                            onLike = { controller.toggleLike(track) },
                            onToggleLyrics = {},
                            onOpenEq = { eqOpen = true },
                            onOpenSpeed = { speedOpen = true },
                            onOpenQueue = { queueOpen = true },
                            onReportLyrics = { reportOpen = true },
                        )
                    }

                    Box(modifier = Modifier.weight(1.1f).fillMaxHeight()) {
                        if (lyrics.hasLyrics) {
                            CanvasLyricsView(
                                parsed = lyrics.effectiveParsed,
                                positionMs = player.positionMs,
                                onSeekTo = { controller.playerEngine.seekTo(it) },
                                fontScale = settings.lyricsFontScale,
                                isPlaying = player.isPlaying,
                                playbackRate = player.playbackRate,
                            )
                        } else {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                BasicText(
                                    text = if (lyrics.loading) "Fetching synced lyrics..." else if (lyrics.instrumental) "♪ Instrumental ♪" else "Lyrics unavailable for this track",
                                    style = typo.title.copy(color = Color.White.copy(alpha = 0.55f)),
                                )
                            }
                        }
                    }
                }
            } else {
                // Portrait layout
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(targetState = showLyricsPortrait, label = "portraitCoverOrLyrics") { lyricsMode ->
                        if (lyricsMode) {
                            if (lyrics.hasLyrics) {
                                CanvasLyricsView(
                                    parsed = lyrics.effectiveParsed,
                                    positionMs = player.positionMs,
                                    onSeekTo = { controller.playerEngine.seekTo(it) },
                                    fontScale = settings.lyricsFontScale,
                                    isPlaying = player.isPlaying,
                                    playbackRate = player.playbackRate,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    BasicText(
                                        text = if (lyrics.loading) "Fetching synced lyrics..." else if (lyrics.instrumental) "♪ Instrumental ♪" else "No lyrics found",
                                        style = typo.title.copy(color = Color.White.copy(alpha = 0.6f)),
                                    )
                                }
                            }
                        } else {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CoverImage(
                                    url = track.coverUrl,
                                    cornerRadius = LinerRadii.Panel,
                                    coverSigner = controller.container.coverSigner,
                                    modifier = Modifier
                                        .fillMaxWidth(0.88f)
                                        .aspectRatio(1f)
                                        .scale(coverScale),
                                )
                            }
                        }
                    }
                }

                Box(modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
                    FullscreenControlsBlock(
                        controller = controller,
                        trackTitle = track.title,
                        trackArtist = track.artistLine,
                        isExplicit = track.explicit == true,
                        isLocal = track.isLocal,
                        isLiked = isLiked,
                        isPlaying = player.isPlaying,
                        shuffle = player.shuffle,
                        repeatMode = player.repeatMode,
                        progress = currentFraction,
                        positionMs = displayedPosMs,
                        durationMs = durationMs,
                        eqActive = eqActive,
                        speedActive = speedActive,
                        showLyricsToggle = true,
                        lyricsShown = showLyricsPortrait,
                        onSeekChange = { seekOverride = it },
                        onSeekFinished = {
                            seekOverride?.let { controller.playerEngine.seekTo((it * durationMs).toLong()) }
                            seekOverride = null
                        },
                        onLike = { controller.toggleLike(track) },
                        onToggleLyrics = { showLyricsPortrait = !showLyricsPortrait },
                        onOpenEq = { eqOpen = true },
                        onOpenSpeed = { speedOpen = true },
                        onOpenQueue = { queueOpen = true },
                        onReportLyrics = { reportOpen = true },
                    )
                }
            }
        }
    }

    if (eqOpen) {
        EqualizerDialog(controller = controller, onDismiss = { eqOpen = false })
    }
    if (speedOpen) {
        SpeedPitchReverbDialog(controller = controller, onDismiss = { speedOpen = false })
    }
    if (queueOpen) {
        QueueDialog(controller = controller, onDismiss = { queueOpen = false })
    }
    if (statsOpen) {
        StatsForNerdsDialog(stats = player.stats, onDismiss = { statsOpen = false })
    }
    if (reportOpen) {
        ReportLyricsDialog(
            onDismiss = { reportOpen = false },
            onSubmit = { reason, note ->
                reportOpen = false
                controller.reportLyrics(track, reason, note)
            },
        )
    }
}

@Composable
private fun FullscreenControlsBlock(
    controller: LinerAppController,
    trackTitle: String,
    trackArtist: String,
    isExplicit: Boolean,
    isLocal: Boolean,
    isLiked: Boolean,
    isPlaying: Boolean,
    shuffle: Boolean,
    repeatMode: RepeatMode,
    progress: Float,
    positionMs: Long,
    durationMs: Long,
    eqActive: Boolean,
    speedActive: Boolean,
    showLyricsToggle: Boolean,
    lyricsShown: Boolean,
    onSeekChange: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    onLike: () -> Unit,
    onToggleLyrics: () -> Unit,
    onOpenEq: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenQueue: () -> Unit,
    onReportLyrics: () -> Unit,
) {
    val typo = LinerTheme.typography
    Column(modifier = Modifier.fillMaxWidth()) {
        // Track Title + Artist + Heart
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                MarqueeText(
                    text = trackTitle,
                    style = typo.heading.copy(color = Color.White, fontSize = 20.sp),
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isExplicit) ExplicitBadge(Color.White.copy(alpha = 0.22f), Color.White)
                    BasicText(
                        text = trackArtist,
                        style = typo.label.copy(color = Color.White.copy(alpha = 0.70f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!isLocal) {
                LinerIconButton(
                    icon = if (isLiked) LinerIcon.HEART_FILLED else LinerIcon.HEART_OUTLINE,
                    tint = if (isLiked) Color(0xFFDCF4CA) else Color.White.copy(alpha = 0.72f),
                    onClick = onLike,
                    size = 40.dp,
                    iconSize = 22.dp,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Spring-expanding Timeline Slider
        LinerSlider(
            value = progress,
            onValueChange = onSeekChange,
            onValueChangeFinished = onSeekFinished,
            activeColor = Color.White,
            trackColor = Color.White.copy(alpha = 0.22f),
            activeTrackColor = Color.White.copy(alpha = 0.38f),
            baseHeight = 4.dp,
            expandedHeight = 8.dp,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(formatDurationMs(positionMs), style = typo.mono.copy(color = Color.White.copy(alpha = 0.65f)))
            BasicText(formatDurationMs(durationMs), style = typo.mono.copy(color = Color.White.copy(alpha = 0.65f)))
        }

        Spacer(Modifier.height(12.dp))

        // Main Transport Row (Shuffle, Prev, Play/Pause, Next, Repeat)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LinerIconButton(
                icon = LinerIcon.SHUFFLE,
                tint = if (shuffle) Color(0xFFDCF4CA) else Color.White.copy(alpha = 0.65f),
                activeDot = shuffle,
                onClick = { controller.playerEngine.setShuffle(!shuffle) },
                size = 42.dp,
                iconSize = 20.dp,
            )
            LinerIconButton(
                icon = LinerIcon.SKIP_PREV,
                tint = Color.White,
                onClick = { controller.playerEngine.skipPrevious() },
                size = 46.dp,
                iconSize = 26.dp,
            )
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable { controller.playerEngine.togglePlayPause() },
                contentAlignment = Alignment.Center,
            ) {
                PlayPauseMorphIcon(isPlaying = isPlaying, tint = Color.Black, size = 26.dp)
            }
            LinerIconButton(
                icon = LinerIcon.SKIP_NEXT,
                tint = Color.White,
                onClick = { controller.playerEngine.skipNext() },
                size = 46.dp,
                iconSize = 26.dp,
            )
            LinerIconButton(
                icon = if (repeatMode == RepeatMode.ONE) LinerIcon.REPEAT_ONE else LinerIcon.REPEAT,
                tint = if (repeatMode != RepeatMode.OFF) Color(0xFFDCF4CA) else Color.White.copy(alpha = 0.65f),
                activeDot = repeatMode != RepeatMode.OFF,
                onClick = { controller.playerEngine.cycleRepeatMode() },
                size = 42.dp,
                iconSize = 20.dp,
            )
        }

        Spacer(Modifier.height(14.dp))

        // Bottom Tool Bar (Lyrics, Equalizer, Speed/Pitch/Reverb, Queue, Report)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showLyricsToggle) {
                LinerIconButton(
                    icon = LinerIcon.LYRICS,
                    tint = if (lyricsShown) Color(0xFFDCF4CA) else Color.White.copy(alpha = 0.72f),
                    containerColor = if (lyricsShown) Color.White.copy(alpha = 0.14f) else Color.Transparent,
                    onClick = onToggleLyrics,
                )
            }
            LinerIconButton(
                icon = LinerIcon.EQUALIZER,
                tint = if (eqActive) Color(0xFFDCF4CA) else Color.White.copy(alpha = 0.72f),
                containerColor = if (eqActive) Color.White.copy(alpha = 0.14f) else Color.Transparent,
                activeDot = eqActive,
                onClick = onOpenEq,
            )
            LinerIconButton(
                icon = LinerIcon.SPEED,
                tint = if (speedActive) Color(0xFFDCF4CA) else Color.White.copy(alpha = 0.72f),
                containerColor = if (speedActive) Color.White.copy(alpha = 0.14f) else Color.Transparent,
                activeDot = speedActive,
                onClick = onOpenSpeed,
            )
            LinerIconButton(
                icon = LinerIcon.QUEUE,
                tint = Color.White.copy(alpha = 0.72f),
                onClick = onOpenQueue,
            )
            BasicText(
                text = "Report",
                style = typo.caption.copy(color = Color.White.copy(alpha = 0.55f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(LinerRadii.Control))
                    .clickable(onClick = onReportLyrics)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * 1:1 port of `EqualizerPicker.tsx` — interactive 10-band Canvas graphic EQ (`32Hz..16kHz`, `-12..+12 dB`)
 * with all 24 built-in presets (Enhance / Genre / Accent) + custom presets + per-track save toggle.
 */
@Composable
fun EqualizerDialog(
    controller: LinerAppController,
    onDismiss: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val player by controller.playerEngine.state.collectAsState()
    val settings by controller.container.settingsStore.state.collectAsState()
    var selectedCat by remember { mutableStateOf(EqPresetCategory.ENHANCE) }
    var customName by remember { mutableStateOf("") }

    val presets = remember(selectedCat) { AudioMath.EQ_PRESETS.filter { it.category == selectedCat } }

    LinerDialog(onDismiss = onDismiss, title = "10-Band Equalizer") {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText("Enable Equalizer", style = typo.label.copy(color = colors.textPrimary))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        "Reset",
                        style = typo.caption.copy(color = colors.accentBrandText),
                        modifier = Modifier.clickable { controller.playerEngine.setEqualizer(player.isEqEnabled, AudioMath.FLAT_EQ) },
                    )
                    LinerToggleSwitch(
                        checked = player.isEqEnabled,
                        onCheckedChange = { controller.playerEngine.setEqualizer(it, player.eqGains) },
                    )
                }
            }

            // 10 interactive vertical band sliders
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(152.dp)
                    .clip(RoundedCornerShape(LinerRadii.Item))
                    .background(colors.bgElevated)
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                val latestEqGains by rememberUpdatedState(player.eqGains)
                AudioMath.EQ_BANDS_HZ.forEachIndexed { idx, hz ->
                    val gain = player.eqGains.getOrElse(idx) { 0f }
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        BasicText(
                            text = if (gain > 0f) "+${gain.toInt()}" else "${gain.toInt()}",
                            style = typo.mono.copy(color = colors.textTertiary, fontSize = 9.sp),
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .pointerInput(idx) {
                                    detectTapGestures { offset ->
                                        val norm = 1f - (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                        val db = AudioMath.clampEqGain(AudioMath.EQ_MIN_DB + norm * (AudioMath.EQ_MAX_DB - AudioMath.EQ_MIN_DB))
                                        val next = latestEqGains.toMutableList()
                                        next[idx] = db
                                        controller.playerEngine.setEqualizer(true, next)
                                    }
                                }
                                .pointerInput(idx) {
                                    detectVerticalDragGestures { change, _ ->
                                        change.consume()
                                        val norm = 1f - (change.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                                        val db = AudioMath.clampEqGain(AudioMath.EQ_MIN_DB + norm * (AudioMath.EQ_MAX_DB - AudioMath.EQ_MIN_DB))
                                        val next = latestEqGains.toMutableList()
                                        next[idx] = db
                                        controller.playerEngine.setEqualizer(true, next)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(modifier = Modifier.fillMaxHeight().width(14.dp)) {
                                val midY = size.height * 0.5f
                                val norm = (gain - AudioMath.EQ_MIN_DB) / (AudioMath.EQ_MAX_DB - AudioMath.EQ_MIN_DB)
                                val knobY = size.height * (1f - norm)
                                drawRoundRect(
                                    color = colors.fillStrong,
                                    topLeft = Offset(size.width * 0.38f, 0f),
                                    size = Size(size.width * 0.24f, size.height),
                                    cornerRadius = CornerRadius(4f, 4f),
                                )
                                val top = minOf(midY, knobY)
                                val bot = maxOf(midY, knobY)
                                drawRoundRect(
                                    color = if (player.isEqEnabled) colors.accentBrand else colors.textTertiary,
                                    topLeft = Offset(size.width * 0.34f, top),
                                    size = Size(size.width * 0.32f, (bot - top).coerceAtLeast(2f)),
                                    cornerRadius = CornerRadius(4f, 4f),
                                )
                                drawCircle(
                                    color = if (player.isEqEnabled) colors.accentBrand else colors.textSecondary,
                                    radius = 5.5.dp.toPx(),
                                    center = Offset(size.width * 0.5f, knobY),
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        BasicText(
                            text = AudioMath.formatEqFrequency(hz),
                            style = typo.mono.copy(color = colors.textTertiary, fontSize = 9.sp),
                        )
                    }
                }
            }

            // Preset Category Tabs
            LinerPillTabs(
                items = EqPresetCategory.entries,
                selected = selectedCat,
                labelOf = { it.label },
                onSelect = { selectedCat = it },
            )

            // Preset Pills
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                presets.forEach { preset ->
                    val isCurrent = player.eqGains == preset.gains
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(LinerRadii.Control))
                            .background(if (isCurrent) colors.btnPrimaryBg else colors.fill)
                            .clickable { controller.playerEngine.setEqualizer(true, preset.gains) }
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                    ) {
                        BasicText(
                            text = preset.label,
                            style = typo.caption.copy(
                                color = if (isCurrent) colors.btnPrimaryText else colors.textPrimary,
                                fontWeight = FontWeight.Medium,
                            ),
                        )
                    }
                }
            }

            // Save custom preset
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                LinerTextInput(
                    value = customName,
                    onValueChange = { customName = it },
                    placeholder = "Save custom preset...",
                    modifier = Modifier.weight(1f),
                )
                LinerButton(
                    onClick = {
                        controller.playerEngine.saveCustomEqPreset(customName)
                        customName = ""
                    },
                    enabled = customName.isNotBlank(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    BasicText("Save", style = typo.body.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
                }
            }

            if (settings.eqCustomPresets.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    settings.eqCustomPresets.forEach { cp ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(LinerRadii.Control))
                                .background(colors.fill)
                                .clickable { controller.playerEngine.setEqualizer(true, cp.gains) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BasicText(cp.name, style = typo.caption.copy(color = colors.textPrimary))
                            LinerVectorIcon(
                                LinerIcon.CLOSE,
                                colors.textTertiary,
                                12.dp,
                                modifier = Modifier.clickable { controller.playerEngine.deleteCustomEqPreset(cp.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 1:1 port of `SpeedPitchPicker.tsx` — playback rate (`0.5x..2.0x`), pitch semitones (`-12..+12`),
 * Nightcore / Slowed+Reverb presets, Link Pitch toggle, and algorithmic Schroeder Reverb slider.
 */
@Composable
fun SpeedPitchReverbDialog(
    controller: LinerAppController,
    onDismiss: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val player by controller.playerEngine.state.collectAsState()
    val settings by controller.container.settingsStore.state.collectAsState()
    val hasTrackOverride = player.currentTrack?.id?.let { it in settings.trackAudioOverrides } == true

    LinerDialog(onDismiss = onDismiss, title = "Speed, Pitch & Reverb") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Quick Presets (Normal, Slowed + Reverb, Nightcore, Daycore)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    "Normal" to { controller.playerEngine.resetSpeedAndPitch() },
                    "Slowed + Reverb" to {
                        controller.playerEngine.setPlaybackRate(0.85f)
                        controller.playerEngine.setPitchSemitones(-2f)
                        controller.playerEngine.setReverb(true, 0.45f)
                    },
                    "Nightcore" to {
                        controller.playerEngine.setPlaybackRate(1.22f)
                        controller.playerEngine.setPitchSemitones(3f)
                        controller.playerEngine.setReverb(false)
                    },
                    "Daycore" to {
                        controller.playerEngine.setPlaybackRate(0.88f)
                        controller.playerEngine.setPitchSemitones(-3f)
                        controller.playerEngine.setReverb(false)
                    },
                ).forEach { (label, apply) ->
                    LinerButton(
                        onClick = apply,
                        variant = LinerButtonVariant.SECONDARY,
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 7.dp),
                    ) {
                        BasicText(label, style = typo.caption.copy(color = colors.textPrimary, fontWeight = FontWeight.Medium))
                    }
                }
            }

            // Speed Slider
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                BasicText("Speed", style = typo.label.copy(color = colors.textPrimary))
                BasicText("%.2fx".format(player.playbackRate), style = typo.mono.copy(color = colors.accentBrandText))
            }
            LinerSlider(
                value = (player.playbackRate - 0.5f) / 1.5f,
                onValueChange = { controller.playerEngine.setPlaybackRate(0.5f + it * 1.5f) },
                modifier = Modifier.fillMaxWidth(),
            )

            // Pitch Slider
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                BasicText("Pitch", style = typo.label.copy(color = colors.textPrimary))
                BasicText("%+.1f st".format(player.pitchSemitones), style = typo.mono.copy(color = colors.accentBrandText))
            }
            LinerSlider(
                value = (player.pitchSemitones + 12f) / 24f,
                onValueChange = { controller.playerEngine.setPitchSemitones(-12f + it * 24f) },
                modifier = Modifier.fillMaxWidth(),
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                BasicText("Link pitch to speed (tape mode)", style = typo.body.copy(color = colors.textSecondary))
                LinerToggleSwitch(player.isPitchLinked, { controller.playerEngine.setPitchLinked(it) })
            }

            // Reverb Toggle & Wet Level
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                BasicText("Reverb (${(player.reverbLevel * 100).toInt()}%)", style = typo.label.copy(color = colors.textPrimary))
                LinerToggleSwitch(player.isReverbEnabled, { controller.playerEngine.setReverb(it, player.reverbLevel) })
            }
            if (player.isReverbEnabled) {
                LinerSlider(
                    value = player.reverbLevel,
                    onValueChange = { controller.playerEngine.setReverb(true, it) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Per-track audio override toggle
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                BasicText("Remember for this track", style = typo.body.copy(color = colors.textSecondary))
                LinerToggleSwitch(hasTrackOverride, { controller.playerEngine.toggleTrackAudioOverride(it) })
            }
        }
    }
}

@Composable
fun QueueDialog(
    controller: LinerAppController,
    onDismiss: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val player by controller.playerEngine.state.collectAsState()

    LinerDialog(onDismiss = onDismiss, title = "Up Next (${player.queue.size})") {
        LazyColumn(
            modifier = Modifier.heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(player.queue, key = { idx, t -> "${t.id}:$idx" }) { idx, track ->
                val isCurrent = idx == player.currentIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LinerRadii.Control))
                        .background(if (isCurrent) colors.fillStrong else Color.Transparent)
                        .clickable { controller.playerEngine.jumpToQueueIndex(idx) }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CoverImage(track.coverUrl, coverSigner = controller.container.coverSigner, modifier = Modifier.size(40.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        BasicText(
                            track.title,
                            style = typo.label.copy(color = if (isCurrent) colors.accentBrandText else colors.textPrimary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        BasicText(track.artistLine, style = typo.caption.copy(color = colors.textTertiary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (!isCurrent) {
                        LinerIconButton(LinerIcon.CLOSE, onClick = { controller.playerEngine.removeFromQueue(idx) }, size = 28.dp, iconSize = 14.dp)
                    }
                }
            }
        }
    }
}

@Composable
fun StatsForNerdsDialog(
    stats: com.tryliner.mobile.core.model.StatsForNerdsSnapshot,
    onDismiss: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    LinerDialog(onDismiss = onDismiss, title = "Stats for Nerds") {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            listOf(
                "Track ID" to stats.trackId,
                "Resolved Video" to (stats.resolvedVideoId ?: "—"),
                "Stream Source" to stats.streamSource,
                "Codec / MIME" to "${stats.codec} (${stats.mimeType})",
                "Bitrate" to if (stats.bitrateKbps > 0) "${stats.bitrateKbps} kbps" else "Variable",
                "Buffer Ahead" to "${stats.bufferAheadMs / 1000.0} s",
                "Disk Cached" to if (stats.isCached) "Yes" else "Streaming",
                "Stand-in Match" to if (stats.isStandIn) "Yes" else "No",
                "DSP Chain" to "EQ=${if (stats.eqActive) "ON" else "OFF"}, Reverb=${if (stats.reverbActive) "ON" else "OFF"}",
                "Rate / Pitch" to "%.2fx / %+.1f st".format(stats.playbackRate, stats.pitchSemitones),
            ).forEach { (k, v) ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    BasicText(k, style = typo.caption.copy(color = colors.textTertiary))
                    BasicText(v, style = typo.mono.copy(color = colors.textPrimary))
                }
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
    val typo = LinerTheme.typography
    var reason by remember { mutableStateOf("out_of_sync") }
    var note by remember { mutableStateOf("") }

    LinerDialog(onDismiss = onDismiss, title = "Report Lyrics Issue") {
        LinerPillTabs(
            items = listOf("out_of_sync", "wrong_words", "wrong_song"),
            selected = reason,
            labelOf = {
                when (it) {
                    "out_of_sync" -> "Out of Sync"
                    "wrong_words" -> "Wrong Words"
                    else -> "Wrong Song"
                }
            },
            onSelect = { reason = it },
        )
        Spacer(Modifier.height(12.dp))
        LinerTextInput(note, { note = it }, "Optional details...")
        Spacer(Modifier.height(14.dp))
        LinerButton(
            onClick = { onSubmit(reason, note.takeIf { it.isNotBlank() }) },
            modifier = Modifier.fillMaxWidth().height(42.dp),
        ) {
            BasicText("Submit Report", style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
        }
    }
}
