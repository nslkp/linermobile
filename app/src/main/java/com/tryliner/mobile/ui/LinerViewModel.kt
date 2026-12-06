package com.tryliner.mobile.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tryliner.mobile.core.AppContainer
import com.tryliner.mobile.core.model.*
import com.tryliner.mobile.core.network.LinerApiException
import com.tryliner.mobile.core.storage.SearchHistoryEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

sealed interface AppRoute {
    data object Home : AppRoute
    data object Library : AppRoute
    data class UserPlaylistRoute(val playlistId: String, val titleHint: String? = null) : AppRoute
    data class CatalogPlaylistRoute(val playlistId: String, val titleHint: String? = null) : AppRoute
    data class AlbumRoute(val albumId: String, val titleHint: String? = null) : AppRoute
    data class ArtistRoute(val artistId: String, val nameHint: String? = null) : AppRoute
    data object LocalTracks : AppRoute
    data object CachedTracks : AppRoute
    data object SavedLikes : AppRoute
    data class ProfileRoute(val ref: String) : AppRoute
    data object Friends : AppRoute
    data object Settings : AppRoute
}

data class HomeFeedState(
    val loading: Boolean = true,
    val error: String? = null,
    val dailyMixes: List<DailyMix> = emptyList(),
    val popularAlbums: List<PopularAlbum> = emptyList(),
    val listeningNow: List<PopularTrack> = emptyList(),
    val recentlyPlayed: List<HistoryItem> = emptyList(),
    val mostListened: List<PopularTrack> = emptyList(),
    val mostSaved: List<MostSavedItem> = emptyList(),
    val waveStyles: List<WaveStyle> = emptyList(),
    val waveStarting: Boolean = false,
)

data class LibraryUiState(
    val loading: Boolean = false,
    val likedTracks: List<LikedTrack> = emptyList(),
    val playlists: List<UserPlaylist> = emptyList(),
    val savedAlbums: List<SavedCollection> = emptyList(),
    val savedArtists: List<SavedArtist> = emptyList(),
    val savedPlaylists: List<SavedCollection> = emptyList(),
)

data class SearchUiState(
    val open: Boolean = false,
    val query: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
    val loading: Boolean = false,
    val results: List<SearchResultItem> = emptyList(),
)

data class ToastMessage(
    val text: String,
    val isError: Boolean = false,
)

class LinerViewModel(val container: AppContainer) : ViewModel() {
    val session = container.apiClient.session
    val playerState = container.playerEngine.state
    val lyricsState = container.lyricsRepository.state
    val settings = container.settingsStore.state
    val realtimeConnected = container.realtimeClient.connected
    val presences = container.realtimeClient.presences
    val connectionHealthy = container.apiClient.connectionHealthy

    val localTracks = container.localLibraryManager.observeLocalTracks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val cachedAudioEntities = container.database.audioCacheDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val savedOfflineEntities = container.database.savedOfflineDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val searchHistory = container.database.searchHistoryDao().observeRecent()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _backStack = MutableStateFlow<List<AppRoute>>(listOf(AppRoute.Home))
    val currentRoute: StateFlow<AppRoute> = _backStack.map { it.last() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppRoute.Home)
    val canGoBack: StateFlow<Boolean> = _backStack.map { it.size > 1 }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _fullscreenOpen = MutableStateFlow(false)
    val fullscreenOpen: StateFlow<Boolean> = _fullscreenOpen.asStateFlow()

    private val _queueOpen = MutableStateFlow(false)
    val queueOpen: StateFlow<Boolean> = _queueOpen.asStateFlow()

    private val _homeState = MutableStateFlow(HomeFeedState())
    val homeState: StateFlow<HomeFeedState> = _homeState.asStateFlow()

    private val _libraryState = MutableStateFlow(LibraryUiState())
    val libraryState: StateFlow<LibraryUiState> = _libraryState.asStateFlow()

    private val _likedIds = MutableStateFlow<Set<String>>(emptySet())
    val likedIds: StateFlow<Set<String>> = _likedIds.asStateFlow()

