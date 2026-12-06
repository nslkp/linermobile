package com.tryliner.mobile.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// --- Auth & Account ---

@Serializable
data class AuthUser(
    val id: String,
    val email: String = "",
    val username: String? = null,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val passwordChangedAt: String? = null,
    val hasPassword: Boolean = true,
    val createdAt: String = "",
)

@Serializable
data class AuthTokens(
    val accessToken: String,
    val refreshToken: String,
    val accessTokenExpiresAt: String,
    val user: AuthUser,
)

@Serializable
data class UsernameAvailability(
    val username: String,
    val valid: Boolean,
    val available: Boolean,
)

@Serializable
data class RecoveryRequestAccepted(
    val expiresInMinutes: Int = 15,
)

@Serializable
data class PowChallengeTurnstile(
    val mode: String = "off",
    val siteKey: String? = null,
    val edge: Boolean = false,
)

@Serializable
data class PowChallenge(
    val mode: String = "off",
    val algorithm: String = "argon2id-v1",
    val token: String = "",
    val salt: String = "",
    val difficulty: Int = 0,
    val memoryKiB: Int = 65536,
    val iterations: Int = 3,
    val parallelism: Int = 1,
    val hashLength: Int = 32,
    val expiresAt: String = "",
    val turnstile: PowChallengeTurnstile? = null,
)

@Serializable
data class PowSolution(
    val token: String,
    val nonce: String,
)

@Serializable
data class SessionDevice(
    val os: String? = null,
    val client: String? = null,
    val appVersion: String? = null,
    val browser: String? = null,
    val platform: String? = null,
    val label: String? = null,
) {
    val displayLabel: String
        get() = label?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(
                os?.replaceFirstChar { it.uppercase() },
                client?.replaceFirstChar { it.uppercase() } ?: browser ?: platform,
                appVersion?.let { "v$it" },
            ).joinToString(" • ").ifBlank { "Liner Device" }
}

@Serializable
data class AccountSession(
    val id: String,
    val device: SessionDevice = SessionDevice(),
    val signedInAt: String = "",
    val lastActiveAt: String = "",
    val current: Boolean = false,
)

@Serializable
data class AccountSessionsAnswer(
    val items: List<AccountSession> = emptyList(),
)

@Serializable
data class DiscordConnection(
    val username: String,
    val displayName: String? = null,
    val avatarUrl: String? = null,
)

@Serializable
data class AccountConnection(
    val provider: String,
    val available: Boolean = true,
    val account: DiscordConnection? = null,
    val onlySignInMethod: Boolean = false,
)

@Serializable
data class ConnectionsAnswer(
    val items: List<AccountConnection> = emptyList(),
)

@Serializable
data class ConnectionAuthorize(
    val authorizeUrl: String,
)

@Serializable
data class ProviderSignInStart(
    val attemptId: String,
    val authorizeUrl: String,
)

@Serializable
data class ProviderSignInLink(
    val email: String = "",
    val hasPassword: Boolean = false,
    val canTakeOver: Boolean = false,
)

@Serializable
data class ProviderSignInAttempt(
    val status: String,
    val reason: String? = null,
    val tokens: AuthTokens? = null,
    val emailHint: String? = null,
    val link: ProviderSignInLink? = null,
)

@Serializable
data class EdgeKeyResponse(
    val key: String? = null,
    val rotatesAt: String? = null,
)

@Serializable
data class EdgeChallengeOp(
    val op: String,
    val mask: List<Int>? = null,
    val delta: Int? = null,
    val bits: Int? = null,
    val i: Int? = null,
    val j: Int? = null,
)

@Serializable
data class EdgeChallengePayload(
    val seed: String,
    val rounds: Int,
    val ops: List<EdgeChallengeOp>,
    val payload: String,
)

@Serializable
data class EdgeChallengeResponse(
    val challenge: EdgeChallengePayload? = null,
    val rotatesAt: String? = null,
)

// --- Media / Catalog / Tracks ---

