package com.tryliner.mobile.core.network

import com.tryliner.mobile.core.model.NotificationItem
import com.tryliner.mobile.core.model.NowPlayingState
import com.tryliner.mobile.core.model.RealtimeUserPresence
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import okhttp3.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 1:1 port of `src/shared/realtime/realtimeClient.ts` & `protocol.ts`.
 * Connects to `wss://api.tryliner.fun/v1/realtime/ws` and manages:
 * - `hello`, `ping`, `auth.refresh`, `np.update`, `np.clear`, `np.watch`, `np.unwatch`
 * - Server events: `np.changed`, `np.revoked`, `notification.new`, `session.expiring`
 */
class RealtimeClient(
    private val apiClient: LinerApiClient,
    private val scope: CoroutineScope,
    private val json: Json = LinerApiClient.DefaultJson,
) {
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _presences = MutableStateFlow<Map<String, RealtimeUserPresence>>(emptyMap())
    val presences: StateFlow<Map<String, RealtimeUserPresence>> = _presences.asStateFlow()

    private val _incomingNotifications = MutableSharedFlow<Pair<NotificationItem, Int>>(extraBufferCapacity = 16)
    val incomingNotifications: SharedFlow<Pair<NotificationItem, Int>> = _incomingNotifications.asSharedFlow()

    private val watchedUsers = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var shouldRun = false

    @Volatile
    private var lastAuthToken: String? = null

    private var reconnectJob: Job? = null
    private var heartbeatJob: Job? = null
    private var retryAttempt = 0

    fun start() {
        shouldRun = true
        connect()
    }

    fun stop() {
        shouldRun = false
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        webSocket?.close(1000, "client stop")
        webSocket = null
        _connected.value = false
    }

    fun reportNowPlaying(trackId: String, positionMs: Long, playing: Boolean) {
        if (!_connected.value || trackId.startsWith("local:")) return
        sendRequest(
            "np.update",
            buildJsonObject {
                put("trackId", trackId)
                put("positionMs", positionMs.coerceAtLeast(0L))
                put("playing", playing)
            },
        )
    }

    fun clearNowPlaying() {
        if (!_connected.value) return
        sendRequest("np.clear", buildJsonObject {})
    }

    fun watchUser(userId: String) {
        watchedUsers.add(userId)
        if (_connected.value) {
            sendRequest("np.watch", buildJsonObject { put("userId", userId) })
        }
    }

    fun unwatchUser(userId: String) {
        watchedUsers.remove(userId)
        if (_connected.value) {
            sendRequest("np.unwatch", buildJsonObject { put("userId", userId) })
        }
    }

    private fun connect() {
        if (!shouldRun) return
        scope.launch {
            val token = apiClient.getValidAccessToken() ?: return@launch
            lastAuthToken = token
            val wsUrl = apiClient.baseUrl
                .replaceFirst("https://", "wss://")
                .replaceFirst("http://", "ws://")
                .trimEnd('/') + WS_PATH

            val reqBuilder = Request.Builder()
                .url(wsUrl)
                .header("User-Agent", LinerApiClient.DESKTOP_USER_AGENT)
            apiClient.heldEdgeKey?.let { reqBuilder.header("x-liner-edge", it) }
            apiClient.edgeClearanceCookie?.let { reqBuilder.header("Cookie", "cf_clearance=$it") }

            webSocket?.cancel()
            webSocket = apiClient.okHttpClient.newWebSocket(
                reqBuilder.build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        retryAttempt = 0
                        sendHello(webSocket, token)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        handleMessage(text)
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        onDisconnected(code)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        onDisconnected(1006)
                    }
                },
            )
        }
    }

    private fun sendHello(ws: WebSocket, token: String) {
        val frame = buildJsonObject {
            put("id", UUID.randomUUID().toString())
            put("type", "hello")
            put("v", PROTOCOL_VERSION)
            put(
                "payload",
                buildJsonObject {
                    put("token", token)
                    put("platform", "desktop")
                    put("clientVersion", apiClient.appVersion)
                },
            )
        }
        ws.send(frame.toString())
    }

    private fun sendRequest(type: String, payload: JsonObject) {
        val ws = webSocket ?: return
        val frame = buildJsonObject {
            put("v", PROTOCOL_VERSION)
            put("id", UUID.randomUUID().toString())
            put("type", type)
            put("payload", payload)
        }
        ws.send(frame.toString())
    }

    private fun handleMessage(text: String) {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return

        val eventName = obj["event"]?.jsonPrimitive?.contentOrNull
        if (eventName != null) {
            val payload = obj["payload"]?.jsonObject ?: return
            handleServerEvent(eventName, payload)
            return
        }

        val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
        val result = obj["result"] as? JsonObject ?: return
        if (ok && result.containsKey("connectionId")) {
            _connected.value = true
            startHeartbeat()
            watchedUsers.forEach { uid ->
                sendRequest("np.watch", buildJsonObject { put("userId", uid) })
            }
        } else if (ok && result.containsKey("userId") && result.containsKey("online")) {
            updatePresenceFromPayload(result)
        }
    }

    private fun handleServerEvent(event: String, payload: JsonObject) {
        when (event) {
            "np.changed" -> updatePresenceFromPayload(payload)
            "np.revoked" -> {
                val userId = payload["userId"]?.jsonPrimitive?.contentOrNull ?: return
                _presences.update { it - userId }
            }
            "notification.new" -> {
                val notifEl = payload["notification"] ?: return
                val unread = payload["unreadCount"]?.jsonPrimitive?.intOrNull ?: 1
                runCatching { json.decodeFromJsonElement<NotificationItem>(notifEl) }.getOrNull()?.let { n ->
                    _incomingNotifications.tryEmit(n to unread)
                }
            }
            "session.expiring" -> {
                scope.launch {
                    val fresh = apiClient.refreshAuthSession()?.accessToken ?: return@launch
                    sendRequest("auth.refresh", buildJsonObject { put("token", fresh) })
                }
            }
        }
    }

    private fun updatePresenceFromPayload(payload: JsonObject) {
        val userId = payload["userId"]?.jsonPrimitive?.contentOrNull ?: return
        val online = payload["online"]?.jsonPrimitive?.booleanOrNull ?: false
        val np = payload["nowPlaying"]?.takeIf { it !is JsonNull }?.let {
            runCatching { json.decodeFromJsonElement<NowPlayingState>(it) }.getOrNull()
        }
        _presences.update { map ->
            map + (userId to RealtimeUserPresence(userId = userId, online = online, nowPlaying = np))
        }
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && _connected.value) {
                delay(25_000L)
                sendRequest("ping", buildJsonObject {})
            }
        }
    }

    private fun onDisconnected(code: Int) {
        _connected.value = false
        heartbeatJob?.cancel()
        if (!shouldRun) return
        if (code == 4003 || code == 4004) {
            val rejected = lastAuthToken
            scope.launch { apiClient.refreshAuthSession(failedAccessToken = rejected) }
        }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val delayMs = minOf(30_000L, 1_500L shl retryAttempt.coerceAtMost(5))
            retryAttempt++
            delay(delayMs)
            connect()
        }
    }

    companion object {
        const val PROTOCOL_VERSION = 1
        const val WS_PATH = "/v1/realtime/ws"
    }
}