    private val _searchState = MutableStateFlow(SearchUiState())
    val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

    private val _toast = MutableStateFlow<ToastMessage?>(null)
    val toast: StateFlow<ToastMessage?> = _toast.asStateFlow()

    private val _unreadNotifications = MutableStateFlow(0)
    val unreadNotifications: StateFlow<Int> = _unreadNotifications.asStateFlow()

    private val _notifications = MutableStateFlow<List<NotificationItem>>(emptyList())
    val notifications: StateFlow<List<NotificationItem>> = _notifications.asStateFlow()

    private val _storageUsage = MutableStateFlow(StorageUsageBreakdown())
    val storageUsage: StateFlow<StorageUsageBreakdown> = _storageUsage.asStateFlow()

    private val _activeTrackMenu = MutableStateFlow<Track?>(null)
    val activeTrackMenu: StateFlow<Track?> = _activeTrackMenu.asStateFlow()

    private val _addToPlaylistTrack = MutableStateFlow<Track?>(null)
    val addToPlaylistTrack: StateFlow<Track?> = _addToPlaylistTrack.asStateFlow()

    private var searchDebounceJob: Job? = null
    private var toastJob: Job? = null

    init {
        viewModelScope.launch {
            session.collect { auth ->
                if (auth != null) {
                    container.apiClient.refreshEdgeKey()
                    container.realtimeClient.connect()
                    refreshHome()
                    refreshLibrary()
                    refreshNotifications()
                } else {
                    container.realtimeClient.disconnect()
                    _likedIds.value = emptySet()
                    _homeState.value = HomeFeedState(loading = false)
                    _libraryState.value = LibraryUiState()
                }
            }
        }

        viewModelScope.launch {
            container.realtimeClient.notifications.collect { (notif, unread) ->
                _unreadNotifications.value = unread
                _notifications.update { listOf(notif) + it.filterNot { n -> n.id == notif.id } }
            }
        }
    }

    // ---- Navigation ----

    fun navigate(route: AppRoute) {
        _searchState.update { it.copy(open = false) }
        _fullscreenOpen.value = false
        _backStack.update { stack ->
            if (route == AppRoute.Home || route == AppRoute.Library) {
                listOf(route)
            } else if (stack.lastOrNull() == route) {
                stack
            } else {
                stack + route
            }
        }
    }

    fun navigateBack(): Boolean {
        if (_fullscreenOpen.value) {
            _fullscreenOpen.value = false
            return true
        }
        if (_queueOpen.value) {
            _queueOpen.value = false
            return true
        }
        if (_searchState.value.open) {
            closeSearch()
            return true
        }
        val stack = _backStack.value
        if (stack.size > 1) {
            _backStack.value = stack.dropLast(1)
            return true
        }
        return false
    }

    fun openFullscreen() {
        if (playerState.value.currentTrack != null) {
            _fullscreenOpen.value = true
            _queueOpen.value = false
            _searchState.update { it.copy(open = false) }
        }
    }

    fun closeFullscreen() {
        _fullscreenOpen.value = false
    }

    fun toggleQueue() {
        _queueOpen.update { !it }
    }

    fun closeQueue() {
        _queueOpen.value = false
    }

    fun showToast(text: String, isError: Boolean = false) {
        toastJob?.cancel()
        _toast.value = ToastMessage(text, isError)
        toastJob = viewModelScope.launch {
            delay(2800L)
            _toast.value = null
        }
    }

    fun handleDeepLink(uri: Uri) {
        if (uri.scheme != "liner") return
        val host = uri.host.orEmpty()
        val seg = uri.pathSegments.firstOrNull().orEmpty()
        when (host) {
            "playlist" -> if (seg.isNotBlank()) navigate(AppRoute.UserPlaylistRoute(seg))
            "album" -> if (seg.isNotBlank()) navigate(AppRoute.AlbumRoute(seg))
            "artist" -> if (seg.isNotBlank()) navigate(AppRoute.ArtistRoute(seg))
            "profile", "user" -> if (seg.isNotBlank()) navigate(AppRoute.ProfileRoute(seg))
            "track" -> if (seg.isNotBlank()) {
                viewModelScope.launch {
                    val t = runCatching { container.ytMusicClient.getTrack(seg) }.getOrNull()
                    if (t != null) container.playerEngine.playTrack(t)
                }
            }
        }
    }

