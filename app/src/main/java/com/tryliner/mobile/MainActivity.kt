package com.tryliner.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.tryliner.mobile.core.model.Track
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerBrandLogo
import com.tryliner.mobile.ui.icons.LinerIcon
import com.tryliner.mobile.ui.icons.LinerVectorIcon
import com.tryliner.mobile.ui.screens.*
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var controller: LinerAppController

    private val localAudioPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            controller.importLocalFiles(uris)
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )

        val app = application as LinerApplication
        controller = app.container.appController
        controller.playerEngine.ensureServiceStarted()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        intent?.data?.let { controller.handleDeepLink(it) }

        setContent {
            val settings by controller.container.settingsStore.state.collectAsState()
            LinerTheme(
                themeMode = settings.themeMode,
                accentColor = settings.accentColor,
            ) {
                val colors = LinerTheme.colors
                LaunchedEffect(colors.isDark) {
                    val style = if (colors.isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                }

                LinerAppRoot(
                    controller = controller,
                    onPickLocalFiles = { localAudioPicker.launch(arrayOf("audio/*")) },
                    onOpenExternalUrl = { url -> openExternalUrl(url) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.let { controller.handleDeepLink(it) }
    }

    private fun openExternalUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            controller.showToast("Could not open browser", isError = true)
        }
    }
}

@Composable
private fun LinerAppRoot(
    controller: LinerAppController,
    onPickLocalFiles: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    val session by controller.session.collectAsState()
    val guestMode by controller.guestMode.collectAsState()
    val toast by controller.toast.collectAsState()

    Box(modifier = Modifier.fillMaxSize().background(LinerTheme.colors.bgPrimary)) {
        if (session == null && !guestMode) {
            LoginScreen(
                controller = controller,
                onOpenUrl = onOpenExternalUrl,
            )
        } else {
            LinerMainShell(
                controller = controller,
                onPickLocalFiles = onPickLocalFiles,
                onOpenExternalUrl = onOpenExternalUrl,
            )
        }

        LinerToastHost(
            toast = toast,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp, start = 20.dp, end = 20.dp),
        )
    }
}

