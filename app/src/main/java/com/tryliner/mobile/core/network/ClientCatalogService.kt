package com.tryliner.mobile.core.network

import com.tryliner.mobile.core.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 1:1 port of `src/shared/api/clientCatalog.ts`, `catalogTracks.ts`,
 * `src/shared/media/search/mergeSoundCloudTracks.ts`, and `src/features/library/services/import`.
 */
class ClientCatalogService(
    val ytMusic: YouTubeMusicClient,
    val soundCloud: SoundCloudClient,
    private val endpoints: LinerEndpoints,
    private val okHttpClient: OkHttpClient,
    private val json: Json = LinerApiClient.DefaultJson,
) {
    suspend fun search(query: String, filter: SearchFilter): List<SearchResultItem> = coroutineScope {
        val clean = query.trim()
        if (clean.isEmpty()) return@coroutineScope emptyList()

        when (filter) {
            SearchFilter.USERS -> {
                val profiles = runCatching { endpoints.searchProfiles(clean) }.getOrNull()?.items.orEmpty()
                profiles.map { SearchResultItem.ProfileHit(it) }
            }
            SearchFilter.ALL -> {
                val ytDef = async { runCatching { ytMusic.search(clean, SearchFilter.ALL.apiType) }.getOrDefault(emptyList()) }
                val scDef = async { runCatching { soundCloud.searchTracks(clean, limit = 10) }.getOrDefault(emptyList()) }
                val profDef = async { runCatching { endpoints.searchProfiles(clean, limit = 5) }.getOrNull()?.items.orEmpty() }
                val plDef = async { runCatching { endpoints.searchPublicPlaylists(clean, limit = 5) }.getOrNull()?.items.orEmpty() }

                val ytItems = ytDef.await()
                val scTracks = scDef.await()
                val merged = mergeSearchWithSoundCloud(ytItems, scTracks)
                val publicPl = plDef.await().map {
                    SearchResultItem.PlaylistHit(
                        id = it.playlist.id,
                        title = it.playlist.title,
                        author = it.owner.displayName ?: it.owner.username,
                        cover = it.playlist.coverUrl?.let { u -> Cover(u) },
                        isUserPlaylist = true,
                    )
                }
                val profiles = profDef.await().map { SearchResultItem.ProfileHit(it) }
                merged + publicPl + profiles
            }
            SearchFilter.TRACKS -> {
                val ytDef = async { runCatching { ytMusic.search(clean, SearchFilter.TRACKS.apiType) }.getOrDefault(emptyList()) }
                val scDef = async { runCatching { soundCloud.searchTracks(clean, limit = 15) }.getOrDefault(emptyList()) }
                mergeSearchWithSoundCloud(ytDef.await(), scDef.await())
            }
            SearchFilter.PLAYLISTS -> {
                val ytDef = async { runCatching { ytMusic.search(clean, SearchFilter.PLAYLISTS.apiType) }.getOrDefault(emptyList()) }
                val plDef = async { runCatching { endpoints.searchPublicPlaylists(clean, limit = 15) }.getOrNull()?.items.orEmpty() }
                val userPlaylists = plDef.await().map {
                    SearchResultItem.PlaylistHit(
                        id = it.playlist.id,
                        title = it.playlist.title,
                        author = it.owner.displayName ?: it.owner.username,
                        cover = it.playlist.coverUrl?.let { u -> Cover(u) },
                        isUserPlaylist = true,
                    )
                }
                userPlaylists + ytDef.await()
            }
            SearchFilter.ARTISTS, SearchFilter.ALBUMS -> {
                runCatching { ytMusic.search(clean, filter.apiType) }.getOrDefault(emptyList())
            }
        }
    }

    /**
     * Hydrates thin tracks (e.g. from Wave / Daily Mixes / Radio that only contain IDs or partial metadata)
     * from YouTube Music & SoundCloud catalogs in parallel batches — 1:1 port of `catalogTracks.ts`.
     */
    suspend fun hydrateTracks(tracks: List<Track>): List<Track> = coroutineScope {
        val missing = tracks.filter { it.title.isBlank() || it.cover == null }
        if (missing.isEmpty()) return@coroutineScope tracks

        val ytIds = missing.filter { !it.isSoundCloud && !it.isLocal }.map { it.id }
        val scIds = missing.filter { it.isSoundCloud }.map { it.id }

        val ytDef = async { if (ytIds.isNotEmpty()) runCatching { ytMusic.getTracks(ytIds) }.getOrDefault(emptyList()) else emptyList() }
        val scDef = async { if (scIds.isNotEmpty()) runCatching { soundCloud.getTracks(scIds) }.getOrDefault(emptyList()) else emptyList() }

        val byId = (ytDef.await() + scDef.await()).associateBy { it.id }
        tracks.map { original ->
            val hydrated = byId[original.id] ?: return@map original
            original.copy(
                title = original.title.ifBlank { hydrated.title },
                artists = original.artists.ifEmpty { hydrated.artists },
                durationMs = original.durationMs ?: hydrated.durationMs,
                album = original.album ?: hydrated.album,
                cover = original.cover ?: hydrated.cover,
                explicit = original.explicit ?: hydrated.explicit,
            )
        }
    }

    suspend fun getAlbum(albumId: String): AlbumDetails = ytMusic.getAlbum(albumId)

    suspend fun getPlaylist(playlistId: String): CatalogPlaylistDetails = ytMusic.getPlaylist(playlistId)

    suspend fun getArtist(artistId: String): ArtistDetails = ytMusic.getArtist(artistId)

    suspend fun getRadioFallback(trackId: String, limit: Int = 20): List<Track> {
        return if (trackId.startsWith("sc:")) {
            soundCloud.getRelated(trackId, limit = limit)
        } else {
            ytMusic.getRadio(trackId, limit = limit)
        }
    }

    suspend fun findYoutubeStandIn(track: Track): String? {
        val query = "${track.title} ${track.artistLine}".trim()
        val hits = runCatching { ytMusic.search(query, SearchFilter.TRACKS.apiType) }.getOrDefault(emptyList())
            .filterIsInstance<SearchResultItem.TrackHit>()
        return hits.firstOrNull()?.track?.id
    }

    fun detectImportSource(rawUrl: String): ImportSource? {
        val lower = rawUrl.trim().lowercase()
        return when {
            lower.contains("youtube.com") || lower.contains("youtu.be") || lower.contains("music.youtube.com") -> ImportSource.YOUTUBE
            lower.contains("soundcloud.com") || lower.contains("on.soundcloud.com") -> ImportSource.SOUNDCLOUD
            lower.contains("open.spotify.com") || lower.contains("spotify.link") -> ImportSource.SPOTIFY
            lower.contains("deezer.com") || lower.contains("deezer.page.link") -> ImportSource.DEEZER
            lower.contains("music.apple.com") -> ImportSource.APPLE_MUSIC
            else -> null
        }
    }

    suspend fun parseExternalPlaylist(rawUrl: String): ImportedPlaylistPreview {
        val url = rawUrl.trim()
        val source = detectImportSource(url) ?: error("Unsupported playlist URL")
        return when (source) {
            ImportSource.YOUTUBE -> importFromYouTube(url)
            ImportSource.SOUNDCLOUD -> importFromSoundCloud(url)
            ImportSource.DEEZER -> importFromDeezer(url)
            ImportSource.SPOTIFY -> importFromSpotify(url)
            ImportSource.APPLE_MUSIC -> importFromAppleMusic(url)
        }
    }

    private suspend fun importFromYouTube(url: String): ImportedPlaylistPreview {
        val listId = Regex("""[?&]list=([A-Za-z0-9_-]+)""").find(url)?.groupValues?.getOrNull(1)
        if (listId != null) {
            val playlist = ytMusic.getPlaylist(listId) ?: error("Could not read YouTube playlist")
            return ImportedPlaylistPreview(
                source = ImportSource.YOUTUBE,
                sourceUrl = url,
                title = playlist.title,
                description = playlist.description,
                tracks = playlist.tracks.map { t ->
                    ImportedTrackCandidate(
                        sourceId = t.id,
                        title = t.title,
                        artists = t.artists.map { it.name },
                        durationMs = t.durationMs,
                        coverUrl = t.coverUrl,
                        matchedTrack = t,
                        matchScore = 1.0,
                    )
                },
            )
        }
        val videoId = Regex("""(?:v=|youtu\.be/)([A-Za-z0-9_-]{11})""").find(url)?.groupValues?.getOrNull(1)
            ?: error("Could not extract YouTube playlist or video ID")
        val track = ytMusic.getTrack(videoId) ?: error("Video not found")
        return ImportedPlaylistPreview(
            source = ImportSource.YOUTUBE,
            sourceUrl = url,
            title = track.title,
            tracks = listOf(
                ImportedTrackCandidate(
                    sourceId = track.id,
                    title = track.title,
                    artists = track.artists.map { it.name },
                    durationMs = track.durationMs,
                    coverUrl = track.coverUrl,
                    matchedTrack = track,
                    matchScore = 1.0,
                ),
            ),
        )
    }

    private suspend fun importFromSoundCloud(url: String): ImportedPlaylistPreview {
        val resolved = soundCloud.resolveUrl(url)?.jsonObject ?: error("Could not resolve SoundCloud URL")
        val kind = resolved["kind"]?.jsonPrimitive?.contentOrNull
        if (kind == "track") {
            val track = soundCloud.mapTrack(resolved) ?: error("Invalid SoundCloud track")
            return ImportedPlaylistPreview(
                source = ImportSource.SOUNDCLOUD,
                sourceUrl = url,
                title = track.title,
                tracks = listOf(
                    ImportedTrackCandidate(
                        sourceId = track.id,
                        title = track.title,
                        artists = track.artists.map { it.name },
                        durationMs = track.durationMs,
                        coverUrl = track.coverUrl,
                        matchedTrack = track,
                        matchScore = 1.0,
                    ),
                ),
            )
        }
        val title = resolved["title"]?.jsonPrimitive?.contentOrNull ?: "SoundCloud Playlist"
        val rawTracks = resolved["tracks"]?.jsonArray.orEmpty()
        val parsedTracks = mutableListOf<Track>()
        val stubIds = mutableListOf<String>()
        for (el in rawTracks) {
            val obj = el as? JsonObject ?: continue
            val t = soundCloud.mapTrack(obj)
            if (t != null) {
                parsedTracks.add(t)
            } else {
                obj["id"]?.jsonPrimitive?.longOrNull?.let { stubIds.add("sc:$it") }
            }
        }
        if (stubIds.isNotEmpty()) {
            parsedTracks.addAll(soundCloud.getTracks(stubIds))
        }
        return ImportedPlaylistPreview(
            source = ImportSource.SOUNDCLOUD,
            sourceUrl = url,
            title = title,
            tracks = parsedTracks.map { t ->
                ImportedTrackCandidate(
                    sourceId = t.id,
                    title = t.title,
                    artists = t.artists.map { it.name },
                    durationMs = t.durationMs,
                    coverUrl = t.coverUrl,
                    matchedTrack = t,
                    matchScore = 1.0,
                )
            },
        )
    }

    private suspend fun importFromDeezer(url: String): ImportedPlaylistPreview = withContext(Dispatchers.IO) {
        val plId = Regex("""playlist/(\d+)""").find(url)?.groupValues?.getOrNull(1)
            ?: error("Could not extract Deezer playlist ID")
        val req = Request.Builder().url("https://api.deezer.com/playlist/$plId").get().build()
        val body = okHttpClient.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("Deezer API returned HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
        val obj = json.parseToJsonElement(body).jsonObject
        val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: "Deezer Playlist"
        val items = obj["tracks"]?.jsonObject?.get("data")?.jsonArray.orEmpty()
        val candidates = items.mapNotNull { el ->
            val t = el as? JsonObject ?: return@mapNotNull null
            val tTitle = t["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val artist = t["artist"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull ?: ""
            val durSec = t["duration"]?.jsonPrimitive?.longOrNull
            val cover = t["album"]?.jsonObject?.get("cover_big")?.jsonPrimitive?.contentOrNull
            ImportedTrackCandidate(
                sourceId = t["id"]?.jsonPrimitive?.contentOrNull ?: tTitle,
                title = tTitle,
                artists = listOfNotNull(artist.takeIf { it.isNotBlank() }),
                durationMs = durSec?.times(1000L),
                coverUrl = cover,
            )
        }
        val matched = matchCandidatesToCatalog(candidates)
        ImportedPlaylistPreview(
            source = ImportSource.DEEZER,
            sourceUrl = url,
            title = title,
            tracks = matched,
        )
    }

    private suspend fun importFromSpotify(url: String): ImportedPlaylistPreview = withContext(Dispatchers.IO) {
        val match = Regex("""open\.spotify\.com/(playlist|album|track)/([A-Za-z0-9]+)""").find(url)
            ?: error("Invalid Spotify URL")
        val kind = match.groupValues[1]
        val id = match.groupValues[2]
        val embedUrl = "https://open.spotify.com/embed/$kind/$id"
        val html = okHttpClient.newCall(Request.Builder().url(embedUrl).get().build()).execute().use { r ->
            if (!r.isSuccessful) error("Spotify embed returned HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
        val nextDataMatch = Regex("""<script id="__NEXT_DATA__"[^>]*>([\s\S]*?)</script>""").find(html)
            ?: error("Could not read Spotify playlist metadata")
        val root = json.parseToJsonElement(nextDataMatch.groupValues[1]).jsonObject
        val entity = root["props"]?.jsonObject?.get("pageProps")?.jsonObject
            ?.get("state")?.jsonObject?.get("data")?.jsonObject?.get("entity")?.jsonObject
            ?: error("Spotify entity missing")
        val title = entity["name"]?.jsonPrimitive?.contentOrNull
            ?: entity["title"]?.jsonPrimitive?.contentOrNull
            ?: "Spotify Import"
        val trackList = entity["trackList"]?.jsonArray.orEmpty()
        val candidates = if (trackList.isNotEmpty()) {
            trackList.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val tTitle = obj["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val sub = obj["subtitle"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val dur = obj["duration"]?.jsonPrimitive?.longOrNull
                ImportedTrackCandidate(
                    sourceId = obj["uri"]?.jsonPrimitive?.contentOrNull ?: tTitle,
                    title = tTitle,
                    artists = sub.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                    durationMs = dur,
                )
            }
        } else {
            val sub = entity["artists"]?.jsonArray?.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull }.orEmpty()
            listOf(
                ImportedTrackCandidate(
                    sourceId = id,
                    title = title,
                    artists = sub,
                    durationMs = entity["duration"]?.jsonPrimitive?.longOrNull,
                ),
            )
        }
        ImportedPlaylistPreview(
            source = ImportSource.SPOTIFY,
            sourceUrl = url,
            title = title,
            tracks = matchCandidatesToCatalog(candidates),
        )
    }

    private suspend fun importFromAppleMusic(url: String): ImportedPlaylistPreview = withContext(Dispatchers.IO) {
        val html = okHttpClient.newCall(Request.Builder().url(url).get().build()).execute().use { r ->
            if (!r.isSuccessful) error("Apple Music returned HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
        val titleMatch = Regex("""<meta property="og:title" content="([^"]+)"""").find(html)
        val title = titleMatch?.groupValues?.getOrNull(1)?.substringBefore(" on Apple Music")?.trim() ?: "Apple Music Playlist"
        val jsonLdMatch = Regex("""<script[^>]*type="application/ld\+json"[^>]*>([\s\S]*?)</script>""").find(html)
        val candidates = mutableListOf<ImportedTrackCandidate>()
        if (jsonLdMatch != null) {
            runCatching {
                val obj = json.parseToJsonElement(jsonLdMatch.groupValues[1]).jsonObject
                obj["track"]?.jsonArray?.forEach { el ->
                    val t = el as? JsonObject ?: return@forEach
                    val name = t["name"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                    val byArtist = t["byArtist"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                    candidates.add(
                        ImportedTrackCandidate(
                            sourceId = t["url"]?.jsonPrimitive?.contentOrNull ?: name,
                            title = name,
                            artists = listOfNotNull(byArtist),
                        ),
                    )
                }
            }
        }
        ImportedPlaylistPreview(
            source = ImportSource.APPLE_MUSIC,
            sourceUrl = url,
            title = title,
            tracks = matchCandidatesToCatalog(candidates),
        )
    }

    private suspend fun matchCandidatesToCatalog(candidates: List<ImportedTrackCandidate>): List<ImportedTrackCandidate> {
        return candidates.take(100).map { cand ->
            val q = "${cand.title} ${cand.artists.joinToString(" ")}".trim()
            val match = runCatching {
                ytMusic.search(q, SearchFilter.TRACKS.apiType)
                    .filterIsInstance<SearchResultItem.TrackHit>()
                    .firstOrNull()
                    ?.track
            }.getOrNull()
            cand.copy(
                matchedTrack = match,
                matchScore = if (match != null) 0.9 else 0.0,
            )
        }
    }

    private fun mergeSearchWithSoundCloud(
        ytItems: List<SearchResultItem>,
        scTracks: List<Track>,
    ): List<SearchResultItem> {
        if (scTracks.isEmpty()) return ytItems
        val existingSignatures = ytItems.filterIsInstance<SearchResultItem.TrackHit>()
            .map { normalizeSignature(it.track.title, it.track.artistLine) }
            .toMutableSet()

        val uniqueSc = scTracks.filter { sc ->
            val sig = normalizeSignature(sc.title, sc.artistLine)
            existingSignatures.add(sig)
        }.map { SearchResultItem.TrackHit(it) }

        val out = ytItems.toMutableList()
        // Interleave unique SoundCloud discoveries naturally after top YouTube results
        val insertAt = minOf(6, out.size)
        out.addAll(insertAt, uniqueSc.take(4))
        if (uniqueSc.size > 4) {
            out.addAll(uniqueSc.drop(4))
        }
        return out
    }

    private fun normalizeSignature(title: String, artist: String): String {
        return "$title|$artist".lowercase().replace(Regex("[^a-z0-9]"), "")
    }
}