@Serializable
data class Cover(
    val url: String,
    val width: Int? = null,
    val height: Int? = null,
    val fallbackUrl: String? = null,
)

@Serializable
data class TrackArtist(
    val id: String? = null,
    val name: String,
)

@Serializable
data class TrackAlbum(
    val id: String,
    val title: String,
)

@Serializable
data class Track(
    val id: String,
    val title: String,
    val artists: List<TrackArtist> = emptyList(),
    val durationMs: Long? = null,
    val album: TrackAlbum? = null,
    val cover: Cover? = null,
    val explicit: Boolean? = null,
    val audioVariant: String? = null,
    val unavailable: Boolean? = null,
    val unavailableReason: String? = null,
    val plays: Long? = null,
    val releaseDate: String? = null,
) {
    val artistLine: String
        get() = artists.joinToString(", ") { it.name }.ifBlank { "Unknown Artist" }

    val coverUrl: String
        get() = cover?.url.orEmpty()

    val primaryArtistId: String?
        get() = artists.firstOrNull { !it.id.isNullOrBlank() }?.id

    val isLocal: Boolean
        get() = id.startsWith("local:")

    val isSoundCloud: Boolean
        get() = id.startsWith("sc:")
}

@Serializable
data class ArtistRelease(
    val id: String,
    val title: String,
    val year: Int? = null,
    val cover: Cover? = null,
    val explicit: Boolean? = null,
    val trackCount: Int? = null,
    val releaseType: String = "album",
)

@Serializable
data class ArtistDetails(
    val id: String,
    val name: String,
    val cover: Cover? = null,
    val monthlyListeners: String? = null,
    val followers: Long? = null,
    val bio: String? = null,
    val verified: Boolean = false,
    val tracks: List<Track> = emptyList(),
    val albums: List<ArtistRelease> = emptyList(),
    val singles: List<ArtistRelease> = emptyList(),
)

@Serializable
data class AlbumDetails(
    val id: String,
    val title: String,
    val artists: List<TrackArtist> = emptyList(),
    val year: Int? = null,
    val cover: Cover? = null,
    val trackCount: Int? = null,
    val tracks: List<Track> = emptyList(),
) {
    val artistLine: String
        get() = artists.joinToString(", ") { it.name }
}

@Serializable
data class CatalogPlaylistDetails(
    val id: String,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val year: Int? = null,
    val cover: Cover? = null,
    val trackCount: Int? = null,
    val tracks: List<Track> = emptyList(),
)

sealed interface SearchResultItem {
    val id: String

    data class TrackHit(val track: Track) : SearchResultItem {
        override val id: String get() = track.id
    }

    data class ArtistHit(
        override val id: String,
        val name: String,
        val cover: Cover? = null,
        val subtitle: String? = null,
    ) : SearchResultItem

    data class AlbumHit(
        override val id: String,
        val title: String,
        val artists: List<TrackArtist> = emptyList(),
        val year: Int? = null,
        val cover: Cover? = null,
    ) : SearchResultItem

    data class PlaylistHit(
        override val id: String,
        val title: String,
        val author: String? = null,
        val cover: Cover? = null,
        val isUserPlaylist: Boolean = false,
    ) : SearchResultItem

    data class ProfileHit(
        val profile: PublicProfileSearchItem,
    ) : SearchResultItem {
        override val id: String get() = profile.id
    }
}

enum class SearchFilter(val apiType: String) {
    ALL("all"),
    TRACKS("track"),
    ARTISTS("artist"),
    ALBUMS("album"),
    PLAYLISTS("playlist"),
    USERS("users"),
}

// --- Library & Playlists ---

@Serializable
data class FriendUser(
    val id: String,
    val username: String? = null,
    val displayName: String? = null,
    val avatarUrl: String? = null,
) {
    val label: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: username?.takeIf { it.isNotBlank() }?.let { "@$it" }
            ?: "Liner User"
}

@Serializable
data class LikedTrack(
    val track: Track,
    val likedAt: String = "",
)

