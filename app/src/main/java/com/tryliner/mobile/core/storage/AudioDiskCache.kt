package com.tryliner.mobile.core.storage

import android.content.Context
import com.tryliner.mobile.core.model.StorageUsageBreakdown
import com.tryliner.mobile.core.model.Track
import com.tryliner.mobile.core.network.LinerApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * 1:1 port of `src/shared/storage/audioCache.ts` + `cacheManager.ts` + `saved-tracks`.
 * Default audio cache limit: 3 GB, minimum: 250 MB, LRU eviction by `lastPlayedAtMs`.
 */
class AudioDiskCache(
    private val context: Context,
    private val database: LinerDatabase,
    private val okHttpClient: OkHttpClient,
    private val settingsStore: SettingsStore,
    private val json: Json = LinerApiClient.DefaultJson,
) {
    private val audioDir = File(context.cacheDir, "liner_audio").apply { mkdirs() }
    private val savedDir = File(context.filesDir, "saved_tracks").apply { mkdirs() }

    suspend fun getCachedAudioFile(trackId: String): File? = withContext(Dispatchers.IO) {
        val saved = database.savedOfflineDao().get(trackId)
        if (saved != null) {
            val f = File(saved.filePath)
            if (f.exists() && f.length() > 0L) return@withContext f
        }
        val cached = database.audioCacheDao().get(trackId) ?: return@withContext null
        val file = File(cached.filePath)
        if (!file.exists() || file.length() == 0L) {
            database.audioCacheDao().delete(trackId)
            return@withContext null
        }
        database.audioCacheDao().touch(trackId, System.currentTimeMillis())
        file
    }

    suspend fun cacheTrackAudio(
        track: Track,
        sourceUrl: String,
        mimeType: String,
        codec: String,
        bitrate: Int,
        headers: Map<String, String> = emptyMap(),
    ): File? = withContext(Dispatchers.IO) {
        if (track.isLocal) return@withContext null
        val ext = extForMime(mimeType, codec)
        val safeName = sha256Hex(track.id)
        val dest = File(audioDir, "$safeName.$ext")
        val tmp = File(audioDir, "$safeName.$ext.part")

        runCatching {
            val req = Request.Builder().url(sourceUrl).apply {
                headers.forEach { (k, v) -> header(k, v) }
            }.get().build()

            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body ?: return@withContext null
                body.byteStream().use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
            }
            if (tmp.length() <= 0L) {
                tmp.delete()
                return@withContext null
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }

            val now = System.currentTimeMillis()
            database.audioCacheDao().upsert(
                AudioCacheEntity(
                    trackId = track.id,
                    filePath = dest.absolutePath,
                    mimeType = mimeType,
                    codec = codec,
                    bitrate = bitrate,
                    sizeBytes = dest.length(),
                    lastPlayedAtMs = now,
                    createdAtMs = now,
                ),
            )
            database.trackMetadataDao().upsert(
                TrackMetadataEntity(
                    id = track.id,
                    trackJson = json.encodeToString(track),
                    updatedAtMs = now,
                ),
            )
            enforceLimit()
            dest
        }.getOrNull()
    }

    suspend fun saveTrackOffline(
        track: Track,
        sourceUrl: String,
        mimeType: String,
        headers: Map<String, String> = emptyMap(),
        isHls: Boolean = false,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val existingCached = if (isHls) null else getCachedAudioFile(track.id)
            val dest = saveOfflineFile(
                savedDir = savedDir,
                trackId = track.id,
                sourceUrl = sourceUrl,
                mimeType = mimeType,
                headers = headers,
                isHls = isHls,
                existingCached = existingCached,
                okHttpClient = okHttpClient,
            ) ?: return@withContext false

            database.savedOfflineDao().upsert(
                SavedOfflineTrackEntity(
                    trackId = track.id,
                    filePath = dest.absolutePath,
                    mimeType = mimeType,
                    sizeBytes = dest.length(),
                    trackJson = json.encodeToString(track),
                    savedAtMs = System.currentTimeMillis(),
                ),
            )
            true
        }

    suspend fun removeSavedOffline(trackId: String) = withContext(Dispatchers.IO) {
        database.savedOfflineDao().get(trackId)?.let { File(it.filePath).delete() }
        database.savedOfflineDao().delete(trackId)
    }

    suspend fun enforceLimit() = withContext(Dispatchers.IO) {
        val limit = settingsStore.state.value.audioCacheLimitBytes.coerceAtLeast(MIN_AUDIO_CACHE_BYTES)
        var total = database.audioCacheDao().totalBytes()
        if (total <= limit) return@withContext
        val oldest = database.audioCacheDao().getAllOldestFirst()
        for (entry in oldest) {
            if (total <= limit) break
            File(entry.filePath).delete()
            database.audioCacheDao().delete(entry.trackId)
            total -= entry.sizeBytes
        }
    }

    suspend fun removeCachedTrack(trackId: String) = withContext(Dispatchers.IO) {
        database.audioCacheDao().get(trackId)?.let { File(it.filePath).delete() }
        database.audioCacheDao().delete(trackId)
    }

    suspend fun computeUsage(): StorageUsageBreakdown = withContext(Dispatchers.IO) {
        val audioBytes = database.audioCacheDao().totalBytes()
        val coversDir = File(context.cacheDir, "image_cache")
        val coversBytes = dirSize(coversDir)
        val dbFile = context.getDatabasePath("liner_db_v1")
        val dbBytes = if (dbFile.exists()) dbFile.length() else 0L
        val localBytes = database.localTrackDao().totalBytes()
        val savedBytes = database.savedOfflineDao().totalBytes()
        StorageUsageBreakdown(
            audioBytes = audioBytes,
            coversBytes = coversBytes,
            lyricsBytes = dbBytes / 3,
            metadataBytes = (dbBytes * 2) / 3,
            localTracksBytes = localBytes,
            savedOfflineBytes = savedBytes,
            audioLimitBytes = settingsStore.state.value.audioCacheLimitBytes,
        )
    }

    suspend fun clearCategories(
        audio: Boolean,
        covers: Boolean,
        lyrics: Boolean,
        metadata: Boolean,
    ) = withContext(Dispatchers.IO) {
        if (audio) {
            audioDir.listFiles()?.forEach { it.delete() }
            database.audioCacheDao().deleteAll()
            database.trackMetadataDao().deleteAll()
        }
        if (covers) {
            File(context.cacheDir, "image_cache").deleteRecursively()
        }
        if (lyrics) {
            database.lyricsDao().deleteAll()
        }
        if (metadata) {
            database.artistCacheDao().deleteAll()
            database.searchHistoryDao().deleteAll()
        }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun extForMime(mimeType: String, codec: String): String = when {
        mimeType.contains("webm") || codec == "opus" -> "webm"
        mimeType.contains("mp4") || mimeType.contains("m4a") || codec == "aac" -> "m4a"
        mimeType.contains("mpeg") || codec == "mp3" -> "mp3"
        mimeType.contains("flac") -> "flac"
        mimeType.contains("ogg") -> "ogg"
        else -> "bin"
    }

    private fun sha256Hex(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val MIN_AUDIO_CACHE_BYTES = 250L * 1024L * 1024L
        const val DEFAULT_AUDIO_CACHE_BYTES = 3L * 1024L * 1024L * 1024L

        internal fun extForMimeStatic(mimeType: String, codec: String): String = when {
            mimeType.contains("webm") || codec == "opus" -> "webm"
            mimeType.contains("mp4") || mimeType.contains("m4a") || codec == "aac" -> "m4a"
            mimeType.contains("mpeg") || codec == "mp3" -> "mp3"
            mimeType.contains("flac") -> "flac"
            mimeType.contains("ogg") -> "ogg"
            else -> "bin"
        }

        internal fun sha256HexStatic(input: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        /**
         * Pure file + HTTP persistence core for offline track downloads:
         * - Rejects HLS playlists (`isHls == true` or `.m3u8` / `mpegurl` MIME)
         * - Handles re-download idempotency cleanly when `existingCached` or `file://` source
         *   already resolves to `dest.canonicalFile`
         * - Writes atomically via `.part` temp file before replacing `dest`
         */
        internal fun saveOfflineFile(
            savedDir: File,
            trackId: String,
            sourceUrl: String,
            mimeType: String,
            headers: Map<String, String> = emptyMap(),
            isHls: Boolean = false,
            existingCached: File? = null,
            okHttpClient: OkHttpClient,
        ): File? {
            if (isHls || mimeType.contains("mpegurl", ignoreCase = true) || sourceUrl.contains(".m3u8", ignoreCase = true)) {
                return null
            }
            savedDir.mkdirs()
            val safeName = sha256HexStatic(trackId)
            val dest = File(savedDir, "$safeName.${extForMimeStatic(mimeType, "opus")}")
            val tmp = File(savedDir, "$safeName.part")

            val ok = when {
                existingCached != null && existingCached.exists() && existingCached.length() > 0L -> {
                    if (existingCached.canonicalFile == dest.canonicalFile && dest.length() > 0L) {
                        true
                    } else {
                        runCatching {
                            existingCached.copyTo(tmp, overwrite = true)
                            if (dest.exists()) dest.delete()
                            if (!tmp.renameTo(dest)) {
                                tmp.copyTo(dest, overwrite = true)
                                tmp.delete()
                            }
                            dest.exists() && dest.length() > 0L
                        }.getOrElse {
                            tmp.delete()
                            false
                        }
                    }
                }
                sourceUrl.startsWith("file://") -> {
                    runCatching {
                        val src = File(java.net.URI(sourceUrl))
                        if (!src.exists() || src.length() <= 0L) return@runCatching false
                        if (src.canonicalFile == dest.canonicalFile) return@runCatching true
                        src.copyTo(tmp, overwrite = true)
                        if (dest.exists()) dest.delete()
                        if (!tmp.renameTo(dest)) {
                            tmp.copyTo(dest, overwrite = true)
                            tmp.delete()
                        }
                        dest.exists() && dest.length() > 0L
                    }.getOrElse {
                        tmp.delete()
                        false
                    }
                }
                else -> {
                    runCatching {
                        val req = Request.Builder().url(sourceUrl).apply {
                            headers.forEach { (k, v) -> header(k, v) }
                        }.get().build()
                        okHttpClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@runCatching false
                            val body = resp.body ?: return@runCatching false
                            body.byteStream().use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                        }
                        if (tmp.length() <= 0L) {
                            tmp.delete()
                            return@runCatching false
                        }
                        if (dest.exists()) dest.delete()
                        if (!tmp.renameTo(dest)) {
                            tmp.copyTo(dest, overwrite = true)
                            tmp.delete()
                        }
                        dest.exists() && dest.length() > 0L
                    }.getOrElse {
                        tmp.delete()
                        false
                    }
                }
            }
            return if (ok) dest else null
        }
    }
}
