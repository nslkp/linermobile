package com.tryliner.mobile.core.storage

import android.content.Context
import com.tryliner.mobile.core.model.*
import com.tryliner.mobile.core.network.LinerApiClient
import com.tryliner.mobile.core.player.AudioMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class LinerSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val accentColor: String = "mono",
    val miniPlayerStyle: MiniPlayerStyle = MiniPlayerStyle.DEFAULT,
    val audioQuality: AudioQuality = AudioQuality.HIGH,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffle: Boolean = false,
    val volumeGain: Float = 1.0f,
    val autoplaySimilar: Boolean = true,
    val pauseOnDeviceChange: Boolean = true,
    val playbackRate: Float = 1.0f,
    val pitchSemitones: Float = 0.0f,
    val isPitchLinked: Boolean = false,
    val keepSpeedAcrossTracks: Boolean = false,
    val isReverbEnabled: Boolean = false,
    val reverbLevel: Float = 0.25f,
    val isEqEnabled: Boolean = false,
    val eqGains: List<Float> = AudioMath.FLAT_EQ,
    val eqCustomPresets: List<EqCustomPreset> = emptyList(),
    val trackAudioOverrides: Map<String, TrackAudioOverride> = emptyMap(),
    val waveStyleId: String? = null,
    val waveDiscovery: WaveDiscovery = WaveDiscovery.BALANCED,
    val audioCacheLimitBytes: Long = AudioDiskCache.DEFAULT_AUDIO_CACHE_BYTES,
    val libraryGridView: Boolean = true,
    val lyricsFontScale: Float = 1.0f,
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("liner_settings_v2", Context.MODE_PRIVATE)
    private val json = LinerApiClient.DefaultJson

    private val _state = MutableStateFlow(load())
    val state: StateFlow<LinerSettings> = _state.asStateFlow()

    fun update(transform: (LinerSettings) -> LinerSettings) {
        _state.update { current ->
            val next = transform(current)
            persist(next)
            next
        }
    }

    private fun load(): LinerSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return LinerSettings()
        return runCatching { json.decodeFromString<LinerSettings>(raw) }.getOrDefault(LinerSettings())
    }

    private fun persist(settings: LinerSettings) {
        runCatching {
            prefs.edit().putString(KEY_SETTINGS, json.encodeToString(settings)).apply()
        }
    }

    companion object {
        private const val KEY_SETTINGS = "liner_settings_blob"
    }
}
