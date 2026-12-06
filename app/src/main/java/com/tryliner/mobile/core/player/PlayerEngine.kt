package com.tryliner.mobile.core.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.tryliner.mobile.core.lyrics.LyricsRepository
import com.tryliner.mobile.core.model.*
import com.tryliner.mobile.core.network.ClientCatalogService
import com.tryliner.mobile.core.network.LinerEndpoints
import com.tryliner.mobile.core.network.RealtimeClient
import com.tryliner.mobile.core.storage.AudioDiskCache
import com.tryliner.mobile.core.storage.SettingsStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

data class PlayerUiState(
    val status: PlayerStatus = PlayerStatus.IDLE,
    val error: String? = null,
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val playbackContext: String? = null,
    val playbackContextCover: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1.0f,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffle: Boolean = false,
    val playbackRate: Float = 1.0f,
    val pitchSemitones: Float = 0.0f,
    val isPitchLinked: Boolean = false,
    val isReverbEnabled: Boolean = false,
    val reverbLevel: Float = 0.25f,
    val isEqEnabled: Boolean = false,
    val eqGains: List<Float> = AudioMath.FLAT_EQ,
    val fullscreen: Boolean = false,
    val stats: StatsForNerdsSnapshot = StatsForNerdsSnapshot(),
) {
    val isPlaying: Boolean get() = status == PlayerStatus.PLAYING
    val isLoading: Boolean get() = status == PlayerStatus.LOADING
}

/**
 * Central 1:1 port of `src/features/player/engine/playerEngine.ts` + `playerStore.ts`.
 * Coordinates Media3 ExoPlayer, queue/shuffle/repeat, Radio & My Wave auto-refill,
 * real-time 10-band EQ / Speed / Pitch / Reverb DSP, history recording, realtime `np.update`,
 * disk audio caching, and Stats for Nerds.
 */
