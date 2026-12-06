package com.tryliner.mobile

import android.net.Uri
import com.tryliner.mobile.core.model.*
import com.tryliner.mobile.core.network.LinerApiClient
import com.tryliner.mobile.core.network.LinerApiException
import com.tryliner.mobile.core.player.AudioMath
import com.tryliner.mobile.core.storage.ImageUploadEncoder
import com.tryliner.mobile.core.storage.SearchHistoryEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant

sealed interface AppRoute {
    data object Home : AppRoute
    data object Library : AppRoute
    data object LikedSongs : AppRoute
    data class UserPlaylistDetail(val playlistId: String) : AppRoute
    data class Album(val albumId: String) : AppRoute
    data class CatalogPlaylist(val playlistId: String) : AppRoute
    data class ArtistDetail(val artistId: String, val nameHint: String? = null, val coverHint: String? = null) : AppRoute
    data object LocalTracks : AppRoute
    data object CachedTracks : AppRoute
    data object SavedOffline : AppRoute
    data class Profile(val userRef: String) : AppRoute
    data object Friends : AppRoute
    data object Settings : AppRoute
}

data class HomeFeedState(
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val waveStarting: Boolean = false,
    val dailyMixes: List<DailyMix> = emptyList(),
    val popularAlbums: List<PopularAlbum> = emptyList(),
    val listeningNow: List<PopularTrack> = emptyList(),
    val recentlyPlayed: List<HistoryItem> = emptyList(),
    val popularAllTime: List<PopularTrack> = emptyList(),
    val mostSaved: List<MostSavedItem> = emptyList(),
    val waveStyles: List<WaveStyle> = emptyList(),
    val error: String? = null,
)

data class LibraryState(
    val loading: Boolean = false,
    val playlists: List<UserPlaylist> = emptyList(),
    val likedTracks: List<Track> = emptyList(),
    val likedIds: Set<String> = emptySet(),
    val savedAlbums: List<SavedCollection> = emptyList(),
    val savedPlaylists: List<SavedCollection> = emptyList(),
    val savedArtists: List<SavedArtist> = emptyList(),
)

data class SearchState(
    val open: Boolean = false,
    val query: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
    val loading: Boolean = false,
    val results: List<SearchResultItem> = emptyList(),
    val history: List<SearchHistoryRecord> = emptyList(),
)

data class SocialState(
    val friends: List<Friend> = emptyList(),
    val incomingRequests: List<FriendRequest> = emptyList(),
    val outgoingRequests: List<FriendRequest> = emptyList(),
    val notifications: List<NotificationItem> = emptyList(),
    val unreadNotifications: Int = 0,
    val sessions: List<AccountSession> = emptyList(),
    val connections: List<AccountConnection> = emptyList(),
    val hiddenItems: List<HiddenItem> = emptyList(),
)

data class ToastMessage(
    val id: Long = System.nanoTime(),
    val text: String,
    val isError: Boolean = false,
)

sealed interface PendingOAuthState {
    val provider: String
    val attemptId: String
    val secret: String

    data class Waiting(
        override val provider: String,
        override val attemptId: String,
        override val secret: String,
    ) : PendingOAuthState

    data class LinkRequired(
        override val provider: String,
        override val attemptId: String,
        override val secret: String,
        val email: String,
        val hasPassword: Boolean,
        val canTakeOver: Boolean,
    ) : PendingOAuthState

    data class EmailRequired(
        override val provider: String,
        override val attemptId: String,
        override val secret: String,
        val emailHint: String?,
    ) : PendingOAuthState
}

/**
 * Coordinates all application-level flows, navigation backstack, Auth/OAuth, Library/Home/Search/Social/Settings
 * state, and deep links (`liner://`).
 */
