package com.tryliner.mobile.core.lyrics

import com.tryliner.mobile.core.model.LyricsCandidate
import com.tryliner.mobile.core.model.ParsedLyrics
import com.tryliner.mobile.core.model.Track
import com.tryliner.mobile.core.network.LinerApiClient
import com.tryliner.mobile.core.network.LinerEndpoints
import com.tryliner.mobile.core.storage.LinerDatabase
import com.tryliner.mobile.core.storage.LyricsCacheEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

data class LyricsUiState(
    val trackId: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val instrumental: Boolean = false,
    val candidates: List<LyricsCandidate> = emptyList(),
    val selectedProvider: String? = null,
    val offsetMs: Long = 0L,
    val parsed: ParsedLyrics = ParsedLyrics(emptyList(), null),
    val effectiveParsed: ParsedLyrics = ParsedLyrics(emptyList(), null),
) {
    val hasLyrics: Boolean get() = effectiveParsed.syncedLines.isNotEmpty()
    val availableProviders: List<String> get() = candidates.map { it.provider }.distinct()
}

/**
 * 1:1 port of `src/features/lyrics/store/lyricsStore.ts` + SSE streaming & Room cache.
 */
class LyricsRepository(
    private val endpoints: LinerEndpoints,
    private val db: LinerDatabase,
    private val scope: CoroutineScope,
) {
    private val json = LinerApiClient.DefaultJson
    private val _state = MutableStateFlow(LyricsUiState())
    val state: StateFlow<LyricsUiState> = _state.asStateFlow()

    private var fetchJob: Job? = null

    fun loadLyricsForTrack(track: Track?) {
        fetchJob?.cancel()
        if (track == null) {
            _state.value = LyricsUiState()
            return
        }
        if (_state.value.trackId == track.id && (_state.value.hasLyrics || _state.value.instrumental)) {
            return
        }

        _state.value = LyricsUiState(trackId = track.id, loading = true)

        fetchJob = scope.launch {
            val cached = db.lyricsDao().get(track.id)
            var heldEtag: String? = null
            if (cached != null) {
                heldEtag = cached.etag
                val cachedCandidates = runCatching {
                    json.decodeFromString<List<LyricsCandidate>>(cached.candidatesJson)
                }.getOrDefault(emptyList())
                if (cachedCandidates.isNotEmpty() || cached.instrumental) {
                    _state.update { it.copy(offsetMs = cached.offsetMs) }
                    applyCandidates(
                        trackId = track.id,
                        candidates = cachedCandidates,
                        preferredProvider = cached.preferredProvider,
                        instrumental = cached.instrumental,
                        loading = false,
                        durationMs = track.durationMs,
                    )
                }
            }

            if (track.isLocal) {
                searchManual(track)
                return@launch
            }

            val collected = mutableListOf<LyricsCandidate>()
            var etag = heldEtag
            var bestProvider: String? = null
            var isInstrumental = false

            try {
                endpoints.streamLyricsSse(track.id, heldEtag).collect { frame ->
                    when (frame) {
                        is LinerApiClient.SseFrame.NotModified -> {
                            _state.update { it.copy(loading = false) }
                        }
                        is LinerApiClient.SseFrame.Validator -> {
                            etag = frame.etag
                        }
                        is LinerApiClient.SseFrame.JsonAnswer -> {
                            val obj = runCatching { json.decodeFromString<JsonObject>(frame.json) }.getOrNull()
                            isInstrumental = obj?.get("instrumental")?.jsonPrimitive?.booleanOrNull == true
                            applyCandidates(track.id, emptyList(), null, isInstrumental, loading = false, durationMs = track.durationMs)
                        }
                        is LinerApiClient.SseFrame.EventData -> {
                            val obj = runCatching { json.decodeFromString<JsonObject>(frame.data) }.getOrNull() ?: return@collect
                            when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                                "provider" -> {
                                    if (obj["status"]?.jsonPrimitive?.contentOrNull == "found") {
                                        val candEl = obj["candidate"] ?: return@collect
                                        val cand = runCatching { json.decodeFromJsonElement<LyricsCandidate>(candEl) }.getOrNull()
                                        if (cand != null) {
                                            collected.removeAll { it.provider == cand.provider }
                                            collected.add(cand)
                                            applyCandidates(
                                                trackId = track.id,
                                                candidates = collected.toList(),
                                                preferredProvider = bestProvider ?: selectBestProvider(collected),
                                                instrumental = false,
                                                loading = true,
                                                durationMs = track.durationMs,
                                            )
                                        }
                                    }
                                }
                                "done" -> {
                                    bestProvider = obj["best"]?.jsonObject?.get("provider")?.jsonPrimitive?.contentOrNull
                                        ?: selectBestProvider(collected)
                                    isInstrumental = obj["instrumental"]?.jsonPrimitive?.booleanOrNull == true
                                    applyCandidates(
                                        trackId = track.id,
                                        candidates = collected.toList(),
                                        preferredProvider = bestProvider,
                                        instrumental = isInstrumental && collected.isEmpty(),
                                        loading = false,
                                        durationMs = track.durationMs,
                                    )
                                }
                            }
                        }
                    }
                }

                if (collected.isNotEmpty() || isInstrumental) {
                    db.lyricsDao().upsert(
                        LyricsCacheEntity(
                            trackId = track.id,
                            etag = etag,
                            preferredProvider = bestProvider ?: selectBestProvider(collected),
                            instrumental = isInstrumental && collected.isEmpty(),
                            offsetMs = _state.value.offsetMs,
                            candidatesJson = json.encodeToString(collected),
                            updatedAtMs = System.currentTimeMillis(),
                        ),
                    )
                } else if (_state.value.loading) {
                    searchManual(track)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (!_state.value.hasLyrics) {
                    searchManual(track, fallbackError = e.message)
                } else {
                    _state.update { it.copy(loading = false) }
                }
            }
        }
    }

    private suspend fun searchManual(track: Track, fallbackError: String? = null) {
        val result = runCatching {
            endpoints.searchLyrics(track.title, track.artistLine, track.durationMs)
        }.getOrNull()

        if (result != null) {
            val cand = result.candidate
            applyCandidates(
                trackId = track.id,
                candidates = listOf(cand),
                preferredProvider = cand.provider.ifBlank { result.provider },
                instrumental = false,
                loading = false,
                durationMs = track.durationMs,
            )
            db.lyricsDao().upsert(
                LyricsCacheEntity(
                    trackId = track.id,
                    etag = null,
                    preferredProvider = cand.provider.ifBlank { result.provider },
                    instrumental = false,
                    offsetMs = _state.value.offsetMs,
                    candidatesJson = json.encodeToString(listOf(cand)),
                    updatedAtMs = System.currentTimeMillis(),
                ),
            )
        } else {
            _state.update { it.copy(loading = false, error = fallbackError) }
        }
    }

    fun selectProvider(provider: String, durationMs: Long? = null) {
        val cur = _state.value
        val candidate = cur.candidates.firstOrNull { it.provider == provider } ?: return
        val parsed = LyricsParser.parse(candidate.lyrics.content, candidate.lyrics.format, durationMs)
        val effective = LyricsParser.applyOffset(parsed, cur.offsetMs)
        _state.update {
            it.copy(
                selectedProvider = provider,
                parsed = parsed,
                effectiveParsed = effective,
            )
        }
        cur.trackId?.let { tid ->
            scope.launch { db.lyricsDao().updatePreferredProvider(tid, provider) }
        }
    }

    fun adjustOffsetMs(deltaMs: Long) {
        val tid = _state.value.trackId
        var nextOffset = 0L
        _state.update { cur ->
            val next = (cur.offsetMs + deltaMs).coerceIn(-10_000L, 10_000L)
            nextOffset = next
            cur.copy(
                offsetMs = next,
                effectiveParsed = LyricsParser.applyOffset(cur.parsed, next),
            )
        }
        if (tid != null) {
            scope.launch { db.lyricsDao().updateOffset(tid, nextOffset) }
        }
    }

    fun resetOffset() {
        val tid = _state.value.trackId
        _state.update { cur ->
            cur.copy(offsetMs = 0L, effectiveParsed = cur.parsed)
        }
        if (tid != null) {
            scope.launch { db.lyricsDao().updateOffset(tid, 0L) }
        }
    }

    suspend fun reportCurrentLyrics(track: Track, reason: String, note: String?): Boolean {
        val cur = _state.value
        val selectedCandidate = cur.candidates.firstOrNull { it.provider == cur.selectedProvider }
        return runCatching {
            endpoints.reportLyrics(
                trackId = track.id,
                title = track.title,
                artist = track.artistLine,
                durationMs = track.durationMs,
                reasons = listOf(reason),
                provider = cur.selectedProvider,
                syncLevel = selectedCandidate?.syncLevel,
                offsetMs = cur.offsetMs.takeIf { it != 0L },
                note = note,
            )
            true
        }.getOrDefault(false)
    }

    private fun applyCandidates(
        trackId: String,
        candidates: List<LyricsCandidate>,
        preferredProvider: String?,
        instrumental: Boolean,
        loading: Boolean,
        durationMs: Long?,
    ) {
        val selected = candidates.firstOrNull { it.provider == preferredProvider }
            ?: candidates.maxByOrNull { scoreCandidate(it) }
        val parsed = selected?.let {
            LyricsParser.parse(it.lyrics.content, it.lyrics.format, durationMs)
        } ?: ParsedLyrics(emptyList(), null)

        _state.update { cur ->
            if (cur.trackId != trackId) return@update cur
            val effective = LyricsParser.applyOffset(parsed, cur.offsetMs)
            cur.copy(
                loading = loading,
                error = null,
                instrumental = instrumental,
                candidates = candidates,
                selectedProvider = selected?.provider,
                parsed = parsed,
                effectiveParsed = effective,
            )
        }
    }

    private fun selectBestProvider(candidates: List<LyricsCandidate>): String? {
        return candidates.maxByOrNull { scoreCandidate(it) }?.provider
    }

    private fun scoreCandidate(c: LyricsCandidate): Double {
        val syncBonus = when (c.syncLevel) {
            "syllable_level" -> 300.0
            "word_level" -> 250.0
            "line_level" -> 150.0
            else -> 50.0
        }
        return syncBonus + (c.quality?.total ?: 0.0) + if (c.topPriority == true) 50.0 else 0.0
    }
}