class PlayerEngine(
    private val context: Context,
    private val streamResolver: StreamResolver,
    private val dspAudioProcessor: LinerDspAudioProcessor,
    private val endpoints: LinerEndpoints,
    private val catalogService: ClientCatalogService,
    private val audioDiskCache: AudioDiskCache,
    private val lyricsRepository: LyricsRepository,
    private val realtimeClient: RealtimeClient,
    private val settingsStore: SettingsStore,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(
        with(settingsStore.state.value) {
            PlayerUiState(
                volume = volumeGain,
                repeatMode = repeatMode,
                shuffle = shuffle,
                playbackRate = playbackRate,
                pitchSemitones = pitchSemitones,
                isPitchLinked = isPitchLinked,
                isReverbEnabled = isReverbEnabled,
                reverbLevel = reverbLevel,
                isEqEnabled = isEqEnabled,
                eqGains = eqGains,
            )
        },
    )
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    @Volatile
    private var exoPlayer: ExoPlayer? = null
    @Volatile
    private var okHttpDataSourceFactory: OkHttpDataSource.Factory? = null
    private var mediaController: MediaController? = null
    private var originalUnshuffledQueue: List<Track> = emptyList()
    private var playJob: Job? = null
    private var positionTickerJob: Job? = null
    private var refillJob: Job? = null

    private val listeningSessionId = UUID.randomUUID().toString()
    private var playbackSessionId = UUID.randomUUID().toString()
    private var trackPlayStartedAtMs: Long = 0L
    private var trackAccumulatedPlayMs: Long = 0L
    private var hasSeekBackward: Boolean = false
    private var loopCount: Int = 0
    private var activeWaveStyle: String? = null
    private var activeWaveDiscovery: WaveDiscovery = WaveDiscovery.BALANCED
    private var activeWaveBatchId: String? = null
    private val waveBatchByTrackId = ConcurrentHashMap<String, String>()
    private var activeStream: ResolvedPlaybackStream? = null
    private var streamErrorRetryCount: Int = 0

    fun waveBatchIdForTrack(trackId: String): String? =
        waveBatchByTrackId[trackId] ?: activeWaveBatchId.takeIf { AudioMath.isWaveContext(_state.value.playbackContext) }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    if (_state.value.currentTrack != null) {
                        _state.update { it.copy(status = PlayerStatus.LOADING) }
                    }
                }
                Player.STATE_READY -> {
                    val exo = exoPlayer ?: return
                    val dur = exo.duration.takeIf { it > 0L } ?: _state.value.currentTrack?.durationMs ?: 0L
                    _state.update {
                        it.copy(
                            status = if (exo.isPlaying) PlayerStatus.PLAYING else PlayerStatus.PAUSED,
                            durationMs = dur,
                            error = null,
                        )
                    }
                }
                Player.STATE_ENDED -> {
                    handleTrackEnded()
                }
                Player.STATE_IDLE -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val cur = _state.value
            if (cur.currentTrack == null) return
            val now = System.currentTimeMillis()
            if (isPlaying) {
                trackPlayStartedAtMs = now
                _state.update { it.copy(status = PlayerStatus.PLAYING) }
                realtimeClient.reportNowPlaying(cur.currentTrack.id, cur.positionMs, true)
            } else {
                if (trackPlayStartedAtMs > 0L) {
                    trackAccumulatedPlayMs += (now - trackPlayStartedAtMs).coerceAtLeast(0L)
                    trackPlayStartedAtMs = 0L
                }
                if (cur.status != PlayerStatus.LOADING && cur.status != PlayerStatus.ERROR) {
                    _state.update { it.copy(status = PlayerStatus.PAUSED) }
                }
                realtimeClient.reportNowPlaying(cur.currentTrack.id, cur.positionMs, false)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val failedStream = activeStream
            val track = _state.value.currentTrack
            if (track != null && streamErrorRetryCount < 1) {
                when {
                    failedStream?.source == "liner_r2" -> {
                        streamErrorRetryCount++
                        streamResolver.markR2Failed()
                        playResolvedTrack(track, isRetry = true)
                        return
                    }
                    failedStream?.source == "cache" -> {
                        streamErrorRetryCount++
                        scope.launch {
                            audioDiskCache.removeCachedTrack(track.id)
                            if (_state.value.currentTrack?.id == track.id) {
                                playResolvedTrack(track, isRetry = true)
                            }
                        }
                        return
                    }
                    failedStream?.source?.startsWith("youtube_") == true -> {
                        streamErrorRetryCount++
                        playResolvedTrack(track, isRetry = true)
                        return
                    }
                }
            }
            _state.update {
                it.copy(
                    status = PlayerStatus.ERROR,
                    error = error.localizedMessage ?: "Playback failed",
                )
            }
        }
    }

    fun ensureServiceStarted() {
        if (mediaController != null || exoPlayer != null) return
        val sessionToken = SessionToken(context, ComponentName(context, LinerPlaybackService::class.java))
        val future = MediaController.Builder(context, sessionToken).buildAsync()
        future.addListener(
            {
                runCatching { mediaController = future.get() }
            },
            context.mainExecutor,
        )
    }

    fun attachExoPlayer(player: ExoPlayer, dataSourceFactory: OkHttpDataSource.Factory? = null) {
        exoPlayer = player
        okHttpDataSourceFactory = dataSourceFactory
        player.addListener(playerListener)
        applyDspAndParams()
        startPositionTicker()
    }

    fun detachExoPlayer() {
        positionTickerJob?.cancel()
        exoPlayer?.removeListener(playerListener)
        exoPlayer = null
        okHttpDataSourceFactory = null
    }

    fun playTrack(
        track: Track,
        queue: List<Track> = listOf(track),
        contextLabel: String? = null,
        contextCover: String? = track.coverUrl,
    ) {
        ensureServiceStarted()
        flushCurrentHistory(skipped = true)

        val effectiveQueue = if (queue.any { it.id == track.id }) queue else listOf(track) + queue
        originalUnshuffledQueue = effectiveQueue

        val finalQueue = if (_state.value.shuffle && effectiveQueue.size > 1) {
            shuffleKeepingCurrent(effectiveQueue, track)
        } else {
            effectiveQueue
        }
        val idx = finalQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)

        applyTrackOverridesIfAny(track.id)
        _state.update {
            it.copy(
                queue = finalQueue,
                currentIndex = idx,
                currentTrack = track,
                playbackContext = contextLabel,
                playbackContextCover = contextCover,
                positionMs = 0L,
                durationMs = track.durationMs ?: 0L,
                status = PlayerStatus.LOADING,
                error = null,
            )
        }

        playResolvedTrack(track)
        lyricsRepository.loadLyricsForTrack(track)
        maybeTriggerRadioRefill()
    }

    suspend fun startWave(
        style: String? = null,
        discovery: WaveDiscovery = WaveDiscovery.BALANCED,
    ): Result<Unit> {
        activeWaveStyle = style
        activeWaveDiscovery = discovery
        return runCatching {
            val batch = endpoints.getWave(k = 20, style = style, discovery = discovery)
            val hydrated = catalogService.hydrateTracks(batch.items)
            if (hydrated.isEmpty()) error("No tracks returned for My Wave")
            activeWaveBatchId = batch.batchId
            if (batch.batchId.isNotBlank()) {
                hydrated.forEach { waveBatchByTrackId[it.id] = batch.batchId }
            }
            playTrack(
                track = hydrated.first(),
                queue = hydrated,
                contextLabel = "${AudioMath.WAVE_CONTEXT_PREFIX}${batch.batchId}",
                contextCover = hydrated.first().coverUrl,
            )
        }
    }

    suspend fun startRadioFromTrack(seedTrack: Track): Result<Unit> {
        return runCatching {
            val radioTracks = runCatching {
                val res = endpoints.getLinerRadio(seedTrack.id, k = 19)
                catalogService.hydrateTracks(res.items)
            }.getOrDefault(emptyList()).ifEmpty {
                catalogService.getRadioFallback(seedTrack.id, limit = 19)
            }
            val fullQueue = (listOf(seedTrack) + radioTracks).distinctBy { it.id }
            playTrack(
                track = seedTrack,
                queue = fullQueue,
                contextLabel = "${AudioMath.RADIO_CONTEXT_PREFIX}${seedTrack.id}",
                contextCover = seedTrack.coverUrl,
            )
        }
    }

    fun playNextInQueue(track: Track) {
        val cur = _state.value
        if (cur.currentTrack == null) {
            playTrack(track)
            return
        }
        val nextQueue = cur.queue.toMutableList()
        val insertAt = (cur.currentIndex + 1).coerceIn(0, nextQueue.size)
        nextQueue.add(insertAt, track)
        _state.update { it.copy(queue = nextQueue) }
    }

    fun addToQueue(track: Track) {
        val cur = _state.value
        if (cur.currentTrack == null) {
            playTrack(track)
            return
        }
        _state.update { it.copy(queue = it.queue + track) }
    }

    fun removeFromQueue(index: Int) {
        val cur = _state.value
        if (index !in cur.queue.indices || index == cur.currentIndex) return
        val nextQueue = cur.queue.toMutableList().also { it.removeAt(index) }
        val nextIdx = if (index < cur.currentIndex) cur.currentIndex - 1 else cur.currentIndex
        _state.update { it.copy(queue = nextQueue, currentIndex = nextIdx) }
    }

    fun clearUpcomingQueue() {
        val cur = _state.value
        val track = cur.currentTrack ?: return
        _state.update { it.copy(queue = listOf(track), currentIndex = 0) }
    }

    fun jumpToQueueIndex(index: Int) {
        val cur = _state.value
        val target = cur.queue.getOrNull(index) ?: return
        flushCurrentHistory(skipped = true)
        applyTrackOverridesIfAny(target.id)
        _state.update {
            it.copy(
                currentIndex = index,
                currentTrack = target,
                positionMs = 0L,
                durationMs = target.durationMs ?: 0L,
                status = PlayerStatus.LOADING,
                error = null,
            )
        }
        playResolvedTrack(target)
        lyricsRepository.loadLyricsForTrack(target)
        maybeTriggerRadioRefill()
    }

    fun togglePlayPause() {
        val exo = exoPlayer
        if (exo == null) {
            _state.value.currentTrack?.let { playResolvedTrack(it) }
            return
        }
        scope.launch(Dispatchers.Main) {
            if (exo.isPlaying) exo.pause() else exo.play()
        }
    }

    fun pause() {
        scope.launch(Dispatchers.Main) { exoPlayer?.pause() }
    }

    fun resume() {
        scope.launch(Dispatchers.Main) { exoPlayer?.play() }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        if (clamped < _state.value.positionMs - 1500L) {
            hasSeekBackward = true
        }
        _state.update { it.copy(positionMs = clamped) }
        scope.launch(Dispatchers.Main) {
            exoPlayer?.seekTo(clamped)
        }
    }

    fun skipNext(isAutoEnd: Boolean = false) {
        val cur = _state.value
        if (cur.queue.isEmpty()) return
        if (!isAutoEnd) flushCurrentHistory(skipped = true)

        if (isAutoEnd && cur.repeatMode == RepeatMode.ONE) {
            loopCount++
            seekTo(0L)
            resume()
            return
        }

        val nextIndex = cur.currentIndex + 1
        if (nextIndex < cur.queue.size) {
            jumpToQueueIndex(nextIndex)
        } else if (cur.repeatMode == RepeatMode.ALL && !AudioMath.isRadioContext(cur.playbackContext)) {
            jumpToQueueIndex(0)
        } else if (settingsStore.state.value.autoplaySimilar && cur.currentTrack != null) {
            val seedTrackId = cur.currentTrack.id
            scope.launch {
                val more = runCatching {
                    val res = endpoints.getLinerRadio(seedTrackId, k = 15, exclude = cur.queue.map { it.id })
                    catalogService.hydrateTracks(res.items)
                }.getOrDefault(emptyList()).ifEmpty {
                    catalogService.getRadioFallback(seedTrackId, limit = 15)
                }

                // Do not hijack playback if the user switched tracks while recommendations were loading
                if (_state.value.currentTrack?.id != seedTrackId) return@launch
                val liveQueue = _state.value.queue
                val existingIds = liveQueue.map { it.id }.toSet()
                val fresh = more.filter { it.id !in existingIds }

                if (fresh.isNotEmpty()) {
                    val startIdx = liveQueue.size
                    _state.update { it.copy(queue = it.queue + fresh) }
                    jumpToQueueIndex(startIdx)
                } else {
                    pause()
                }
            }
        } else {
            pause()
        }
    }

    fun skipPrevious() {
        val cur = _state.value
        if (cur.positionMs > 3_500L) {
            seekTo(0L)
            return
        }
        val prevIdx = cur.currentIndex - 1
        if (prevIdx >= 0) {
            jumpToQueueIndex(prevIdx)
        } else if (cur.repeatMode == RepeatMode.ALL && cur.queue.isNotEmpty()) {
            jumpToQueueIndex(cur.queue.lastIndex)
        } else {
            seekTo(0L)
        }
    }

    fun setVolume(linearGain: Float) {
        val clamped = linearGain.coerceIn(0f, 1f)
        _state.update { it.copy(volume = clamped) }
        settingsStore.update { it.copy(volumeGain = clamped) }
        scope.launch(Dispatchers.Main) { exoPlayer?.volume = clamped }
    }

    fun cycleRepeatMode() = toggleRepeat()

    fun toggleRepeat() {
        val isRadio = AudioMath.isRadioContext(_state.value.playbackContext)
        val next = AudioMath.nextRepeatMode(_state.value.repeatMode, isRadio)
        _state.update { it.copy(repeatMode = next) }
        settingsStore.update { it.copy(repeatMode = next) }
    }

    fun setShuffle(enabled: Boolean) {
        if (_state.value.shuffle != enabled) toggleShuffle()
    }

    fun toggleShuffle() {
        val nextShuffle = !_state.value.shuffle
        val cur = _state.value
        val track = cur.currentTrack
        val updatedQueue = if (track != null && cur.queue.size > 1) {
            if (nextShuffle) {
                originalUnshuffledQueue = cur.queue
                shuffleKeepingCurrent(cur.queue, track)
            } else {
                originalUnshuffledQueue.ifEmpty { cur.queue }
            }
        } else {
            cur.queue
        }
        val newIdx = if (track != null) updatedQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0) else cur.currentIndex
        _state.update { it.copy(shuffle = nextShuffle, queue = updatedQueue, currentIndex = newIdx) }
        settingsStore.update { it.copy(shuffle = nextShuffle) }
    }

    fun setFullscreen(open: Boolean) {
        _state.update { it.copy(fullscreen = open) }
    }

    fun setPlaybackRate(rate: Float) {
        val clamped = rate.coerceIn(0.5f, 2.0f)
        val pitch = if (_state.value.isPitchLinked) {
            (12.0 * kotlin.math.ln(clamped.toDouble()) / kotlin.math.ln(2.0)).toFloat().coerceIn(-12f, 12f)
        } else {
            _state.value.pitchSemitones
        }
        _state.update { it.copy(playbackRate = clamped, pitchSemitones = pitch) }
        settingsStore.update { it.copy(playbackRate = clamped, pitchSemitones = pitch) }
        applyDspAndParams()
    }

    fun setPitchSemitones(semitones: Float) {
        val clamped = semitones.coerceIn(-12f, 12f)
        _state.update { it.copy(pitchSemitones = clamped) }
        settingsStore.update { it.copy(pitchSemitones = clamped) }
        applyDspAndParams()
    }

    fun setPitchLinked(linked: Boolean) {
        _state.update { it.copy(isPitchLinked = linked) }
        settingsStore.update { it.copy(isPitchLinked = linked) }
        if (linked) setPlaybackRate(_state.value.playbackRate) else applyDspAndParams()
    }

    fun setReverb(enabled: Boolean, level: Float = _state.value.reverbLevel) {
        val clamped = level.coerceIn(0f, 1f)
        _state.update { it.copy(isReverbEnabled = enabled, reverbLevel = clamped) }
        settingsStore.update { it.copy(isReverbEnabled = enabled, reverbLevel = clamped) }
        applyDspAndParams()
    }

    fun resetSpeedAndPitch() {
        _state.update {
            it.copy(playbackRate = 1.0f, pitchSemitones = 0.0f, isPitchLinked = false, isReverbEnabled = false, reverbLevel = 0.25f)
        }
        settingsStore.update {
            it.copy(playbackRate = 1.0f, pitchSemitones = 0.0f, isPitchLinked = false, isReverbEnabled = false, reverbLevel = 0.25f)
        }
        applyDspAndParams()
    }

    fun setEqualizer(enabled: Boolean, gains: List<Float> = _state.value.eqGains) {
        val norm = AudioMath.normalizeEqGains(gains)
        _state.update { it.copy(isEqEnabled = enabled, eqGains = norm) }
        settingsStore.update { it.copy(isEqEnabled = enabled, eqGains = norm) }
        applyDspAndParams()
    }

    fun setEqBand(bandIndex: Int, gainDb: Float) {
        val next = _state.value.eqGains.toMutableList()
        if (bandIndex !in next.indices) return
        next[bandIndex] = AudioMath.clampEqGain(gainDb)
        setEqualizer(true, next)
    }

    fun saveCustomEqPreset(name: String) {
        val trimmed = name.trim().take(AudioMath.EQ_PRESET_NAME_MAX)
        if (trimmed.isEmpty()) return
        val preset = EqCustomPreset(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            gains = _state.value.eqGains,
        )
        settingsStore.update { s ->
            val updated = (listOf(preset) + s.eqCustomPresets).take(AudioMath.EQ_MAX_CUSTOM_PRESETS)
            s.copy(eqCustomPresets = updated)
        }
    }

    fun deleteCustomEqPreset(id: String) {
        settingsStore.update { s ->
            s.copy(eqCustomPresets = s.eqCustomPresets.filterNot { it.id == id })
        }
    }

    fun toggleTrackAudioOverride(enabled: Boolean) {
        val tid = _state.value.currentTrack?.id ?: return
        if (enabled) {
            saveCurrentTrackAudioOverride()
        } else {
            settingsStore.update { s ->
                s.copy(trackAudioOverrides = s.trackAudioOverrides - tid)
            }
        }
    }

    fun saveCurrentTrackAudioOverride() {
        val tid = _state.value.currentTrack?.id ?: return
        val cur = _state.value
        val override = TrackAudioOverride(
            speedPitch = TrackSpeedPitchOverride(
                playbackRate = cur.playbackRate,
                pitchSemitones = cur.pitchSemitones,
                isPitchLinked = cur.isPitchLinked,
                isReverbEnabled = cur.isReverbEnabled,
                reverbLevel = cur.reverbLevel,
            ),
            eq = TrackEqOverride(cur.isEqEnabled, cur.eqGains),
        )
        settingsStore.update { s ->
            s.copy(trackAudioOverrides = s.trackAudioOverrides + (tid to override))
        }
    }

    private fun applyTrackOverridesIfAny(trackId: String) {
        val settings = settingsStore.state.value
        val override = settings.trackAudioOverrides[trackId]
        if (override != null) {
            override.speedPitch?.let { sp ->
                _state.update {
                    it.copy(
                        playbackRate = sp.playbackRate,
                        pitchSemitones = sp.pitchSemitones,
                        isPitchLinked = sp.isPitchLinked,
                        isReverbEnabled = sp.isReverbEnabled,
                        reverbLevel = sp.reverbLevel,
                    )
                }
            }
            override.eq?.let { eq ->
                _state.update { it.copy(isEqEnabled = eq.enabled, eqGains = eq.gains) }
            }
        } else if (!settings.keepSpeedAcrossTracks) {
            _state.update {
                it.copy(
                    playbackRate = 1.0f,
                    pitchSemitones = 0.0f,
                    isReverbEnabled = false,
                )
            }
        }
        applyDspAndParams()
    }

    private fun applyDspAndParams() {
        val cur = _state.value
        dspAudioProcessor.updateEqualizer(cur.isEqEnabled, cur.eqGains)
        dspAudioProcessor.updateReverb(cur.isReverbEnabled, cur.reverbLevel)
        val pitchFactor = 2.0.pow(cur.pitchSemitones / 12.0).toFloat().coerceIn(0.25f, 4.0f)
        scope.launch(Dispatchers.Main) {
            exoPlayer?.let { exo ->
                exo.volume = cur.volume
                exo.playbackParameters = PlaybackParameters(cur.playbackRate, pitchFactor)
            }
        }
        _state.update {
            it.copy(
                stats = it.stats.copy(
                    eqActive = AudioMath.isEqActive(cur.isEqEnabled, cur.eqGains),
                    reverbActive = cur.isReverbEnabled,
                    playbackRate = cur.playbackRate,
                    pitchSemitones = cur.pitchSemitones,
                ),
            )
        }
        val activeTid = cur.currentTrack?.id
        if (activeTid != null && activeTid in settingsStore.state.value.trackAudioOverrides) {
            saveCurrentTrackAudioOverride()
        }
    }

    private fun playResolvedTrack(track: Track, isRetry: Boolean = false) {
        playJob?.cancel()
        if (!isRetry) {
            streamErrorRetryCount = 0
            playbackSessionId = UUID.randomUUID().toString()
            trackPlayStartedAtMs = 0L
            trackAccumulatedPlayMs = 0L
            hasSeekBackward = false
            loopCount = 0
        }

        playJob = scope.launch {
            try {
                // Wait briefly if MediaSessionService is still binding on very first tap
                var waits = 0
                while (exoPlayer == null && waits < 40) {
                    delay(50L)
                    waits++
                }
                val exo = exoPlayer ?: throw IllegalStateException("Audio engine not initialized")

                val quality = settingsStore.state.value.audioQuality
                val resolved = streamResolver.resolve(track, quality)
                activeStream = resolved

                val metadata = MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artistLine)
                    .setAlbumTitle(track.album?.title)
                    .apply {
                        if (track.coverUrl.isNotBlank()) {
                            setArtworkUri(Uri.parse(track.coverUrl))
                        }
                    }
                    .build()

                val mediaItemBuilder = MediaItem.Builder()
                    .setMediaId(track.id)
                    .setUri(resolved.uri)
                    .setMediaMetadata(metadata)

                if (resolved.isHls) {
                    mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                }

                withContext(Dispatchers.Main) {
                    okHttpDataSourceFactory?.let { factory ->
                        factory.setUserAgent(resolved.headers["User-Agent"])
                        factory.setDefaultRequestProperties(resolved.headers)
                    }
                    exo.setMediaItem(mediaItemBuilder.build())
                    exo.prepare()
                    applyDspAndParams()
                    exo.play()
                }

                _state.update {
                    it.copy(
                        stats = it.stats.copy(
                            trackId = track.id,
                            resolvedVideoId = resolved.resolvedVideoId,
                            streamSource = resolved.source,
                            codec = resolved.codec,
                            mimeType = resolved.mimeType,
                            bitrateKbps = resolved.bitrate / 1000,
                            isCached = resolved.isLocalOrCached,
                            isStandIn = resolved.isStandIn,
                        ),
                    )
                }

                // Background cache download for non-HLS remote streams so replays are instant & offline
                if (!resolved.isLocalOrCached && !resolved.isHls && !track.isLocal) {
                    launch(Dispatchers.IO) {
                        audioDiskCache.cacheTrackAudio(
                            track = track,
                            sourceUrl = resolved.uri,
                            mimeType = resolved.mimeType,
                            codec = resolved.codec,
                            bitrate = resolved.bitrate,
                            headers = resolved.headers,
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        status = PlayerStatus.ERROR,
                        error = e.message ?: "Failed to play track",
                    )
                }
            }
        }
    }

    private fun startPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                val exo = exoPlayer
                if (exo != null && _state.value.currentTrack != null) {
                    val pos = exo.currentPosition.coerceAtLeast(0L)
                    val dur = exo.duration.takeIf { it > 0L } ?: _state.value.durationMs
                    val bufAhead = (exo.bufferedPosition - pos).coerceAtLeast(0L)
                    _state.update {
                        it.copy(
                            positionMs = pos,
                            durationMs = dur,
                            stats = it.stats.copy(bufferAheadMs = bufAhead),
                        )
                    }
                }
                delay(100L)
            }
        }
    }

    private fun handleTrackEnded() {
        if (_state.value.repeatMode == RepeatMode.ONE) {
            skipNext(isAutoEnd = true)
            return
        }
        flushCurrentHistory(skipped = false)
        skipNext(isAutoEnd = true)
    }

    private fun flushCurrentHistory(skipped: Boolean) {
        val cur = _state.value
        val track = cur.currentTrack ?: return
        if (track.isLocal || endpoints.client.currentSession() == null) return

        val now = System.currentTimeMillis()
        val extra = if (trackPlayStartedAtMs > 0L) (now - trackPlayStartedAtMs).coerceAtLeast(0L) else 0L
        val playedMs = trackAccumulatedPlayMs + extra
        trackPlayStartedAtMs = 0L
        trackAccumulatedPlayMs = 0L

        if (playedMs < 5_000L) return
        val durMs = cur.durationMs.takeIf { it > 0L } ?: track.durationMs ?: playedMs
        val rate = (playedMs.toDouble() / durMs.coerceAtLeast(1L)).coerceIn(0.0, 1.0)
        val completed = !skipped && rate >= 0.75

        val ctxType = when {
            AudioMath.isWaveContext(cur.playbackContext) -> "radio"
            AudioMath.isRadioContext(cur.playbackContext) -> "radio"
            cur.playbackContext?.startsWith("album:") == true -> "album"
            cur.playbackContext?.startsWith("playlist:") == true -> "playlist"
            else -> "direct"
        }

        val payload = RecordPlaybackEventRequest(
            trackId = track.id,
            playbackSessionId = playbackSessionId,
            listeningSessionId = listeningSessionId,
            playedDurationMs = playedMs,
            trackDurationMs = durMs,
            completionRate = rate,
            completed = completed,
            skipped = skipped,
            loopCount = loopCount,
            hasSeekBackward = hasSeekBackward,
            context = PlaybackContextPayload(type = ctxType, id = cur.playbackContext),
        )
        scope.launch(Dispatchers.IO) {
            runCatching { endpoints.recordPlaybackEvent(payload) }
        }
    }

    private fun maybeTriggerRadioRefill() {
        val cur = _state.value
        if (!AudioMath.isRadioContext(cur.playbackContext)) return
        if (!AudioMath.shouldRefillRadio(cur.queue.size, cur.currentIndex)) return
        if (refillJob?.isActive == true) return

        refillJob = scope.launch {
            val exclude = cur.queue.map { it.id }.takeLast(60)
            val newTracks = if (AudioMath.isWaveContext(cur.playbackContext)) {
                runCatching {
                    val batch = endpoints.getWave(
                        k = AudioMath.RADIO_REFILL_SIZE,
                        exclude = exclude,
                        style = activeWaveStyle,
                        discovery = activeWaveDiscovery,
                    )
                    activeWaveBatchId = batch.batchId
                    val hydrated = catalogService.hydrateTracks(batch.items)
                    if (batch.batchId.isNotBlank()) {
                        hydrated.forEach { waveBatchByTrackId[it.id] = batch.batchId }
                    }
                    hydrated
                }.getOrDefault(emptyList())
            } else {
                val seedId = cur.currentTrack?.id ?: return@launch
                runCatching {
                    val res = endpoints.getLinerRadio(seedId, k = AudioMath.RADIO_REFILL_SIZE, exclude = exclude)
                    catalogService.hydrateTracks(res.items)
                }.getOrDefault(emptyList()).ifEmpty {
                    catalogService.getRadioFallback(seedId, limit = AudioMath.RADIO_REFILL_SIZE)
                }
            }

            val existingIds = _state.value.queue.map { it.id }.toSet()
            val fresh = newTracks.filter { it.id !in existingIds }
            if (fresh.isNotEmpty()) {
                _state.update { it.copy(queue = it.queue + fresh) }
            }
        }
    }

    private fun shuffleKeepingCurrent(queue: List<Track>, current: Track): List<Track> {
        val rest = queue.filterNot { it.id == current.id }.shuffled()
        return listOf(current) + rest
    }
}