@Composable
private fun LinerMainShell(
    controller: LinerAppController,
    onPickLocalFiles: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    val colors = LinerTheme.colors
    val route by controller.currentRoute.collectAsState()
    val canGoBack by controller.canGoBack.collectAsState()
    val player by controller.playerEngine.state.collectAsState()
    val fullscreenOpen by controller.fullscreenPlayerOpen.collectAsState()
    val search by controller.search.collectAsState()
    val queueOpen by controller.queueSheetOpen.collectAsState()
    val notificationsOpen by controller.notificationsOpen.collectAsState()
    val activeTrackMenu by controller.activeTrackMenu.collectAsState()
    val addToPlaylistTrack by controller.addToPlaylistTrack.collectAsState()
    val social by controller.social.collectAsState()
    val session by controller.session.collectAsState()

    val config = LocalConfiguration.current
    val isLandscape = config.screenWidthDp >= 700
    val hasActiveTrack = player.currentTrack != null

    val hasAnyOverlay = fullscreenOpen || search.open || queueOpen || notificationsOpen ||
        activeTrackMenu != null || addToPlaylistTrack != null || canGoBack

    BackHandler(enabled = hasAnyOverlay) {
        controller.navigateBack()
    }

    val contentBottomInset = when {
        isLandscape && hasActiveTrack -> 94.dp
        isLandscape -> 20.dp
        hasActiveTrack -> 146.dp
        else -> 76.dp
    }

    Box(modifier = Modifier.fillMaxSize().background(colors.bgPrimary)) {
        if (isLandscape) {
            // Desktop-faithful Sidebar Rail + Content Pane
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                LandscapeNavRail(
                    currentRoute = route,
                    unreadCount = social.unreadNotifications,
                    avatarUrl = session?.user?.avatarUrl,
                    onSelectTab = { controller.selectRootTab(it) },
                    onOpenSearch = { controller.openSearch() },
                    onOpenNotifications = { controller.setNotificationsOpen(true) },
                    onOpenProfile = {
                        val u = session?.user
                        if (u != null) controller.navigate(AppRoute.Profile(u.username ?: u.id))
                        else controller.navigate(AppRoute.Settings)
                    },
                )

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    RouteContentHost(
                        route = route,
                        controller = controller,
                        bottomInsetDp = contentBottomInset,
                        onPickLocalFiles = onPickLocalFiles,
                        onOpenExternalUrl = onOpenExternalUrl,
                    )

                    if (hasActiveTrack) {
                        MiniPlayerBar(
                            controller = controller,
                            onOpenFullscreen = { controller.openFullscreenPlayer() },
                            onOpenQueue = { controller.toggleQueueSheet() },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .widthIn(max = 760.dp),
                        )
                    }
                }
            }
        } else {
            // Portrait Mobile Shell
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
            ) {
                PortraitTopBar(
                    unreadCount = social.unreadNotifications,
                    avatarUrl = session?.user?.avatarUrl,
                    onOpenSearch = { controller.openSearch() },
                    onOpenNotifications = { controller.setNotificationsOpen(true) },
                    onOpenProfile = {
                        val u = session?.user
                        if (u != null) controller.navigate(AppRoute.Profile(u.username ?: u.id))
                        else controller.navigate(AppRoute.Settings)
                    },
                )

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    RouteContentHost(
                        route = route,
                        controller = controller,
                        bottomInsetDp = contentBottomInset,
                        onPickLocalFiles = onPickLocalFiles,
                        onOpenExternalUrl = onOpenExternalUrl,
                    )

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .navigationBarsPadding(),
                    ) {
                        if (hasActiveTrack) {
                            MiniPlayerBar(
                                controller = controller,
                                onOpenFullscreen = { controller.openFullscreenPlayer() },
                                onOpenQueue = { controller.toggleQueueSheet() },
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                        PortraitBottomNavBar(
                            currentRoute = route,
                            onSelectTab = { controller.selectRootTab(it) },
                            onOpenSearch = { controller.openSearch() },
                        )
                    }
                }
            }
        }

        // ---- Spring-Animated Search Island Overlay ----
        SearchOverlay(controller = controller)

        // ---- Fullscreen Player Overlay with Live Kawarp AGSL & Canvas Lyrics ----
        AnimatedVisibility(
            visible = fullscreenOpen && hasActiveTrack,
            enter = slideInVertically(spring(stiffness = 380f, dampingRatio = 0.88f)) { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            FullscreenPlayerScreen(
                controller = controller,
                onClose = { controller.closeFullscreenPlayer() },
            )
        }

        // ---- Modals & Action Sheets ----
        if (queueOpen) {
            QueueDialog(controller = controller, onDismiss = { controller.setQueueSheetOpen(false) })
        }

        activeTrackMenu?.let { track ->
            TrackActionMenuDialog(
                track = track,
                controller = controller,
                onDismiss = { controller.closeTrackMenu() },
            )
        }

        addToPlaylistTrack?.let { track ->
            AddToPlaylistDialog(
                track = track,
                controller = controller,
                onDismiss = { controller.dismissAddToPlaylist() },
            )
        }

        if (notificationsOpen) {
            NotificationsDialog(
                controller = controller,
                onDismiss = { controller.setNotificationsOpen(false) },
            )
        }
    }
}