@Serializable
data class LikedTracksPage(
    val items: List<LikedTrack> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class ArtistSnapshot(
    val name: String,
    val cover: Cover? = null,
)

@Serializable
data class SavedArtist(
    val id: String,
    val snapshot: ArtistSnapshot? = null,
    val savedAt: String = "",
)

@Serializable
data class SavedArtists(
    val items: List<SavedArtist> = emptyList(),
)

@Serializable
data class CollectionSnapshot(
    val title: String,
    val author: String? = null,
    val cover: Cover? = null,
    val artists: List<TrackArtist>? = null,
    val trackCount: Int? = null,
)

@Serializable
data class SavedCollection(
    val id: String,
    val snapshot: CollectionSnapshot? = null,
    val savedAt: String = "",
)

@Serializable
data class SavedCollections(
    val items: List<SavedCollection> = emptyList(),
)

@Serializable
data class UserPlaylist(
    val id: String,
    val ownerId: String = "",
    val author: FriendUser? = null,
    val sourcePlaylistId: String? = null,
    val title: String,
    val description: String? = null,
    val isPublic: Boolean = false,
    val revision: Int = 0,
    val trackCount: Int = 0,
    val durationMs: Long = 0L,
    val coverUrl: String? = null,
    val coverUrls: List<String> = emptyList(),
    val createdAt: String = "",
    val updatedAt: String = "",
)

@Serializable
data class PlaylistList(
    val items: List<UserPlaylist> = emptyList(),
)

@Serializable
data class PlaylistOwner(
    val username: String? = null,
    val displayName: String? = null,
    val avatarUrl: String? = null,
)

@Serializable
data class PlaylistItem(
    val id: String,
    val track: Track,
    val addedAt: String = "",
)

@Serializable
data class PlaylistDetails(
    val playlist: UserPlaylist,
    val owner: PlaylistOwner = PlaylistOwner(),
    val items: List<PlaylistItem> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class PublicPlaylistSearchItem(
    val playlist: UserPlaylist,
    val owner: PlaylistOwner = PlaylistOwner(),
)

@Serializable
data class PublicPlaylistSearchResult(
    val items: List<PublicPlaylistSearchItem> = emptyList(),
)

@Serializable
data class AddItemsResult(
    val added: Int = 0,
    val duplicates: Int = 0,
    val rejected: Int = 0,
    val overLimit: Int = 0,
    val playlist: UserPlaylist,
)

@Serializable
data class MediaUpload(
    val uploadId: String,
    val url: String,
    val method: String = "PUT",
    val headers: Map<String, String> = emptyMap(),
    val maxBytes: Long = 0L,
    val expiresAt: String = "",
)

@Serializable
data class MediaImage(
    val kind: String = "avatar",
    val url: String,
    val width: Int = 0,
    val height: Int = 0,
    val animated: Boolean = false,
)

object PlaylistReorderMath {
    /**
     * Computes `beforeItemId` for `POST /v1/playlists/:playlistId/items/:itemId/move`
     * when moving the item at [fromIndex] to [toIndex] in [itemIds].
     * Returns `null` when moving to the end of the playlist.
     */
    fun computeBeforeItemId(itemIds: List<String>, fromIndex: Int, toIndex: Int): String? {
        require(fromIndex in itemIds.indices) { "fromIndex out of bounds" }
        require(toIndex in itemIds.indices) { "toIndex out of bounds" }
        require(fromIndex != toIndex) { "fromIndex and toIndex must differ" }
        return if (toIndex < fromIndex) {
            itemIds[toIndex]
        } else {
            itemIds.getOrNull(toIndex + 1)
        }
    }

    fun <T> moveItem(items: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) return items
        val mutable = items.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable
    }
}

// --- Home / Charts / Mixes / History / Wave / Radio ---

@Serializable
data class DailyMix(
    val id: String,
    val title: String,
    val clusterArtists: List<String> = emptyList(),
    val tracks: List<Track> = emptyList(),
)

@Serializable
data class DailyMixesResponse(
    val items: List<DailyMix> = emptyList(),
)

@Serializable
data class PopularTrack(
    val track: Track,
    val playCount: Long = 0,
    val uniqueListeners: Long = 0,
)

@Serializable
data class PopularTracksResponse(
    val window: String = "7d",
    val items: List<PopularTrack> = emptyList(),
)

@Serializable
data class PopularAlbum(
    val id: String,
    val title: String,
    val artist: String = "",
    val artists: List<TrackArtist>? = null,
    val coverUrl: String? = null,
    val year: Int? = null,
    val playCount: Long = 0,
    val uniqueListeners: Long = 0,
    val trackCount: Int = 0,
)

@Serializable
data class PopularAlbumsResponse(
    val window: String = "7d",
    val items: List<PopularAlbum> = emptyList(),
)

@Serializable
data class MostSavedItem(
    val type: String,
    val id: String,
    val title: String,
    val subtitle: String = "",
    val artists: List<TrackArtist>? = null,
    val coverUrl: String = "",
    val saves: Long = 0,
)

@Serializable
data class MostSavedResponse(
    val items: List<MostSavedItem> = emptyList(),
)

@Serializable
data class PlaybackContextPayload(
    val type: String,
    val id: String? = null,
)

@Serializable
data class HistoryItem(
    val id: String,
    val playbackSessionId: String = "",
    val listeningSessionId: String = "",
    val track: Track,
    val playedDurationMs: Long = 0,
    val completionRate: Double = 0.0,
    val completed: Boolean = false,
    val skipped: Boolean = false,
    val loopCount: Int = 0,
    val hasSeekBackward: Boolean = false,
    val context: PlaybackContextPayload? = null,
    val listenedAt: String = "",
)

@Serializable
data class PlaybackHistoryResponse(
    val items: List<HistoryItem> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class RecordPlaybackEventRequest(
    val trackId: String,
    val playbackSessionId: String,
    val listeningSessionId: String,
    val playedDurationMs: Long,
    val trackDurationMs: Long? = null,
    val completionRate: Double,
    val completed: Boolean,
    val skipped: Boolean,
    val loopCount: Int = 0,
    val hasSeekBackward: Boolean = false,
    val context: PlaybackContextPayload? = null,
)

@Serializable
data class WaveStyle(
    val id: String,
    val label: String = "",
    val title: String = "",
    val description: String? = null,
    val coverUrl: String? = null,
) {
    val displayTitle: String get() = title.ifBlank { label }.ifBlank { id }
}

@Serializable
data class WaveStylesResponse(
    val items: List<WaveStyle> = emptyList(),
)

@Serializable
data class WaveBatch(
    val batchId: String = "",
    val items: List<Track> = emptyList(),
)

@Serializable
data class RadioStationResponse(
    val stationId: String? = null,
    val items: List<Track> = emptyList(),
)

@Serializable
data class PlaybackPlanResponse(
    val source: String,
    val url: String? = null,
    val expiresAt: String? = null,
    val mimeType: String? = null,
    val codec: String? = null,
    val size: Long? = null,
    val reason: String? = null,
    val retryAfterSeconds: Int? = null,
)

// --- Lyrics ---

@Serializable
data class LyricsRawBody(
    val format: String = "plain",
    val content: String = "",
)

@Serializable
data class LyricsQuality(
    val total: Double = 0.0,
    val match: Double = 0.0,
    val content: Double = 0.0,
    val sync: Double = 0.0,
    val source: Double = 0.0,
    val reasons: List<String> = emptyList(),
)

@Serializable
data class LyricsCandidate(
    val provider: String = "",
    val contentKind: String = "plain",
    val syncLevel: String = "plain",
    val topPriority: Boolean? = null,
    val lyrics: LyricsRawBody = LyricsRawBody(),
    val quality: LyricsQuality? = null,
)

@Serializable
data class LyricsSearchResult(
    val provider: String? = null,
    val cached: Boolean = false,
    val candidate: LyricsCandidate,
)

@Serializable
data class LyricsChangesResponse(
    val ids: List<String> = emptyList(),
    val now: String = "",
    val reset: Boolean = false,
)

data class WordData(
    val timeMs: Long,
    val endMs: Long,
    val text: String,
    val isBackground: Boolean = false,
)

data class SyncedLine(
    val timeMs: Long,
    val durationMs: Long = 0L,
    val text: String,
    val isInstrumental: Boolean = false,
    val words: List<WordData> = emptyList(),
)

data class ParsedLyrics(
    val syncedLines: List<SyncedLine>,
    val plainLyrics: String?,
) {
    val hasWordTiming: Boolean
        get() = syncedLines.any { it.words.isNotEmpty() }

    val isSynced: Boolean
        get() = syncedLines.isNotEmpty() && syncedLines.any { it.timeMs > 0L || it.words.isNotEmpty() }
}

// --- Profiles, Friends, Notifications, Hidden, Realtime ---

@Serializable
data class PublicProfileSearchItem(
    val id: String,
    val username: String? = null,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val bio: String? = null,
)

@Serializable
data class ProfileSearchResult(
    val items: List<PublicProfileSearchItem> = emptyList(),
)

@Serializable
data class ProfileBadge(
    val id: String,
    val name: String,
    val color: String? = null,
    val iconUrl: String? = null,
)

@Serializable
data class ProfileUser(
    val id: String,
    val username: String? = null,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val bio: String? = null,
    val nameFont: String? = null,
    val telegramHandle: String? = null,
    val discord: DiscordConnection? = null,
    val badges: List<ProfileBadge> = emptyList(),
)

@Serializable
data class ProfileFriendsSummary(
    val count: Int = 0,
    val preview: List<FriendUser> = emptyList(),
)

@Serializable
data class ProfileFriendship(
    val status: String = "none",
    val since: String? = null,
)

@Serializable
data class ProfileModuleJson(
    val id: String,
    val type: String,
    val state: String = "empty",
    val visibility: String? = null,
    val data: JsonElement? = null,
)

@Serializable
data class ProfileView(
    val user: ProfileUser,
    val isOwner: Boolean = false,
    val friends: ProfileFriendsSummary = ProfileFriendsSummary(),
    val friendship: ProfileFriendship? = null,
    val columns: List<List<ProfileModuleJson>> = emptyList(),
    val hidden: List<List<ProfileModuleJson>>? = null,
)

@Serializable
data class ProfileIdentityInput(
    val displayName: String? = null,
    val bio: String? = null,
    val nameFont: String? = null,
    val telegramHandle: String? = null,
)

@Serializable
data class Friend(
    val user: FriendUser,
    val since: String = "",
    val online: Boolean = false,
)

@Serializable
data class FriendsPage(
    val items: List<Friend> = emptyList(),
    val nextCursor: String? = null,
    val total: Int = 0,
)

@Serializable
data class FriendRequest(
    val user: FriendUser,
    val createdAt: String = "",
)

@Serializable
data class FriendRequestsPage(
    val items: List<FriendRequest> = emptyList(),
    val nextCursor: String? = null,
    val total: Int = 0,
)

@Serializable
data class NotificationItem(
    val id: String,
    val kind: String,
    val actor: FriendUser,
    val readAt: String? = null,
    val createdAt: String = "",
)

@Serializable
data class NotificationsPage(
    val items: List<NotificationItem> = emptyList(),
    val nextCursor: String? = null,
    val unreadCount: Int = 0,
)

@Serializable
data class HiddenItem(
    val id: String,
    val kind: String,
    val track: Track,
    val createdAt: String = "",
)

@Serializable
data class HiddenList(
    val items: List<HiddenItem> = emptyList(),
)

@Serializable
data class NowPlayingTrack(
    val id: String,
    val title: String,
    val artists: List<TrackArtist> = emptyList(),
    val durationMs: Long? = null,
    val coverUrl: String? = null,
    val explicit: Boolean? = null,
)

@Serializable
data class NowPlayingState(
    val userId: String,
    val track: NowPlayingTrack,
    val positionMs: Long = 0L,
    val serverTime: Long = 0L,
    val playing: Boolean = false,
    val updatedAt: Long = 0L,
)

@Serializable
data class RealtimeUserPresence(
    val userId: String,
    val online: Boolean = false,
    val nowPlaying: NowPlayingState? = null,
)

// --- Playback & Audio Settings ---

enum class RepeatMode { OFF, ALL, ONE }
enum class PlayerStatus { IDLE, LOADING, PLAYING, PAUSED, ERROR }
enum class MiniPlayerStyle { DEFAULT, ROUNDED }
enum class AudioQuality(val label: String, val preferredCodec: String, val maxBitrateKbps: Int) {
    LOW("Low (64 kbps)", "opus", 64),
    STANDARD("Standard (128 kbps)", "opus", 128),
    HIGH("High (256 kbps)", "opus", 256),
    LOSSLESS("Lossless / Max", "opus", 1411),
}

enum class ThemeMode { SYSTEM, DARK, LIGHT }
enum class WaveDiscovery(val apiValue: String, val label: String) {
    FAMILIAR("familiar", "Familiar"),
    BALANCED("balanced", "Balanced"),
    EXPLORE("fresh", "Discovery"),
}

@Serializable
data class EqCustomPreset(
    val id: String,
    val name: String,
    val gains: List<Float>,
)

@Serializable
data class TrackSpeedPitchOverride(
    val playbackRate: Float = 1.0f,
    val pitchSemitones: Float = 0.0f,
    val isPitchLinked: Boolean = false,
    val isReverbEnabled: Boolean = false,
    val reverbLevel: Float = 0.25f,
)

@Serializable
data class TrackEqOverride(
    val enabled: Boolean = false,
    val gains: List<Float> = List(10) { 0f },
)

@Serializable
data class TrackAudioOverride(
    val speedPitch: TrackSpeedPitchOverride? = null,
    val eq: TrackEqOverride? = null,
)

data class StatsForNerdsSnapshot(
    val trackId: String = "",
    val resolvedVideoId: String? = null,
    val streamSource: String = "none",
    val codec: String = "—",
    val mimeType: String = "—",
    val bitrateKbps: Int = 0,
    val sampleRateHz: Int = 48000,
    val bufferAheadMs: Long = 0L,
    val isCached: Boolean = false,
    val isStandIn: Boolean = false,
    val eqActive: Boolean = false,
    val reverbActive: Boolean = false,
    val playbackRate: Float = 1.0f,
    val pitchSemitones: Float = 0.0f,
)

// --- Imports ---

enum class ImportSource(val id: String, val label: String) {
    YOUTUBE("youtube", "YouTube"),
    SOUNDCLOUD("soundcloud", "SoundCloud"),
    SPOTIFY("spotify", "Spotify"),
    DEEZER("deezer", "Deezer"),
    APPLE_MUSIC("apple_music", "Apple Music"),
}

data class ImportedTrackCandidate(
    val sourceId: String,
    val title: String,
    val artists: List<String>,
    val durationMs: Long? = null,
    val coverUrl: String? = null,
    val matchedTrack: Track? = null,
    val matchScore: Double = 0.0,
)

data class ImportedPlaylistPreview(
    val source: ImportSource,
    val sourceUrl: String,
    val title: String,
    val description: String? = null,
    val tracks: List<ImportedTrackCandidate>,
)

data class SearchHistoryRecord(
    val id: String,
    val type: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String,
    val explicit: Boolean = false,
    val durationMs: Long? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class StorageUsageBreakdown(
    val audioBytes: Long = 0L,
    val coversBytes: Long = 0L,
    val lyricsBytes: Long = 0L,
    val metadataBytes: Long = 0L,
    val localTracksBytes: Long = 0L,
    val savedOfflineBytes: Long = 0L,
    val audioLimitBytes: Long = 3L * 1024L * 1024L * 1024L,
) {
    val totalCacheBytes: Long get() = audioBytes + coversBytes + lyricsBytes + metadataBytes
}