    // ---- Auth ----

    suspend fun login(email: String, password: String): Result<AuthTokens> = runCatching {
        container.endpoints.login(email, password)
    }

    suspend fun register(email: String, password: String, username: String, displayName: String): Result<AuthTokens> =
        runCatching {
            container.endpoints.register(email, password, username, displayName)
        }

    suspend fun requestPasswordReset(email: String): Result<RecoveryRequestAccepted> = runCatching {
        container.endpoints.requestPasswordReset(email)
    }

    suspend fun checkUsernameAvailable(username: String): UsernameAvailability? =
        runCatching { container.endpoints.checkUsername(username) }.getOrNull()

    fun signOut() {
        viewModelScope.launch {
            container.playerEngine.pause()
            container.apiClient.clearSessionAndLogout()
            _backStack.value = listOf(AppRoute.Home)
            showToast("Signed out")
        }
    }

    // ---- Home & Wave ----

    fun refreshHome() {
        if (session.value == null) return
        viewModelScope.launch {
            _homeState.update { it.copy(loading = true, error = null) }
            val mixesDef = async {
                runCatching {
                    val m = container.endpoints.getDailyMixes()
                    m.items.map { mix -> mix.copy(tracks = container.catalogService.hydrateTracks(mix.tracks)) }
                }.getOrDefault(emptyList())
            }
            val albumsDef = async {
                runCatching { container.endpoints.getPopularAlbums("7d", 20).items }.getOrDefault(emptyList())
            }
            val nowDef = async {
                runCatching { container.endpoints.getPopularTracks("24h", 20).items }.getOrDefault(emptyList())
            }
            val recentDef = async {
                runCatching { container.endpoints.getHistory(limit = 20).items }.getOrDefault(emptyList())
            }
            val allTimeDef = async {
                runCatching { container.endpoints.getPopularTracks("all", 20).items }.getOrDefault(emptyList())
            }
            val savedDef = async {
                runCatching { container.endpoints.getMostSaved("all", 20).items }.getOrDefault(emptyList())
            }

            _homeState.update {
                it.copy(
                    loading = false,
                    dailyMixes = mixesDef.await(),
                    popularAlbums = albumsDef.await(),
                    listeningNow = nowDef.await(),
                    recentlyPlayed = recentDef.await(),
                    mostListened = allTimeDef.await(),
                    mostSaved = savedDef.await(),
                )
            }
        }
    }

    fun loadWaveStyles() {
        viewModelScope.launch {
            val styles = runCatching { container.endpoints.getWaveStyles() }.getOrDefault(emptyList())
            _homeState.update { it.copy(waveStyles = styles) }
        }
    }

    fun startOrToggleMyWave(styleId: String? = settings.value.waveStyleId, discovery: WaveDiscovery = settings.value.waveDiscovery) {
        val st = playerState.value
        val isWave = com.tryliner.mobile.core.player.AudioMath.isWaveContext(st.playbackContext)
        if (isWave && styleId == settings.value.waveStyleId && discovery == settings.value.waveDiscovery) {
            container.playerEngine.togglePlayPause()
            return
        }
        viewModelScope.launch {
            _homeState.update { it.copy(waveStarting = true) }
            container.settingsStore.update { it.copy(waveStyleId = styleId, waveDiscovery = discovery) }
            val result = container.playerEngine.startWave(styleId, discovery)
            _homeState.update { it.copy(waveStarting = false) }
            result.onFailure { err ->
                val msg = if (err is LinerApiException && err.code == "WAVE_NO_TASTE") {
                    "Listen to a few more tracks to unlock My Wave"
                } else {
                    "My Wave is unavailable right now"
                }
                showToast(msg, isError = true)
            }
        }
    }

