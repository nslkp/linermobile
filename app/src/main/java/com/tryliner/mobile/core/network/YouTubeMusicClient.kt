package com.tryliner.mobile.core.network

import com.tryliner.mobile.core.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

data class InnertubeProfile(
    val clientName: String,
    val clientVersion: String,
    val clientIdHeader: String,
    val origin: String,
    val userAgent: String? = null,
    val includeUserAgentInContext: Boolean = false,
    val extraContext: Map<String, JsonElement> = emptyMap(),
)

data class ResolvedYoutubeAudio(
    val url: String,
    val mimeType: String,
    val codec: String,
    val bitrate: Int,
    val itag: Int,
    val expiresAtMs: Long?,
    val contentLength: Long?,
    val clientName: String,
    val userAgent: String? = null,
)

/**
 * 1:1 port of `packages/ytmusic` + `src/shared/youtube/innertube`.
 * Handles YouTube Music InnerTube catalog (search, tracks, artists, albums, playlists, radio)
 * and direct audio stream resolution via ANDROID_VR, VISIONOS, and TVHTML5 profiles.
 */
class YouTubeMusicClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json = LinerApiClient.DefaultJson,
) {
    @Volatile
    private var visitorData: String = ""

    @Volatile
    private var lastWorkingProfile: InnertubeProfile? = null

    suspend fun search(query: String, type: String = "all"): List<SearchResultItem> = coroutineScope {
        when (type) {
            "all" -> {
                val mixedDef = async { runCatching { searchRaw(query, null) }.getOrDefault(emptyList()) }
                val tracksDef = async { runCatching { searchRaw(query, "track") }.getOrDefault(emptyList()) }
                val videosDef = async { runCatching { searchRaw(query, "video") }.getOrDefault(emptyList()) }
                mergeSearchResults(query, mixedDef.await(), tracksDef.await(), videosDef.await(), includeMixed = true)
            }
            "track" -> {
                val mixedDef = async { runCatching { searchRaw(query, null) }.getOrDefault(emptyList()) }
                val tracksDef = async { runCatching { searchRaw(query, "track") }.getOrDefault(emptyList()) }
                val videosDef = async { runCatching { searchRaw(query, "video") }.getOrDefault(emptyList()) }
                mergeSearchResults(query, mixedDef.await(), tracksDef.await(), videosDef.await(), includeMixed = false)
            }
            else -> {
                val mixedDef = async { runCatching { searchRaw(query, null) }.getOrDefault(emptyList()) }
                val typedDef = async { runCatching { searchRaw(query, type) }.getOrDefault(emptyList()) }
                val mixed = mixedDef.await()
                val typed = typedDef.await()
                val seen = LinkedHashSet<String>()
                val out = mutableListOf<SearchResultItem>()
                mixed.firstOrNull()?.takeIf { matchesType(it, type) }?.let {
                    if (seen.add("${it::class.simpleName}:${it.id}")) out.add(it)
                }
                typed.filter { matchesType(it, type) }.forEach {
                    if (seen.add("${it::class.simpleName}:${it.id}")) out.add(it)
                }
                out
            }
        }
    }

    private suspend fun searchRaw(query: String, filter: String?): List<SearchResultItem> {
        val params = filter?.let { SEARCH_PARAMS[it] }
        val body = buildJsonObject {
            put("query", query)
            if (params != null) put("params", params)
        }
        val response = postInnertube("search", body, WEB_REMIX_PROFILE)
        return parseSearchResponse(response)
    }

    suspend fun getTrack(videoId: String): Track? {
        val nextResp = runCatching {
            postInnertube("next", buildJsonObject { put("videoId", videoId) }, WEB_REMIX_PROFILE)
        }.getOrNull()
        if (nextResp != null) {
            extractQueueTracks(nextResp).firstOrNull { it.id == videoId }?.let { return it }
        }
        return search(videoId, "track")
            .filterIsInstance<SearchResultItem.TrackHit>()
            .firstOrNull { it.track.id == videoId }
            ?.track
    }

    suspend fun getTracks(trackIds: List<String>): List<Track> = coroutineScope {
        val unique = trackIds.map { it.removePrefix("yt:") }.filter { VIDEO_ID_REGEX.matches(it) }.distinct()
        unique.chunked(50).map { batch ->
            async {
                runCatching {
                    val body = buildJsonObject {
                        putJsonArray("videoIds") { batch.forEach { add(it) } }
                    }
                    val resp = postInnertube("music/get_queue", body, WEB_REMIX_PROFILE)
                    extractQueueTracks(resp)
                }.getOrDefault(emptyList())
            }
        }.flatMap { it.await() }
    }

    suspend fun getRadio(trackId: String, limit: Int = 25): List<Track> {
        val videoId = trackId.removePrefix("yt:")
        val primary = runCatching {
            postInnertube(
                "next",
                buildJsonObject {
                    put("videoId", videoId)
                    put("playlistId", "RDAMVM$videoId")
                },
                WEB_REMIX_PROFILE,
            )
        }.getOrNull()
        var tracks = primary?.let { extractQueueTracks(it) }.orEmpty()
        if (tracks.isEmpty()) {
            val fallback = runCatching {
                postInnertube("next", buildJsonObject { put("videoId", videoId) }, WEB_REMIX_PROFILE)
            }.getOrNull()
            tracks = fallback?.let { extractQueueTracks(it) }.orEmpty()
        }
        return tracks.filter { it.id != videoId }.distinctBy { it.id }.take(limit)
    }

    suspend fun getArtist(artistId: String): ArtistDetails {
        val resp = postInnertube("browse", buildJsonObject { put("browseId", artistId) }, WEB_REMIX_PROFILE)
        val header = resp.findFirstObject("musicImmersiveHeaderRenderer")
            ?: resp.findFirstObject("musicVisualHeaderRenderer")
            ?: resp.findFirstObject("musicHeaderRenderer")
        val name = header?.get("title")?.extractText()?.ifBlank { null } ?: "Artist"
        val bio = header?.get("description")?.extractText()?.ifBlank { null }
        val monthlyListeners = header?.get("monthlyListenerCount")?.extractText()?.ifBlank { null }
        val cover = header?.extractBestCover()
        val tracks = mutableListOf<Track>()
        val albums = mutableListOf<ArtistRelease>()
        val singles = mutableListOf<ArtistRelease>()

        for (shelf in resp.findAllObjects("musicShelfRenderer")) {
            val shelfTracks = shelf.findAllObjects("musicResponsiveListItemRenderer")
                .mapNotNull { parseListItemAsTrack(it, defaultArtist = TrackArtist(artistId, name)) }
            tracks.addAll(shelfTracks)
        }

        for (carousel in resp.findAllObjects("musicCarouselShelfRenderer")) {
            val heading = carousel.findFirstObject("musicCarouselShelfBasicHeaderRenderer")
                ?.get("title")?.extractText()?.lowercase().orEmpty()
            val items = carousel.findAllObjects("musicTwoRowItemRenderer")
            for (item in items) {
                val release = parseTwoRowAsRelease(item) ?: continue
                if (heading.contains("single") || release.releaseType == "single" || release.releaseType == "ep") {
                    singles.add(release)
                } else if (heading.contains("album") || release.id.startsWith("MPREb")) {
                    albums.add(release)
                }
            }
        }

        return ArtistDetails(
            id = artistId,
            name = name,
            cover = cover,
            monthlyListeners = monthlyListeners,
            bio = bio,
            verified = true,
            tracks = tracks.distinctBy { it.id },
            albums = albums.distinctBy { it.id },
            singles = singles.distinctBy { it.id },
        )
    }

    suspend fun getAlbum(albumId: String): AlbumDetails {
        val browseId = if (albumId.startsWith("OLAK5uy_")) {
            // Resolve OLAK playlist browseId
            "VL$albumId"
        } else {
            albumId
        }
        val resp = postInnertube("browse", buildJsonObject { put("browseId", browseId) }, WEB_REMIX_PROFILE)
        val header = resp.findFirstObject("musicResponsiveHeaderRenderer")
            ?: resp.findFirstObject("musicDetailHeaderRenderer")
        val title = header?.get("title")?.extractText()?.ifBlank { null } ?: "Album"
        val cover = header?.extractBestCover()
        val subtitleRuns = header?.get("subtitle")?.extractRuns().orEmpty()
        val year = subtitleRuns.mapNotNull { Regex("\\b(19|20)\\d{2}\\b").find(it.first)?.value?.toIntOrNull() }.firstOrNull()
        val headerArtists = header?.get("straplineTextOne")?.extractRuns()
            ?.filter { it.first.isNotBlank() && it.first !in SEPARATORS }
            ?.map { TrackArtist(it.second, it.first) }
            .orEmpty()

        val rawTracks = resp.findAllObjects("musicResponsiveListItemRenderer")
            .mapNotNull { item ->
                parseListItemAsTrack(
                    item,
                    defaultArtist = headerArtists.firstOrNull(),
                    fallbackAlbum = TrackAlbum(albumId, title),
                    fallbackCover = cover,
                )
            }

        return AlbumDetails(
            id = albumId,
            title = title,
            artists = headerArtists,
            year = year,
            cover = cover,
            trackCount = rawTracks.size,
            tracks = rawTracks.distinctBy { it.id },
        )
    }

    suspend fun getPlaylist(playlistId: String): CatalogPlaylistDetails {
        val browseId = if (playlistId.startsWith("VL") || playlistId.startsWith("MPREb")) playlistId else "VL$playlistId"
        val resp = postInnertube("browse", buildJsonObject { put("browseId", browseId) }, WEB_REMIX_PROFILE)
        val header = resp.findFirstObject("musicResponsiveHeaderRenderer")
            ?: resp.findFirstObject("musicDetailHeaderRenderer")
            ?: resp.findFirstObject("musicEditablePlaylistDetailHeaderRenderer")
        val title = header?.get("title")?.extractText()?.ifBlank { null } ?: "Playlist"
        val author = header?.get("straplineTextOne")?.extractText()?.ifBlank { null }
            ?: header?.get("subtitle")?.extractText()?.ifBlank { null }
        val description = header?.get("description")?.extractText()?.ifBlank { null }
        val cover = header?.extractBestCover()
        val tracks = resp.findAllObjects("musicResponsiveListItemRenderer")
            .mapNotNull { parseListItemAsTrack(it, fallbackCover = cover) }
            .distinctBy { it.id }

        return CatalogPlaylistDetails(
            id = playlistId,
            title = title,
            author = author,
            description = description,
            cover = cover,
            trackCount = tracks.size,
            tracks = tracks,
        )
    }

    /**
     * Resolves a direct playable YouTube audio stream URL matching `innertubeAudio.ts` & `playbackProfiles.ts`.
     * Tries ANDROID_VR (direct unencrypted URLs, Opus 251 / AAC 140), then VISIONOS, then IOS/TVHTML5.
     */
    suspend fun resolveDirectAudioStream(
        trackId: String,
        preferredCodec: String = "opus",
    ): ResolvedYoutubeAudio {
        val videoId = toVideoId(trackId)
            ?: throw IOException("Track $trackId is not a valid YouTube video ID")

        val profiles = buildOrderedProfiles()
        val errors = mutableListOf<String>()

        for (profile in profiles) {
            try {
                val body = buildJsonObject {
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
                var resp = postInnertube("player", body, profile)
                val status = resp["playabilityStatus"]?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNull
                if (status == "LOGIN_REQUIRED") {
                    visitorData = ""
                    resp = postInnertube("player", body, profile)
                }
                val finalStatus = resp["playabilityStatus"]?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNull
                if (finalStatus != null && finalStatus != "OK") {
                    val reason = resp["playabilityStatus"]?.jsonObject?.get("reason")?.jsonPrimitive?.contentOrNull
                        ?: "Playability status $finalStatus"
                    errors.add("${profile.clientName}: $reason")
                    continue
                }

                val formats = extractAudioFormats(resp)
                val best = selectBestAudioFormat(formats, preferredCodec)
                if (best == null) {
                    errors.add("${profile.clientName}: no direct audio formats")
                    continue
                }

                if (!probeStreamReachable(best.url, profile.userAgent)) {
                    errors.add("${profile.clientName}: stream URL refused")
                    continue
                }

                lastWorkingProfile = profile
                return best.copy(clientName = profile.clientName, userAgent = profile.userAgent)
            } catch (e: Exception) {
                errors.add("${profile.clientName}: ${e.message}")
            }
        }
        throw IOException("Direct audio resolution failed (${errors.joinToString("; ")})")
    }

    private fun buildOrderedProfiles(): List<InnertubeProfile> {
        val all = listOf(ANDROID_VR_PROFILE, VISIONOS_PROFILE, IOS_PROFILE, TV_PROFILE)
        val preferred = lastWorkingProfile ?: return all
        return listOf(preferred) + all.filter { it != preferred }
    }

    private fun extractAudioFormats(resp: JsonObject): List<ResolvedYoutubeAudio> {
        val adaptive = resp["streamingData"]?.jsonObject?.get("adaptiveFormats")?.jsonArray ?: return emptyList()
        return adaptive.mapNotNull { el ->
            val obj = el.jsonObject
            val mime = obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (!mime.startsWith("audio/")) return@mapNotNull null
            val url = obj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val itag = obj["itag"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val bitrate = obj["bitrate"]?.jsonPrimitive?.intOrNull
                ?: obj["averageBitrate"]?.jsonPrimitive?.intOrNull
                ?: 128_000
            val contentLength = obj["contentLength"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            val isOpus = mime.contains("opus", ignoreCase = true) || mime.contains("webm", ignoreCase = true)
            ResolvedYoutubeAudio(
                url = url,
                mimeType = mime.substringBefore(';').trim(),
                codec = if (isOpus) "opus" else "aac",
                bitrate = bitrate,
                itag = itag,
                expiresAtMs = extractExpireMs(url),
                contentLength = contentLength,
                clientName = "",
            )
        }
    }

    internal fun selectBestAudioFormat(
        formats: List<ResolvedYoutubeAudio>,
        preferredCodec: String = "opus",
    ): ResolvedYoutubeAudio? {
        if (formats.isEmpty()) return null
        val order = if (preferredCodec == "aac") AAC_PREFERRED_ITAGS else OPUS_PREFERRED_ITAGS
        for (itag in order) {
            formats.firstOrNull { it.itag == itag }?.let { return it }
        }
        return formats.maxByOrNull { it.bitrate }
    }

    private suspend fun probeStreamReachable(url: String, userAgent: String?): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-1")
                .apply { if (userAgent != null) header("User-Agent", userAgent) }
                .get()
                .build()
            okHttpClient.newBuilder()
                .callTimeout(6, TimeUnit.SECONDS)
                .build()
                .newCall(req)
                .execute()
                .use { it.code in setOf(200, 206) }
        }.getOrDefault(false)
    }

    private suspend fun postInnertube(
        endpoint: String,
        body: JsonObject,
        profile: InnertubeProfile,
    ): JsonObject = withContext(Dispatchers.IO) {
        val currentVisitor = visitorData
        val payload = buildJsonObject {
            body.forEach { (k, v) -> put(k, v) }
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", profile.clientName)
                    put("clientVersion", profile.clientVersion)
                    put("hl", "en")
                    put("gl", "US")
                    if (currentVisitor.isNotBlank()) put("visitorData", currentVisitor)
                    if (profile.includeUserAgentInContext && profile.userAgent != null) {
                        put("userAgent", profile.userAgent)
                    }
                    profile.extraContext.forEach { (k, v) -> put(k, v) }
                }
                putJsonObject("user") {
                    put("lockedSafetyMode", false)
                }
            }
        }

        val url = "${profile.origin}/youtubei/v1/$endpoint?prettyPrint=false"
        val reqBuilder = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("X-YouTube-Client-Name", profile.clientIdHeader)
            .header("X-YouTube-Client-Version", profile.clientVersion)
            .header("X-Origin", profile.origin)
            .header("Origin", profile.origin)

        if (currentVisitor.isNotBlank()) reqBuilder.header("X-Goog-Visitor-Id", currentVisitor)
        profile.userAgent?.let { reqBuilder.header("User-Agent", it) }

        val client = okHttpClient.newBuilder()
            .callTimeout(12, TimeUnit.SECONDS)
            .build()

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("YouTube Music $endpoint failed with HTTP ${resp.code}")
            }
            val text = resp.body?.string().orEmpty()
            val parsed = json.decodeFromString<JsonObject>(text)
            val newVisitor = parsed["responseContext"]?.jsonObject?.get("visitorData")?.jsonPrimitive?.contentOrNull
            if (!newVisitor.isNullOrBlank()) {
                visitorData = newVisitor
            }
            parsed
        }
    }

    private fun parseSearchResponse(root: JsonObject): List<SearchResultItem> {
        val items = mutableListOf<SearchResultItem>()

        // Top card result (`musicCardShelfRenderer`)
        for (card in root.findAllObjects("musicCardShelfRenderer")) {
            val titleRuns = card["title"]?.extractRuns().orEmpty()
            val title = titleRuns.joinToString("") { it.first }.trim()
            val navBrowse = card.extractBrowseId()
            val navVideo = card.extractVideoId()
            val cover = card.extractBestCover()
            val subRuns = card["subtitle"]?.extractRuns().orEmpty()
            if (navVideo != null && title.isNotBlank()) {
                val artists = extractArtistsFromRuns(subRuns)
                val durationMs = subRuns.firstNotNullOfOrNull { parseDurationMs(it.first) }
                items.add(
                    SearchResultItem.TrackHit(
                        Track(
                            id = navVideo,
                            title = title,
                            artists = artists,
                            durationMs = durationMs,
                            cover = cover,
                            explicit = card.hasExplicitBadge(),
                        ),
                    ),
                )
            } else if (navBrowse != null && title.isNotBlank()) {
                when {
                    navBrowse.startsWith("UC") -> items.add(SearchResultItem.ArtistHit(navBrowse, title, cover, subRuns.firstOrNull()?.first))
                    navBrowse.startsWith("MPREb") || navBrowse.startsWith("OLAK5uy_") -> items.add(
                        SearchResultItem.AlbumHit(navBrowse, title, extractArtistsFromRuns(subRuns), null, cover),
                    )
                    navBrowse.startsWith("VL") || navBrowse.startsWith("PL") || navBrowse.startsWith("RDCLAK") -> items.add(
                        SearchResultItem.PlaylistHit(navBrowse.removePrefix("VL"), title, subRuns.lastOrNull()?.first, cover),
                    )
                }
            }
        }

        // Standard list items (`musicResponsiveListItemRenderer`)
        for (row in root.findAllObjects("musicResponsiveListItemRenderer")) {
            val videoId = row.extractVideoId()
            if (videoId != null) {
                parseListItemAsTrack(row)?.let { items.add(SearchResultItem.TrackHit(it)) }
                continue
            }
            val browseId = row.extractBrowseId() ?: continue
            val cols = row["flexColumns"]?.jsonArray.orEmpty()
            val title = cols.getOrNull(0)?.extractText()?.trim().orEmpty()
            if (title.isBlank()) continue
            val subRuns = cols.getOrNull(1)?.extractRuns().orEmpty()
            val cover = row.extractBestCover()
            when {
                browseId.startsWith("UC") -> items.add(
                    SearchResultItem.ArtistHit(browseId, title, cover, subRuns.lastOrNull()?.first),
                )
                browseId.startsWith("MPREb") || browseId.startsWith("OLAK5uy_") -> {
                    val year = subRuns.firstNotNullOfOrNull { Regex("\\b(19|20)\\d{2}\\b").find(it.first)?.value?.toIntOrNull() }
                    items.add(SearchResultItem.AlbumHit(browseId, title, extractArtistsFromRuns(subRuns), year, cover))
                }
                browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK") -> {
                    items.add(SearchResultItem.PlaylistHit(browseId.removePrefix("VL"), title, subRuns.lastOrNull()?.first, cover))
                }
            }
        }

        return items
    }

    private fun parseListItemAsTrack(
        row: JsonObject,
        defaultArtist: TrackArtist? = null,
        fallbackAlbum: TrackAlbum? = null,
        fallbackCover: Cover? = null,
    ): Track? {
        val videoId = row.extractVideoId() ?: return null
        val cols = row["flexColumns"]?.jsonArray.orEmpty()
        val fixedCols = row["fixedColumns"]?.jsonArray.orEmpty()
        val title = cols.getOrNull(0)?.extractText()?.trim().orEmpty()
        if (title.isBlank()) return null

        val subRuns = cols.drop(1).flatMap { it.extractRuns() }
        val fixedRuns = fixedCols.flatMap { it.extractRuns() }
        val allSubRuns = subRuns + fixedRuns

        var artists = extractArtistsFromRuns(subRuns)
        if (artists.isEmpty() && defaultArtist != null) artists = listOf(defaultArtist)

        val albumRun = subRuns.firstOrNull { (_, id) -> id != null && (id.startsWith("MPREb") || id.startsWith("OLAK5uy_")) }
        val album = albumRun?.let { TrackAlbum(it.second!!, it.first) } ?: fallbackAlbum
        val durationMs = allSubRuns.firstNotNullOfOrNull { parseDurationMs(it.first) }
        val cover = row.extractBestCover() ?: fallbackCover ?: Cover("https://i.ytimg.com/vi/$videoId/hqdefault.jpg", 480, 360)

        return Track(
            id = videoId,
            title = title,
            artists = artists,
            durationMs = durationMs,
            album = album,
            cover = cover,
            explicit = row.hasExplicitBadge(),
        )
    }

    private fun parseTwoRowAsRelease(obj: JsonObject): ArtistRelease? {
        val browseId = obj.extractBrowseId() ?: return null
        val title = obj["title"]?.extractText()?.trim().orEmpty()
        if (title.isBlank()) return null
        val subRuns = obj["subtitle"]?.extractRuns().orEmpty()
        val subText = subRuns.joinToString(" ") { it.first }.lowercase()
        val year = subRuns.firstNotNullOfOrNull { Regex("\\b(19|20)\\d{2}\\b").find(it.first)?.value?.toIntOrNull() }
        val releaseType = when {
            subText.contains("ep") -> "ep"
            subText.contains("single") -> "single"
            else -> "album"
        }
        return ArtistRelease(
            id = browseId,
            title = title,
            year = year,
            cover = obj.extractBestCover(),
            explicit = obj.hasExplicitBadge(),
            releaseType = releaseType,
        )
    }

    private fun extractQueueTracks(root: JsonObject): List<Track> {
        val renderers = root.findAllObjects("playlistPanelVideoRenderer")
        return renderers.mapNotNull { r ->
            val videoId = r["videoId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val title = r["title"]?.extractText()?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val runs = r["longBylineText"]?.extractRuns().orEmpty() + r["shortBylineText"]?.extractRuns().orEmpty()
            val artists = extractArtistsFromRuns(runs).distinctBy { it.name.lowercase() }
            val durationMs = r["lengthText"]?.extractText()?.let { parseDurationMs(it) }
            val cover = r.extractBestCover() ?: Cover("https://i.ytimg.com/vi/$videoId/hqdefault.jpg", 480, 360)
            Track(
                id = videoId,
                title = title,
                artists = artists,
                durationMs = durationMs,
                cover = cover,
                explicit = r.hasExplicitBadge(),
            )
        }
    }

    private fun mergeSearchResults(
        query: String,
        mixed: List<SearchResultItem>,
        tracksRaw: List<SearchResultItem>,
        videosRaw: List<SearchResultItem>,
        includeMixed: Boolean,
    ): List<SearchResultItem> {
        val tracks = tracksRaw.filterIsInstance<SearchResultItem.TrackHit>()
        val videos = videosRaw.filterIsInstance<SearchResultItem.TrackHit>()
        val enrichment = (tracks + videos).associateBy { it.id }

        val out = mutableListOf<SearchResultItem>()
        val seen = LinkedHashSet<String>()
        fun add(item: SearchResultItem) {
            val key = "${item::class.simpleName}:${item.id}"
            if (!seen.add(key)) return
            if (item is SearchResultItem.TrackHit) {
                val det = enrichment[item.id]
                out.add(if (det != null && item.track.durationMs == null && det.track.durationMs != null) det else item)
            } else {
                out.add(item)
            }
        }

        val top = mixed.firstOrNull()
        if (includeMixed && top != null && top !is SearchResultItem.TrackHit) add(top)
        tracks.filter { matchesQuery(query, it.track) }.forEach(::add)
        if (includeMixed) {
            mixed.forEach(::add)
        } else if (top is SearchResultItem.TrackHit && matchesQuery(query, top.track)) {
            add(top)
        }
        videos.filter { !isJunkVideo(it.track.title, query) && matchesQuery(query, it.track) }.forEach(::add)
        tracks.filter { !matchesQuery(query, it.track) }.forEach(::add)
        return out
    }

    private fun matchesType(item: SearchResultItem, type: String): Boolean = when (type) {
        "track" -> item is SearchResultItem.TrackHit
        "artist" -> item is SearchResultItem.ArtistHit
        "album" -> item is SearchResultItem.AlbumHit
        "playlist" -> item is SearchResultItem.PlaylistHit
        else -> true
    }

    private fun matchesQuery(query: String, track: Track): Boolean {
        val tokens = query.lowercase().split(Regex("\\s+")).filter { it.length >= 2 }
        if (tokens.isEmpty()) return true
        val haystack = "${track.title} ${track.artistLine}".lowercase()
        val hits = tokens.count { haystack.contains(it) }
        return hits * 2 >= tokens.size
    }

    private fun isJunkVideo(title: String, query: String): Boolean {
        val lower = title.lowercase()
        val qLower = query.lowercase()
        return JUNK_WORDS.any { word -> lower.contains(word) && !qLower.contains(word) }
    }

    private fun extractArtistsFromRuns(runs: List<Pair<String, String?>>): List<TrackArtist> {
        val explicit = runs.filter { (_, id) -> id != null && id.startsWith("UC") }
            .map { (name, id) -> TrackArtist(id, name.trim()) }
        if (explicit.isNotEmpty()) return explicit
        return runs.filter { (text, id) ->
            val t = text.trim()
            t.isNotBlank() &&
                t !in SEPARATORS &&
                !METADATA_LABELS.contains(t.lowercase()) &&
                parseDurationMs(t) == null &&
                !Regex("^\\d[\\d.,KkMmBb ]*(plays|views|listeners|songs|subscribers).*$", RegexOption.IGNORE_CASE).matches(t) &&
                !Regex("^(19|20)\\d{2}$").matches(t) &&
                (id == null || !id.startsWith("MPREb"))
        }.take(2).map { TrackArtist(it.second, it.first.trim()) }
    }

    private fun JsonElement.extractText(): String = extractRuns().joinToString("") { it.first }

    private fun JsonElement.extractRuns(): List<Pair<String, String?>> {
        val out = mutableListOf<Pair<String, String?>>()
        fun walk(el: JsonElement) {
            when (el) {
                is JsonObject -> {
                    val runs = el["runs"] as? JsonArray
                    if (runs != null) {
                        for (r in runs) {
                            val ro = r as? JsonObject ?: continue
                            val text = ro["text"]?.jsonPrimitive?.contentOrNull ?: continue
                            val browseId = ro["navigationEndpoint"]?.jsonObject
                                ?.get("browseEndpoint")?.jsonObject
                                ?.get("browseId")?.jsonPrimitive?.contentOrNull
                            out.add(text to browseId)
                        }
                    } else {
                        el.values.forEach(::walk)
                    }
                }
                is JsonArray -> el.forEach(::walk)
                else -> Unit
            }
        }
        walk(this)
        return out
    }

    private fun JsonObject.extractVideoId(): String? {
        val direct = this["videoId"]?.jsonPrimitive?.contentOrNull
        if (direct != null && VIDEO_ID_REGEX.matches(direct)) return direct
        for (obj in findAllObjects("watchEndpoint")) {
            val id = obj["videoId"]?.jsonPrimitive?.contentOrNull
            if (id != null && VIDEO_ID_REGEX.matches(id)) return id
        }
        return null
    }

    private fun JsonObject.extractBrowseId(): String? {
        val nav = this["navigationEndpoint"]?.jsonObject?.get("browseEndpoint")?.jsonObject
            ?.get("browseId")?.jsonPrimitive?.contentOrNull
        if (!nav.isNullOrBlank()) return nav
        for (obj in findAllObjects("browseEndpoint")) {
            val id = obj["browseId"]?.jsonPrimitive?.contentOrNull
            if (!id.isNullOrBlank()) return id
        }
        return null
    }

    private fun JsonObject.extractBestCover(): Cover? {
        val thumbs = mutableListOf<JsonObject>()
        fun walk(el: JsonElement) {
            when (el) {
                is JsonObject -> {
                    val arr = el["thumbnails"] as? JsonArray
                    if (arr != null) {
                        arr.mapNotNull { it as? JsonObject }.forEach { thumbs.add(it) }
                    } else {
                        el.values.forEach(::walk)
                    }
                }
                is JsonArray -> el.forEach(::walk)
                else -> Unit
            }
        }
        walk(this)
        val best = thumbs.maxByOrNull { it["width"]?.jsonPrimitive?.intOrNull ?: 0 } ?: return null
        val rawUrl = best["url"]?.jsonPrimitive?.contentOrNull ?: return null
        val highRes = upgradeThumbnailUrl(rawUrl)
        return Cover(
            url = highRes,
            width = best["width"]?.jsonPrimitive?.intOrNull,
            height = best["height"]?.jsonPrimitive?.intOrNull,
        )
    }

    private fun upgradeThumbnailUrl(url: String): String {
        val clean = if (url.startsWith("//")) "https:$url" else url
        if (clean.contains("googleusercontent.com") || clean.contains("ggpht.com")) {
            return clean.replace(Regex("=w\\d+-h\\d+[^&]*$"), "=w600-h600-l90-rj")
                .replace(Regex("=s\\d+[^&]*$"), "=s600")
        }
        return clean
    }

    private fun JsonObject.hasExplicitBadge(): Boolean {
        return findAllObjects("musicInlineBadgeRenderer").any {
            it["icon"]?.jsonObject?.get("iconType")?.jsonPrimitive?.contentOrNull == "MUSIC_EXPLICIT_BADGE"
        }
    }

    private fun JsonElement.findFirstObject(key: String): JsonObject? = findAllObjects(key).firstOrNull()

    private fun JsonElement.findAllObjects(key: String): List<JsonObject> {
        val result = mutableListOf<JsonObject>()
        fun walk(el: JsonElement) {
            when (el) {
                is JsonObject -> {
                    el[key]?.let { value ->
                        if (value is JsonObject) result.add(value)
                    }
                    el.values.forEach(::walk)
                }
                is JsonArray -> el.forEach(::walk)
                else -> Unit
            }
        }
        walk(this)
        return result
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val VIDEO_ID_REGEX = Regex("^[a-zA-Z0-9_-]{11}$")
        private val OPUS_PREFERRED_ITAGS = listOf(251, 140, 250, 249, 139)
        private val AAC_PREFERRED_ITAGS = listOf(140, 139, 251, 250, 249)
        private val SEPARATORS = setOf("•", "·", ",", "&", "-", "|", "–", "—")
        private val METADATA_LABELS = setOf("song", "video", "album", "single", "ep", "artist", "playlist", "podcast")
        private val JUNK_WORDS = listOf("reaction", "tutorial", "karaoke", "piano cover", "8d audio", "1 hour", "10 hours", "tiktok")

        private val SEARCH_PARAMS = mapOf(
            "track" to "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D",
            "video" to "EgWKAQIQAWoKEAkQBRAKEAMQBA%3D%3D",
            "artist" to "EgWKAQIgAWoKEAkQBRAKEAMQBA%3D%3D",
            "album" to "EgWKAQIYAWoKEAkQBRAKEAMQBA%3D%3D",
            "playlist" to "EgWKAQIoAWoKEAkQBRAKEAMQBA%3D%3D",
        )

        val WEB_REMIX_PROFILE = InnertubeProfile(
            clientName = "WEB_REMIX",
            clientVersion = "1.20260911.08.00",
            clientIdHeader = "67",
            origin = "https://music.youtube.com",
        )

        val ANDROID_VR_PROFILE = InnertubeProfile(
            clientName = "ANDROID_VR",
            clientVersion = "1.65.10",
            clientIdHeader = "28",
            origin = "https://www.youtube.com",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            includeUserAgentInContext = true,
            extraContext = mapOf(
                "osName" to JsonPrimitive("Android"),
                "osVersion" to JsonPrimitive("12L"),
                "deviceMake" to JsonPrimitive("Oculus"),
                "deviceModel" to JsonPrimitive("Quest 3"),
                "androidSdkVersion" to JsonPrimitive(32),
            ),
        )

        val VISIONOS_PROFILE = InnertubeProfile(
            clientName = "VISIONOS",
            clientVersion = "1.02",
            clientIdHeader = "101",
            origin = "https://www.youtube.com",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            includeUserAgentInContext = true,
            extraContext = mapOf(
                "osName" to JsonPrimitive("visionOS"),
                "osVersion" to JsonPrimitive("26.5.23O471"),
                "deviceMake" to JsonPrimitive("Apple"),
                "deviceModel" to JsonPrimitive("RealityDevice17,1"),
            ),
        )

        val IOS_PROFILE = InnertubeProfile(
            clientName = "IOS",
            clientVersion = "20.10.4",
            clientIdHeader = "5",
            origin = "https://www.youtube.com",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            includeUserAgentInContext = true,
            extraContext = mapOf(
                "deviceMake" to JsonPrimitive("Apple"),
                "deviceModel" to JsonPrimitive("iPhone16,2"),
                "osName" to JsonPrimitive("iPhone"),
                "osVersion" to JsonPrimitive("18.3.2.22D82"),
            ),
        )

        val TV_PROFILE = InnertubeProfile(
            clientName = "TVHTML5",
            clientVersion = "7.20260707.07.00",
            clientIdHeader = "7",
            origin = "https://www.youtube.com",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)",
            includeUserAgentInContext = true,
        )

        fun toVideoId(trackId: String): String? {
            val clean = trackId.removePrefix("yt:")
            return if (VIDEO_ID_REGEX.matches(clean)) clean else null
        }

        fun parseDurationMs(raw: String): Long? {
            val parts = raw.trim().split(":")
            if (parts.size !in 2..3) return null
            val nums = parts.map { it.toLongOrNull() ?: return null }
            val seconds = when (nums.size) {
                2 -> nums[0] * 60L + nums[1]
                3 -> nums[0] * 3600L + nums[1] * 60L + nums[2]
                else -> return null
            }
            return if (seconds > 0) seconds * 1000L else null
        }

        fun extractExpireMs(url: String): Long? {
            val query = runCatching { URI(url).rawQuery }.getOrNull() ?: return null
            val expireParam = query.split("&").firstOrNull { it.startsWith("expire=") }
                ?.substringAfter("expire=")?.toLongOrNull()
            return expireParam?.takeIf { it > 0 }?.times(1000L)
        }
    }
}
