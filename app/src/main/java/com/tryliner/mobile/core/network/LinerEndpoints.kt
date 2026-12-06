package com.tryliner.mobile.core.network

import com.tryliner.mobile.core.crypto.ProofOfWorkSolver
import com.tryliner.mobile.core.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

/**
 * 1:1 typed port of all Liner Backend API endpoints (`src/shared/api/endpoints`).
 */
class LinerEndpoints(
    val client: LinerApiClient,
) {
    private val json get() = client.json

    // ---- Auth ----

    suspend fun fetchAuthChallenge(purpose: String, email: String): PowChallenge? {
        return try {
            val res = client.executeRequest(
                method = "POST",
                path = "/v1/auth/challenge",
                body = json.encodeToString(ChallengeRequest(purpose, email)),
                allowRefresh = false,
            )
            json.decodeFromString<PowChallenge>(res.body)
        } catch (e: LinerApiException) {
            if (e.statusCode == 404) null else throw e
        }
    }

    private suspend fun solveAuthProof(purpose: String, email: String): PowSolution? {
        val challenge = fetchAuthChallenge(purpose, email) ?: return null
        if (challenge.mode == "off" || challenge.algorithm != ProofOfWorkSolver.SUPPORTED_ALGORITHM) {
            return null
        }
        return ProofOfWorkSolver.solve(challenge)
    }

    suspend fun login(email: String, password: String): AuthTokens {
        return withRetryablePow("login", email) { pow ->
            val res = client.executeRequest(
                method = "POST",
                path = "/v1/auth/login",
                body = json.encodeToString(LoginRequest(email.trim(), password, pow)),
                allowRefresh = false,
            )
            val tokens = json.decodeFromString<AuthTokens>(res.body)
            client.setSession(tokens)
            tokens
        }
    }

    suspend fun register(
        email: String,
        password: String,
        username: String,
        displayName: String,
    ): AuthTokens {
        return withRetryablePow("register", email) { pow ->
            val res = client.executeRequest(
                method = "POST",
                path = "/v1/auth/register",
                body = json.encodeToString(
                    RegisterRequest(
                        email = email.trim(),
                        password = password,
                        username = username.trim().lowercase(),
                        displayName = displayName.trim(),
                        pow = pow,
                    ),
                ),
                allowRefresh = false,
            )
            val tokens = json.decodeFromString<AuthTokens>(res.body)
            client.setSession(tokens)
            tokens
        }
    }

    suspend fun requestPasswordReset(email: String): RecoveryRequestAccepted {
        return withRetryablePow("reset", email) { pow ->
            val res = client.executeRequest(
                method = "POST",
                path = "/v1/auth/recovery-link",
                body = json.encodeToString(RecoveryRequest(email.trim(), pow)),
                allowRefresh = false,
            )
            json.decodeFromString(res.body)
        }
    }

    suspend fun checkUsername(username: String): UsernameAvailability {
        val clean = enc(username.trim().lowercase())
        val res = client.executeRequest(
            method = "GET",
            path = "/v1/auth/username-available?username=$clean",
            allowRefresh = false,
        )
        return json.decodeFromString(res.body)
    }

    suspend fun getMe(): AuthUser {
        val res = client.executeRequest("GET", "/v1/me")
        return json.decodeFromString(res.body)
    }

    suspend fun startProviderSignIn(provider: String, secretHash: String): ProviderSignInStart {
        val res = client.executeRequest(
            method = "POST",
            path = "/v1/auth/oauth/${enc(provider)}",
            body = json.encodeToString(SecretHashBody(secretHash)),
            allowRefresh = false,
        )
        return json.decodeFromString(res.body)
    }

    suspend fun claimProviderSignIn(attemptId: String, secret: String): ProviderSignInAttempt {
        val res = client.executeRequest(
            method = "POST",
            path = "/v1/auth/oauth/attempts/${enc(attemptId)}",
            body = json.encodeToString(SecretBody(secret)),
            allowRefresh = false,
        )
        val attempt = json.decodeFromString<ProviderSignInAttempt>(res.body)
        attempt.tokens?.let { client.setSession(it) }
        return attempt
    }

    suspend fun connectProviderSignIn(
        attemptId: String,
        secret: String,
        password: String? = null,
        takeOver: Boolean? = null,
    ): AuthTokens {
        val res = client.executeRequest(
            method = "POST",
            path = "/v1/auth/oauth/attempts/${enc(attemptId)}/connection",
            body = json.encodeToString(
                ConnectProviderSignInBody(
                    secret = secret,
                    password = password,
                    takeOver = takeOver,
                ),
            ),
            allowRefresh = false,
        )
        val tokens = json.decodeFromString<AuthTokens>(res.body)
        client.setSession(tokens)
        return tokens
    }

    suspend fun finishProviderSignUp(
        attemptId: String,
        secret: String,
        email: String,
    ): AuthTokens {
        val res = client.executeRequest(
            method = "POST",
            path = "/v1/auth/oauth/attempts/${enc(attemptId)}/account",
            body = json.encodeToString(
                FinishProviderSignUpBody(
                    secret = secret,
                    email = email.trim(),
                ),
            ),
            allowRefresh = false,
        )
        val tokens = json.decodeFromString<AuthTokens>(res.body)
        client.setSession(tokens)
        return tokens
    }

    // ---- Account ----

    suspend fun fetchAccountSessions(): AccountSessionsAnswer {
        val res = client.executeRequest("GET", "/v1/me/sessions")
        return json.decodeFromString(res.body)
    }

    suspend fun endAccountSession(sessionId: String) {
        client.executeRequest("DELETE", "/v1/me/sessions/${enc(sessionId)}")
    }

    suspend fun endOtherAccountSessions() {
        client.executeRequest("DELETE", "/v1/me/sessions")
    }

    suspend fun changePassword(
        currentPassword: String?,
        newPassword: String,
        signOutOtherSessions: Boolean = false,
    ) {
        client.executeRequest(
            "PUT",
            "/v1/me/password",
            json.encodeToString(ChangePasswordBody(currentPassword, newPassword, signOutOtherSessions)),
        )
    }

    suspend fun changeEmail(email: String, password: String?): AuthUser {
        val res = client.executeRequest(
            "PUT",
            "/v1/me/email",
            json.encodeToString(ChangeEmailBody(email, password)),
        )
        return json.decodeFromString(res.body)
    }

    suspend fun changeUsername(username: String): AuthUser {
        val res = client.executeRequest(
            "PUT",
            "/v1/me/username",
            json.encodeToString(ChangeUsernameBody(username.trim().lowercase())),
        )
        return json.decodeFromString(res.body)
    }

    suspend fun fetchConnections(): ConnectionsAnswer {
        val res = client.executeRequest("GET", "/v1/me/connections")
        return json.decodeFromString(res.body)
    }

    suspend fun connectAccount(provider: String): ConnectionAuthorize {
        val res = client.executeRequest("POST", "/v1/me/connections/${enc(provider)}")
        return json.decodeFromString(res.body)
    }

    suspend fun disconnectAccount(provider: String) {
        client.executeRequest("DELETE", "/v1/me/connections/${enc(provider)}")
    }

    suspend fun deleteAccount(password: String? = null, confirmation: String? = null) {
        client.executeRequest(
            "DELETE",
            "/v1/me",
            json.encodeToString(DeleteAccountBody(password = password, confirmation = confirmation)),
        )
    }

    // ---- Library ----

    suspend fun listLikedTracks(limit: Int = 100, cursor: String? = null): LikedTracksPage {
        val q = buildQuery("limit" to limit.toString(), "cursor" to cursor)
        val res = client.executeRequest("GET", "/v1/me/likes$q")
        return json.decodeFromString(res.body)
    }

    suspend fun likeTrack(trackId: String, waveBatchId: String? = null) {
        require(!trackId.startsWith("local:")) { "Local tracks stay on this device" }
        val body = waveBatchId?.let { json.encodeToString(WaveBatchIdBody(it)) }
        client.executeRequest("PUT", "/v1/me/likes/${enc(trackId)}", body)
    }

    suspend fun unlikeTrack(trackId: String) {
        client.executeRequest("DELETE", "/v1/me/likes/${enc(trackId)}")
    }

    suspend fun listSavedArtists(): SavedArtists {
        val res = client.executeRequest("GET", "/v1/me/saved/artists")
        return json.decodeFromString(res.body)
    }

    suspend fun listSavedAlbums(): SavedCollections {
        val res = client.executeRequest("GET", "/v1/me/saved/albums")
        return json.decodeFromString(res.body)
    }

    suspend fun listSavedPlaylists(): SavedCollections {
        val res = client.executeRequest("GET", "/v1/me/saved/playlists")
        return json.decodeFromString(res.body)
    }

    suspend fun saveCollection(kind: String, id: String) {
        client.executeRequest("PUT", "/v1/me/saved/$kind/${enc(id)}")
    }

    suspend fun removeCollection(kind: String, id: String) {
        client.executeRequest("DELETE", "/v1/me/saved/$kind/${enc(id)}")
    }

    // ---- Playlists ----

    suspend fun listPlaylists(): PlaylistList {
        val res = client.executeRequest("GET", "/v1/me/playlists")
        return json.decodeFromString(res.body)
    }

    suspend fun readUserPlaylist(
        id: String,
        limit: Int? = null,
        etag: String? = null,
    ): Pair<PlaylistDetails?, String?> {
        val q = buildQuery("limit" to limit?.toString())
        val headers = if (etag != null) mapOf("If-None-Match" to etag) else emptyMap()
        val res = client.executeRequest("GET", "/v1/playlists/${enc(id)}$q", extraHeaders = headers)
        if (res.statusCode == 304 || res.body.isBlank()) return null to etag
        return json.decodeFromString<PlaylistDetails>(res.body) to res.etag
    }

    suspend fun createPlaylist(title: String, description: String? = null, isPublic: Boolean = false): UserPlaylist {
        val res = client.executeRequest(
            "POST",
            "/v1/me/playlists",
            json.encodeToString(CreatePlaylistBody(title.trim(), description?.trim()?.takeIf { it.isNotEmpty() })),
        )
        val created = json.decodeFromString<UserPlaylist>(res.body)
        return if (isPublic && !created.isPublic) {
            runCatching { setPlaylistVisibility(created.id, true) }.getOrDefault(created)
        } else {
            created
        }
    }

    suspend fun updatePlaylist(id: String, title: String?, description: String?): UserPlaylist {
        val res = client.executeRequest(
            "PATCH",
            "/v1/playlists/${enc(id)}",
            json.encodeToString(UpdatePlaylistBody(title?.trim(), description?.trim())),
        )
        return json.decodeFromString(res.body)
    }

    suspend fun setPlaylistVisibility(id: String, isPublic: Boolean): UserPlaylist {
        val res = client.executeRequest(
            "PUT",
            "/v1/playlists/${enc(id)}/visibility",
            json.encodeToString(VisibilityBody(isPublic)),
        )
        return json.decodeFromString(res.body)
    }

    suspend fun deletePlaylist(id: String) {
        client.executeRequest("DELETE", "/v1/playlists/${enc(id)}")
    }

    suspend fun copyPlaylist(id: String): UserPlaylist {
        val res = client.executeRequest("POST", "/v1/playlists/${enc(id)}/copies")
        return json.decodeFromString(res.body)
    }

    suspend fun addPlaylistTracks(playlistId: String, trackIds: List<String>): AddItemsResult {
        val cleanIds = trackIds.filter { !it.startsWith("local:") }
        require(cleanIds.isNotEmpty()) { "No remote tracks to add" }
        var total: AddItemsResult? = null
        for (chunk in cleanIds.chunked(500)) {
            val result = addChunkWithRetry(playlistId, chunk)
            total = if (total == null) {
                result
            } else {
                total.copy(
                    added = total.added + result.added,
                    duplicates = total.duplicates + result.duplicates,
                    rejected = total.rejected + result.rejected,
                    overLimit = total.overLimit + result.overLimit,
                    playlist = result.playlist,
                )
            }
        }
        return total!!
    }

    private suspend fun addChunkWithRetry(playlistId: String, chunk: List<String>): AddItemsResult {
        var attempt = 0
        while (true) {
            try {
                val res = client.executeRequest(
                    "POST",
                    "/v1/playlists/${enc(playlistId)}/items",
                    json.encodeToString(AddPlaylistItemsBody(chunk)),
                )
                return json.decodeFromString(res.body)
            } catch (e: LinerApiException) {
                if (e.statusCode == 503 && attempt < 2) {
                    attempt++
                    delay(500L * attempt)
                    continue
                }
                throw e
            }
        }
    }

    suspend fun removePlaylistItem(playlistId: String, itemId: String) {
        try {
            client.executeRequest("DELETE", "/v1/playlists/${enc(playlistId)}/items/${enc(itemId)}")
        } catch (e: LinerApiException) {
            if (e.code != "ITEM_NOT_FOUND") throw e
        }
    }

    suspend fun movePlaylistItem(
        playlistId: String,
        itemId: String,
        beforeItemId: String?,
        revision: Int,
    ): UserPlaylist {
        val payload = buildJsonObject {
            if (beforeItemId != null) put("beforeItemId", beforeItemId) else put("beforeItemId", JsonNull)
            put("revision", revision)
        }
        val res = client.executeRequest(
            "POST",
            "/v1/playlists/${enc(playlistId)}/items/${enc(itemId)}/move",
            payload.toString(),
        )
        return json.decodeFromString(res.body)
    }

    suspend fun createPlaylistCoverUpload(
        playlistId: String,
        contentType: String,
        size: Long,
    ): MediaUpload {
        val res = client.executeRequest(
            "POST",
            "/v1/playlists/${enc(playlistId)}/cover/uploads",
            json.encodeToString(MediaUploadRequestBody(contentType = contentType, size = size)),
        )
        return json.decodeFromString(res.body)
    }

    suspend fun finishPlaylistCover(playlistId: String, uploadId: String): UserPlaylist {
        val res = client.executeRequest(
            "PUT",
            "/v1/playlists/${enc(playlistId)}/cover",
            json.encodeToString(FinishUploadBody(uploadId = uploadId)),
        )
        return json.decodeFromString(res.body)
    }

    suspend fun removePlaylistCover(playlistId: String): UserPlaylist {
        val res = client.executeRequest(
            "DELETE",
            "/v1/playlists/${enc(playlistId)}/cover",
        )
        return json.decodeFromString(res.body)
    }

    suspend fun uploadBinaryToPresignedUrl(
        upload: MediaUpload,
        bytes: ByteArray,
        fallbackContentType: String = "image/webp",
    ) = withContext(Dispatchers.IO) {
        val contentType = upload.headers["content-type"]
            ?: upload.headers["Content-Type"]
            ?: fallbackContentType
        val req = Request.Builder()
            .url(upload.url)
            .method(upload.method.ifBlank { "PUT" }, bytes.toRequestBody(contentType.toMediaType()))
            .header("Content-Type", contentType)
            .build()
        client.okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw LinerApiException(
                    statusCode = resp.code,
                    message = "Upload failed (HTTP ${resp.code})",
                    code = "UPLOAD_FAILED",
                )
            }
        }
    }

    suspend fun uploadPlaylistCover(
        playlistId: String,
        bytes: ByteArray,
        contentType: String = "image/webp",
    ): UserPlaylist {
        val upload = createPlaylistCoverUpload(playlistId, contentType, bytes.size.toLong())
        uploadBinaryToPresignedUrl(upload, bytes, contentType)
        return finishPlaylistCover(playlistId, upload.uploadId)
    }

    suspend fun searchPublicPlaylists(query: String, limit: Int = 20): PublicPlaylistSearchResult {
        val q = buildQuery("q" to query, "limit" to limit.toString())
        val res = client.executeRequest("GET", "/v1/playlists$q")
        return json.decodeFromString(res.body)
    }

    // ---- History, Charts, Daily Mixes, Wave, Radio, Playback Plan ----

    suspend fun recordPlaybackEvent(payload: RecordPlaybackEventRequest) {
        client.executeRequest("POST", "/v1/me/history", json.encodeToString(payload))
    }

    suspend fun getHistory(cursor: String? = null, limit: Int = 30): PlaybackHistoryResponse {
        val q = buildQuery("limit" to limit.toString(), "cursor" to cursor)
        val res = client.executeRequest("GET", "/v1/me/history$q")
        return json.decodeFromString(res.body)
    }

    suspend fun getPopularTracks(window: String = "7d", limit: Int = 50): PopularTracksResponse {
        val q = buildQuery("window" to window, "limit" to limit.toString())
        val res = client.executeRequest("GET", "/v1/charts/tracks$q")
        return json.decodeFromString(res.body)
    }

    suspend fun getPopularAlbums(window: String = "7d", limit: Int = 20): PopularAlbumsResponse {
        val q = buildQuery("window" to window, "limit" to limit.toString())
        val res = client.executeRequest("GET", "/v1/charts/albums$q")
        return json.decodeFromString(res.body)
    }

    suspend fun getMostSaved(type: String = "all", limit: Int = 20): MostSavedResponse {
        val q = buildQuery("type" to type, "limit" to limit.toString())
        val res = client.executeRequest("GET", "/v1/charts/saved$q")
        return json.decodeFromString(res.body)
    }

    suspend fun getDailyMixes(): DailyMixesResponse {
        val res = client.executeRequest("GET", "/v1/me/mixes")
        return json.decodeFromString(res.body)
    }

    suspend fun getWaveStyles(): List<WaveStyle> {
        val res = client.executeRequest("GET", "/v1/me/wave/styles", timeoutMs = 8_000L)
        return json.decodeFromString<WaveStylesResponse>(res.body).items
    }

    suspend fun getWave(
        k: Int = 20,
        exclude: List<String> = emptyList(),
        style: String? = null,
        discovery: WaveDiscovery = WaveDiscovery.BALANCED,
    ): WaveBatch {
        val q = buildQuery(
            "k" to k.toString(),
            "exclude" to exclude.takeIf { it.isNotEmpty() }?.joinToString(","),
            "style" to style?.takeIf { it.isNotBlank() },
            "discovery" to discovery.takeIf { it != WaveDiscovery.BALANCED }?.apiValue,
        )
        val res = client.executeRequest("GET", "/v1/me/wave$q", timeoutMs = 8_000L)
        return json.decodeFromString(res.body)
    }

    suspend fun getLinerRadio(
        trackId: String,
        k: Int = 19,
        exclude: List<String> = emptyList(),
    ): RadioStationResponse {
        val q = buildQuery(
            "k" to k.toString(),
            "exclude" to exclude.takeIf { it.isNotEmpty() }?.joinToString(","),
        )
        val res = client.executeRequest("GET", "/v1/me/radio/${enc(trackId)}$q", timeoutMs = 8_000L)
        return json.decodeFromString(res.body)
    }

    suspend fun requestPlaybackPlan(trackId: String): PlaybackPlanResponse? {
        return runCatching {
            val res = client.executeRequest(
                method = "POST",
                path = "/v1/tracks/${enc(trackId)}/playback",
                body = "{}",
                timeoutMs = 5_000L,
            )
            json.decodeFromString<PlaybackPlanResponse>(res.body)
        }.getOrNull()
    }

    // ---- Lyrics ----

    fun streamLyricsSse(trackId: String, heldEtag: String? = null): Flow<LinerApiClient.SseFrame> {
        return client.streamSse("/v1/tracks/${enc(trackId)}/lyrics", heldEtag)
    }

    suspend fun searchLyrics(title: String, artist: String, durationMs: Long? = null): LyricsSearchResult? {
        val q = buildQuery(
            "title" to title.trim(),
            "artist" to artist.trim(),
            "durationMs" to durationMs?.takeIf { it > 0 }?.toString(),
        )
        return try {
            val res = client.executeRequest("GET", "/v1/me/lyrics/search$q")
            json.decodeFromString<LyricsSearchResult>(res.body)
        } catch (e: LinerApiException) {
            if (e.statusCode == 404 && e.code == "LYRICS_NOT_FOUND") null else throw e
        }
    }

    suspend fun reportLyrics(
        trackId: String,
        title: String,
        artist: String,
        durationMs: Long?,
        reasons: List<String>,
        provider: String?,
        syncLevel: String? = null,
        offsetMs: Long? = null,
        note: String? = null,
    ) {
        client.executeRequest(
            "PUT",
            "/v1/me/lyrics/reports/${enc(trackId)}",
            json.encodeToString(
                LyricsReportBody(
                    reasons = reasons.ifEmpty { listOf("out_of_sync") },
                    provider = provider,
                    syncLevel = syncLevel,
                    offsetMs = offsetMs,
                    note = note?.takeIf { it.isNotBlank() },
                    title = title.trim().take(300),
                    artist = artist.trim().take(300),
                    durationMs = durationMs?.takeIf { it > 0 },
                ),
            ),
        )
    }

    suspend fun lyricsChangesSince(since: String): LyricsChangesResponse {
        val res = client.executeRequest("GET", "/v1/me/lyrics/changes?since=${enc(since)}")
        return json.decodeFromString(res.body)
    }

    // ---- Profiles, Friends, Notifications, Hidden ----

    suspend fun searchProfiles(query: String, limit: Int = 20): ProfileSearchResult {
        val q = buildQuery("q" to query, "limit" to limit.toString())
        val res = client.executeRequest("GET", "/v1/profiles$q")
        return json.decodeFromString(res.body)
    }

    suspend fun getProfile(ref: String): ProfileView {
        val res = client.executeRequest("GET", "/v1/profiles/${enc(ref)}")
        return json.decodeFromString(res.body)
    }

    suspend fun saveProfileIdentity(input: ProfileIdentityInput) {
        client.executeRequest("PATCH", "/v1/me/profile", json.encodeToString(input))
    }

    suspend fun createMediaUpload(
        kind: String = "avatar",
        contentType: String,
        size: Long,
    ): MediaUpload {
        val res = client.executeRequest(
            "POST",
            "/v1/me/media/${enc(kind)}/uploads",
            json.encodeToString(MediaUploadRequestBody(contentType = contentType, size = size)),
        )
        return json.decodeFromString(res.body)
    }

    suspend fun finishMediaUpload(
        kind: String = "avatar",
        uploadId: String,
    ): MediaImage {
        val res = client.executeRequest(
            "PUT",
            "/v1/me/media/${enc(kind)}",
            json.encodeToString(FinishUploadBody(uploadId = uploadId)),
        )
        return json.decodeFromString(res.body)
    }

    suspend fun removeMedia(kind: String = "avatar") {
        client.executeRequest("DELETE", "/v1/me/media/${enc(kind)}")
    }

    suspend fun uploadProfileAvatar(
        bytes: ByteArray,
        contentType: String = "image/webp",
    ): MediaImage {
        val upload = createMediaUpload("avatar", contentType, bytes.size.toLong())
        uploadBinaryToPresignedUrl(upload, bytes, contentType)
        return finishMediaUpload("avatar", upload.uploadId)
    }

    suspend fun listFriends(cursor: String? = null, limit: Int = 50): FriendsPage {
        val q = buildQuery("cursor" to cursor, "limit" to limit.toString())
        val res = client.executeRequest("GET", "/v1/me/friends$q")
        return json.decodeFromString(res.body)
    }

    suspend fun listFriendRequests(direction: String, cursor: String? = null, limit: Int = 50): FriendRequestsPage {
        val q = buildQuery("direction" to direction, "cursor" to cursor, "limit" to limit.toString())
        val res = client.executeRequest("GET", "/v1/me/friend-requests$q")
        return json.decodeFromString(res.body)
    }

    suspend fun sendFriendRequest(userId: String) {
        client.executeRequest("POST", "/v1/me/friend-requests", json.encodeToString(UserIdBody(userId)))
    }

    suspend fun cancelFriendRequest(userId: String) {
        client.executeRequest("DELETE", "/v1/me/friend-requests/${enc(userId)}")
    }

    suspend fun acceptFriendRequest(userId: String) {
        client.executeRequest("PUT", "/v1/me/friends/${enc(userId)}")
    }

    suspend fun removeFriend(userId: String) {
        client.executeRequest("DELETE", "/v1/me/friends/${enc(userId)}")
    }

    suspend fun listNotifications(cursor: String? = null, limit: Int = 30): NotificationsPage {
        val q = buildQuery("cursor" to cursor, "limit" to limit.toString())
        val res = client.executeRequest("GET", "/v1/me/notifications$q")
        return json.decodeFromString(res.body)
    }

    suspend fun markAllNotificationsRead() {
        client.executeRequest("PATCH", "/v1/me/notifications", """{"read":true}""")
    }

    suspend fun markNotificationRead(id: String) {
        client.executeRequest("PATCH", "/v1/me/notifications/${enc(id)}", """{"read":true}""")
    }

    suspend fun dismissNotification(id: String) {
        client.executeRequest("DELETE", "/v1/me/notifications/${enc(id)}")
    }

    suspend fun listHidden(): List<HiddenItem> {
        val res = client.executeRequest("GET", "/v1/me/hidden")
        return json.decodeFromString<HiddenList>(res.body).items
    }

    suspend fun hideFromRecommendations(kind: String, trackId: String, waveBatchId: String? = null): HiddenItem {
        val res = client.executeRequest(
            "POST",
            "/v1/me/hidden",
            json.encodeToString(HideTrackBody(kind, trackId, waveBatchId)),
        )
        return json.decodeFromString(res.body)
    }

    suspend fun unhideFromRecommendations(hiddenId: String) {
        client.executeRequest("DELETE", "/v1/me/hidden/${enc(hiddenId)}")
    }

    private suspend fun <T> withRetryablePow(
        purpose: String,
        email: String,
        block: suspend (PowSolution?) -> T,
    ): T {
        val firstPow = solveAuthProof(purpose, email)
        return try {
            block(firstPow)
        } catch (e: LinerApiException) {
            if (e.code == "POW_EXPIRED" || e.code == "POW_REUSED") {
                block(solveAuthProof(purpose, email))
            } else {
                throw e
            }
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun buildQuery(vararg pairs: Pair<String, String?>): String {
        val entries = pairs.mapNotNull { (k, v) -> if (v != null) "${enc(k)}=${enc(v)}" else null }
        return if (entries.isEmpty()) "" else "?" + entries.joinToString("&")
    }

    @Serializable private data class ChallengeRequest(val purpose: String, val email: String)
    @Serializable private data class LoginRequest(val email: String, val password: String, val pow: PowSolution? = null)
    @Serializable private data class RegisterRequest(
        val email: String,
        val password: String,
        val username: String,
        val displayName: String,
        val pow: PowSolution? = null,
    )
    @Serializable private data class RecoveryRequest(val email: String, val pow: PowSolution? = null)
    @Serializable private data class SecretHashBody(val secretHash: String)
    @Serializable private data class SecretBody(val secret: String)
    @Serializable private data class ConnectProviderSignInBody(
        val secret: String,
        val password: String? = null,
        val takeOver: Boolean? = null,
    )
    @Serializable private data class FinishProviderSignUpBody(
        val secret: String,
        val email: String,
    )
    @Serializable private data class ChangePasswordBody(
        val currentPassword: String?,
        val newPassword: String,
        val signOutOtherSessions: Boolean,
    )
    @Serializable private data class ChangeEmailBody(val email: String, val password: String?)
    @Serializable private data class ChangeUsernameBody(val username: String)
    @Serializable private data class DeleteAccountBody(
        val password: String? = null,
        val confirmation: String? = null,
    )
    @Serializable private data class WaveBatchIdBody(val waveBatchId: String)
    @Serializable private data class CreatePlaylistBody(val title: String, val description: String? = null)
    @Serializable private data class UpdatePlaylistBody(val title: String?, val description: String?)
    @Serializable private data class VisibilityBody(val public: Boolean)
    @Serializable private data class AddPlaylistItemsBody(val trackIds: List<String>)
    @Serializable private data class MediaUploadRequestBody(val contentType: String, val size: Long)
    @Serializable private data class FinishUploadBody(val uploadId: String)
    @Serializable private data class LyricsReportBody(
        val reasons: List<String>,
        val provider: String? = null,
        val syncLevel: String? = null,
        val offsetMs: Long? = null,
        val note: String? = null,
        val title: String,
        val artist: String,
        val durationMs: Long? = null,
    )
    @Serializable private data class UserIdBody(val userId: String)
    @Serializable private data class HideTrackBody(val kind: String, val trackId: String, val waveBatchId: String?)
}
