package com.tryliner.mobile.core.player

import com.tryliner.mobile.core.model.AudioQuality
import com.tryliner.mobile.core.model.SearchResultItem
import com.tryliner.mobile.core.model.Track
import com.tryliner.mobile.core.network.LinerEndpoints
import com.tryliner.mobile.core.network.SoundCloudClient
import com.tryliner.mobile.core.network.YouTubeMusicClient
import com.tryliner.mobile.core.storage.AudioDiskCache
import com.tryliner.mobile.core.storage.LocalLibraryManager
import java.io.IOException

data class ResolvedPlaybackStream(
    val uri: String,
    val source: String,
    val mimeType: String,
    val codec: String,
    val bitrate: Int,
    val isHls: Boolean = false,
    val isLocalOrCached: Boolean = false,
    val isStandIn: Boolean = false,
    val resolvedVideoId: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Exact 1:1 port of `src/features/player/engine/streamResolver.ts` + `linerPlayback.ts`.
 *
 * Resolution priority:
 * 1. Local imported track (`local:<hash>`)
 * 2. Saved offline track / Disk audio cache (zero latency, works offline)
 * 3. SoundCloud (`sc:<id>`) -> progressive MP3 or HLS -> fallback to YouTube stand-in search
 * 4. YouTube track -> Liner R2 presigned CDN (`POST /v1/tracks/:id/playback` with backoff) ->
 *    InnerTube direct audio (ANDROID_VR / VISIONOS / IOS / TVHTML5)
 */
class StreamResolver(
    private val endpoints: LinerEndpoints,
    private val ytMusic: YouTubeMusicClient,
    private val soundCloud: SoundCloudClient,
    private val audioDiskCache: AudioDiskCache,
    private val localLibrary: LocalLibraryManager,
) {
    @Volatile
    private var r2PausedUntilMs: Long = 0L

    fun markR2Failed() {
        r2PausedUntilMs = System.currentTimeMillis() + R2_STREAM_FAILED_BACKOFF_MS
    }

    suspend fun resolve(
        track: Track,
        quality: AudioQuality = AudioQuality.HIGH,
    ): ResolvedPlaybackStream {
        // 1. Local track
        if (track.isLocal) {
            val path = localLibrary.getLocalAudioPath(track.id)
                ?: throw IOException("Local audio file not found for ${track.title}")
            return ResolvedPlaybackStream(
                uri = "file://$path",
                source = "local",
                mimeType = "audio/*",
                codec = "local",
                bitrate = 0,
                isLocalOrCached = true,
            )
        }

        // 2. Saved offline or disk-cached track
        val cachedFile = audioDiskCache.getCachedAudioFile(track.id)
        if (cachedFile != null) {
            return ResolvedPlaybackStream(
                uri = "file://${cachedFile.absolutePath}",
                source = "cache",
                mimeType = guessMime(cachedFile.name),
                codec = cachedFile.extension.ifBlank { "cached" },
                bitrate = 0,
                isLocalOrCached = true,
            )
        }

        // 3. SoundCloud track with automatic YouTube stand-in fallback
        if (track.isSoundCloud) {
            return try {
                val sc = soundCloud.resolveStream(track.id)
                ResolvedPlaybackStream(
                    uri = sc.url,
                    source = "soundcloud",
                    mimeType = sc.mimeType,
                    codec = sc.codec,
                    bitrate = sc.bitrate,
                    isHls = sc.isHls,
                )
            } catch (scErr: Exception) {
                resolveYoutubeStandIn(track, quality) ?: throw scErr
            }
        }

        // 4. YouTube track -> try Liner R2 plan first, then InnerTube direct
        val videoId = YouTubeMusicClient.toVideoId(track.id)
        if (videoId != null) {
            val r2 = tryResolveLinerR2(videoId)
            if (r2 != null) return r2
            return resolveYoutubeDirect(videoId, quality, isStandIn = false)
        }

        // 5. Fallback stand-in search
        return resolveYoutubeStandIn(track, quality)
            ?: throw IOException("No playable stream found for \"${track.title}\"")
    }

    private suspend fun tryResolveLinerR2(videoId: String): ResolvedPlaybackStream? {
        if (System.currentTimeMillis() < r2PausedUntilMs) return null
        if (endpoints.client.currentSession() == null) return null

        val plan = endpoints.requestPlaybackPlan(videoId) ?: return null
        if (plan.source == "r2" && !plan.url.isNullOrBlank()) {
            return ResolvedPlaybackStream(
                uri = plan.url,
                source = "liner_r2",
                mimeType = plan.mimeType ?: "audio/webm",
                codec = plan.codec ?: "opus",
                bitrate = 160_000,
                resolvedVideoId = videoId,
            )
        }
        val retryAfter = plan.retryAfterSeconds
        if (retryAfter != null && retryAfter > 0) {
            r2PausedUntilMs = System.currentTimeMillis() + retryAfter * 1000L
        }
        return null
    }

    private suspend fun resolveYoutubeDirect(
        videoId: String,
        quality: AudioQuality,
        isStandIn: Boolean,
    ): ResolvedPlaybackStream {
        val stream = ytMusic.resolveDirectAudioStream(videoId, preferredCodec = quality.preferredCodec)
        return ResolvedPlaybackStream(
            uri = stream.url,
            source = "youtube_${stream.clientName.lowercase()}",
            mimeType = stream.mimeType,
            codec = stream.codec,
            bitrate = stream.bitrate,
            isStandIn = isStandIn,
            resolvedVideoId = videoId,
            headers = stream.userAgent?.let { mapOf("User-Agent" to it) }.orEmpty(),
        )
    }

    private suspend fun resolveYoutubeStandIn(
        track: Track,
        quality: AudioQuality,
    ): ResolvedPlaybackStream? {
        val query = "${track.artistLine} ${track.title}".trim()
        val hits = runCatching {
            ytMusic.search(query, "track").filterIsInstance<SearchResultItem.TrackHit>()
        }.getOrDefault(emptyList())
        val candidate = hits.firstOrNull { !it.track.isSoundCloud }?.track ?: return null
        val vid = YouTubeMusicClient.toVideoId(candidate.id) ?: return null
        return resolveYoutubeDirect(vid, quality, isStandIn = true)
    }

    private fun guessMime(fileName: String): String = when {
        fileName.endsWith(".webm") -> "audio/webm"
        fileName.endsWith(".m4a") || fileName.endsWith(".mp4") -> "audio/mp4"
        fileName.endsWith(".mp3") -> "audio/mpeg"
        fileName.endsWith(".flac") -> "audio/flac"
        fileName.endsWith(".ogg") -> "audio/ogg"
        else -> "audio/*"
    }

    companion object {
        private const val R2_STREAM_FAILED_BACKOFF_MS = 10 * 60_000L
    }
}
