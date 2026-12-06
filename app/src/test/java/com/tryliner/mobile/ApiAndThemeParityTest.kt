package com.tryliner.mobile

import androidx.compose.ui.graphics.Color
import com.tryliner.mobile.core.crypto.WasmRequestSigner
import com.tryliner.mobile.core.model.AuthTokens
import com.tryliner.mobile.core.model.AuthUser
import com.tryliner.mobile.core.model.ProviderSignInAttempt
import com.tryliner.mobile.core.model.RecordPlaybackEventRequest
import com.tryliner.mobile.core.model.SessionDevice
import com.tryliner.mobile.core.model.WaveDiscovery
import com.tryliner.mobile.core.network.*
import com.tryliner.mobile.ui.theme.LinerAccentMath
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ApiAndThemeParityTest {

    private class InMemorySessionStorage(var current: AuthTokens? = null) : SessionStorage {
        override fun loadSession(): AuthTokens? = current
        override fun saveSession(tokens: AuthTokens?) {
            current = tokens
        }
    }

    @Test
    fun apiClient_sendsRequiredHeadersRefreshes401AndStreamsSse() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val signer = WasmRequestSigner(wasmBytesProvider = { ByteArray(0) }).apply {
                devSigningSecret = "unit-test-secret"
            }
            val initialTokens = AuthTokens(
                accessToken = "old_access",
                refreshToken = "refresh_1",
                accessTokenExpiresAt = Instant.now().plusSeconds(600).toString(),
                user = AuthUser(id = "u1", email = "a@b.com", username = "tester"),
            )
            val storage = InMemorySessionStorage(initialTokens)
            val client = LinerApiClient(
                okHttpClient = OkHttpClient(),
                signer = signer,
                sessionStorage = storage,
                baseUrl = server.url("/").toString().trimEnd('/'),
                appVersion = "2.2.0",
            )

            // 1. 401 -> automatic refresh -> retry succeeds
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"code":"TOKEN_EXPIRED"}"""))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"accessToken":"new_access","refreshToken":"refresh_2","accessTokenExpiresAt":"${Instant.now().plusSeconds(3600)}","user":{"id":"u1","email":"a@b.com","username":"tester"}}""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))

            val resp = client.executeRequest("POST", "/v1/me/history", body = null)
            assertEquals(200, resp.statusCode)
            assertEquals("new_access", storage.current?.accessToken)

            val firstReq = server.takeRequest()
            assertEquals("2", firstReq.getHeader("X-Api-Version"))
            assertEquals("desktop", firstReq.getHeader("X-Liner-Platform"))
            assertEquals("windows", firstReq.getHeader("X-Liner-OS"))
            assertEquals(LinerApiClient.DESKTOP_USER_AGENT, firstReq.getHeader("User-Agent"))
            assertEquals("Bearer old_access", firstReq.getHeader("Authorization"))
            assertNotNull(firstReq.getHeader("x-liner-signature"))
            assertEquals("{}", firstReq.body.readUtf8())

            val refreshReq = server.takeRequest()
            assertEquals("/v1/auth/refresh", refreshReq.path)

            val retryReq = server.takeRequest()
            assertEquals("Bearer new_access", retryReq.getHeader("Authorization"))

            // 2. SSE streaming for lyrics
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setHeader("ETag", "\"v1-abc\"")
                    .setBody("data: {\"type\":\"provider\",\"status\":\"found\"}\n\ndata: {\"type\":\"done\"}\n\n"),
            )
            val frames = client.streamSse("/v1/tracks/abc/lyrics").toList()
            assertEquals(3, frames.size)
            assertTrue(frames[0] is LinerApiClient.SseFrame.Validator)
            assertEquals("\"v1-abc\"", (frames[0] as LinerApiClient.SseFrame.Validator).etag)
            assertTrue(frames[1] is LinerApiClient.SseFrame.EventData)
            assertTrue(frames[2] is LinerApiClient.SseFrame.EventData)

            // 3. SSE 304 Not Modified with If-None-Match
            server.enqueue(MockResponse().setResponseCode(304))
            val notModFrames = client.streamSse("/v1/tracks/abc/lyrics", heldEtag = "\"v1-abc\"").toList()
            assertEquals(listOf(LinerApiClient.SseFrame.NotModified), notModFrames)

            // 4. 403 -> automatic /v1/edge/challenge solve -> retry with x-liner-edge header
            val edgePlain = "solved_edge_key_42"
            val seedHex = "00".repeat(32)
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val state = digest.digest(ByteArray(32))
            val plainBytes = edgePlain.toByteArray(Charsets.UTF_8)
            val masked = ByteArray(plainBytes.size) { i -> (plainBytes[i].toInt() xor state[i % state.size].toInt()).toByte() }
            val payloadB64 = java.util.Base64.getEncoder().encodeToString(masked)

            server.enqueue(MockResponse().setResponseCode(403).setBody("""{"code":"EDGE_REQUIRED"}"""))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"challenge":{"seed":"$seedHex","rounds":1,"ops":[],"payload":"$payloadB64"}}""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))

            val edgeResp = client.executeRequest("GET", "/v1/me/playlists")
            assertEquals(200, edgeResp.statusCode)
            assertEquals(edgePlain, client.heldEdgeKey)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun accentMathAndCatalogHelpersParity() {
        val monoDark = LinerAccentMath.computeAccentTone("mono", dark = true)
        assertEquals(Color.White, monoDark.fill)
        assertEquals(Color(0xFF0A0A0A), monoDark.ink)

        val monoLight = LinerAccentMath.computeAccentTone("mono", dark = false)
        assertEquals(Color(0xFF111111), monoLight.fill)
        assertEquals(Color.White, monoLight.ink)

        val pistachioLight = LinerAccentMath.computeAccentTone("#DCF4CA", dark = false)
        assertEquals(Color(0xFFC4E8A8), pistachioLight.fill)

        val blueLight = LinerAccentMath.computeAccentTone("#508BFF", dark = false)
        assertEquals(Color.White, blueLight.ink)

        // YouTube helpers
        assertEquals("dQw4w9WgXcQ", YouTubeMusicClient.toVideoId("yt:dQw4w9WgXcQ"))
        assertNull(YouTubeMusicClient.toVideoId("sc:12345"))
        assertEquals(213_000L, YouTubeMusicClient.parseDurationMs("3:33"))
        assertEquals(3_661_000L, YouTubeMusicClient.parseDurationMs("1:01:01"))
        assertEquals(1_700_000_000_000L, YouTubeMusicClient.extractExpireMs("https://rr1.googlevideo.com/videoplayback?expire=1700000000&itag=251"))

        val yt = YouTubeMusicClient(OkHttpClient())
        val formats = listOf(
            ResolvedYoutubeAudio("u1", "audio/mp4", "aac", 128_000, 140, null, null, "ANDROID_VR"),
            ResolvedYoutubeAudio("u2", "audio/webm", "opus", 160_000, 251, null, null, "ANDROID_VR"),
        )
        assertEquals(251, yt.selectBestAudioFormat(formats, "opus")?.itag)
        assertEquals(140, yt.selectBestAudioFormat(formats, "aac")?.itag)

        // SoundCloud helpers
        assertEquals("987654321", SoundCloudClient.toSoundCloudId("sc:987654321"))
        assertNull(SoundCloudClient.toSoundCloudId("dQw4w9WgXcQ"))
        val sc = SoundCloudClient(OkHttpClient())
        val progMp3 = buildJsonObject {
            putJsonObject("format") { put("protocol", "progressive"); put("mime_type", "audio/mpeg") }
        }
        val hlsOpus = buildJsonObject {
            putJsonObject("format") { put("protocol", "hls"); put("mime_type", "audio/ogg; codecs=\"opus\"") }
        }
        assertTrue(sc.transcodingRank(progMp3) < sc.transcodingRank(hlsOpus))
    }

    @Test
    fun endpointsAndContracts_matchOpenApiSchemaAndEdgeRules() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val signer = WasmRequestSigner(wasmBytesProvider = { ByteArray(0) }).apply {
                devSigningSecret = "unit-test-secret"
            }
            val tokens = AuthTokens(
                accessToken = "tok_1",
                refreshToken = "ref_1",
                accessTokenExpiresAt = Instant.now().plusSeconds(3600).toString(),
                user = AuthUser(id = "u1", email = "a@b.com", username = "tester"),
            )
            val storage = InMemorySessionStorage(tokens)
            val client = LinerApiClient(
                okHttpClient = OkHttpClient(),
                signer = signer,
                sessionStorage = storage,
                baseUrl = server.url("/").toString().trimEnd('/'),
                appVersion = "2.2.0",
            )
            val endpoints = LinerEndpoints(client)
            val json = LinerApiClient.DefaultJson

            // 1. createPlaylist(isPublic=true) -> POST /v1/me/playlists without isPublic, then PUT visibility
            server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"pl-1","title":"Roadtrip","isPublic":false}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"pl-1","title":"Roadtrip","isPublic":true}"""))
            val created = endpoints.createPlaylist("Roadtrip", "Summer", isPublic = true)
            assertTrue(created.isPublic)

            val createReq = server.takeRequest()
            val createJson = json.parseToJsonElement(createReq.body.readUtf8()).jsonObject
            assertEquals("Roadtrip", createJson["title"]?.jsonPrimitive?.content)
            assertFalse("POST /v1/me/playlists must not send isPublic", createJson.containsKey("isPublic"))

            val visReq = server.takeRequest()
            assertEquals("PUT", visReq.method)
            assertEquals("/v1/playlists/pl-1/visibility", visReq.path)
            assertEquals("""{"public":true}""", visReq.body.readUtf8())

            // 2. reportLyrics sends plural `reasons` array + syncLevel + offsetMs
            server.enqueue(MockResponse().setResponseCode(204))
            endpoints.reportLyrics(
                trackId = "dQw4w9WgXcQ",
                title = "Never Gonna Give You Up",
                artist = "Rick Astley",
                durationMs = 213_000L,
                reasons = listOf("out_of_sync"),
                provider = "musixmatch",
                syncLevel = "word_level",
                offsetMs = 200L,
                note = "slightly late",
            )
            val reportReq = server.takeRequest()
            assertEquals("PUT", reportReq.method)
            val reportJson = json.parseToJsonElement(reportReq.body.readUtf8()).jsonObject
            assertEquals(listOf("out_of_sync"), reportJson["reasons"]?.jsonArray?.map { it.jsonPrimitive.content })
            assertFalse(reportJson.containsKey("reason"))
            assertEquals("word_level", reportJson["syncLevel"]?.jsonPrimitive?.content)
            assertEquals("200", reportJson["offsetMs"]?.jsonPrimitive?.content)

            // 3. WaveDiscovery.EXPLORE maps to OpenAPI value "fresh"
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"batchId":"b1","items":[]}"""))
            endpoints.getWave(k = 20, discovery = WaveDiscovery.EXPLORE)
            val waveReq = server.takeRequest()
            assertTrue("Expected discovery=fresh in ${waveReq.path}", waveReq.path!!.contains("discovery=fresh"))

            // 4. App-level 403 WITH x-instance header must NOT trigger /v1/edge/challenge
            server.enqueue(
                MockResponse()
                    .setResponseCode(403)
                    .setHeader("x-instance", "api-eu-1")
                    .setBody("""{"code":"FORBIDDEN","message":"Private playlist"}"""),
            )
            val err = runCatching { client.executeRequest("GET", "/v1/playlists/private-1") }.exceptionOrNull()
            assertTrue(err is LinerApiException && err.statusCode == 403)
            assertEquals("/v1/playlists/private-1", server.takeRequest().path)
            assertEquals(5, server.requestCount) // No extra edge challenge call

            // 5. SSE 401 automatically refreshes token and streams events
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"code":"TOKEN_EXPIRED"}"""))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"accessToken":"tok_2","refreshToken":"ref_2","accessTokenExpiresAt":"${Instant.now().plusSeconds(3600)}","user":{"id":"u1","email":"a@b.com","username":"tester"}}""",
                ),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody("data: {\"type\":\"done\",\"instrumental\":true}\n\n"),
            )
            val sseFrames = client.streamSse("/v1/tracks/abc/lyrics").toList()
            assertEquals(1, sseFrames.size)
            assertEquals("tok_2", storage.current?.accessToken)
            repeat(3) { server.takeRequest() }

            // 6. Real OpenAPI SessionDevice, ProviderSignInAttempt & RecordPlaybackEventRequest schemas
            val dev = json.decodeFromString<SessionDevice>("""{"os":"android","client":"desktop","appVersion":"2.2.0","browser":null}""")
            assertEquals("Android • Desktop • v2.2.0", dev.displayLabel)

            val attempt = json.decodeFromString<ProviderSignInAttempt>(
                """{"status":"link_required","reason":null,"tokens":null,"emailHint":"u@example.com","link":{"email":"u@example.com","hasPassword":true,"canTakeOver":false}}""",
            )
            assertEquals("link_required", attempt.status)
            assertEquals("u@example.com", attempt.link?.email)

            val histJson = json.parseToJsonElement(
                json.encodeToString(
                    RecordPlaybackEventRequest(
                        trackId = "dQw4w9WgXcQ",
                        playbackSessionId = "ps1",
                        listeningSessionId = "ls1",
                        playedDurationMs = 120_000L,
                        trackDurationMs = 213_000L,
                        completionRate = 0.56,
                        completed = false,
                        skipped = true,
                    ),
                ),
            ).jsonObject
            assertEquals("213000", histJson["trackDurationMs"]?.jsonPrimitive?.content)
            assertFalse(histJson.containsKey("waveBatchId"))

            // 7. PUT /v1/me/password includes required signOutOtherSessions boolean
            server.enqueue(MockResponse().setResponseCode(204))
            endpoints.changePassword("old-pw", "new-pw-123", signOutOtherSessions = true)
            val pwReq = server.takeRequest()
            assertEquals("PUT", pwReq.method)
            assertEquals("/v1/me/password", pwReq.path)
            val pwJson = json.parseToJsonElement(pwReq.body.readUtf8()).jsonObject
            assertEquals("true", pwJson["signOutOtherSessions"]?.jsonPrimitive?.content)

            // 8. PUT /v1/me/likes/:trackId carries waveBatchId when liked from My Wave
            server.enqueue(MockResponse().setResponseCode(204))
            endpoints.likeTrack("dQw4w9WgXcQ", waveBatchId = "wb-99")
            val likeReq = server.takeRequest()
            assertEquals("PUT", likeReq.method)
            assertEquals("/v1/me/likes/dQw4w9WgXcQ", likeReq.path)
            val likeJson = json.parseToJsonElement(likeReq.body.readUtf8()).jsonObject
            assertEquals("wb-99", likeJson["waveBatchId"]?.jsonPrimitive?.content)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun realtimeClient_sendsProtocolVersionOnHelloAndRequests() {
        val server = MockWebServer()
        val received = java.util.concurrent.CopyOnWriteArrayList<String>()
        val helloLatch = java.util.concurrent.CountDownLatch(1)
        val npLatch = java.util.concurrent.CountDownLatch(1)

        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : okhttp3.WebSocketListener() {
                    override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                        received.add(text)
                        val obj = LinerApiClient.DefaultJson.parseToJsonElement(text).jsonObject
                        val type = obj["type"]?.jsonPrimitive?.content
                        val id = obj["id"]?.jsonPrimitive?.content
                        if (type == "hello") {
                            webSocket.send("""{"re":"$id","ok":true,"result":{"userId":"u1","connectionId":"c1","serverTime":1700000000000,"tokenExpiresAt":1800000000000}}""")
                            helloLatch.countDown()
                        } else if (type == "np.update") {
                            npLatch.countDown()
                        }
                    }

                    override fun onClosing(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                        webSocket.close(code, reason)
                    }
                },
            ),
        )
        server.start()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        try {
            val signer = WasmRequestSigner(wasmBytesProvider = { ByteArray(0) }).apply {
                devSigningSecret = "unit-test-secret"
            }
            val tokens = AuthTokens(
                accessToken = "ws_tok_1",
                refreshToken = "ws_ref_1",
                accessTokenExpiresAt = Instant.now().plusSeconds(3600).toString(),
                user = AuthUser(id = "u1", email = "a@b.com", username = "tester"),
            )
            val client = LinerApiClient(
                okHttpClient = OkHttpClient(),
                signer = signer,
                sessionStorage = InMemorySessionStorage(tokens),
                baseUrl = server.url("/").toString().trimEnd('/'),
                appVersion = "2.2.0",
            )
            val rt = RealtimeClient(client, scope)
            rt.start()
            assertTrue("Expected hello frame", helloLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))

            // Wait briefly for connected state after hello ack
            val deadline = System.currentTimeMillis() + 3000L
            while (!rt.connected.value && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
            assertTrue("Expected realtime connected", rt.connected.value)

            rt.reportNowPlaying("dQw4w9WgXcQ", 42_000L, true)
            assertTrue("Expected np.update frame", npLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))

            val json = LinerApiClient.DefaultJson
            assertTrue(received.size >= 2)
            for (raw in received) {
                val frame = json.parseToJsonElement(raw).jsonObject
                assertEquals("Every WS frame must include v=1", "1", frame["v"]?.jsonPrimitive?.content)
            }
            rt.stop()
            client.okHttpClient.dispatcher.executorService.shutdown()
            client.okHttpClient.connectionPool.evictAll()
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            runCatching { server.shutdown() }
        }
    }
}