@Composable
private fun RouteContentHost(
    route: AppRoute,
    controller: LinerAppController,
    bottomInsetDp: androidx.compose.ui.unit.Dp,
    onPickLocalFiles: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    when (route) {
        AppRoute.Home -> HomeScreen(controller = controller, bottomInsetDp = bottomInsetDp)
        AppRoute.Library -> LibraryScreen(controller = controller, bottomInsetDp = bottomInsetDp, initialTab = "All")
        AppRoute.LikedSongs -> LibraryScreen(controller = controller, bottomInsetDp = bottomInsetDp, initialTab = "Liked")
        is AppRoute.UserPlaylistDetail -> UserPlaylistDetailScreen(
            playlistId = route.playlistId,
            controller = controller,
            onBack = { controller.navigateBack() },
            onTrackMenu = { controller.openTrackMenu(it) },
        )
        is AppRoute.Album -> AlbumDetailScreen(
            albumId = route.albumId,
            controller = controller,
            onBack = { controller.navigateBack() },
            onTrackMenu = { controller.openTrackMenu(it) },
        )
        is AppRoute.CatalogPlaylist -> CatalogPlaylistDetailScreen(
            playlistId = route.playlistId,
            controller = controller,
            onBack = { controller.navigateBack() },
            onTrackMenu = { controller.openTrackMenu(it) },
        )
        is AppRoute.ArtistDetail -> ArtistDetailScreen(
            artistId = route.artistId,
            controller = controller,
            onBack = { controller.navigateBack() },
            onTrackMenu = { controller.openTrackMenu(it) },
        )
        AppRoute.LocalTracks -> OfflineTracksScreen(
            kind = OfflineCollectionKind.LOCAL,
            controller = controller,
            onBack = { controller.navigateBack() },
            onPickLocalFiles = onPickLocalFiles,
            onTrackMenu = { controller.openTrackMenu(it) },
        )
        AppRoute.CachedTracks -> OfflineTracksScreen(
            kind = OfflineCollectionKind.CACHED,
            controller = controller,
            onBack = { controller.navigateBack() },
            onPickLocalFiles = onPickLocalFiles,
            onTrackMenu = { controller.openTrackMenu(it) },
        )
        AppRoute.SavedOffline -> OfflineTracksScreen(
            kind = OfflineCollectionKind.SAVED,
            controller = controller,
            onBack = { controller.navigateBack() },
            onPickLocalFiles = onPickLocalFiles,
            onTrackMenu = { controller.openTrackMenu(it) },
        )
        is AppRoute.Profile -> ProfileScreen(
            ref = route.userRef,
            controller = controller,
            bottomInsetDp = bottomInsetDp,
        )
        AppRoute.Friends -> FriendsScreen(
            controller = controller,
            bottomInsetDp = bottomInsetDp,
        )
        AppRoute.Settings -> SettingsScreen(
            controller = controller,
            bottomInsetDp = bottomInsetDp,
            onOpenExternalUrl = onOpenExternalUrl,
        )
    }
}

@Composable
private fun PortraitTopBar(
    unreadCount: Int,
    avatarUrl: String?,
    onOpenSearch: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .background(colors.bgPrimary)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LinerBrandLogo(tint = colors.accentBrandText, width = 26.dp)

        // Interactive Search Island Trigger Pill
        Row(
            modifier = Modifier
                .weight(1f)
                .height(36.dp)
                .clip(CircleShape)
                .background(colors.fill)
                .border(0.75.dp, colors.borderAlpha14, CircleShape)
                .clickable(onClick = onOpenSearch)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LinerVectorIcon(LinerIcon.SEARCH, tint = colors.textTertiary, size = 15.dp)
            BasicText(
                text = "Search music, artists, friends...",
                style = typo.caption.copy(color = colors.textTertiary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box {
            LinerIconButton(
                icon = LinerIcon.BELL,
                tint = colors.textSecondary,
                onClick = onOpenNotifications,
                size = 34.dp,
                iconSize = 18.dp,
            )
            if (unreadCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 5.dp, end = 5.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(colors.accentPrimary),
                )
            }
        }

        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(colors.fill)
                .border(0.75.dp, colors.borderAlpha14, CircleShape)
                .clickable(onClick = onOpenProfile),
            contentAlignment = Alignment.Center,
        ) {
            if (!avatarUrl.isNullOrBlank()) {
                CoverImage(url = avatarUrl, circle = true, modifier = Modifier.fillMaxSize())
            } else {
                LinerVectorIcon(LinerIcon.PROFILE, tint = colors.textSecondary, size = 16.dp)
            }
        }
    }
}

