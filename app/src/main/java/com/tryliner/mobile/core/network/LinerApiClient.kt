package com.tryliner.mobile.core.network

import com.tryliner.mobile.core.crypto.EdgeChallengeSolver
import com.tryliner.mobile.core.crypto.WasmRequestSigner
import com.tryliner.mobile.core.model.AuthTokens
import com.tryliner.mobile.core.model.EdgeChallengeResponse
import com.tryliner.mobile.core.model.EdgeKeyResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

class LinerApiException(
    val statusCode: Int,
    override val message: String,
    val code: String? = null,
    val requestId: String? = null,
    val retryAfterSeconds: Int? = null,
) : Exception(message)

interface SessionStorage {
    fun loadSession(): AuthTokens?
    fun saveSession(tokens: AuthTokens?)
}

data class ApiRawResponse(
    val statusCode: Int,
    val body: String,
    val etag: String? = null,
    val requestId: String? = null,
    val instanceHeader: String? = null,
)

/**
 * 1:1 port of `src/shared/api/http/executeRequest.ts`, `auth-session.ts`, `edgeKey.ts`,
 * and `clientHeaders.ts`.
 */
class LinerApiClient(
    val okHttpClient: OkHttpClient,
    val signer: WasmRequestSigner,
    private val sessionStorage: SessionStorage,
    val baseUrl: String = DEFAULT_PRIMARY_API,
    val appVersion: String = "2.2.0",
    val json: Json = DefaultJson,
) {
    private val _session = MutableStateFlow(sessionStorage.loadSession())
    val session: StateFlow<AuthTokens?> = _session.asStateFlow()

    private val _connectionHealthy = MutableStateFlow(true)
    val connectionHealthy: StateFlow<Boolean> = _connectionHealthy.asStateFlow()

    @Volatile
    var heldEdgeKey: String? = null
        private set

    @Volatile
    var edgeClearanceCookie: String? = null

    private val refreshMutex = Mutex()
    private val edgeMutex = Mutex()

    fun currentSession(): AuthTokens? = _session.value

    fun setSession(tokens: AuthTokens?) {
        _session.value = tokens
        sessionStorage.saveSession(tokens)
        if (tokens == null) {
            heldEdgeKey = null
        }
    }

    fun getSessionExpiryMs(tokens: AuthTokens?): Long? {
        if (tokens == null) return null
        return runCatching { Instant.parse(tokens.accessTokenExpiresAt).toEpochMilli() }
            .getOrNull()
            ?.takeIf { it > 0L }
    }

    /**
     * Proactively refreshes the access token if it expires in < 120 seconds (matching desktop).
     * Single-flight via Mutex so concurrent requests never double-rotate a refresh token.
     */
    suspend fun getValidAccessToken(): String? {
        val current = _session.value ?: return null
        val expiresAt = getSessionExpiryMs(current)
        if (expiresAt != null && expiresAt - System.currentTimeMillis() < 120_000L) {
            val refreshed = refreshAuthSession()
            if (refreshed != null) return refreshed.accessToken
            if (expiresAt > System.currentTimeMillis()) return current.accessToken
            return null
        }
        return current.accessToken
    }

    suspend fun refreshAuthSession(failedAccessToken: String? = null): AuthTokens? = refreshMutex.withLock {
        val current = _session.value ?: return@withLock null
        if (failedAccessToken != null) {
            // If another concurrent request already rotated the token, return the fresh one
            if (current.accessToken != failedAccessToken) {
                return@withLock current
            }
        } else {
            val existingExpiry = getSessionExpiryMs(current)
            if (existingExpiry != null && existingExpiry - System.currentTimeMillis() >= 120_000L) {
                return@withLock current
            }
        }

        val bodyJson = json.encodeToString(RefreshBody(current.refreshToken))
        repeat(REFRESH_ATTEMPTS) {
            val response = try {
                executeRawHttp(
                    method = "POST",
                    path = "/v1/auth/refresh",
                    body = bodyJson,
                    accessToken = null,
                    extraHeaders = emptyMap(),
                    timeoutMs = DEFAULT_TIMEOUT_MS,
                )
            } catch (_: Exception) {
                return@withLock null
            }

            if (response.statusCode in 200..299) {
                val next = runCatching { json.decodeFromString<AuthTokens>(response.body) }.getOrNull()
                if (next != null) {
                    val merged = next.copy(user = next.user)
                    setSession(merged)
                    return@withLock merged
                }
            }

            if (response.statusCode != 401 && response.statusCode != 403) {
                return@withLock null
            }

            val code = parseErrorCode(response.body)
            if (code in DEAD_REFRESH_CODES) {
                if (_session.value?.refreshToken == current.refreshToken) {
                    setSession(null)
                }
                return@withLock null
            }
        }
        null
    }

    suspend fun refreshEdgeKey(): Boolean = edgeMutex.withLock {
        if (_session.value == null) {
            heldEdgeKey = null
            return@withLock false
        }
        return@withLock runCatching {
            val res = executeRequest(
                method = "GET",
                path = "/v1/edge/challenge",
                allowRefresh = true,
                edgeRetry = false,
            )
            val challengeResp = json.decodeFromString<EdgeChallengeResponse>(res.body)
            val challenge = challengeResp.challenge
            if (challenge != null) {
                val solved = EdgeChallengeSolver.solve(challenge)
                heldEdgeKey = solved
                true
            } else {
                val keyRes = executeRequest(
                    method = "GET",
                    path = "/v1/edge/key",
                    allowRefresh = true,
                    edgeRetry = false,
                )
                val keyResp = json.decodeFromString<EdgeKeyResponse>(keyRes.body)
                heldEdgeKey = keyResp.key
                keyResp.key != null
            }
        }.getOrDefault(false)
    }

    suspend fun clearSessionAndLogout() {
        var current = _session.value
        val expiry = getSessionExpiryMs(current)
        if (current != null && expiry != null && expiry <= System.currentTimeMillis()) {
            current = refreshAuthSession() ?: current
        }
        setSession(null)
        val refreshToken = current?.refreshToken ?: return
        runCatching {
            executeRawHttp(
                method = "POST",
                path = "/v1/auth/logout",
                body = json.encodeToString(RefreshBody(refreshToken)),
                accessToken = current.accessToken,
                extraHeaders = emptyMap(),
                timeoutMs = 8_000L,
            )
        }
    }

    suspend fun executeRequest(
        method: String,
        path: String,
        body: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        allowRefresh: Boolean = true,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        edgeRetry: Boolean = true,
    ): ApiRawResponse {
        val isAuthPath = path.startsWith("/v1/auth/")
        val sessionBound = allowRefresh && !isAuthPath

        val token = if (!allowRefresh) {
            null
        } else {
            val valid = getValidAccessToken()
            val cur = _session.value
            if (valid != null || cur == null || isAuthPath) {
                valid
            } else {
                val expiry = getSessionExpiryMs(cur)
                if (expiry != null && expiry > System.currentTimeMillis()) {
                    cur.accessToken
                } else {
                    throw LinerApiException(0, "Network error during token refresh.", "NETWORK_ERROR")
                }
            }
        }

        val normalizedBody = normalizeRequestBody(method, body)
        var sentToken = token
        var response = executeRawHttp(method, path, normalizedBody, token, extraHeaders, timeoutMs)

        if (response.statusCode == 401 && sessionBound) {
            val nextToken = refreshAuthSession(failedAccessToken = sentToken)?.accessToken
            if (nextToken != null) {
                sentToken = nextToken
                response = executeRawHttp(method, path, normalizedBody, nextToken, extraHeaders, timeoutMs)
            }
        }

        if (response.statusCode == 401 && sessionBound) {
            val code = parseErrorCode(response.body)
            if (code in DEAD_SESSION_CODES) {
                val cur = _session.value
                if (cur != null && (sentToken == null || cur.accessToken == sentToken)) {
                    setSession(null)
                }
            }
        }

        if (response.statusCode == 403 && edgeRetry && response.instanceHeader.isNullOrBlank()) {
            if (refreshEdgeKey()) {
                return executeRequest(
                    method = method,
                    path = path,
                    body = body,
                    extraHeaders = extraHeaders,
                    allowRefresh = allowRefresh,
                    timeoutMs = timeoutMs,
                    edgeRetry = false,
                )
            }
        }

        if (response.statusCode == 304 || response.statusCode == 204) {
            return response
        }

        if (response.statusCode !in 200..299) {
            throw buildApiException(response)
        }

        return response
    }

    /**
     * Streams Server-Sent Events (`text/event-stream`) or JSON fallback for `GET /v1/tracks/:id/lyrics`.
     */
    fun streamSse(
        path: String,
        heldEtag: String? = null,
    ): Flow<SseFrame> = flow {
        val client = okHttpClient.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .connectTimeout(12, TimeUnit.SECONDS)
            .build()

        fun buildReq(token: String?): Request {
            val signed = signer.signRequest("GET", path, null)
            return Request.Builder()
                .url(baseUrl.trimEnd('/') + path)
                .get()
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("X-Api-Version", "2")
                .header("X-Liner-Platform", "desktop")
                .header("X-Liner-Version", appVersion.take(32))
                .header("X-Liner-OS", DESKTOP_OS_HEADER)
                .header("Accept", "application/json, text/event-stream")
                .header("Accept-Language", "en-US,en;q=0.9")
                .apply {
                    heldEdgeKey?.let { header("x-liner-edge", it) }
                    edgeClearanceCookie?.let { header("Cookie", "cf_clearance=$it") }
                    token?.let { header("Authorization", "Bearer $it") }
                    heldEtag?.let { header("If-None-Match", it) }
                    signed.toHeaderMap().forEach { (k, v) -> header(k, v) }
                }
                .build()
        }

        var token = getValidAccessToken()
        var resp = client.newCall(buildReq(token)).execute()
        if (resp.code == 401 && token != null) {
            val next = refreshAuthSession(failedAccessToken = token)?.accessToken
            if (next != null) {
                resp.close()
                token = next
                resp = client.newCall(buildReq(token)).execute()
            }
        }
        if (resp.code == 403 && resp.header("x-instance").isNullOrBlank()) {
            if (refreshEdgeKey()) {
                resp.close()
                resp = client.newCall(buildReq(token)).execute()
            }
        }

        resp.use { r ->
            r.header("Date")?.let { signer.syncServerTime(it) }
            if (r.code == 304) {
                emit(SseFrame.NotModified)
                return@use
            }
            if (!r.isSuccessful) {
                val errBody = r.body?.string().orEmpty()
                throw buildApiException(
                    ApiRawResponse(r.code, errBody, r.header("ETag"), r.header("x-request-id"), r.header("x-instance")),
                )
            }
            r.header("ETag")?.let { emit(SseFrame.Validator(it)) }
            val contentType = r.header("Content-Type").orEmpty()
            val body = r.body ?: return@use
            if (contentType.contains("application/json", ignoreCase = true)) {
                emit(SseFrame.JsonAnswer(body.string()))
                return@use
            }

            val source = body.source()
            val dataLines = mutableListOf<String>()
            while (!source.exhausted()) {
                val line = source.readUtf8Line() ?: break
                if (line.isEmpty()) {
                    if (dataLines.isNotEmpty()) {
                        emit(SseFrame.EventData(dataLines.joinToString("\n")))
                        dataLines.clear()
                    }
                } else if (line.startsWith("data:")) {
                    dataLines.add(line.removePrefix("data:").trim())
                }
            }
            if (dataLines.isNotEmpty()) {
                emit(SseFrame.EventData(dataLines.joinToString("\n")))
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun executeRawHttp(
        method: String,
        path: String,
        body: String?,
        accessToken: String?,
        extraHeaders: Map<String, String>,
        timeoutMs: Long,
    ): ApiRawResponse = withContext(Dispatchers.IO) {
        val signed = signer.signRequest(method, path, body)
        val url = baseUrl.trimEnd('/') + path
        val reqBuilder = Request.Builder().url(url)

        val requestBody = body?.toRequestBody(JSON_MEDIA_TYPE)
        reqBuilder.method(method.uppercase(), requestBody)

        reqBuilder.header("User-Agent", DESKTOP_USER_AGENT)
        reqBuilder.header("X-Api-Version", "2")
        reqBuilder.header("X-Liner-Platform", "desktop")
        reqBuilder.header("X-Liner-Version", appVersion.take(32))
        reqBuilder.header("X-Liner-OS", DESKTOP_OS_HEADER)
        reqBuilder.header("Accept", "application/json, */*")
        reqBuilder.header("Accept-Language", "en-US,en;q=0.9")
        heldEdgeKey?.let { reqBuilder.header("x-liner-edge", it) }
        edgeClearanceCookie?.let { reqBuilder.header("Cookie", "cf_clearance=$it") }
        if (body != null) {
            reqBuilder.header("Content-Type", "application/json")
        }
        extraHeaders.forEach { (k, v) ->
            if (!k.equals("Authorization", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        signed.toHeaderMap().forEach { (k, v) -> reqBuilder.header(k, v) }
        accessToken?.let { reqBuilder.header("Authorization", "Bearer $it") }

        val callClient = if (timeoutMs == DEFAULT_TIMEOUT_MS) {
            okHttpClient
        } else {
            okHttpClient.newBuilder()
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
        }

        val resp: Response = try {
            callClient.newCall(reqBuilder.build()).execute()
        } catch (ioe: IOException) {
            _connectionHealthy.value = false
            throw LinerApiException(0, ioe.message ?: "Network unreachable", "NETWORK_ERROR")
        }

        resp.use { r ->
            _connectionHealthy.value = true
            r.header("Date")?.let { signer.syncServerTime(it) }
            ApiRawResponse(
                statusCode = r.code,
                body = if (r.code == 204 || r.code == 304) "" else r.body?.string().orEmpty(),
                etag = r.header("ETag"),
                requestId = r.header("x-request-id"),
                instanceHeader = r.header("x-instance"),
            )
        }
    }

    private fun normalizeRequestBody(method: String, body: String?): String? {
        if (body != null) return body
        return if (method.uppercase() in WRITE_METHODS) "{}" else null
    }

    private fun parseErrorCode(body: String): String {
        if (body.isBlank()) return ""
        return runCatching {
            val obj = json.decodeFromString<JsonObject>(body)
            obj["code"]?.jsonPrimitive?.contentOrNull.orEmpty()
        }.getOrDefault("")
    }

    private fun buildApiException(response: ApiRawResponse): LinerApiException {
        val parsed = runCatching { json.decodeFromString<JsonObject>(response.body) }.getOrNull()
        val code = parsed?.get("code")?.jsonPrimitive?.contentOrNull
        val msg = parsed?.get("message")?.jsonPrimitive?.contentOrNull
            ?: parsed?.get("error")?.jsonPrimitive?.contentOrNull
            ?: "HTTP ${response.statusCode}"
        val retryAfter = parsed?.get("retryAfterSeconds")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        return LinerApiException(
            statusCode = response.statusCode,
            message = msg,
            code = code,
            requestId = response.requestId,
            retryAfterSeconds = retryAfter,
        )
    }

    @Serializable
    private data class RefreshBody(val refreshToken: String)

    sealed interface SseFrame {
        data object NotModified : SseFrame
        data class Validator(val etag: String) : SseFrame
        data class JsonAnswer(val json: String) : SseFrame
        data class EventData(val data: String) : SseFrame
    }

    companion object {
        const val DEFAULT_PRIMARY_API = "https://api.tryliner.fun"
        const val DEFAULT_TIMEOUT_MS = 15_000L
        const val DESKTOP_OS_HEADER = "windows"
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Liner/2.2.0 Chrome/134.0.0.0 Electron/44.9.3 Safari/537.36"
        private const val REFRESH_ATTEMPTS = 2
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val WRITE_METHODS = setOf("POST", "PUT", "PATCH")
        private val DEAD_SESSION_CODES = setOf(
            "INVALID_TOKEN",
            "UNAUTHORIZED",
            "USER_NOT_FOUND",
            "INVALID_REFRESH_TOKEN",
            "REFRESH_SESSION_EXPIRED",
        )
        private val DEAD_REFRESH_CODES = setOf(
            "INVALID_REFRESH_TOKEN",
            "REFRESH_SESSION_EXPIRED",
            "BETA_REQUIRED",
            "BETA_DISCORD_ONLY",
        )

        val DefaultJson: Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
            coerceInputValues = true
        }
    }
}
