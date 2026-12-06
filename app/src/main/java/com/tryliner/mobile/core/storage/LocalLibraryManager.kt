package com.tryliner.mobile.core.storage

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.tryliner.mobile.core.model.Cover
import com.tryliner.mobile.core.model.Track
import com.tryliner.mobile.core.model.TrackAlbum
import com.tryliner.mobile.core.model.TrackArtist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * 1:1 port of `electron/local-tracks/*` — copies user-selected audio files into app-private
 * `local-tracks/audio/<hash>.<ext>` and extracts embedded cover art to `local-tracks/covers/<hash>.jpg`.
 */
class LocalLibraryManager(
    private val context: Context,
    private val database: LinerDatabase,
) {
    private val audioDir = File(context.filesDir, "local-tracks/audio").apply { mkdirs() }
    private val coverDir = File(context.filesDir, "local-tracks/covers").apply { mkdirs() }

    fun observeLocalTracks(): Flow<List<Track>> =
        database.localTrackDao().observeAll().map { list -> list.map(::entityToTrack) }

    suspend fun getLocalAudioPath(trackId: String): String? = withContext(Dispatchers.IO) {
        database.localTrackDao().get(trackId)?.audioPath?.takeIf { File(it).exists() }
    }

    suspend fun importAudioUris(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        var imported = 0
        for (uri in uris) {
            if (importSingleUri(uri)) imported++
        }
        imported
    }

    private suspend fun importSingleUri(uri: Uri): Boolean {
        return runCatching {
            val resolver = context.contentResolver
            val displayName = queryDisplayName(uri) ?: "Local Track"
            val mimeType = resolver.getType(uri) ?: "audio/mpeg"
            val ext = displayName.substringAfterLast('.', "").lowercase().ifBlank { "mp3" }

            // Copy to temp file while computing SHA-256 hash
            val tempFile = File(audioDir, "tmp_${System.nanoTime()}.$ext")
            val digest = MessageDigest.getInstance("SHA-256")
            resolver.openInputStream(uri)?.use { inp ->
                tempFile.outputStream().use { out ->
                    val buf = ByteArray(16_384)
                    while (true) {
                        val read = inp.read(buf)
                        if (read <= 0) break
                        digest.update(buf, 0, read)
                        out.write(buf, 0, read)
                    }
                }
            } ?: return false

            val hash = digest.digest().joinToString("") { "%02x".format(it) }.take(24)
            val existing = database.localTrackDao().getByHash(hash)
            if (existing != null) {
                tempFile.delete()
                return false
            }

            val destAudio = File(audioDir, "$hash.$ext")
            if (!tempFile.renameTo(destAudio)) {
                tempFile.copyTo(destAudio, overwrite = true)
                tempFile.delete()
            }

            var title = displayName.substringBeforeLast('.')
            var artist = "Local Artist"
            var album: String? = null
            var durationMs = 0L
            var coverPath: String? = null

            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(destAudio.absolutePath)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }?.let { title = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() }?.let { artist = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?.takeIf { it.isNotBlank() }?.let { album = it }
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                val artBytes = retriever.embeddedPicture
                if (artBytes != null && artBytes.isNotEmpty()) {
                    val coverFile = File(coverDir, "$hash.jpg")
                    coverFile.writeBytes(artBytes)
                    coverPath = coverFile.absolutePath
                }
            } catch (_: Exception) {
                // Keep fallback file-name metadata
            } finally {
                runCatching { retriever.release() }
            }

            database.localTrackDao().upsert(
                LocalTrackEntity(
                    id = "local:$hash",
                    hash = hash,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    audioPath = destAudio.absolutePath,
                    coverPath = coverPath,
                    mimeType = mimeType,
                    sizeBytes = destAudio.length(),
                    addedAtMs = System.currentTimeMillis(),
                ),
            )
            true
        }.getOrDefault(false)
    }

    suspend fun removeLocalTrack(trackId: String) = withContext(Dispatchers.IO) {
        val entity = database.localTrackDao().get(trackId) ?: return@withContext
        File(entity.audioPath).delete()
        entity.coverPath?.let { File(it).delete() }
        database.localTrackDao().delete(trackId)
    }

    suspend fun removeAllLocalTracks() = withContext(Dispatchers.IO) {
        audioDir.listFiles()?.forEach { it.delete() }
        coverDir.listFiles()?.forEach { it.delete() }
        database.localTrackDao().deleteAll()
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun entityToTrack(e: LocalTrackEntity): Track = Track(
        id = e.id,
        title = e.title,
        artists = listOf(TrackArtist(null, e.artist)),
        durationMs = e.durationMs.takeIf { it > 0L },
        album = e.album?.let { TrackAlbum("local-album:$it", it) },
        cover = e.coverPath?.let { Cover("file://$it") },
    )
}