@Composable
private fun PortraitBottomNavBar(
    currentRoute: AppRoute,
    onSelectTab: (AppRoute) -> Unit,
    onOpenSearch: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .background(colors.surfaceGlass)
            .border(0.5.dp, colors.borderPrimary)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NavTabItem(
            icon = LinerIcon.HOME,
            label = "Home",
            active = currentRoute == AppRoute.Home,
            onClick = { onSelectTab(AppRoute.Home) },
        )
        NavTabItem(
            icon = LinerIcon.LIBRARY,
            label = "Library",
            active = currentRoute == AppRoute.Library || currentRoute == AppRoute.LikedSongs,
            onClick = { onSelectTab(AppRoute.Library) },
        )
        NavTabItem(
            icon = LinerIcon.SEARCH,
            label = "Search",
            active = false,
            onClick = onOpenSearch,
        )
        NavTabItem(
            icon = LinerIcon.FRIENDS,
            label = "Friends",
            active = currentRoute == AppRoute.Friends,
            onClick = { onSelectTab(AppRoute.Friends) },
        )
        NavTabItem(
            icon = LinerIcon.SETTINGS,
            label = "Settings",
            active = currentRoute == AppRoute.Settings,
            onClick = { onSelectTab(AppRoute.Settings) },
        )
    }
}

@Composable
private fun NavTabItem(
    icon: LinerIcon,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val tint = if (active) colors.accentBrandText else colors.textTertiary

    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(LinerRadii.Control))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        LinerVectorIcon(icon = icon, tint = tint, size = 20.dp)
        BasicText(
            text = label,
            style = typo.caption.copy(
                color = tint,
                fontSize = 10.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            ),
        )
    }
}

@Composable
private fun LandscapeNavRail(
    currentRoute: AppRoute,
    unreadCount: Int,
    avatarUrl: String?,
    onSelectTab: (AppRoute) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    val colors = LinerTheme.colors

    Column(
        modifier = Modifier
            .width(68.dp)
            .fillMaxHeight()
            .background(colors.bgSurface)
            .border(0.75.dp, colors.borderPrimary)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LinerBrandLogo(tint = colors.accentBrandText, width = 28.dp)
            Spacer(Modifier.height(6.dp))
            LinerIconButton(
                icon = LinerIcon.HOME,
                tint = if (currentRoute == AppRoute.Home) colors.accentBrandText else colors.textTertiary,
                containerColor = if (currentRoute == AppRoute.Home) colors.bgToolboxActive else Color.Transparent,
                onClick = { onSelectTab(AppRoute.Home) },
                size = 42.dp,
                iconSize = 20.dp,
            )
            LinerIconButton(
                icon = LinerIcon.LIBRARY,
                tint = if (currentRoute == AppRoute.Library) colors.accentBrandText else colors.textTertiary,
                containerColor = if (currentRoute == AppRoute.Library) colors.bgToolboxActive else Color.Transparent,
                onClick = { onSelectTab(AppRoute.Library) },
                size = 42.dp,
                iconSize = 20.dp,
            )
            LinerIconButton(
                icon = LinerIcon.SEARCH,
                tint = colors.textSecondary,
                onClick = onOpenSearch,
                size = 42.dp,
                iconSize = 20.dp,
            )
            LinerIconButton(
                icon = LinerIcon.FRIENDS,
                tint = if (currentRoute == AppRoute.Friends) colors.accentBrandText else colors.textTertiary,
                containerColor = if (currentRoute == AppRoute.Friends) colors.bgToolboxActive else Color.Transparent,
                onClick = { onSelectTab(AppRoute.Friends) },
                size = 42.dp,
                iconSize = 20.dp,
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box {
                LinerIconButton(
                    icon = LinerIcon.BELL,
                    tint = colors.textSecondary,
                    onClick = onOpenNotifications,
                    size = 40.dp,
                    iconSize = 19.dp,
                )
                if (unreadCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 6.dp, end = 6.dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(colors.accentPrimary),
                    )
                }
            }
            LinerIconButton(
                icon = LinerIcon.SETTINGS,
                tint = if (currentRoute == AppRoute.Settings) colors.accentBrandText else colors.textTertiary,
                containerColor = if (currentRoute == AppRoute.Settings) colors.bgToolboxActive else Color.Transparent,
                onClick = { onSelectTab(AppRoute.Settings) },
                size = 40.dp,
                iconSize = 19.dp,
            )
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(colors.fill)
                    .border(0.75.dp, colors.borderAlpha14, CircleShape)
                    .clickable(onClick = onOpenProfile),
                contentAlignment = Alignment.Center,
            ) {
                if (!avatarUrl.isNullOrBlank()) {
                    CoverImage(url = avatarUrl, circle = true, modifier = Modifier.fillMaxSize())
                } else {
                    LinerVectorIcon(LinerIcon.PROFILE, tint = colors.textSecondary, size = 16.dp)
                }
            }
        }
    }
}