    // ---- Library & Playlists ----

    fun refreshLibrary() {
        if (session.value == null) return
        viewModelScope.launch {
            _libraryState.update { it.copy(loading = true) }
            val likesDef = async { runCatching { container.endpoints.listLikedTracks(100).items }.getOrDefault(emptyList()) }
            val plDef = async { runCatching { container.endpoints.listPlaylists().items }.getOrDefault(emptyList()) }
            val albumsDef = async { runCatching { container.endpoints.listSavedAlbums().items }.getOrDefault(emptyList()) }
            val artistsDef = async { runCatching { container.endpoints.listSavedArtists().items }.getOrDefault(emptyList()) }
            val savedPlDef = async { runCatching { container.endpoints.listSavedPlaylists().items }.getOrDefault(emptyList()) }

            val likes = likesDef.await()
            _likedIds.value = likes.map { it.track.id }.toSet()
            _libraryState.value = LibraryUiState(
                loading = false,
                likedTracks = likes,
                playlists = plDef.await(),
                savedAlbums = albumsDef.await(),
                savedArtists = artistsDef.await(),
                savedPlaylists = savedPlDef.await(),
            )
        }
    }

    fun toggleTrackLike(track: Track) {
        if (track.isLocal) {
            showToast("Local tracks stay on this device")
            return
        }
        val wasLiked = track.id in _likedIds.value
        _likedIds.update { if (wasLiked) it - track.id else it + track.id }
        viewModelScope.launch {
            runCatching {
                if (wasLiked) container.endpoints.unlikeTrack(track.id)
                else container.endpoints.likeTrack(track.id)
                refreshLibrary()
            }.onFailure {
                _likedIds.update { if (wasLiked) it + track.id else it - track.id }
                showToast("Could not update like", isError = true)
            }
        }
    }

    fun createPlaylist(title: String, description: String?, isPublic: Boolean, onCreated: (UserPlaylist) -> Unit = {}) {
        viewModelScope.launch {
            runCatching {
                container.endpoints.createPlaylist(title, description, isPublic)
            }.onSuccess { created ->
                refreshLibrary()
                showToast("Created \"${created.title}\"")
                onCreated(created)
            }.onFailure {
                showToast(it.message ?: "Failed to create playlist", isError = true)
            }
        }
    }