class LinerAppController(
    val container: AppContainer,
) {
    private val scope = container.appScope
    private val endpoints = container.endpoints
    private val catalog = container.catalogService
    private val db = container.database
    private val json = LinerApiClient.DefaultJson

    val playerEngine get() = container.playerEngine
    val session: StateFlow<AuthTokens?> = container.apiClient.session

    private val _guestMode = MutableStateFlow(false)
    val guestMode: StateFlow<Boolean> = _guestMode.asStateFlow()

    private val _backStack = MutableStateFlow<List<AppRoute>>(listOf(AppRoute.Home))
    val backStack: StateFlow<List<AppRoute>> = _backStack.asStateFlow()
    val currentRoute: StateFlow<AppRoute> = _backStack.map { it.lastOrNull() ?: AppRoute.Home }
        .stateIn(scope, SharingStarted.Eagerly, AppRoute.Home)
    val canGoBack: StateFlow<Boolean> = _backStack.map { it.size > 1 }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val _fullscreenPlayerOpen = MutableStateFlow(false)
    val fullscreenPlayerOpen: StateFlow<Boolean> = _fullscreenPlayerOpen.asStateFlow()

    private val _queueSheetOpen = MutableStateFlow(false)
    val queueSheetOpen: StateFlow<Boolean> = _queueSheetOpen.asStateFlow()

    private val _notificationsOpen = MutableStateFlow(false)
    val notificationsOpen: StateFlow<Boolean> = _notificationsOpen.asStateFlow()

    private val _activeTrackMenu = MutableStateFlow<Track?>(null)
    val activeTrackMenu: StateFlow<Track?> = _activeTrackMenu.asStateFlow()

    private val _addToPlaylistTrack = MutableStateFlow<Track?>(null)
    val addToPlaylistTrack: StateFlow<Track?> = _addToPlaylistTrack.asStateFlow()

    private val _createPlaylistOpen = MutableStateFlow(false)
    val createPlaylistOpen: StateFlow<Boolean> = _createPlaylistOpen.asStateFlow()

    private val _importModalOpen = MutableStateFlow(false)
    val importModalOpen: StateFlow<Boolean> = _importModalOpen.asStateFlow()

    private val _home = MutableStateFlow(HomeFeedState())
    val home: StateFlow<HomeFeedState> = _home.asStateFlow()

    private val _library = MutableStateFlow(LibraryState())
    val library: StateFlow<LibraryState> = _library.asStateFlow()
    val libraryState: StateFlow<LibraryState> get() = library

    val likedTrackIds: StateFlow<Set<String>> = _library.map { it.likedIds }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    private val _search = MutableStateFlow(SearchState())
    val search: StateFlow<SearchState> = _search.asStateFlow()

    private val _social = MutableStateFlow(SocialState())
    val social: StateFlow<SocialState> = _social.asStateFlow()

    private val _toast = MutableStateFlow<ToastMessage?>(null)
    val toast: StateFlow<ToastMessage?> = _toast.asStateFlow()

    private val _pendingOAuth = MutableStateFlow<PendingOAuthState?>(null)
    val pendingOAuth: StateFlow<PendingOAuthState?> = _pendingOAuth.asStateFlow()

    private val _connectingProvider = MutableStateFlow<String?>(null)
    val connectingProvider: StateFlow<String?> = _connectingProvider.asStateFlow()

    private val _storageUsage = MutableStateFlow(StorageUsageBreakdown())
    val storageUsage: StateFlow<StorageUsageBreakdown> = _storageUsage.asStateFlow()

    val localTracks: StateFlow<List<Track>> = container.localLibrary.observeLocalTracks()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val cachedTracks: StateFlow<List<Track>> = db.audioCacheDao().observeAll()
        .map { entries ->
            val meta = if (entries.isEmpty()) emptyMap() else {
                db.trackMetadataDao().getByIds(entries.map { it.trackId }).associateBy { it.id }
            }
            entries.mapNotNull { entry ->
                meta[entry.trackId]?.trackJson?.let { raw ->
                    runCatching { json.decodeFromString<Track>(raw) }.getOrNull()
                }
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val cachedTracksResolved: StateFlow<List<Track>> get() = cachedTracks

    val savedOfflineTracks: StateFlow<List<Track>> = db.savedOfflineDao().observeAll()
        .map { entries ->
            entries.mapNotNull { e ->
                runCatching { json.decodeFromString<Track>(e.trackJson) }.getOrNull()
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val savedOfflineTracksResolved: StateFlow<List<Track>> get() = savedOfflineTracks

    private var searchJob: Job? = null
    private var toastJob: Job? = null
    private var oauthPollJob: Job? = null
    private var connectionPollJob: Job? = null

    init {
        scope.launch {
            db.searchHistoryDao().observeRecent().collect { rows ->
                _search.update { st ->
                    st.copy(
                        history = rows.map {
                            SearchHistoryRecord(it.id, it.type, it.title, it.subtitle, it.coverUrl, it.explicit, it.durationMs, it.timestampMs)
                        },
                    )
                }
            }
        }

        scope.launch {
            container.realtimeClient.incomingNotifications.collect { (notif, unread) ->
                _social.update { st ->
                    st.copy(
                        notifications = listOf(notif) + st.notifications.filterNot { it.id == notif.id },
                        unreadNotifications = unread,
                    )
                }
                val text = when (notif.kind) {
                    "friend_request" -> "${notif.actor.label} sent you a friend request"
                    "friend_accepted" -> "${notif.actor.label} accepted your friend request"
                    else -> "New notification from ${notif.actor.label}"
                }
                showToast(text)
            }
        }

        scope.launch {
            container.apiClient.session.collect { auth ->
                if (auth != null) {
                    _guestMode.value = false
                    oauthPollJob?.cancel()
                    _pendingOAuth.value = null
                    container.apiClient.refreshEdgeKey()
                    container.realtimeClient.start()
                    refreshHome()
                    refreshLibrary()
                    refreshSocial()
                } else {
                    container.realtimeClient.stop()
                    _home.value = HomeFeedState()
                    _library.value = LibraryState()
                    _social.value = SocialState()
                }
            }
        }
    }

    // ---- Auth & Guest Mode ----

    fun continueAsGuest() {
        _guestMode.value = true
    }

    fun exitGuestMode() {
        _guestMode.value = false
    }

    fun login(email: String, password: String, onError: (String?) -> Unit) {
        scope.launch {
            runCatching { endpoints.login(email, password) }
                .onSuccess { onError(null) }
                .onFailure { onError(it.message ?: "Sign in failed") }
        }
    }

    fun register(
        email: String,
        password: String,
        username: String,
        displayName: String,
        onError: (String?) -> Unit,
    ) {
        scope.launch {
            runCatching { endpoints.register(email, password, username, displayName) }
                .onSuccess { onError(null) }
                .onFailure { onError(it.message ?: "Registration failed") }
        }
    }

    fun requestPasswordReset(email: String, onResult: (Int?, String?) -> Unit) {
        scope.launch {
            runCatching { endpoints.requestPasswordReset(email) }
                .onSuccess { res -> onResult(res.expiresInMinutes, null) }
                .onFailure { err -> onResult(null, err.message ?: "Could not send recovery link") }
        }
    }

    suspend fun checkUsernameAvailable(username: String): Boolean? {
        return runCatching { endpoints.checkUsername(username).available }.getOrNull()
    }

    fun startOAuthSignIn(provider: String, onOpenUrl: (String) -> Unit) {
        oauthPollJob?.cancel()
        _pendingOAuth.value = null
        oauthPollJob = scope.launch {
            try {
                val rawSecret = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val secret = rawSecret.joinToString("") { "%02x".format(it) }
                val secretHash = MessageDigest.getInstance("SHA-256")
                    .digest(secret.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }

                val start = endpoints.startProviderSignIn(provider, secretHash)
                _pendingOAuth.value = PendingOAuthState.Waiting(provider, start.attemptId, secret)
                onOpenUrl(start.authorizeUrl)

                // Poll attempt until completed or expired (up to 10 minutes, matching desktop WAIT_LIMIT_MS)
                repeat(300) {
                    delay(2_000L)
                    if (_pendingOAuth.value !is PendingOAuthState.Waiting) return@launch
                    val attempt = try {
                        endpoints.claimProviderSignIn(start.attemptId, secret)
                    } catch (e: LinerApiException) {
                        if (e.statusCode > 0) {
                            _pendingOAuth.value = null
                            showToast(oauthErrorMessage(e, provider), isError = true)
                            return@launch
                        }
                        return@repeat
                    } catch (_: Exception) {
                        return@repeat
                    }

                    if (attempt.tokens != null || attempt.status == "signed_in") {
                        _pendingOAuth.value = null
                        showToast("Signed in with ${provider.replaceFirstChar { it.uppercase() }}")
                        return@launch
                    }
                    when (attempt.status) {
                        "pending" -> Unit
                        "failed" -> {
                            _pendingOAuth.value = null
                            val why = attempt.reason ?: "failed"
                            showToast("OAuth sign-in $why", isError = true)
                            return@launch
                        }
                        "link_required" -> {
                            val link = attempt.link
                            if (link != null) {
                                _pendingOAuth.value = PendingOAuthState.LinkRequired(
                                    provider = provider,
                                    attemptId = start.attemptId,
                                    secret = secret,
                                    email = link.email.ifBlank { attempt.emailHint.orEmpty() },
                                    hasPassword = link.hasPassword,
                                    canTakeOver = link.canTakeOver,
                                )
                            } else {
                                _pendingOAuth.value = null
                                showToast("Account link failed — please try again", isError = true)
                            }
                            return@launch
                        }
                        "email_required" -> {
                            _pendingOAuth.value = PendingOAuthState.EmailRequired(
                                provider = provider,
                                attemptId = start.attemptId,
                                secret = secret,
                                emailHint = attempt.emailHint,
                            )
                            return@launch
                        }
                    }
                }
                if (_pendingOAuth.value is PendingOAuthState.Waiting) {
                    _pendingOAuth.value = null
                    showToast("Sign-in session expired. Please try again.", isError = true)
                }
            } catch (e: Exception) {
                _pendingOAuth.value = null
                showToast(oauthErrorMessage(e, provider), isError = true)
            }
        }
    }

    fun connectOAuthAccount(
        password: String? = null,
        takeOver: Boolean = false,
        onError: (String?) -> Unit,
    ) {
        val state = _pendingOAuth.value as? PendingOAuthState.LinkRequired ?: run {
            onError("Sign-in session expired. Please try again.")
            return
        }
        scope.launch {
            try {
                endpoints.connectProviderSignIn(
                    attemptId = state.attemptId,
                    secret = state.secret,
                    password = if (takeOver) null else password,
                    takeOver = if (takeOver) true else null,
                )
                _pendingOAuth.value = null
                onError(null)
                showToast("Linked ${state.provider.replaceFirstChar { it.uppercase() }} account")
            } catch (e: Exception) {
                onError(oauthErrorMessage(e, state.provider))
            }
        }
    }

    fun finishOAuthSignUp(
        email: String,
        onError: (String?) -> Unit,
    ) {
        val state = _pendingOAuth.value as? PendingOAuthState.EmailRequired ?: run {
            onError("Sign-in session expired. Please try again.")
            return
        }
        scope.launch {
            try {
                endpoints.finishProviderSignUp(
                    attemptId = state.attemptId,
                    secret = state.secret,
                    email = email.trim(),
                )
                _pendingOAuth.value = null
                onError(null)
                showToast("Account created with ${state.provider.replaceFirstChar { it.uppercase() }}")
            } catch (e: LinerApiException) {
                if (e.code == "EMAIL_ALREADY_USED") {
                    val next = runCatching {
                        endpoints.claimProviderSignIn(state.attemptId, state.secret)
                    }.getOrNull()
                    if (next?.status == "link_required" && next.link != null) {
                        _pendingOAuth.value = PendingOAuthState.LinkRequired(
                            provider = state.provider,
                            attemptId = state.attemptId,
                            secret = state.secret,
                            email = next.link.email.ifBlank { email.trim() },
                            hasPassword = next.link.hasPassword,
                            canTakeOver = next.link.canTakeOver,
                        )
                        onError(null)
                        return@launch
                    }
                }
                onError(oauthErrorMessage(e, state.provider))
            } catch (e: Exception) {
                onError(oauthErrorMessage(e, state.provider))
            }
        }
    }

    fun cancelOAuthSignIn() {
        oauthPollJob?.cancel()
        oauthPollJob = null
        _pendingOAuth.value = null
    }

    private fun oauthErrorMessage(error: Throwable, provider: String): String {
        val label = provider.replaceFirstChar { it.uppercase() }
        if (error is LinerApiException) {
            return when (error.code) {
                "WRONG_PASSWORD" -> "Incorrect password. Please try again."
                "PASSWORD_CHECKS_LIMITED" -> "Too many password attempts. Try again later."
                "ATTEMPT_NOT_FOUND" -> "Sign-in session expired. Please start again."
                "PROVIDER_ACCOUNT_TAKEN" -> "This $label account is already linked to another Liner user."
                "PROVIDER_NOT_CONFIGURED" -> "$label sign-in is currently unavailable."
                "ACCOUNT_BLOCKED" -> "This account is currently blocked."
                "INVALID_INPUT" -> "Enter a valid email address."
                "NETWORK_ACCOUNT_LIMIT" -> "Account creation limit reached for this network."
                else -> if (error.statusCode == 0) "Network error — check your connection." else error.message
            }
        }
        return error.message ?: "OAuth sign-in unavailable"
    }

    private fun updateSessionUser(transform: (AuthUser) -> AuthUser) {
        val current = container.apiClient.currentSession() ?: return
        container.apiClient.setSession(current.copy(user = transform(current.user)))
    }

    // ---- Account Management ----

    fun changeUsername(username: String, onResult: (String?) -> Unit) {
        scope.launch {
            runCatching { endpoints.changeUsername(username) }
                .onSuccess { updated ->
                    updateSessionUser { updated }
                    showToast("Username updated to @${updated.username ?: username.trim().lowercase()}")
                    onResult(null)
                }
                .onFailure { err ->
                    val msg = if (err is LinerApiException) {
                        when (err.code) {
                            "USERNAME_TAKEN" -> "That username is already taken."
                            "INVALID_USERNAME" -> "Username must be 3-30 lowercase letters, numbers, or underscores."
                            else -> err.message
                        }
                    } else {
                        err.message ?: "Could not update username"
                    }
                    onResult(msg)
                }
        }
    }

    fun changeEmail(email: String, password: String, onResult: (String?) -> Unit) {
        scope.launch {
            runCatching { endpoints.changeEmail(email.trim(), password) }
                .onSuccess { updated ->
                    updateSessionUser { updated }
                    showToast("Email updated")
                    onResult(null)
                }
                .onFailure { err ->
                    val msg = if (err is LinerApiException) {
                        when (err.code) {
                            "WRONG_PASSWORD" -> "Current password is incorrect."
                            "EMAIL_ALREADY_USED" -> "That email is already linked to another account."
                            "INVALID_INPUT" -> "Please enter a valid email address."
                            else -> err.message
                        }
                    } else {
                        err.message ?: "Could not update email"
                    }
                    onResult(msg)
                }
        }
    }

    fun changePassword(
        currentPassword: String?,
        newPassword: String,
        signOutOtherSessions: Boolean,
        onResult: (String?) -> Unit,
    ) {
        scope.launch {
            runCatching { endpoints.changePassword(currentPassword, newPassword, signOutOtherSessions) }
                .onSuccess {
                    updateSessionUser {
                        it.copy(hasPassword = true, passwordChangedAt = Instant.now().toString())
                    }
                    refreshSocial()
                    showToast(if (currentPassword == null) "Password set" else "Password updated")
                    onResult(null)
                }
                .onFailure { err ->
                    val msg = if (err is LinerApiException) {
                        when (err.code) {
                            "WRONG_PASSWORD" -> "Current password is incorrect."
                            "PASSWORD_CHECKS_LIMITED" -> "Too many attempts. Try again later."
                            else -> err.message
                        }
                    } else {
                        err.message ?: "Could not update password"
                    }
                    onResult(msg)
                }
        }
    }

    fun connectAccount(provider: String, onOpenUrl: (String) -> Unit) {
        connectionPollJob?.cancel()
        connectionPollJob = scope.launch {
            val label = provider.replaceFirstChar { it.uppercase() }
            try {
                _connectingProvider.value = provider
                val auth = endpoints.connectAccount(provider)
                onOpenUrl(auth.authorizeUrl)
                repeat(150) {
                    delay(2_000L)
                    if (_connectingProvider.value != provider) return@launch
                    val items = runCatching { endpoints.fetchConnections().items }.getOrNull() ?: return@repeat
                    _social.update { it.copy(connections = items) }
                    if (items.find { it.provider == provider }?.account != null) {
                        _connectingProvider.value = null
                        showToast("Connected $label")
                        return@launch
                    }
                }
                if (_connectingProvider.value == provider) {
                    _connectingProvider.value = null
                    showToast("$label connection timed out", isError = true)
                }
            } catch (e: Exception) {
                _connectingProvider.value = null
                val msg = if (e is LinerApiException && e.code == "PROVIDER_NOT_CONFIGURED") {
                    "$label connection is currently unavailable"
                } else {
                    e.message ?: "Could not connect $label"
                }
                showToast(msg, isError = true)
            }
        }
    }

    fun cancelConnectAccount() {
        connectionPollJob?.cancel()
        connectionPollJob = null
        _connectingProvider.value = null
    }

    fun disconnectAccount(provider: String, onResult: (String?) -> Unit = {}) {
        scope.launch {
            val label = provider.replaceFirstChar { it.uppercase() }
            runCatching { endpoints.disconnectAccount(provider) }
                .onSuccess {
                    refreshSocial()
                    showToast("Disconnected $label")
                    onResult(null)
                }
                .onFailure { err ->
                    val msg = if (err is LinerApiException && err.code == "LAST_SIGN_IN_METHOD") {
                        "Set a password or link another account before disconnecting $label."
                    } else {
                        err.message ?: "Could not disconnect $label"
                    }
                    showToast(msg, isError = true)
                    onResult(msg)
                }
        }
    }

    fun deleteAccount(password: String? = null, confirmation: String? = null, onResult: (String?) -> Unit) {
        scope.launch {
            runCatching { endpoints.deleteAccount(password = password, confirmation = confirmation) }
                .onSuccess {
                    container.playerEngine.pause()
                    container.apiClient.setSession(null)
                    _guestMode.value = false
                    _backStack.value = listOf(AppRoute.Home)
                    _fullscreenPlayerOpen.value = false
                    showToast("Account deleted")
                    onResult(null)
                }
                .onFailure { err ->
                    val msg = if (err is LinerApiException && err.code == "WRONG_PASSWORD") {
                        "Current password is incorrect."
                    } else {
                        err.message ?: "Could not delete account"
                    }
                    onResult(msg)
                }
        }
    }

    // ---- Navigation ----

    fun navigate(route: AppRoute) {
        _search.update { it.copy(open = false) }
        _fullscreenPlayerOpen.value = false
        _backStack.update { stack ->
            if (stack.lastOrNull() == route) stack else stack + route
        }
    }

    fun selectRootTab(route: AppRoute) {
        _search.update { it.copy(open = false) }
        _fullscreenPlayerOpen.value = false
        _backStack.value = listOf(route)
    }

    fun navigateBack(): Boolean {
        if (_fullscreenPlayerOpen.value) {
            _fullscreenPlayerOpen.value = false
            return true
        }
        if (_search.value.open) {
            closeSearch()
            return true
        }
        if (_activeTrackMenu.value != null) {
            _activeTrackMenu.value = null
            return true
        }
        if (_addToPlaylistTrack.value != null) {
            _addToPlaylistTrack.value = null
            return true
        }
        if (_queueSheetOpen.value) {
            _queueSheetOpen.value = false
            return true
        }
        if (_notificationsOpen.value) {
            _notificationsOpen.value = false
            return true
        }
        val stack = _backStack.value
        if (stack.size > 1) {
            _backStack.value = stack.dropLast(1)
            return true
        }
        return false
    }

    fun openFullscreenPlayer() {
        if (container.playerEngine.state.value.currentTrack != null) {
            _queueSheetOpen.value = false
            _search.update { it.copy(open = false) }
            _fullscreenPlayerOpen.value = true
        }
    }

    fun closeFullscreenPlayer() {
        _fullscreenPlayerOpen.value = false
    }

    fun toggleQueueSheet() {
        _queueSheetOpen.update { !it }
    }

    fun setQueueSheetOpen(open: Boolean) {
        _queueSheetOpen.value = open
    }

    fun setNotificationsOpen(open: Boolean) {
        _notificationsOpen.value = open
        if (open) refreshSocial()
    }

    fun openTrackMenu(track: Track) {
        _activeTrackMenu.value = track
    }

    fun closeTrackMenu() {
        _activeTrackMenu.value = null
    }

    fun openAddToPlaylist(track: Track) {
        _activeTrackMenu.value = null
        _addToPlaylistTrack.value = track
    }

    fun dismissAddToPlaylist() {
        _addToPlaylistTrack.value = null
    }

    fun setCreatePlaylistOpen(open: Boolean) {
        _createPlaylistOpen.value = open
    }

    fun setImportModalOpen(open: Boolean) {
        _importModalOpen.value = open
    }

    fun handleDeepLink(uri: Uri) {
        val host = uri.host.orEmpty()
        val pathSegs = uri.pathSegments.orEmpty()
        when (host) {
            "playlist" -> pathSegs.firstOrNull()?.let { navigate(AppRoute.UserPlaylistDetail(it)) }
            "artist" -> pathSegs.firstOrNull()?.let { navigate(AppRoute.ArtistDetail(it)) }
            "album", "collection" -> pathSegs.firstOrNull()?.let { navigate(AppRoute.Album(it)) }
            "catalog-playlist" -> pathSegs.firstOrNull()?.let { navigate(AppRoute.CatalogPlaylist(it)) }
            "profile", "u", "user" -> pathSegs.firstOrNull()?.let { navigate(AppRoute.Profile(it)) }
            "track" -> pathSegs.firstOrNull()?.let { tid ->
                scope.launch {
                    val track = runCatching { container.ytMusic.getTrack(tid) }.getOrNull()
                    if (track != null) container.playerEngine.playTrack(track)
                }
            }
        }
    }

    // ---- Toasts ----

    fun showToast(text: String, isError: Boolean = false) {
        toastJob?.cancel()
        _toast.value = ToastMessage(text = text, isError = isError)
        toastJob = scope.launch {
            delay(3_200L)
            _toast.value = null
        }
    }

    // ---- Home Feed & My Wave ----

    fun refreshHome() {
        if (session.value == null) return
        scope.launch {
            _home.update { it.copy(loading = true, error = null) }
            try {
                coroutineScope {
                    val mixesDef = async {
                        runCatching {
                            val res = endpoints.getDailyMixes()
                            val allTracks = catalog.hydrateTracks(res.items.flatMap { it.tracks })
                            var cursor = 0
                            res.items.map { mix ->
                                val slice = allTracks.subList(cursor, (cursor + mix.tracks.size).coerceAtMost(allTracks.size))
                                cursor += mix.tracks.size
                                mix.copy(tracks = slice)
                            }
                        }.getOrDefault(emptyList())
                    }
                    val albumsDef = async { runCatching { endpoints.getPopularAlbums("7d", 20).items }.getOrDefault(emptyList()) }
                    val nowDef = async { runCatching { endpoints.getPopularTracks("24h", 20).items }.getOrDefault(emptyList()) }
                    val recentDef = async { runCatching { endpoints.getHistory(limit = 20).items }.getOrDefault(emptyList()) }
                    val allTimeDef = async { runCatching { endpoints.getPopularTracks("all", 20).items }.getOrDefault(emptyList()) }
                    val savedDef = async { runCatching { endpoints.getMostSaved("all", 20).items }.getOrDefault(emptyList()) }
                    val waveDef = async { runCatching { endpoints.getWaveStyles() }.getOrDefault(emptyList()) }

                    _home.value = HomeFeedState(
                        loading = false,
                        loadedOnce = true,
                        waveStarting = _home.value.waveStarting,
                        dailyMixes = mixesDef.await(),
                        popularAlbums = albumsDef.await(),
                        listeningNow = nowDef.await(),
                        recentlyPlayed = recentDef.await().distinctBy { it.track.id },
                        popularAllTime = allTimeDef.await(),
                        mostSaved = savedDef.await(),
                        waveStyles = waveDef.await(),
                    )
                }
            } catch (e: Exception) {
                _home.update { it.copy(loading = false, loadedOnce = true, error = e.message) }
            }
        }
    }

    fun loadWaveStyles() {
        if (session.value == null) return
        scope.launch {
            val styles = runCatching { endpoints.getWaveStyles() }.getOrDefault(emptyList())
            if (styles.isNotEmpty()) {
                _home.update { it.copy(waveStyles = styles) }
            }
        }
    }

    fun startOrToggleMyWave(
        styleId: String? = container.settingsStore.state.value.waveStyleId,
        discovery: WaveDiscovery = container.settingsStore.state.value.waveDiscovery,
    ) {
        if (session.value == null) {
            showToast("Sign in to use My Wave personalized radio", isError = true)
            return
        }
        val st = playerEngine.state.value
        val curSettings = container.settingsStore.state.value
        if (AudioMath.isWaveContext(st.playbackContext) &&
            styleId == curSettings.waveStyleId &&
            discovery == curSettings.waveDiscovery
        ) {
            playerEngine.togglePlayPause()
            return
        }
        scope.launch {
            _home.update { it.copy(waveStarting = true) }
            container.settingsStore.update { it.copy(waveStyleId = styleId, waveDiscovery = discovery) }
            val result = playerEngine.startWave(styleId, discovery)
            _home.update { it.copy(waveStarting = false) }
            result.onFailure { err ->
                val msg = if (err is LinerApiException && err.code == "WAVE_NO_TASTE") {
                    "Listen to a few more tracks to unlock My Wave"
                } else {
                    err.message ?: "My Wave is unavailable right now"
                }
                showToast(msg, isError = true)
            }
        }
    }

    // ---- Library, Likes & Playlists ----

    fun refreshLibrary() {
        if (session.value == null) return
        scope.launch {
            _library.update { it.copy(loading = true) }
            coroutineScope {
                val plDef = async { runCatching { endpoints.listPlaylists().items }.getOrDefault(emptyList()) }
                val likesDef = async {
                    runCatching {
                        val all = mutableListOf<Track>()
                        var cursor: String? = null
                        repeat(5) {
                            val page = endpoints.listLikedTracks(100, cursor)
                            all.addAll(page.items.map { it.track })
                            cursor = page.nextCursor
                            if (cursor == null) return@repeat
                        }
                        all
                    }.getOrDefault(emptyList())
                }
                val albumsDef = async { runCatching { endpoints.listSavedAlbums().items }.getOrDefault(emptyList()) }
                val savedPlDef = async { runCatching { endpoints.listSavedPlaylists().items }.getOrDefault(emptyList()) }
                val artistsDef = async { runCatching { endpoints.listSavedArtists().items }.getOrDefault(emptyList()) }

                val likes = likesDef.await()
                _library.value = LibraryState(
                    loading = false,
                    playlists = plDef.await(),
                    likedTracks = likes,
                    likedIds = likes.map { it.id }.toSet(),
                    savedAlbums = albumsDef.await(),
                    savedPlaylists = savedPlDef.await(),
                    savedArtists = artistsDef.await(),
                )
            }
        }
    }

    fun isTrackLiked(trackId: String?): Boolean = trackId != null && trackId in _library.value.likedIds

    fun toggleLike(track: Track) {
        if (track.isLocal) {
            showToast("Local tracks stay on this device")
            return
        }
        if (session.value == null) {
            showToast("Sign in to like tracks", isError = true)
            return
        }
        val wasLiked = track.id in _library.value.likedIds
        _library.update { st ->
            if (wasLiked) {
                st.copy(
                    likedIds = st.likedIds - track.id,
                    likedTracks = st.likedTracks.filterNot { it.id == track.id },
                )
            } else {
                st.copy(
                    likedIds = st.likedIds + track.id,
                    likedTracks = listOf(track) + st.likedTracks.filterNot { it.id == track.id },
                )
            }
        }
        scope.launch {
            try {
                if (wasLiked) {
                    endpoints.unlikeTrack(track.id)
                } else {
                    endpoints.likeTrack(track.id, waveBatchId = playerEngine.waveBatchIdForTrack(track.id))
                }
            } catch (e: Exception) {
                showToast(e.message ?: "Failed to update like", isError = true)
                refreshLibrary()
            }
        }
    }

    fun createPlaylist(title: String, description: String?, isPublic: Boolean, onCreated: (UserPlaylist) -> Unit = {}) {
        scope.launch {
            try {
                val created = endpoints.createPlaylist(title, description, isPublic)
                _library.update { it.copy(playlists = listOf(created) + it.playlists) }
                _createPlaylistOpen.value = false
                showToast("Created \"${created.title}\"")
                onCreated(created)
            } catch (e: Exception) {
                showToast(e.message ?: "Could not create playlist", isError = true)
            }
        }
    }

    fun updatePlaylist(
        playlistId: String,
        title: String?,
        description: String?,
        isPublic: Boolean,
        onUpdated: (UserPlaylist) -> Unit = {},
    ) {
        scope.launch {
            try {
                var updated = endpoints.updatePlaylist(playlistId, title, description)
                if (updated.isPublic != isPublic) {
                    updated = endpoints.setPlaylistVisibility(playlistId, isPublic)
                }
                _library.update { st ->
                    st.copy(playlists = st.playlists.map { if (it.id == playlistId) updated else it })
                }
                showToast("Playlist updated")
                onUpdated(updated)
            } catch (e: Exception) {
                showToast(e.message ?: "Update failed", isError = true)
            }
        }
    }

    fun copyPlaylist(playlistId: String) {
        scope.launch {
            try {
                val copied = endpoints.copyPlaylist(playlistId)
                _library.update { it.copy(playlists = listOf(copied) + it.playlists) }
                showToast("Copied \"${copied.title}\" to your library")
            } catch (e: Exception) {
                showToast(e.message ?: "Could not copy playlist", isError = true)
            }
        }
    }

    fun addTrackToPlaylist(playlist: UserPlaylist, track: Track) {
        scope.launch {
            try {
                val res = endpoints.addPlaylistTracks(playlist.id, listOf(track.id))
                _library.update { st ->
                    st.copy(playlists = st.playlists.map { if (it.id == playlist.id) res.playlist else it })
                }
                _addToPlaylistTrack.value = null
                val msg = if (res.duplicates > 0) "Already in \"${playlist.title}\"" else "Added to \"${playlist.title}\""
                showToast(msg)
            } catch (e: Exception) {
                showToast(e.message ?: "Could not add track", isError = true)
            }
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, itemId: String, onRemoved: () -> Unit = {}) {
        scope.launch {
            try {
                endpoints.removePlaylistItem(playlistId, itemId)
                refreshLibrary()
                showToast("Removed from playlist")
                onRemoved()
            } catch (e: Exception) {
                showToast(e.message ?: "Could not remove track", isError = true)
            }
        }
    }

    fun movePlaylistItem(
        playlistId: String,
        itemId: String,
        beforeItemId: String?,
        revision: Int,
        onResult: (UserPlaylist?, String?) -> Unit,
    ) {
        scope.launch {
            try {
                val updated = endpoints.movePlaylistItem(playlistId, itemId, beforeItemId, revision)
                _library.update { st ->
                    st.copy(playlists = st.playlists.map { if (it.id == playlistId) updated else it })
                }
                onResult(updated, null)
            } catch (e: Exception) {
                val msg = if (e is LinerApiException && e.statusCode == 409) {
                    "Playlist changed elsewhere — refreshing order"
                } else {
                    e.message ?: "Could not reorder track"
                }
                showToast(msg, isError = true)
                onResult(null, msg)
            }
        }
    }

    fun uploadPlaylistCover(
        playlistId: String,
        uri: Uri,
        onResult: (UserPlaylist?, String?) -> Unit = { _, _ -> },
    ) {
        scope.launch {
            try {
                val encoded = ImageUploadEncoder.encodeSquareWebpFromUri(container.context, uri)
                val updated = endpoints.uploadPlaylistCover(playlistId, encoded.bytes, encoded.contentType)
                _library.update { st ->
                    st.copy(playlists = st.playlists.map { if (it.id == playlistId) updated else it })
                }
                showToast("Playlist cover updated")
                onResult(updated, null)
            } catch (e: Exception) {
                val msg = e.message ?: "Could not upload playlist cover"
                showToast(msg, isError = true)
                onResult(null, msg)
            }
        }
    }

    fun removePlaylistCover(
        playlistId: String,
        onResult: (UserPlaylist?, String?) -> Unit = { _, _ -> },
    ) {
        scope.launch {
            try {
                val updated = endpoints.removePlaylistCover(playlistId)
                _library.update { st ->
                    st.copy(playlists = st.playlists.map { if (it.id == playlistId) updated else it })
                }
                showToast("Playlist cover removed")
                onResult(updated, null)
            } catch (e: Exception) {
                val msg = e.message ?: "Could not remove playlist cover"
                showToast(msg, isError = true)
                onResult(null, msg)
            }
        }
    }

    fun uploadProfileAvatar(
        uri: Uri,
        onResult: (String?, String?) -> Unit = { _, _ -> },
    ) {
        scope.launch {
            try {
                val encoded = ImageUploadEncoder.encodeSquareWebpFromUri(container.context, uri)
                val image = endpoints.uploadProfileAvatar(encoded.bytes, encoded.contentType)
                updateSessionUser { it.copy(avatarUrl = image.url) }
                showToast("Avatar updated")
                onResult(image.url, null)
            } catch (e: Exception) {
                val msg = e.message ?: "Could not upload avatar"
                showToast(msg, isError = true)
                onResult(null, msg)
            }
        }
    }

    fun removeProfileAvatar(onResult: (Boolean) -> Unit = {}) {
        scope.launch {
            runCatching { endpoints.removeMedia("avatar") }
                .onSuccess {
                    updateSessionUser { it.copy(avatarUrl = null) }
                    showToast("Avatar removed")
                    onResult(true)
                }
                .onFailure {
                    showToast(it.message ?: "Could not remove avatar", isError = true)
                    onResult(false)
                }
        }
    }

    fun deletePlaylist(playlistId: String, onDeleted: () -> Unit = { navigateBack() }) {
        scope.launch {
            try {
                endpoints.deletePlaylist(playlistId)
                _library.update { st -> st.copy(playlists = st.playlists.filterNot { it.id == playlistId }) }
                showToast("Playlist deleted")
                onDeleted()
            } catch (e: Exception) {
                showToast(e.message ?: "Delete failed", isError = true)
            }
        }
    }

    fun importExternalPlaylist(preview: ImportedPlaylistPreview) {
        scope.launch {
            val trackIds = preview.tracks.mapNotNull { it.matchedTrack?.id }
            if (trackIds.isEmpty()) {
                showToast("No matching tracks found to import", isError = true)
                return@launch
            }
            try {
                val pl = endpoints.createPlaylist(preview.title, preview.description, false)
                endpoints.addPlaylistTracks(pl.id, trackIds)
                refreshLibrary()
                _importModalOpen.value = false
                showToast("Imported ${trackIds.size} tracks into \"${pl.title}\"")
            } catch (e: Exception) {
                showToast(e.message ?: "Import failed", isError = true)
            }
        }
    }

    fun toggleSaveCollection(kind: String, id: String, currentlySaved: Boolean) {
        if (session.value == null) {
            showToast("Sign in to save items to your library", isError = true)
            return
        }
        scope.launch {
            try {
                if (currentlySaved) endpoints.removeCollection(kind, id) else endpoints.saveCollection(kind, id)
                refreshLibrary()
                showToast(if (currentlySaved) "Removed from library" else "Saved to library")
            } catch (e: Exception) {
                showToast(e.message ?: "Update failed", isError = true)
            }
        }
    }

    fun downloadTrackOffline(track: Track) {
        scope.launch {
            showToast("Saving \"${track.title}\" offline...")
            val result = runCatching {
                val resolved = container.streamResolver.resolve(track, container.settingsStore.state.value.audioQuality)
                if (resolved.isHls) {
                    return@runCatching "hls"
                }
                val saved = container.audioDiskCache.saveTrackOffline(
                    track = track,
                    sourceUrl = resolved.uri,
                    mimeType = resolved.mimeType,
                    headers = resolved.headers,
                    isHls = resolved.isHls,
                )
                if (saved) "ok" else "fail"
            }.getOrDefault("fail")
            when (result) {
                "ok" -> showToast("Saved offline")
                "hls" -> showToast("HLS streams cannot be saved offline", isError = true)
                else -> showToast("Offline save failed", isError = true)
            }
            refreshStorageUsage()
        }
    }

    fun removeSavedOfflineTrack(trackId: String) {
        scope.launch {
            container.audioDiskCache.removeSavedOffline(trackId)
            refreshStorageUsage()
            showToast("Removed offline download")
        }
    }

    fun removeCachedTrack(trackId: String) {
        scope.launch {
            container.audioDiskCache.removeCachedTrack(trackId)
            refreshStorageUsage()
            showToast("Removed from audio cache")
        }
    }

    fun removeLocalTrack(trackId: String) {
        scope.launch {
            container.localLibrary.removeLocalTrack(trackId)
            refreshStorageUsage()
            showToast("Removed local track")
        }
    }

    fun endOtherAccountSessions() {
        scope.launch {
            runCatching { endpoints.endOtherAccountSessions() }
                .onSuccess {
                    showToast("Signed out all other devices")
                    refreshSocial()
                }
                .onFailure { showToast(it.message ?: "Could not revoke sessions", isError = true) }
        }
    }

    fun importLocalFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val count = container.localLibrary.importAudioUris(uris)
            showToast(if (count > 0) "Imported $count local track(s)" else "No new tracks imported")
            refreshStorageUsage()
        }
    }

    fun clearAllLocalTracks() {
        scope.launch {
            container.localLibrary.removeAllLocalTracks()
            refreshStorageUsage()
            showToast("Removed all imported local tracks")
        }
    }

    fun reportLyrics(track: Track, reason: String, note: String?) {
        scope.launch {
            val ok = container.lyricsRepository.reportCurrentLyrics(track, reason, note)
            showToast(if (ok) "Thanks! Lyrics report submitted" else "Could not submit report", isError = !ok)
        }
    }

    fun hideTrackFromRecommendations(track: Track) {
        scope.launch {
            val waveBatchId = playerEngine.waveBatchIdForTrack(track.id)
            runCatching { endpoints.hideFromRecommendations("track", track.id, waveBatchId = waveBatchId) }
                .onSuccess {
                    showToast("Hidden \"${track.title}\" from recommendations")
                    refreshSocial()
                }
                .onFailure { showToast(it.message ?: "Failed to hide track", isError = true) }
        }
    }

    fun unhideFromRecommendations(hiddenId: String) {
        scope.launch {
            runCatching { endpoints.unhideFromRecommendations(hiddenId) }
                .onSuccess { refreshSocial() }
        }
    }

    // ---- Search ----

    fun openSearch() {
        _search.update { it.copy(open = true) }
    }

    fun closeSearch() {
        _search.update { it.copy(open = false) }
    }

    fun updateSearchQuery(query: String) {
        _search.update { it.copy(query = query) }
        triggerDebouncedSearch()
    }

    fun updateSearchFilter(filter: SearchFilter) {
        _search.update { it.copy(filter = filter) }
        triggerDebouncedSearch(immediate = true)
    }

    private fun triggerDebouncedSearch(immediate: Boolean = false) {
        searchJob?.cancel()
        val q = _search.value.query.trim()
        if (q.length < 2) {
            _search.update { it.copy(results = emptyList(), loading = false) }
            return
        }
        searchJob = scope.launch {
            if (!immediate) delay(300L)
            _search.update { it.copy(loading = true) }
            val items = runCatching { catalog.search(q, _search.value.filter) }.getOrDefault(emptyList())
            _search.update { it.copy(results = items, loading = false) }
        }
    }

    fun recordSearchSelection(item: SearchResultItem) {
        scope.launch {
            val entity = when (item) {
                is SearchResultItem.TrackHit -> SearchHistoryEntity(
                    id = item.track.id,
                    type = "track",
                    title = item.track.title,
                    subtitle = item.track.artistLine,
                    coverUrl = item.track.coverUrl,
                    explicit = item.track.explicit == true,
                    durationMs = item.track.durationMs,
                    timestampMs = System.currentTimeMillis(),
                )
                is SearchResultItem.ArtistHit -> SearchHistoryEntity(
                    id = item.id,
                    type = "artist",
                    title = item.name,
                    subtitle = item.subtitle ?: "Artist",
                    coverUrl = item.cover?.url.orEmpty(),
                    explicit = false,
                    durationMs = null,
                    timestampMs = System.currentTimeMillis(),
                )
                is SearchResultItem.AlbumHit -> SearchHistoryEntity(
                    id = item.id,
                    type = "album",
                    title = item.title,
                    subtitle = item.artists.joinToString(", ") { it.name },
                    coverUrl = item.cover?.url.orEmpty(),
                    explicit = false,
                    durationMs = null,
                    timestampMs = System.currentTimeMillis(),
                )
                is SearchResultItem.PlaylistHit -> SearchHistoryEntity(
                    id = item.id,
                    type = if (item.isUserPlaylist) "user_playlist" else "playlist",
                    title = item.title,
                    subtitle = item.author ?: "Playlist",
                    coverUrl = item.cover?.url.orEmpty(),
                    explicit = false,
                    durationMs = null,
                    timestampMs = System.currentTimeMillis(),
                )
                is SearchResultItem.ProfileHit -> SearchHistoryEntity(
                    id = item.profile.id,
                    type = "profile",
                    title = item.profile.displayName ?: item.profile.username.orEmpty(),
                    subtitle = item.profile.username?.let { "@$it" }.orEmpty(),
                    coverUrl = item.profile.avatarUrl.orEmpty(),
                    explicit = false,
                    durationMs = null,
                    timestampMs = System.currentTimeMillis(),
                )
            }
            db.searchHistoryDao().upsert(entity)
        }
    }

    fun removeSearchHistoryItem(id: String) {
        scope.launch { db.searchHistoryDao().delete(id) }
    }

    fun clearSearchHistory() {
        scope.launch { db.searchHistoryDao().deleteAll() }
    }

    // ---- Social, Friends, Notifications, Account ----

    fun refreshSocial() {
        if (session.value == null) return
        scope.launch {
            coroutineScope {
                val fDef = async { runCatching { endpoints.listFriends().items }.getOrDefault(emptyList()) }
                val inDef = async { runCatching { endpoints.listFriendRequests("incoming").items }.getOrDefault(emptyList()) }
                val outDef = async { runCatching { endpoints.listFriendRequests("outgoing").items }.getOrDefault(emptyList()) }
                val nDef = async { runCatching { endpoints.listNotifications() }.getOrNull() }
                val sDef = async { runCatching { endpoints.fetchAccountSessions().items }.getOrDefault(emptyList()) }
                val cDef = async { runCatching { endpoints.fetchConnections().items }.getOrDefault(emptyList()) }
                val hDef = async { runCatching { endpoints.listHidden() }.getOrDefault(emptyList()) }

                val friends = fDef.await()
                val notifPage = nDef.await()
                _social.value = SocialState(
                    friends = friends,
                    incomingRequests = inDef.await(),
                    outgoingRequests = outDef.await(),
                    notifications = notifPage?.items.orEmpty(),
                    unreadNotifications = notifPage?.unreadCount ?: 0,
                    sessions = sDef.await(),
                    connections = cDef.await(),
                    hiddenItems = hDef.await(),
                )
                friends.forEach { container.realtimeClient.watchUser(it.user.id) }
            }
        }
    }

    fun acceptFriendRequest(userId: String) {
        scope.launch {
            runCatching { endpoints.acceptFriendRequest(userId) }
                .onSuccess { showToast("Friend request accepted"); refreshSocial() }
                .onFailure { showToast(it.message ?: "Failed", isError = true) }
        }
    }

    fun cancelFriendRequest(userId: String) {
        scope.launch {
            runCatching { endpoints.cancelFriendRequest(userId) }
                .onSuccess { showToast("Friend request canceled"); refreshSocial() }
                .onFailure { showToast(it.message ?: "Failed", isError = true) }
        }
    }

    fun sendFriendRequest(userId: String) {
        scope.launch {
            runCatching { endpoints.sendFriendRequest(userId) }
                .onSuccess { showToast("Friend request sent"); refreshSocial() }
                .onFailure { showToast(it.message ?: "Failed", isError = true) }
        }
    }

    fun removeFriend(userId: String) {
        scope.launch {
            runCatching { endpoints.removeFriend(userId) }
                .onSuccess { showToast("Friend removed"); refreshSocial() }
                .onFailure { showToast(it.message ?: "Failed", isError = true) }
        }
    }

    fun markAllNotificationsRead() {
        scope.launch {
            runCatching { endpoints.markAllNotificationsRead() }
            val now = Instant.now().toString()
            _social.update { st ->
                st.copy(
                    notifications = st.notifications.map { if (it.readAt == null) it.copy(readAt = now) else it },
                    unreadNotifications = 0,
                )
            }
        }
    }

    fun markNotificationRead(id: String) {
        scope.launch {
            val target = _social.value.notifications.find { it.id == id }
            val wasUnread = target != null && target.readAt == null
            runCatching { endpoints.markNotificationRead(id) }
            val now = Instant.now().toString()
            _social.update { st ->
                st.copy(
                    notifications = st.notifications.map { if (it.id == id) it.copy(readAt = now) else it },
                    unreadNotifications = if (wasUnread) (st.unreadNotifications - 1).coerceAtLeast(0) else st.unreadNotifications,
                )
            }
        }
    }

    fun dismissNotification(id: String) {
        scope.launch {
            val target = _social.value.notifications.find { it.id == id }
            val wasUnread = target != null && target.readAt == null
            runCatching { endpoints.dismissNotification(id) }
            _social.update { st ->
                st.copy(
                    notifications = st.notifications.filterNot { it.id == id },
                    unreadNotifications = if (wasUnread) (st.unreadNotifications - 1).coerceAtLeast(0) else st.unreadNotifications,
                )
            }
        }
    }

    fun refreshStorageUsage() {
        scope.launch {
            _storageUsage.value = container.audioDiskCache.computeUsage()
        }
    }

    fun clearCache(audio: Boolean, covers: Boolean, lyrics: Boolean, metadata: Boolean) {
        scope.launch {
            container.audioDiskCache.clearCategories(audio, covers, lyrics, metadata)
            refreshStorageUsage()
            showToast("Selected caches cleared")
        }
    }

    fun signOut() {
        scope.launch {
            container.playerEngine.pause()
            container.apiClient.clearSessionAndLogout()
            _guestMode.value = false
            _backStack.value = listOf(AppRoute.Home)
            _fullscreenPlayerOpen.value = false
            showToast("Signed out")
        }
    }
}