@Composable
private fun TrackActionMenuDialog(
    track: Track,
    controller: LinerAppController,
    onDismiss: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val likedIds by controller.likedTrackIds.collectAsState()
    val savedOffline by controller.savedOfflineTracks.collectAsState()
    val isLiked = track.id in likedIds
    val isSavedOffline = remember(savedOffline, track.id) { savedOffline.any { it.id == track.id } }
    val scope = rememberCoroutineScope()

    LinerDialog(onDismiss = onDismiss, title = track.title) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(
                track.artistLine,
                style = typo.caption.copy(color = colors.textTertiary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))

            MenuActionRow(LinerIcon.QUEUE, "Play Next") {
                controller.playerEngine.playNextInQueue(track)
                controller.showToast("Playing next: ${track.title}")
                onDismiss()
            }
            MenuActionRow(LinerIcon.PLUS, "Add to Queue") {
                controller.playerEngine.addToQueue(track)
                controller.showToast("Added to queue")
                onDismiss()
            }
            if (!track.isLocal) {
                MenuActionRow(LinerIcon.RADIO, "Start Track Radio") {
                    onDismiss()
                    scope.launch {
                        controller.showToast("Starting radio for ${track.title}...")
                        controller.playerEngine.startRadioFromTrack(track)
                            .onFailure { controller.showToast("Radio unavailable", isError = true) }
                    }
                }
                MenuActionRow(
                    if (isLiked) LinerIcon.HEART_FILLED else LinerIcon.HEART_OUTLINE,
                    if (isLiked) "Remove from Liked Songs" else "Add to Liked Songs",
                ) {
                    controller.toggleLike(track)
                    onDismiss()
                }
                MenuActionRow(LinerIcon.LIBRARY, "Add to Playlist") {
                    controller.openAddToPlaylist(track)
                }
                MenuActionRow(
                    LinerIcon.DOWNLOAD,
                    if (isSavedOffline) "Remove Offline Download" else "Save Offline",
                ) {
                    if (isSavedOffline) {
                        controller.removeSavedOfflineTrack(track.id)
                    } else {
                        controller.downloadTrackOffline(track)
                    }
                    onDismiss()
                }
                track.primaryArtistId?.let { artistId ->
                    MenuActionRow(LinerIcon.PROFILE, "Go to Artist") {
                        onDismiss()
                        controller.navigate(AppRoute.ArtistDetail(artistId, track.artists.firstOrNull()?.name))
                    }
                }
                track.album?.let { album ->
                    MenuActionRow(LinerIcon.GLOBE, "Go to Album") {
                        onDismiss()
                        controller.navigate(AppRoute.Album(album.id))
                    }
                }
                MenuActionRow(LinerIcon.EYE_OFF, "Hide from Recommendations") {
                    controller.hideTrackFromRecommendations(track)
                    onDismiss()
                }
            }
        }
    }
}