    fun addTrackToPlaylist(playlistId: String, track: Track) {
        viewModelScope.launch {
            runCatching {
                container.endpoints.addPlaylistTracks(playlistId, listOf(track.id))
            }.onSuccess { res ->
                refreshLibrary()
                showToast(if (res.added > 0) "Added to ${res.playlist.title}" else "Already in ${res.playlist.title}")
                _addToPlaylistTrack.value = null
            }.onFailure {
                showToast(it.message ?: "Failed to add track", isError = true)
            }
        }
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

    fun closeAddToPlaylist() {
        _addToPlaylistTrack.value = null
    }

    fun importLocalFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val count = container.localLibraryManager.importAudioUris(uris)
            showToast(if (count > 0) "Imported $count local track${if (count > 1) "s" else ""}" else "No new audio files imported")
            refreshStorageUsage()
        }
    }

    fun saveTrackForOffline(track: Track) {
        viewModelScope.launch {
            showToast("Downloading \"${track.title}\"...")
            runCatching {
                val resolved = container.streamResolver.resolve(track)
                val ok = container.audioDiskCache.saveTrackOffline(track, resolved.uri, resolved.mimeType)
                if (ok) showToast("Saved offline: ${track.title}") else showToast("Offline download failed", isError = true)
                refreshStorageUsage()
            }.onFailure {
                showToast(it.message ?: "Offline download failed", isError = true)
            }
        }
    }

    // ---- Search ----

    fun openSearch() {
        _searchState.update { it.copy(open = true) }
    }

    fun closeSearch() {
        _searchState.update { it.copy(open = false) }
    }

    fun updateSearchQuery(q: String) {
        _searchState.update { it.copy(query = q) }
        triggerSearchDebounced()
    }

    fun updateSearchFilter(filter: SearchFilter) {
        _searchState.update { it.copy(filter = filter) }
        triggerSearchDebounced(immediate = true)
    }

    private fun triggerSearchDebounced(immediate: Boolean = false) {
        searchDebounceJob?.cancel()
        val q = _searchState.value.query.trim()
        if (q.isEmpty()) {
            _searchState.update { it.copy(loading = false, results = emptyList()) }
            return
        }
        searchDebounceJob = viewModelScope.launch {
            if (!immediate) delay(320L)
            _searchState.update { it.copy(loading = true) }
            val results = runCatching {
                container.catalogService.search(q, _searchState.value.filter)
            }.getOrDefault(emptyList())
            _searchState.update { it.copy(loading = false, results = results) }
        }
    }

    fun recordSearchHistory(item: SearchResultItem) {
        viewModelScope.launch {
            val entity = when (item) {
                is SearchResultItem.TrackHit -> SearchHistoryEntity(
                    id = item.track.id, type = "track", title = item.track.title, subtitle = item.track.artistLine,
                    coverUrl = item.track.coverUrl, explicit = item.track.explicit == true,
                    durationMs = item.track.durationMs, timestampMs = System.currentTimeMillis(),
                )
                is SearchResultItem.ArtistHit -> SearchHistoryEntity(
                    id = item.id, type = "artist", title = item.name, subtitle = "Artist",
                    coverUrl = item.cover?.url.orEmpty(), explicit = false, durationMs = null, timestampMs = System.currentTimeMillis(),
                )
                is SearchResultItem.AlbumHit -> SearchHistoryEntity(
                    id = item.id, type = "album", title = item.title,
                    subtitle = item.artists.joinToString(", ") { it.name },
                    coverUrl = item.cover?.url.orEmpty(), explicit = false, durationMs = null, timestampMs = System.currentTimeMillis(),
                )
                is SearchResultItem.PlaylistHit -> SearchHistoryEntity(
                    id = item.id, type = if (item.isUserPlaylist) "user_playlist" else "playlist",
                    title = item.title, subtitle = item.author ?: "Playlist",
                    coverUrl = item.cover?.url.orEmpty(), explicit = false, durationMs = null, timestampMs = System.currentTimeMillis(),
                )
                is SearchResultItem.ProfileHit -> SearchHistoryEntity(
                    id = item.profile.id, type = "profile",
                    title = item.profile.displayName ?: item.profile.username ?: "User",
                    subtitle = item.profile.username?.let { "@$it" }.orEmpty(),
                    coverUrl = item.profile.avatarUrl.orEmpty(), explicit = false, durationMs = null, timestampMs = System.currentTimeMillis(),
                )
            }
            container.database.searchHistoryDao().upsert(entity)
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch { container.database.searchHistoryDao().deleteAll() }
    }

    // ---- Notifications & Storage ----

    fun refreshNotifications() {
        viewModelScope.launch {
            runCatching { container.endpoints.listNotifications() }.onSuccess { page ->
                _notifications.value = page.items
                _unreadNotifications.value = page.unreadCount
            }
        }
    }

    fun markAllNotificationsRead() {
        viewModelScope.launch {
            runCatching { container.endpoints.markAllNotificationsRead() }
            _unreadNotifications.value = 0
        }
    }

    fun refreshStorageUsage() {
        viewModelScope.launch {
            _storageUsage.value = container.audioDiskCache.computeUsage()
        }
    }

    fun clearStorage(audio: Boolean, covers: Boolean, lyrics: Boolean, metadata: Boolean) {
        viewModelScope.launch {
            container.audioDiskCache.clearCategories(audio, covers, lyrics, metadata)
            refreshStorageUsage()
            showToast("Selected cache cleared")
        }
    }
}
