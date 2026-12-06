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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tryliner.mobile.BuildConfig
import com.tryliner.mobile.core.model.*
import com.tryliner.mobile.core.storage.AudioDiskCache
import com.tryliner.mobile.ui.AppRoute
import com.tryliner.mobile.ui.LinerViewModel
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerIcons
import com.tryliner.mobile.ui.theme.LinerAccents
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme
import kotlinx.coroutines.launch

@Composable
fun ProfileScreen(
    ref: String,
    viewModel: LinerViewModel,
    bottomInsetDp: Dp,
) {
    val colors = LinerTheme.colors
    val presences by viewModel.presences.collectAsState()
    val scope = rememberCoroutineScope()

    var profile by remember(ref) { mutableStateOf<ProfileView?>(null) }
    var loading by remember(ref) { mutableStateOf(true) }
    var editingBio by remember { mutableStateOf(false) }
    var bioDraft by remember { mutableStateOf("") }
    var nameDraft by remember { mutableStateOf("") }

    LaunchedEffect(ref) {
        loading = true
        val loaded = runCatching { viewModel.container.endpoints.getProfile(ref) }.getOrNull()
        profile = loaded
        loaded?.let {
            bioDraft = it.user.bio.orEmpty()
            nameDraft = it.user.displayName.orEmpty()
            viewModel.container.realtimeClient.watchUser(it.user.id)
        }
        loading = false
    }

    DisposableEffect(profile?.user?.id) {
        val uid = profile?.user?.id
        onDispose { if (uid != null) viewModel.container.realtimeClient.unwatchUser(uid) }
    }

    val presence = profile?.user?.id?.let { presences[it] }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(colors.bgSurface),
        contentPadding = PaddingValues(top = 14.dp, bottom = bottomInsetDp + 24.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LinerIconButton(onClick = { viewModel.navigateBack() }, background = colors.fill) {
                    LinerIcons.ArrowBack(tint = colors.textPrimary, size = 18.dp)
                }
                LinerText("Profile", style = LinerTheme.type.heading, modifier = Modifier.weight(1f))
                if (profile?.isOwner == true) {
                    LinerButton(
                        onClick = { editingBio = !editingBio },
                        variant = LinerButtonVariant.SECONDARY,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                    ) { LinerText(if (editingBio) "Close" else "Edit", style = LinerTheme.type.caption) }
                }
            }
        }

        if (loading) {
            item {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LinerSkeletonBox(modifier = Modifier.fillMaxWidth().height(120.dp))
                    LinerSkeletonBox(modifier = Modifier.fillMaxWidth().height(90.dp))
                }
            }
        } else if (profile != null) {
            val p = profile!!
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                        .clip(RoundedCornerShape(LinerRadii.panel))
                        .background(colors.bgElevated)
                        .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.panel))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box {
                            CoverImage(
                                url = p.user.avatarUrl,
                                shape = CircleShape,
                                modifier = Modifier.size(68.dp),
                            )
                            if (presence?.online == true) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF22C55E))
                                        .border(2.dp, colors.bgElevated, CircleShape),
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            LinerText(p.user.displayName ?: p.user.username ?: "User", style = LinerTheme.type.heading)
                            p.user.username?.let { LinerText("@$it", color = colors.textTertiary, style = LinerTheme.type.caption) }
                            LinerText("${p.friends.count} friends", color = colors.accentBrandText, style = LinerTheme.type.caption)
                        }
                    }

                    if (p.user.badges.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(p.user.badges, key = { it.id }) { badge ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(LinerRadii.control))
                                        .background(colors.fillStrong)
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    LinerText(badge.name, style = LinerTheme.type.caption)
                                }
                            }
                        }
                    }

                    if (!p.user.bio.isNullOrBlank()) {
                        LinerText(p.user.bio, color = colors.textSecondary, style = LinerTheme.type.body)
                    }

                    if (!p.isOwner && p.friendship != null) {
                        val status = p.friendship.status
                        LinerButton(
                            onClick = {
                                scope.launch {
                                    runCatching {
                                        when (status) {
                                            "none" -> viewModel.container.endpoints.sendFriendRequest(p.user.id)
                                            "sent" -> viewModel.container.endpoints.cancelFriendRequest(p.user.id)
                                            "received" -> viewModel.container.endpoints.acceptFriendRequest(p.user.id)
                                            "friends" -> viewModel.container.endpoints.removeFriend(p.user.id)
                                        }
                                        profile = viewModel.container.endpoints.getProfile(ref)
                                    }
                                }
                            },
                            variant = if (status == "friends") LinerButtonVariant.SECONDARY else LinerButtonVariant.PRIMARY,
                        ) {
                            LinerText(
                                text = when (status) {
                                    "friends" -> "Friends (Tap to remove)"
                                    "sent" -> "Request Sent (Cancel)"
                                    "received" -> "Accept Friend Request"
                                    else -> "Add Friend"
                                },
                                color = if (status == "friends") colors.textPrimary else colors.btnPrimaryText,
                                style = LinerTheme.type.caption.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }

                    if (editingBio && p.isOwner) {
                        LinerTextInput(value = nameDraft, onValueChange = { nameDraft = it }, placeholder = "Display name")
                        LinerTextInput(value = bioDraft, onValueChange = { bioDraft = it }, placeholder = "Bio", singleLine = false)
                        LinerButton(
                            onClick = {
                                scope.launch {
                                    runCatching {
                                        viewModel.container.endpoints.saveProfileIdentity(
                                            ProfileIdentityInput(
                                                displayName = nameDraft.trim().takeIf { it.isNotEmpty() },
                                                bio = bioDraft.trim(),
                                            ),
                                        )
                                        profile = viewModel.container.endpoints.getProfile(ref)
                                        editingBio = false
                                        viewModel.showToast("Profile updated")
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { LinerText("Save profile", color = colors.btnPrimaryText) }
                    }
                }
            }

            // Live Now Playing card via WebSocket
            presence?.nowPlaying?.let { np ->
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(LinerRadii.xl2))
                            .background(colors.bgElevated)
                            .border(0.5.dp, colors.accentBrand.copy(alpha = 0.35f), RoundedCornerShape(LinerRadii.xl2))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LinerText(
                            if (np.playing) "Listening Now" else "Paused",
                            color = colors.accentBrandText,
                            style = LinerTheme.type.caption.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CoverImage(url = np.track.coverUrl, modifier = Modifier.size(44.dp))
                            Column(Modifier.weight(1f)) {
                                LinerText(np.track.title, style = LinerTheme.type.title, maxLines = 1)
                                LinerText(
                                    np.track.artists.joinToString(", ") { it.name },
                                    color = colors.textTertiary,
                                    style = LinerTheme.type.caption,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            item {
                LinerButton(
                    onClick = { viewModel.navigate(AppRoute.Friends) },
                    variant = LinerButtonVariant.SECONDARY,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    LinerText("Open Friends & Requests (${p.friends.count})")
                }
            }
        }
    }
}

@Composable
fun FriendsScreen(
    viewModel: LinerViewModel,
    bottomInsetDp: Dp,
) {
    val colors = LinerTheme.colors
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var friends by remember { mutableStateOf<List<Friend>>(emptyList()) }
    var incoming by remember { mutableStateOf<List<FriendRequest>>(emptyList()) }
    var outgoing by remember { mutableStateOf<List<FriendRequest>>(emptyList()) }

    fun reload() {
        scope.launch {
            friends = runCatching { viewModel.container.endpoints.listFriends().items }.getOrDefault(emptyList())
            incoming = runCatching { viewModel.container.endpoints.listFriendRequests("incoming").items }.getOrDefault(emptyList())
            outgoing = runCatching { viewModel.container.endpoints.listFriendRequests("outgoing").items }.getOrDefault(emptyList())
        }
    }

    LaunchedEffect(Unit) { reload() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(colors.bgSurface),
        contentPadding = PaddingValues(top = 14.dp, bottom = bottomInsetDp + 24.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LinerIconButton(onClick = { viewModel.navigateBack() }, background = colors.fill) {
                    LinerIcons.ArrowBack(tint = colors.textPrimary, size = 18.dp)
                }
                LinerText("Friends", style = LinerTheme.type.display)
            }
        }
        item {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                LinerPillTabs(
                    labels = listOf("Friends (${friends.size})", "Incoming (${incoming.size})", "Sent (${outgoing.size})"),
                    selectedIndex = tab,
                    onSelect = { tab = it },
                )
            }
        }

        when (tab) {
            0 -> {
                if (friends.isEmpty()) {
                    item { EmptyStateMessage("No friends yet", "Search for users in the Search tab to add friends.") }
                } else {
                    items(friends, key = { it.user.id }) { f ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.navigate(AppRoute.ProfileRoute(f.user.username ?: f.user.id)) }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box {
                                CoverImage(url = f.user.avatarUrl, shape = CircleShape, modifier = Modifier.size(46.dp))
                                if (f.online) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .size(11.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF22C55E))
                                            .border(1.5.dp, colors.bgSurface, CircleShape),
                                    )
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                LinerText(f.user.label, style = LinerTheme.type.title)
                                f.user.username?.let { LinerText("@$it", color = colors.textTertiary, style = LinerTheme.type.caption) }
                            }
                            LinerText(if (f.online) "Online" else "Offline", color = if (f.online) Color(0xFF22C55E) else colors.textTertiary, style = LinerTheme.type.caption)
                        }
                    }
                }
            }
            1 -> {
                if (incoming.isEmpty()) {
                    item { EmptyStateMessage("No incoming requests", "New friend requests will appear here.") }
                } else {
                    items(incoming, key = { it.user.id }) { req ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CoverImage(url = req.user.avatarUrl, shape = CircleShape, modifier = Modifier.size(44.dp))
                            Column(Modifier.weight(1f)) {
                                LinerText(req.user.label, style = LinerTheme.type.title)
                            }
                            LinerButton(
                                onClick = {
                                    scope.launch {
                                        runCatching { viewModel.container.endpoints.acceptFriendRequest(req.user.id) }
                                        reload()
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) { LinerText("Accept", color = colors.btnPrimaryText, style = LinerTheme.type.caption) }
                        }
                    }
                }
            }
            else -> {
                if (outgoing.isEmpty()) {
                    item { EmptyStateMessage("No sent requests", "Pending friend requests you sent appear here.") }
                } else {
                    items(outgoing, key = { it.user.id }) { req ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CoverImage(url = req.user.avatarUrl, shape = CircleShape, modifier = Modifier.size(44.dp))
                            Column(Modifier.weight(1f)) { LinerText(req.user.label, style = LinerTheme.type.title) }
                            LinerButton(
                                onClick = {
                                    scope.launch {
                                        runCatching { viewModel.container.endpoints.cancelFriendRequest(req.user.id) }
                                        reload()
                                    }
                                },
                                variant = LinerButtonVariant.SECONDARY,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) { LinerText("Cancel", style = LinerTheme.type.caption) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 1:1 port of Liner Desktop's `SettingsModal.tsx` covering every tab:
 * Account, Appearance, Playback, Storage & Cache, Connectivity, About.
 */
@Composable
fun SettingsScreen(
    viewModel: LinerViewModel,
    bottomInsetDp: Dp,
) {
    val colors = LinerTheme.colors
    val settings by viewModel.settings.collectAsState()
    val session by viewModel.session.collectAsState()
    val usage by viewModel.storageUsage.collectAsState()
    val realtimeConnected by viewModel.realtimeConnected.collectAsState()
    val apiHealthy by viewModel.connectionHealthy.collectAsState()
    val scope = rememberCoroutineScope()

    var activeTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Appearance", "Playback", "Storage", "Account", "About")
    var sessions by remember { mutableStateOf<List<AccountSession>>(emptyList()) }

    LaunchedEffect(activeTab) {
        if (activeTab == 2) viewModel.refreshStorageUsage()
        if (activeTab == 3) {
            sessions = runCatching { viewModel.container.endpoints.fetchAccountSessions().items }.getOrDefault(emptyList())
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(colors.bgSurface),
        contentPadding = PaddingValues(top = 14.dp, bottom = bottomInsetDp + 24.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LinerIconButton(onClick = { viewModel.navigateBack() }, background = colors.fill) {
                    LinerIcons.ArrowBack(tint = colors.textPrimary, size = 18.dp)
                }
                LinerText("Settings", style = LinerTheme.type.display)
            }
        }
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                item {
                    LinerPillTabs(labels = tabs, selectedIndex = activeTab, onSelect = { activeTab = it })
                }
            }
        }

        when (activeTab) {
            // ---- Appearance ----
            0 -> item {
                SettingsCard {
                    LinerText("Theme", style = LinerTheme.type.title)
                    LinerPillTabs(
                        labels = listOf("System", "Dark", "Light"),
                        selectedIndex = ThemeMode.entries.indexOf(settings.themeMode),
                        onSelect = { idx ->
                            viewModel.container.settingsStore.update { it.copy(themeMode = ThemeMode.entries[idx]) }
                        },
                    )

                    Spacer(Modifier.height(6.dp))
                    LinerText("Accent Color", style = LinerTheme.type.title)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            val selected = settings.accentColor == LinerAccents.MONO
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(if (colors.isDark) Color.White else Color(0xFF111111))
                                    .border(if (selected) 2.5.dp else 1.dp, if (selected) colors.accentPrimary else colors.borderAlpha33, CircleShape)
                                    .clickable {
                                        viewModel.container.settingsStore.update { it.copy(accentColor = LinerAccents.MONO) }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) LinerIcons.Check(tint = if (colors.isDark) Color.Black else Color.White, size = 14.dp)
                            }
                        }
                        items(LinerAccents.PRESETS) { hex ->
                            val swatch = LinerAccents.parseHexColor(hex) ?: Color.White
                            val selected = settings.accentColor.equals(hex, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(if (selected) 2.5.dp else 1.dp, if (selected) colors.textPrimary else colors.borderAlpha14, CircleShape)
                                    .clickable {
                                        viewModel.container.settingsStore.update { it.copy(accentColor = hex) }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) LinerIcons.Check(tint = Color(0xFF10140D), size = 14.dp)
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    LinerText("MiniPlayer Style", style = LinerTheme.type.title)
                    LinerPillTabs(
                        labels = listOf("Default", "Rounded Pill"),
                        selectedIndex = MiniPlayerStyle.entries.indexOf(settings.miniPlayerStyle),
                        onSelect = { idx ->
                            viewModel.container.settingsStore.update { it.copy(miniPlayerStyle = MiniPlayerStyle.entries[idx]) }
                        },
                    )

                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LinerText("Lyrics Text Scale", style = LinerTheme.type.body)
                        LinerText("${(settings.lyricsFontScale * 100).toInt()}%", color = colors.accentBrandText, style = LinerTheme.type.mono)
                    }
                    LinerSlider(
                        value = ((settings.lyricsFontScale - 0.75f) / 0.65f).coerceIn(0f, 1f),
                        onValueChange = { f ->
                            viewModel.container.settingsStore.update { it.copy(lyricsFontScale = 0.75f + f * 0.65f) }
                        },
                    )
                }
            }

            // ---- Playback ----
            1 -> item {
                SettingsCard {
                    LinerText("Audio Quality", style = LinerTheme.type.title)
                    AudioQuality.entries.forEach { q ->
                        val active = settings.audioQuality == q
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(LinerRadii.control))
                                .background(if (active) colors.fillStrong else Color.Transparent)
                                .clickable { viewModel.container.settingsStore.update { it.copy(audioQuality = q) } }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LinerText(q.label, style = LinerTheme.type.body)
                            if (active) LinerIcons.Check(tint = colors.accentBrandText, size = 16.dp)
                        }
                    }

                    SettingsToggleRow(
                        title = "Autoplay similar tracks",
                        subtitle = "Continue with radio when the queue ends",
                        checked = settings.autoplaySimilar,
                        onCheckedChange = { v -> viewModel.container.settingsStore.update { it.copy(autoplaySimilar = v) } },
                    )
                    SettingsToggleRow(
                        title = "Keep speed & pitch across tracks",
                        subtitle = "Retain playback speed, pitch, and reverb on track change",
                        checked = settings.keepSpeedAcrossTracks,
                        onCheckedChange = { v -> viewModel.container.settingsStore.update { it.copy(keepSpeedAcrossTracks = v) } },
                    )
                    SettingsToggleRow(
                        title = "Pause on audio device disconnect",
                        subtitle = "Automatically pause when headphones disconnect",
                        checked = settings.pauseOnDeviceChange,
                        onCheckedChange = { v -> viewModel.container.settingsStore.update { it.copy(pauseOnDeviceChange = v) } },
                    )
                }
            }

            // ---- Storage & Cache ----
            2 -> item {
                SettingsCard {
                    LinerText("Storage & Cache", style = LinerTheme.type.title)
                    val rows = listOf(
                        "Audio Cache" to formatBytes(usage.audioBytes),
                        "Cover Art Cache" to formatBytes(usage.coversBytes),
                        "Lyrics & Metadata DB" to formatBytes(usage.lyricsBytes + usage.metadataBytes),
                        "Saved Offline Tracks" to formatBytes(usage.savedOfflineBytes),
                        "Imported Local Files" to formatBytes(usage.localTracksBytes),
                    )
                    rows.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            LinerText(k, color = colors.textSecondary, style = LinerTheme.type.body)
                            LinerText(v, style = LinerTheme.type.mono)
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    val limitGb = settings.audioCacheLimitBytes / (1024.0 * 1024.0 * 1024.0)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LinerText("Audio Cache Limit", style = LinerTheme.type.body)
                        LinerText("%.2f GB".format(limitGb), color = colors.accentBrandText, style = LinerTheme.type.mono)
                    }
                    val minGb = 0.25f
                    val maxGb = 10.0f
                    LinerSlider(
                        value = ((limitGb.toFloat() - minGb) / (maxGb - minGb)).coerceIn(0f, 1f),
                        onValueChange = { f ->
                            val bytes = ((minGb + f * (maxGb - minGb)) * 1024f * 1024f * 1024f).toLong()
                                .coerceAtLeast(AudioDiskCache.MIN_AUDIO_CACHE_BYTES)
                            viewModel.container.settingsStore.update { it.copy(audioCacheLimitBytes = bytes) }
                        },
                        onValueChangeFinished = {
                            scope.launch {
                                viewModel.container.audioDiskCache.enforceLimit()
                                viewModel.refreshStorageUsage()
                            }
                        },
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        LinerButton(
                            onClick = { viewModel.clearStorage(audio = true, covers = false, lyrics = false, metadata = false) },
                            variant = LinerButtonVariant.SECONDARY,
                            modifier = Modifier.weight(1f),
                        ) { LinerText("Clear Audio", style = LinerTheme.type.caption) }
                        LinerButton(
                            onClick = { viewModel.clearStorage(audio = true, covers = true, lyrics = true, metadata = true) },
                            variant = LinerButtonVariant.DANGER,
                            modifier = Modifier.weight(1f),
                        ) { LinerText("Clear All Cache", color = colors.accentPrimary, style = LinerTheme.type.caption) }
                    }
                }
            }

            // ---- Account ----
            3 -> item {
                SettingsCard {
                    val user = session?.user
                    if (user != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CoverImage(url = user.avatarUrl, shape = CircleShape, modifier = Modifier.size(50.dp))
                            Column(Modifier.weight(1f)) {
                                LinerText(user.displayName ?: user.username ?: "Account", style = LinerTheme.type.title)
                                LinerText(user.email, color = colors.textTertiary, style = LinerTheme.type.caption)
                            }
                        }
                        LinerButton(
                            onClick = { viewModel.navigate(AppRoute.ProfileRoute(user.username ?: user.id)) },
                            variant = LinerButtonVariant.SECONDARY,
                            modifier = Modifier.fillMaxWidth(),
                        ) { LinerText("Open My Profile") }
                    }

                    if (sessions.isNotEmpty()) {
                        LinerText("Active Devices (${sessions.size})", style = LinerTheme.type.title)
                        sessions.forEach { s ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    LinerText(
                                        s.device.label ?: "${s.device.os ?: "Device"} • ${s.device.platform ?: "Liner"}",
                                        style = LinerTheme.type.body,
                                    )
                                    LinerText(if (s.current) "Current session" else s.lastActiveAt.take(10), color = colors.textTertiary, style = LinerTheme.type.caption)
                                }
                                if (!s.current) {
                                    LinerButton(
                                        onClick = {
                                            scope.launch {
                                                runCatching { viewModel.container.endpoints.endAccountSession(s.id) }
                                                sessions = sessions.filterNot { it.id == s.id }
                                            }
                                        },
                                        variant = LinerButtonVariant.GHOST,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    ) { LinerText("Revoke", color = colors.accentPrimary, style = LinerTheme.type.caption) }
                                }
                            }
                        }
                    }

                    LinerButton(
                        onClick = { viewModel.signOut() },
                        variant = LinerButtonVariant.DANGER,
                        modifier = Modifier.fillMaxWidth(),
                    ) { LinerText("Sign out", color = colors.accentPrimary, style = LinerTheme.type.label.copy(fontWeight = FontWeight.SemiBold)) }
                }
            }

            // ---- About & Diagnostics ----
            else -> item {
                SettingsCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        LinerIcons.BrandLogo(tint = colors.accentBrandText, modifier = Modifier.size(width = 34.dp, height = 26.dp))
                        Column {
                            LinerText("Liner for Android", style = LinerTheme.type.heading)
                            LinerText("Version ${BuildConfig.APP_VERSION} • 1:1 Native Kotlin Port", color = colors.textTertiary, style = LinerTheme.type.caption)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LinerText("API Endpoint", color = colors.textSecondary, style = LinerTheme.type.body)
                        LinerText(BuildConfig.API_BASE_URL, style = LinerTheme.type.mono)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LinerText("API Status", color = colors.textSecondary, style = LinerTheme.type.body)
                        LinerText(if (apiHealthy) "Connected" else "Offline", color = if (apiHealthy) Color(0xFF22C55E) else colors.accentPrimary, style = LinerTheme.type.mono)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LinerText("Realtime WebSocket", color = colors.textSecondary, style = LinerTheme.type.body)
                        LinerText(if (realtimeConnected) "Connected" else "Reconnecting", color = if (realtimeConnected) Color(0xFF22C55E) else colors.textTertiary, style = LinerTheme.type.mono)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LinerText("Request Signer", color = colors.textSecondary, style = LinerTheme.type.body)
                        LinerText("signer.wasm (Chicory)", style = LinerTheme.type.mono)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LinerText("Audio Engine", color = colors.textSecondary, style = LinerTheme.type.body)
                        LinerText("Media3 ExoPlayer + 10-Band DSP", style = LinerTheme.type.mono)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = LinerTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(LinerRadii.panel))
            .background(colors.bgElevated)
            .border(0.5.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.panel))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = LinerTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            LinerText(title, style = LinerTheme.type.body.copy(fontWeight = FontWeight.Medium))
            LinerText(subtitle, color = colors.textTertiary, style = LinerTheme.type.caption)
        }
        LinerToggleSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
