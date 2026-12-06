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
import com.tryliner.mobile.BuildConfig
import com.tryliner.mobile.LinerAppController
import com.tryliner.mobile.core.model.*
import com.tryliner.mobile.core.storage.AudioDiskCache
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerBrandLogo
import com.tryliner.mobile.ui.icons.LinerIcon
import com.tryliner.mobile.ui.icons.LinerVectorIcon
import com.tryliner.mobile.ui.theme.LINER_ACCENT_PRESETS
import com.tryliner.mobile.ui.theme.LinerAccentMath
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme
import kotlinx.coroutines.launch

@Composable
fun ProfileScreen(
    ref: String,
    controller: LinerAppController,
    bottomInsetDp: Dp,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val presences by controller.container.realtimeClient.presences.collectAsState()
    val scope = rememberCoroutineScope()

    var profile by remember(ref) { mutableStateOf<ProfileView?>(null) }
    var loading by remember(ref) { mutableStateOf(true) }
    var editingBio by remember { mutableStateOf(false) }
    var bioDraft by remember { mutableStateOf("") }
    var nameDraft by remember { mutableStateOf("") }

    LaunchedEffect(ref) {
        loading = true
        val loaded = runCatching { controller.container.endpoints.getProfile(ref) }.getOrNull()
        profile = loaded
        loaded?.let {
            bioDraft = it.user.bio.orEmpty()
            nameDraft = it.user.displayName.orEmpty()
            controller.container.realtimeClient.watchUser(it.user.id)
        }
        loading = false
    }

    DisposableEffect(profile?.user?.id) {
        val uid = profile?.user?.id
        onDispose { if (uid != null) controller.container.realtimeClient.unwatchUser(uid) }
    }

    val presence = profile?.user?.id?.let { presences[it] }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(colors.bgPrimary),
        contentPadding = PaddingValues(top = 14.dp, bottom = bottomInsetDp + 24.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LinerIconButton(
                    icon = LinerIcon.BACK,
                    onClick = { controller.navigateBack() },
                    tint = colors.textPrimary,
                    containerColor = colors.fill,
                )
                BasicText("Profile", style = typo.heading.copy(color = colors.textPrimary), modifier = Modifier.weight(1f))
                if (profile?.isOwner == true) {
                    LinerButton(
                        onClick = { editingBio = !editingBio },
                        variant = LinerButtonVariant.SECONDARY,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        BasicText(if (editingBio) "Close" else "Edit", style = typo.caption.copy(color = colors.textPrimary))
                    }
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
                        .clip(RoundedCornerShape(LinerRadii.Panel))
                        .background(colors.bgElevated)
                        .border(0.75.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.Panel))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box {
                            CoverImage(
                                url = p.user.avatarUrl,
                                circle = true,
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
                            BasicText(p.user.displayName ?: p.user.username ?: "User", style = typo.heading.copy(color = colors.textPrimary))
                            p.user.username?.let { BasicText("@$it", style = typo.caption.copy(color = colors.textTertiary)) }
                            BasicText("${p.friends.count} friends", style = typo.caption.copy(color = colors.accentBrandText))
                        }
                    }

                    if (p.user.badges.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(p.user.badges, key = { it.id }) { badge ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(LinerRadii.Control))
                                        .background(colors.fillStrong)
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    BasicText(badge.name, style = typo.caption.copy(color = colors.textPrimary))
                                }
                            }
                        }
                    }

                    if (!p.user.bio.isNullOrBlank()) {
                        BasicText(p.user.bio, style = typo.body.copy(color = colors.textSecondary))
                    }

                    if (!p.isOwner && p.friendship != null) {
                        val status = p.friendship.status
                        LinerButton(
                            onClick = {
                                scope.launch {
                                    runCatching {
                                        when (status) {
                                            "none" -> controller.container.endpoints.sendFriendRequest(p.user.id)
                                            "sent" -> controller.container.endpoints.cancelFriendRequest(p.user.id)
                                            "received" -> controller.container.endpoints.acceptFriendRequest(p.user.id)
                                            "friends" -> controller.container.endpoints.removeFriend(p.user.id)
                                        }
                                        profile = controller.container.endpoints.getProfile(ref)
                                    }
                                }
                            },
                            variant = if (status == "friends") LinerButtonVariant.SECONDARY else LinerButtonVariant.PRIMARY,
                        ) {
                            BasicText(
                                text = when (status) {
                                    "friends" -> "Friends (Tap to remove)"
                                    "sent" -> "Request Sent (Cancel)"
                                    "received" -> "Accept Friend Request"
                                    else -> "Add Friend"
                                },
                                style = typo.caption.copy(
                                    color = if (status == "friends") colors.textPrimary else colors.btnPrimaryText,
                                    fontWeight = FontWeight.SemiBold,
                                ),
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
                                        controller.container.endpoints.saveProfileIdentity(
                                            ProfileIdentityInput(
                                                displayName = nameDraft.trim().takeIf { it.isNotEmpty() },
                                                bio = bioDraft.trim(),
                                            ),
                                        )
                                        profile = controller.container.endpoints.getProfile(ref)
                                        editingBio = false
                                        controller.showToast("Profile updated")
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            BasicText("Save profile", style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
                        }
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
                            .clip(RoundedCornerShape(LinerRadii.Xl2))
                            .background(colors.bgElevated)
                            .border(0.75.dp, colors.accentBrand.copy(alpha = 0.35f), RoundedCornerShape(LinerRadii.Xl2))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BasicText(
                            if (np.playing) "Listening Now" else "Paused",
                            style = typo.caption.copy(color = colors.accentBrandText, fontWeight = FontWeight.SemiBold),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CoverImage(url = np.track.coverUrl, modifier = Modifier.size(44.dp))
                            Column(Modifier.weight(1f)) {
                                BasicText(np.track.title, style = typo.title.copy(color = colors.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                BasicText(
                                    np.track.artists.joinToString(", ") { it.name },
                                    style = typo.caption.copy(color = colors.textTertiary),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            item {
                LinerButton(
                    onClick = { controller.navigate(AppRoute.Friends) },
                    variant = LinerButtonVariant.SECONDARY,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    BasicText("Open Friends & Requests (${p.friends.count})", style = typo.label.copy(color = colors.textPrimary))
                }
            }
        } else {
            item { EmptyStateMessage("Profile unavailable", "Sign in or check the username to view this profile.") }
        }
    }
}

@Composable
fun FriendsScreen(
    controller: LinerAppController,
    bottomInsetDp: Dp,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val social by controller.social.collectAsState()
    val presences by controller.container.realtimeClient.presences.collectAsState()
    val canGoBack by controller.canGoBack.collectAsState()

    val tabKeys = listOf("friends", "incoming", "outgoing")
    var tab by remember { mutableStateOf("friends") }

    LaunchedEffect(Unit) { controller.refreshSocial() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(colors.bgPrimary),
        contentPadding = PaddingValues(top = 14.dp, bottom = bottomInsetDp + 24.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (canGoBack) {
                    LinerIconButton(
                        icon = LinerIcon.BACK,
                        onClick = { controller.navigateBack() },
                        tint = colors.textPrimary,
                        containerColor = colors.fill,
                    )
                }
                BasicText("Friends", style = typo.heading.copy(color = colors.textPrimary, fontSize = 24.sp))
            }
        }
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                item {
                    LinerPillTabs(
                        items = tabKeys,
                        selected = tab,
                        labelOf = {
                            when (it) {
                                "friends" -> "Friends (${social.friends.size})"
                                "incoming" -> "Incoming (${social.incomingRequests.size})"
                                else -> "Sent (${social.outgoingRequests.size})"
                            }
                        },
                        onSelect = { tab = it },
                    )
                }
            }
        }

        when (tab) {
            "friends" -> {
                if (social.friends.isEmpty()) {
                    item { EmptyStateMessage("No friends yet", "Search for users in the Search bar to add friends.") }
                } else {
                    items(social.friends, key = { it.user.id }) { f ->
                        val live = presences[f.user.id]
                        val isOnline = live?.online ?: f.online
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { controller.navigate(AppRoute.Profile(f.user.username ?: f.user.id)) }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box {
                                CoverImage(url = f.user.avatarUrl, circle = true, modifier = Modifier.size(46.dp))
                                if (isOnline) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .size(11.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF22C55E))
                                            .border(1.5.dp, colors.bgPrimary, CircleShape),
                                    )
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                BasicText(f.user.label, style = typo.title.copy(color = colors.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = live?.nowPlaying?.let { np -> "Listening to ${np.track.title}" }
                                    ?: f.user.username?.let { "@$it" }
                                    ?: ""
                                if (sub.isNotBlank()) {
                                    BasicText(sub, style = typo.caption.copy(color = if (live?.nowPlaying != null) colors.accentBrandText else colors.textTertiary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            BasicText(
                                if (isOnline) "Online" else "Offline",
                                style = typo.caption.copy(color = if (isOnline) Color(0xFF22C55E) else colors.textTertiary),
                            )
                        }
                    }
                }
            }
            "incoming" -> {
                if (social.incomingRequests.isEmpty()) {
                    item { EmptyStateMessage("No incoming requests", "New friend requests will appear here.") }
                } else {
                    items(social.incomingRequests, key = { it.user.id }) { req ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CoverImage(url = req.user.avatarUrl, circle = true, modifier = Modifier.size(44.dp))
                            Column(Modifier.weight(1f)) {
                                BasicText(req.user.label, style = typo.title.copy(color = colors.textPrimary))
                            }
                            LinerButton(
                                onClick = { controller.acceptFriendRequest(req.user.id) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                BasicText("Accept", style = typo.caption.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold))
                            }
                        }
                    }
                }
            }
            else -> {
                if (social.outgoingRequests.isEmpty()) {
                    item { EmptyStateMessage("No sent requests", "Pending friend requests you sent appear here.") }
                } else {
                    items(social.outgoingRequests, key = { it.user.id }) { req ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CoverImage(url = req.user.avatarUrl, circle = true, modifier = Modifier.size(44.dp))
                            Column(Modifier.weight(1f)) {
                                BasicText(req.user.label, style = typo.title.copy(color = colors.textPrimary))
                            }
                            LinerButton(
                                onClick = { controller.cancelFriendRequest(req.user.id) },
                                variant = LinerButtonVariant.SECONDARY,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                BasicText("Cancel", style = typo.caption.copy(color = colors.textPrimary))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 1:1 port of Liner Desktop's `SettingsModal.tsx` covering every tab:
 * Appearance, Playback, Storage & Cache, Account & Sessions, About & Diagnostics.
 */
@Composable
fun SettingsScreen(
    controller: LinerAppController,
    bottomInsetDp: Dp,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val settings by controller.container.settingsStore.state.collectAsState()
    val session by controller.session.collectAsState()
    val social by controller.social.collectAsState()
    val usage by controller.storageUsage.collectAsState()
    val realtimeConnected by controller.container.realtimeClient.connected.collectAsState()
    val apiHealthy by controller.container.apiClient.connectionHealthy.collectAsState()
    val canGoBack by controller.canGoBack.collectAsState()
    val scope = rememberCoroutineScope()

    val tabs = listOf("Appearance", "Playback", "Storage", "Account", "About")
    var activeTab by remember { mutableStateOf(tabs.first()) }

    LaunchedEffect(activeTab) {
        if (activeTab == "Storage") controller.refreshStorageUsage()
        if (activeTab == "Account") controller.refreshSocial()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(colors.bgPrimary),
        contentPadding = PaddingValues(top = 14.dp, bottom = bottomInsetDp + 24.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (canGoBack) {
                    LinerIconButton(
                        icon = LinerIcon.BACK,
                        onClick = { controller.navigateBack() },
                        tint = colors.textPrimary,
                        containerColor = colors.fill,
                    )
                }
                BasicText("Settings", style = typo.heading.copy(color = colors.textPrimary, fontSize = 24.sp))
            }
        }
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                item {
                    LinerPillTabs(items = tabs, selected = activeTab, labelOf = { it }, onSelect = { activeTab = it })
                }
            }
        }

        when (activeTab) {
            "Appearance" -> item {
                SettingsCard {
                    BasicText("Theme", style = typo.title.copy(color = colors.textPrimary))
                    LinerPillTabs(
                        items = ThemeMode.entries,
                        selected = settings.themeMode,
                        labelOf = {
                            when (it) {
                                ThemeMode.SYSTEM -> "System"
                                ThemeMode.DARK -> "Dark"
                                ThemeMode.LIGHT -> "Light"
                            }
                        },
                        onSelect = { mode ->
                            controller.container.settingsStore.update { it.copy(themeMode = mode) }
                        },
                    )

                    Spacer(Modifier.height(6.dp))
                    BasicText("Accent Color", style = typo.title.copy(color = colors.textPrimary))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(LINER_ACCENT_PRESETS) { preset ->
                            val isMono = preset == "mono"
                            val swatch = if (isMono) {
                                if (colors.isDark) Color.White else Color(0xFF111111)
                            } else {
                                LinerAccentMath.parseHexColor(preset) ?: Color.White
                            }
                            val selected = settings.accentColor.equals(preset, ignoreCase = true)
                            val checkTint = if (isMono && !colors.isDark) Color.White else Color(0xFF10140D)
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(
                                        if (selected) 2.5.dp else 1.dp,
                                        if (selected) colors.textPrimary else colors.borderAlpha33,
                                        CircleShape,
                                    )
                                    .clickable {
                                        controller.container.settingsStore.update { it.copy(accentColor = preset) }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) LinerVectorIcon(LinerIcon.CHECK, tint = checkTint, size = 14.dp)
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    BasicText("MiniPlayer Style", style = typo.title.copy(color = colors.textPrimary))
                    LinerPillTabs(
                        items = MiniPlayerStyle.entries,
                        selected = settings.miniPlayerStyle,
                        labelOf = { if (it == MiniPlayerStyle.DEFAULT) "Default" else "Rounded Pill" },
                        onSelect = { style ->
                            controller.container.settingsStore.update { it.copy(miniPlayerStyle = style) }
                        },
                    )

                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        BasicText("Lyrics Text Scale", style = typo.body.copy(color = colors.textPrimary))
                        BasicText("${(settings.lyricsFontScale * 100).toInt()}%", style = typo.mono.copy(color = colors.accentBrandText))
                    }
                    LinerSlider(
                        value = ((settings.lyricsFontScale - 0.75f) / 0.65f).coerceIn(0f, 1f),
                        onValueChange = { f ->
                            controller.container.settingsStore.update { it.copy(lyricsFontScale = 0.75f + f * 0.65f) }
                        },
                    )
                }
            }

            "Playback" -> item {
                SettingsCard {
                    BasicText("Audio Quality", style = typo.title.copy(color = colors.textPrimary))
                    AudioQuality.entries.forEach { q ->
                        val active = settings.audioQuality == q
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(LinerRadii.Control))
                                .background(if (active) colors.fillStrong else Color.Transparent)
                                .clickable { controller.container.settingsStore.update { it.copy(audioQuality = q) } }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicText(q.label, style = typo.body.copy(color = colors.textPrimary))
                            if (active) LinerVectorIcon(LinerIcon.CHECK, tint = colors.accentBrandText, size = 16.dp)
                        }
                    }

                    SettingsToggleRow(
                        title = "Autoplay similar tracks",
                        subtitle = "Continue with radio when the queue ends",
                        checked = settings.autoplaySimilar,
                        onCheckedChange = { v -> controller.container.settingsStore.update { it.copy(autoplaySimilar = v) } },
                    )
                    SettingsToggleRow(
                        title = "Keep speed & pitch across tracks",
                        subtitle = "Retain playback speed, pitch, and reverb on track change",
                        checked = settings.keepSpeedAcrossTracks,
                        onCheckedChange = { v -> controller.container.settingsStore.update { it.copy(keepSpeedAcrossTracks = v) } },
                    )
                    SettingsToggleRow(
                        title = "Pause on audio device disconnect",
                        subtitle = "Automatically pause when headphones disconnect",
                        checked = settings.pauseOnDeviceChange,
                        onCheckedChange = { v -> controller.container.settingsStore.update { it.copy(pauseOnDeviceChange = v) } },
                    )
                }
            }

            "Storage" -> item {
                SettingsCard {
                    BasicText("Storage & Cache", style = typo.title.copy(color = colors.textPrimary))
                    val rows = listOf(
                        "Audio Cache" to formatBytes(usage.audioBytes),
                        "Cover Art Cache" to formatBytes(usage.coversBytes),
                        "Lyrics & Metadata DB" to formatBytes(usage.lyricsBytes + usage.metadataBytes),
                        "Saved Offline Tracks" to formatBytes(usage.savedOfflineBytes),
                        "Imported Local Files" to formatBytes(usage.localTracksBytes),
                    )
                    rows.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            BasicText(k, style = typo.body.copy(color = colors.textSecondary))
                            BasicText(v, style = typo.mono.copy(color = colors.textPrimary))
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    val limitGb = settings.audioCacheLimitBytes / (1024.0 * 1024.0 * 1024.0)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        BasicText("Audio Cache Limit", style = typo.body.copy(color = colors.textPrimary))
                        BasicText("%.2f GB".format(limitGb), style = typo.mono.copy(color = colors.accentBrandText))
                    }
                    val minGb = 0.25f
                    val maxGb = 10.0f
                    LinerSlider(
                        value = ((limitGb.toFloat() - minGb) / (maxGb - minGb)).coerceIn(0f, 1f),
                        onValueChange = { f ->
                            val bytes = ((minGb + f * (maxGb - minGb)) * 1024f * 1024f * 1024f).toLong()
                                .coerceAtLeast(AudioDiskCache.MIN_AUDIO_CACHE_BYTES)
                            controller.container.settingsStore.update { it.copy(audioCacheLimitBytes = bytes) }
                        },
                        onValueChangeFinished = {
                            scope.launch {
                                controller.container.audioDiskCache.enforceLimit()
                                controller.refreshStorageUsage()
                            }
                        },
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        LinerButton(
                            onClick = { controller.clearCache(audio = true, covers = false, lyrics = false, metadata = false) },
                            variant = LinerButtonVariant.SECONDARY,
                            modifier = Modifier.weight(1f),
                        ) { BasicText("Clear Audio", style = typo.caption.copy(color = colors.textPrimary)) }
                        LinerButton(
                            onClick = { controller.clearCache(audio = true, covers = true, lyrics = true, metadata = true) },
                            variant = LinerButtonVariant.DANGER,
                            modifier = Modifier.weight(1f),
                        ) { BasicText("Clear All Cache", style = typo.caption.copy(color = colors.accentPrimary)) }
                    }
                }
            }

            "Account" -> item {
                SettingsCard {
                    val user = session?.user
                    if (user != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CoverImage(url = user.avatarUrl, circle = true, modifier = Modifier.size(50.dp))
                            Column(Modifier.weight(1f)) {
                                BasicText(user.displayName ?: user.username ?: "Account", style = typo.title.copy(color = colors.textPrimary))
                                BasicText(user.email, style = typo.caption.copy(color = colors.textTertiary))
                            }
                        }
                        LinerButton(
                            onClick = { controller.navigate(AppRoute.Profile(user.username ?: user.id)) },
                            variant = LinerButtonVariant.SECONDARY,
                            modifier = Modifier.fillMaxWidth(),
                        ) { BasicText("Open My Profile", style = typo.label.copy(color = colors.textPrimary)) }

                        if (social.connections.isNotEmpty()) {
                            BasicText("Connected Accounts", style = typo.title.copy(color = colors.textPrimary))
                            social.connections.forEach { conn ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        BasicText(
                                            conn.provider.replaceFirstChar { it.uppercase() },
                                            style = typo.body.copy(color = colors.textPrimary, fontWeight = FontWeight.Medium),
                                        )
                                        BasicText(
                                            conn.account?.let { it.displayName ?: "@${it.username}" } ?: "Not linked",
                                            style = typo.caption.copy(color = colors.textTertiary),
                                        )
                                    }
                                    BasicText(
                                        if (conn.account != null) "Linked" else "Available",
                                        style = typo.caption.copy(color = if (conn.account != null) Color(0xFF22C55E) else colors.textTertiary),
                                    )
                                }
                            }
                        }

                        if (social.sessions.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BasicText("Active Devices (${social.sessions.size})", style = typo.title.copy(color = colors.textPrimary))
                                if (social.sessions.any { !it.current }) {
                                    BasicText(
                                        "Sign out others",
                                        style = typo.caption.copy(color = colors.accentPrimary, fontWeight = FontWeight.Medium),
                                        modifier = Modifier.clickable { controller.endOtherAccountSessions() },
                                    )
                                }
                            }
                            social.sessions.forEach { s ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        BasicText(
                                            s.device.displayLabel,
                                            style = typo.body.copy(color = colors.textPrimary),
                                        )
                                        BasicText(
                                            if (s.current) "Current session" else s.lastActiveAt.take(10),
                                            style = typo.caption.copy(color = colors.textTertiary),
                                        )
                                    }
                                    if (!s.current) {
                                        LinerButton(
                                            onClick = {
                                                scope.launch {
                                                    runCatching { controller.container.endpoints.endAccountSession(s.id) }
                                                    controller.refreshSocial()
                                                }
                                            },
                                            variant = LinerButtonVariant.GHOST,
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { BasicText("Revoke", style = typo.caption.copy(color = colors.accentPrimary)) }
                                    }
                                }
                            }
                        }

                        if (social.hiddenItems.isNotEmpty()) {
                            BasicText("Hidden from Recommendations (${social.hiddenItems.size})", style = typo.title.copy(color = colors.textPrimary))
                            social.hiddenItems.take(8).forEach { h ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BasicText(
                                        "${h.track.title} — ${h.track.artistLine}",
                                        style = typo.caption.copy(color = colors.textSecondary),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    LinerButton(
                                        onClick = { controller.unhideFromRecommendations(h.id) },
                                        variant = LinerButtonVariant.GHOST,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    ) { BasicText("Unhide", style = typo.caption.copy(color = colors.accentBrandText)) }
                                }
                            }
                        }

                        LinerButton(
                            onClick = { controller.signOut() },
                            variant = LinerButtonVariant.DANGER,
                            modifier = Modifier.fillMaxWidth(),
                        ) { BasicText("Sign out", style = typo.label.copy(color = colors.accentPrimary, fontWeight = FontWeight.SemiBold)) }
                    } else {
                        BasicText("Not signed in", style = typo.title.copy(color = colors.textPrimary))
                        BasicText(
                            "Sign in to sync your likes, playlists, My Wave, friends, and listening history.",
                            style = typo.body.copy(color = colors.textSecondary),
                        )
                        LinerButton(
                            onClick = { controller.exitGuestMode() },
                            modifier = Modifier.fillMaxWidth(),
                        ) { BasicText("Sign In / Create Account", style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold)) }
                    }
                }
            }

            else -> item {
                SettingsCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        LinerBrandLogo(tint = colors.accentBrandText, width = 34.dp)
                        Column {
                            BasicText("Liner for Android", style = typo.heading.copy(color = colors.textPrimary))
                            BasicText("Version ${BuildConfig.APP_VERSION} • 1:1 Native Kotlin Port", style = typo.caption.copy(color = colors.textTertiary))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        BasicText("API Endpoint", style = typo.body.copy(color = colors.textSecondary))
                        BasicText(BuildConfig.API_BASE_URL, style = typo.mono.copy(color = colors.textPrimary))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        BasicText("API Status", style = typo.body.copy(color = colors.textSecondary))
                        BasicText(
                            if (apiHealthy) "Connected" else "Offline",
                            style = typo.mono.copy(color = if (apiHealthy) Color(0xFF22C55E) else colors.accentPrimary),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        BasicText("Realtime WebSocket", style = typo.body.copy(color = colors.textSecondary))
                        BasicText(
                            if (realtimeConnected) "Connected" else "Standby",
                            style = typo.mono.copy(color = if (realtimeConnected) Color(0xFF22C55E) else colors.textTertiary),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        BasicText("Request Signer", style = typo.body.copy(color = colors.textSecondary))
                        BasicText("signer.wasm (Chicory)", style = typo.mono.copy(color = colors.textPrimary))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        BasicText("Audio Engine", style = typo.body.copy(color = colors.textSecondary))
                        BasicText("Media3 ExoPlayer + 10-Band DSP", style = typo.mono.copy(color = colors.textPrimary))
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
            .clip(RoundedCornerShape(LinerRadii.Panel))
            .background(colors.bgElevated)
            .border(0.75.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.Panel))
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
    val typo = LinerTheme.typography
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            BasicText(title, style = typo.body.copy(color = colors.textPrimary, fontWeight = FontWeight.Medium))
            BasicText(subtitle, style = typo.caption.copy(color = colors.textTertiary))
        }
        LinerToggleSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
