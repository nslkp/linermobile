package com.tryliner.mobile

import android.content.Context
import com.tryliner.mobile.core.crypto.CoverSigner
import com.tryliner.mobile.core.crypto.EncryptedSessionStore
import com.tryliner.mobile.core.crypto.WasmRequestSigner
import com.tryliner.mobile.core.lyrics.LyricsRepository
import com.tryliner.mobile.core.model.AuthTokens
import com.tryliner.mobile.core.network.*
import com.tryliner.mobile.core.player.LinerDspAudioProcessor
import com.tryliner.mobile.core.player.PlayerEngine
import com.tryliner.mobile.core.player.StreamResolver
import com.tryliner.mobile.core.storage.AudioDiskCache
import com.tryliner.mobile.core.storage.LinerDatabase
import com.tryliner.mobile.core.storage.LocalLibraryManager
import com.tryliner.mobile.core.storage.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.encodeToString
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class AppContainer(val context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val inMemoryCookieJar = object : CookieJar {
        private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val host = url.host
            val list = store.getOrPut(host) { mutableListOf() }
            synchronized(list) {
                for (c in cookies) {
                    list.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
                    if (c.expiresAt > System.currentTimeMillis()) {
                        list.add(c)
                    }
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val out = mutableListOf<Cookie>()
            for ((_, list) in store) {
                synchronized(list) {
                    list.removeAll { it.expiresAt <= now }
                    list.forEach { cookie ->
                        if (cookie.matches(url)) out.add(cookie)
                    }
                }
            }
            return out
        }
    }

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(inMemoryCookieJar)
        .addInterceptor { chain ->
            val req = chain.request()
            if (req.header("User-Agent") != null) {
                chain.proceed(req)
            } else {
                chain.proceed(
                    req.newBuilder()
                        .header("User-Agent", LinerApiClient.DESKTOP_USER_AGENT)
                        .build(),
                )
            }
        }
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    val signer: WasmRequestSigner = WasmRequestSigner(
        wasmBytesProvider = {
            context.assets.open("signer.wasm").use { it.readBytes() }
        },
    )

    val coverSigner: CoverSigner = CoverSigner(signer)

    val encryptedStore: EncryptedSessionStore = EncryptedSessionStore(context)

    val sessionStorage: SessionStorage = object : SessionStorage {
        override fun loadSession(): AuthTokens? {
            val raw = encryptedStore.read(EncryptedSessionStore.LINER_SESSION_FILE) ?: return null
            return runCatching { LinerApiClient.DefaultJson.decodeFromString<AuthTokens>(raw) }.getOrNull()
        }

        override fun saveSession(tokens: AuthTokens?) {
            val encoded = tokens?.let { LinerApiClient.DefaultJson.encodeToString(it) }
            encryptedStore.write(EncryptedSessionStore.LINER_SESSION_FILE, encoded)
        }
    }

    val apiClient: LinerApiClient = LinerApiClient(
        okHttpClient = okHttpClient,
        signer = signer,
        sessionStorage = sessionStorage,
        baseUrl = BuildConfig.API_BASE_URL,
        appVersion = BuildConfig.APP_VERSION,
    )

    val endpoints: LinerEndpoints = LinerEndpoints(apiClient)
    val ytMusic: YouTubeMusicClient = YouTubeMusicClient(okHttpClient)
    val soundCloud: SoundCloudClient = SoundCloudClient(okHttpClient)
    val catalogService: ClientCatalogService = ClientCatalogService(ytMusic, soundCloud, endpoints, okHttpClient)

    val database: LinerDatabase = LinerDatabase.create(context)
    val settingsStore: SettingsStore = SettingsStore(context)
    val audioDiskCache: AudioDiskCache = AudioDiskCache(context, database, okHttpClient, settingsStore)
    val localLibrary: LocalLibraryManager = LocalLibraryManager(context, database)
    val lyricsRepository: LyricsRepository = LyricsRepository(endpoints, database, appScope)
    val realtimeClient: RealtimeClient = RealtimeClient(apiClient, appScope)
    val dspAudioProcessor: LinerDspAudioProcessor = LinerDspAudioProcessor()

    val streamResolver: StreamResolver = StreamResolver(
        endpoints = endpoints,
        ytMusic = ytMusic,
        soundCloud = soundCloud,
        audioDiskCache = audioDiskCache,
        localLibrary = localLibrary,
    )

    val playerEngine: PlayerEngine = PlayerEngine(
        context = context,
        streamResolver = streamResolver,
        dspAudioProcessor = dspAudioProcessor,
        endpoints = endpoints,
        catalogService = catalogService,
        audioDiskCache = audioDiskCache,
        lyricsRepository = lyricsRepository,
        realtimeClient = realtimeClient,
        settingsStore = settingsStore,
        scope = appScope,
    )

    val appController: LinerAppController = LinerAppController(this)
}