@Composable
private fun MenuActionRow(
    icon: LinerIcon,
    label: String,
    onClick: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinerRadii.Control))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LinerVectorIcon(icon = icon, tint = colors.textSecondary, size = 18.dp)
        BasicText(label, style = typo.label.copy(color = colors.textPrimary))
    }
}

@Composable
private fun AddToPlaylistDialog(
    track: Track,
    controller: LinerAppController,
    onDismiss: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val lib by controller.library.collectAsState()

    LinerDialog(onDismiss = onDismiss, title = "Add to Playlist") {
        if (lib.playlists.isEmpty()) {
            BasicText(
                "You don't have any playlists yet. Create one in Library first.",
                style = typo.body.copy(color = colors.textSecondary),
            )
        } else {
            LazyColumn(
                modifier = Modifier.heightIn(max = 340.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(lib.playlists, key = { it.id }) { pl ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(LinerRadii.Control))
                            .clickable { controller.addTrackToPlaylist(pl, track) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CoverImage(
                            url = pl.coverUrl ?: pl.coverUrls.firstOrNull(),
                            coverSigner = controller.container.coverSigner,
                            modifier = Modifier.size(40.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            BasicText(pl.title, style = typo.label.copy(color = colors.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicText("${pl.trackCount} tracks", style = typo.caption.copy(color = colors.textTertiary))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationsDialog(
    controller: LinerAppController,
    onDismiss: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val social by controller.social.collectAsState()

    LinerDialog(onDismiss = onDismiss, title = "Notifications") {
        if (social.notifications.isEmpty()) {
            BasicText("You're all caught up.", style = typo.body.copy(color = colors.textSecondary))
        } else {
            if (social.unreadNotifications > 0) {
                LinerButton(
                    onClick = { controller.markAllNotificationsRead() },
                    variant = LinerButtonVariant.SECONDARY,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    BasicText("Mark all read", style = typo.caption.copy(color = colors.textPrimary))
                }
                Spacer(Modifier.height(10.dp))
            }
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(social.notifications, key = { it.id }) { n ->
                    val isUnread = n.readAt == null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(LinerRadii.Control))
                            .background(if (isUnread) colors.fill else colors.bgElevated)
                            .border(
                                0.75.dp,
                                if (isUnread) colors.accentBrand.copy(alpha = 0.35f) else colors.borderAlpha14,
                                RoundedCornerShape(LinerRadii.Control),
                            )
                            .clickable {
                                controller.markNotificationRead(n.id)
                                onDismiss()
                                controller.navigate(AppRoute.Profile(n.actor.username ?: n.actor.id))
                            }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box {
                            CoverImage(url = n.actor.avatarUrl, circle = true, modifier = Modifier.size(36.dp))
                            if (isUnread) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(colors.accentBrand),
                                )
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            val msg = when (n.kind) {
                                "friend_request" -> "${n.actor.label} sent you a friend request"
                                "friend_accepted" -> "${n.actor.label} accepted your friend request"
                                else -> "Activity from ${n.actor.label}"
                            }
                            BasicText(
                                msg,
                                style = typo.body.copy(
                                    color = colors.textPrimary,
                                    fontWeight = if (isUnread) FontWeight.Medium else FontWeight.Normal,
                                ),
                            )
                        }
                        if (n.kind == "friend_request") {
                            LinerButton(
                                onClick = {
                                    controller.acceptFriendRequest(n.actor.id)
                                    controller.dismissNotification(n.id)
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                BasicText("Accept", style = typo.caption.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
                            }
                        }
                        LinerIconButton(
                            icon = LinerIcon.CLOSE,
                            onClick = { controller.dismissNotification(n.id) },
                            size = 26.dp,
                            iconSize = 14.dp,
                        )
                    }
                }
            }
        }
    }
}
