package com.tryliner.mobile.core.network

import com.tryliner.mobile.core.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

data class ResolvedSoundCloudStream(
    val url: String,
    val mimeType: String,
    val codec: String,
    val bitrate: Int,
    val isHls: Boolean,
    val expiresAtMs: Long,
)

/**
 * 1:1 port of `packages/soundcloud`:
 * - Dynamic `client_id` extraction from soundcloud.com JS bundles with 401/403 rotation
 * - Search playable tracks (filtering `SNIP`/`BLOCK`)
 * - Track / playlist / resolve URL lookup
 * - Transcoding ranking (`progressive` MP3 > progressive other > HLS MP3 > HLS MP4/AAC > HLS Opus)
 */
class SoundCloudClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json = LinerApiClient.DefaultJson,
) {
    private val clientIdMutex = Mutex()

    @Volatile
    private var cachedClientId: String? = null

    suspend fun searchTracks(query: String, limit: Int = 20): List<Track> {
        val resp = getJson("/search/tracks", mapOf("q" to query, "limit" to limit.toString())) ?: return emptyList()
        return resp["collection"]?.jsonArray.orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter(::isPlayableTrackObj)
            .mapNotNull(::mapTrack)
    }

    suspend fun getTrack(trackId: String): Track? {
        val scId = toSoundCloudId(trackId) ?: return null
        val obj = getJson("/tracks/$scId") ?: return null
        return mapTrack(obj)
    }

    suspend fun getTracks(trackIds: List<String>): List<Track> {
        val scIds = trackIds.mapNotNull(::toSoundCloudId).distinct()
        if (scIds.isEmpty()) return emptyList()
        val out = mutableListOf<Track>()
        for (chunk in scIds.chunked(50)) {
            val raw = requestRaw("/tracks", mapOf("ids" to chunk.joinToString(","))) ?: continue
            val arr = runCatching { json.decodeFromString<JsonArray>(raw) }.getOrNull() ?: continue
            arr.mapNotNull { (it as? JsonObject)?.let(::mapTrack) }.forEach(out::add)
        }
        return out
    }

    suspend fun getRelated(trackId: String, limit: Int = 20): List<Track> {
        val scId = toSoundCloudId(trackId) ?: return emptyList()
        val resp = getJson("/tracks/$scId/related", mapOf("limit" to limit.toString())) ?: return emptyList()
        return resp["collection"]?.jsonArray.orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter(::isPlayableTrackObj)
            .mapNotNull(::mapTrack)
    }

    suspend fun resolveUrl(url: String): JsonObject? {
        return getJson("/resolve", mapOf("url" to url))
    }

    suspend fun resolveStream(trackId: String): ResolvedSoundCloudStream {
        val scId = toSoundCloudId(trackId) ?: throw IOException("Not a SoundCloud track ID: $trackId")
        val trackObj = getJson("/tracks/$scId") ?: throw IOException("SoundCloud track not found")

        val policy = trackObj["policy"]?.jsonPrimitive?.contentOrNull?.uppercase()
        if (policy == "BLOCK") throw IOException("SoundCloud track blocked")
        if (policy == "SNIP") throw IOException("SoundCloud track is preview-only")
        if (trackObj["streamable"]?.jsonPrimitive?.booleanOrNull == false) {
            throw IOException("SoundCloud track is not streamable")
        }

        val trackAuth = trackObj["track_authorization"]?.jsonPrimitive?.contentOrNull
        val transcodings = trackObj["media"]?.jsonObject?.get("transcodings")?.jsonArray
            ?.mapNotNull { it as? JsonObject }
            ?.filter { tc ->
                val snipped = tc["snipped"]?.jsonPrimitive?.booleanOrNull == true
                val protocol = tc["format"]?.jsonObject?.get("protocol")?.jsonPrimitive?.contentOrNull
                val mime = tc["format"]?.jsonObject?.get("mime_type")?.jsonPrimitive?.contentOrNull.orEmpty()
                !snipped && (protocol == "progressive" || (protocol == "hls" && !mime.contains("mpegurl")))
            }
            ?.sortedBy(::transcodingRank)
            .orEmpty()

        if (transcodings.isEmpty()) throw IOException("No playable SoundCloud transcoding")

        var lastErr: Exception? = null
        for (tc in transcodings) {
            try {
                val tcUrl = tc["url"]?.jsonPrimitive?.contentOrNull ?: continue
                val protocol = tc["format"]?.jsonObject?.get("protocol")?.jsonPrimitive?.contentOrNull ?: "progressive"
                val mime = tc["format"]?.jsonObject?.get("mime_type")?.jsonPrimitive?.contentOrNull ?: "audio/mpeg"
                val preset = tc["preset"]?.jsonPrimitive?.contentOrNull.orEmpty()

                val params = if (trackAuth != null) mapOf("track_authorization" to trackAuth) else emptyMap()
                val mediaObj = getJson(tcUrl, params) ?: continue
                val mediaUrl = mediaObj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue

                val (codec, normMime, bitrate) = formatForTranscoding(mime, preset)
                return ResolvedSoundCloudStream(
                    url = mediaUrl,
                    mimeType = normMime,
                    codec = codec,
                    bitrate = bitrate,
                    isHls = protocol == "hls",
                    expiresAtMs = System.currentTimeMillis() + 4 * 60_000L,
                )
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: IOException("SoundCloud stream lookup failed")
    }

    internal fun transcodingRank(tc: JsonObject): Int {
        val fmt = tc["format"]?.jsonObject
        val protocol = fmt?.get("protocol")?.jsonPrimitive?.contentOrNull.orEmpty()
        val mime = fmt?.get("mime_type")?.jsonPrimitive?.contentOrNull.orEmpty()
        val isMpeg = mime.startsWith("audio/mpeg")
        if (protocol == "progressive") return if (isMpeg) 0 else 1
        if (isMpeg) return 2
        if (mime.contains("mp4")) return 3
        return 4
    }

    private fun formatForTranscoding(mime: String, preset: String): Triple<String, String, Int> {
        val kbps = Regex("(\\d+)k", RegexOption.IGNORE_CASE).find(preset)?.groupValues?.get(1)?.toIntOrNull()
        fun br(fallback: Int) = if (kbps != null && kbps > 0) kbps * 1000 else fallback
        return when {
            mime.contains("opus") || preset.startsWith("opus") -> Triple("opus", "audio/ogg", br(64_000))
            mime.contains("mp4") || mime.contains("aac") || preset.startsWith("aac") -> Triple("aac", "audio/mp4", br(128_000))
            else -> Triple("mp3", "audio/mpeg", br(128_000))
        }
    }

    private fun isPlayableTrackObj(obj: JsonObject): Boolean {
        if (obj["streamable"]?.jsonPrimitive?.booleanOrNull == false) return false
        val policy = obj["policy"]?.jsonPrimitive?.contentOrNull?.uppercase()
        return policy != "SNIP" && policy != "BLOCK"
    }

    fun mapTrack(obj: JsonObject): Track? {
        val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val user = obj["user"]?.jsonObject
        val userName = user?.get("username")?.jsonPrimitive?.contentOrNull?.trim()
        val userId = user?.get("id")?.jsonPrimitive?.contentOrNull?.let { "sc:user:$it" }
        val publisherArtist = obj["publisher_metadata"]?.jsonObject?.get("artist")?.jsonPrimitive?.contentOrNull?.trim()
        val artistName = publisherArtist?.takeIf { it.isNotBlank() } ?: userName ?: "SoundCloud Artist"

        val durationMs = obj["full_duration"]?.jsonPrimitive?.longOrNull
            ?: obj["duration"]?.jsonPrimitive?.longOrNull
        val rawArt = obj["artwork_url"]?.jsonPrimitive?.contentOrNull
            ?: user?.get("avatar_url")?.jsonPrimitive?.contentOrNull
        val highArt = rawArt?.replace("-large.", "-t500x500.")
        val plays = obj["playback_count"]?.jsonPrimitive?.longOrNull
        val explicit = obj["publisher_metadata"]?.jsonObject?.get("explicit")?.jsonPrimitive?.booleanOrNull

        return Track(
            id = "sc:$id",
            title = title,
            artists = listOf(TrackArtist(userId, artistName)),
            durationMs = durationMs,
            cover = highArt?.let { Cover(it, 500, 500, rawArt) },
            explicit = explicit,
            plays = plays,
        )
    }

    private suspend fun getJson(pathOrUrl: String, params: Map<String, String> = emptyMap()): JsonObject? {
        val raw = requestRaw(pathOrUrl, params) ?: return null
        return runCatching { json.decodeFromString<JsonObject>(raw) }.getOrNull()
    }

    private suspend fun requestRaw(pathOrUrl: String, params: Map<String, String> = emptyMap()): String? =
        withContext(Dispatchers.IO) {
            var cid = getClientId() ?: return@withContext null
            var response = executeGet(buildUrl(pathOrUrl, params, cid))
            if (response.first == 401 || response.first == 403) {
                cid = refreshClientId(cid) ?: return@withContext null
                response = executeGet(buildUrl(pathOrUrl, params, cid))
            }
            if (response.first in 200..299) response.second else null
        }

    private fun buildUrl(pathOrUrl: String, params: Map<String, String>, clientId: String): String {
        val full = if (pathOrUrl.startsWith("http")) pathOrUrl else "$API_BASE$pathOrUrl"
        val builder = full.toHttpUrlOrNull()?.newBuilder() ?: return full
        params.forEach { (k, v) -> builder.setQueryParameter(k, v) }
        builder.setQueryParameter("client_id", clientId)
        return builder.build().toString()
    }

    private fun executeGet(url: String): Pair<Int, String> {
        val req = Request.Builder().url(url).get().build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { r -> r.code to r.body?.string().orEmpty() }
        }.getOrDefault(0 to "")
    }

    private suspend fun getClientId(): String? = clientIdMutex.withLock {
        cachedClientId?.let { return@withLock it }
        discoverClientId().also { cachedClientId = it }
    }

    private suspend fun refreshClientId(rejected: String): String? = clientIdMutex.withLock {
        if (cachedClientId == rejected) cachedClientId = null
        discoverClientId()?.takeIf { it != rejected }.also { if (it != null) cachedClientId = it }
    }

    private suspend fun discoverClientId(): String? = withContext(Dispatchers.IO) {
        val (code, html) = executeGet(SOUNDCLOUD_HOME)
        if (code !in 200..299) return@withContext null
        val scriptUrls = SCRIPT_REGEX.findAll(html).map { m ->
            val u = m.groupValues[1]
            if (u.startsWith("//")) "https:$u" else u
        }.toList().reversed()

        for (scriptUrl in scriptUrls) {
            val (sc, js) = executeGet(scriptUrl)
            if (sc !in 200..299) continue
            val match = CLIENT_ID_REGEX.find(js)?.groupValues?.get(1)
            if (!match.isNullOrBlank()) return@withContext match
        }
        null
    }

    companion object {
        const val API_BASE = "https://api-v2.soundcloud.com"
        const val SOUNDCLOUD_HOME = "https://soundcloud.com"
        private val SCRIPT_REGEX = Regex("""src="((?:https:)?//a-v2\.sndcdn\.com/assets/[^"]+\.js)"""")
        private val CLIENT_ID_REGEX = Regex("""client_id\s*[:=]\s*"([a-zA-Z0-9]{32})"""")

        fun toSoundCloudId(trackId: String): String? {
            if (!trackId.startsWith("sc:")) return null
            val raw = trackId.removePrefix("sc:")
            return raw.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
        }
    }
}
