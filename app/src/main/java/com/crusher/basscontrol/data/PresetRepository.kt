package com.crusher.basscontrol.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

private val Context.crusherDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "crusher_bass_preferences"
)

class PresetRepository(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val CUSTOM_PRESETS = stringPreferencesKey("custom_presets_json")
        val ACTIVE_CONFIG = stringPreferencesKey("active_config_json")
        val ACTIVE_PRESET_ID = stringPreferencesKey("active_preset_id")
    }

    val allPresets: Flow<List<BassPreset>> = context.crusherDataStore.data.map { prefs ->
        val raw = prefs[Keys.CUSTOM_PRESETS]
        val custom = if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<BassPreset>>(raw) }.getOrDefault(emptyList())
        }
        DefaultPresets.all + custom
    }

    val activeConfig: Flow<BassEngineConfig> = context.crusherDataStore.data.map { prefs ->
        val raw = prefs[Keys.ACTIVE_CONFIG]
        val decoded = if (raw.isNullOrBlank()) {
            BassEngineConfig()
        } else {
            runCatching { json.decodeFromString<BassEngineConfig>(raw) }
                .getOrDefault(BassEngineConfig())
        }
        migrateToTenBands(decoded)
    }

    /**
     * Smoothly migrates any older saved 6-band config onto the 10-band EQ frequencies.
     */
    private fun migrateToTenBands(config: BassEngineConfig): BassEngineConfig {
        val migratedBoosts = if (config.controlPoints.size == DEFAULT_CONTROL_FREQUENCIES_HZ.size) {
            config.controlPoints
        } else {
            val oldSorted = config.controlPoints.sortedBy { it.frequencyHz }
            if (oldSorted.isEmpty()) {
                DEFAULT_CONTROL_FREQUENCIES_HZ.map { FrequencyControlPoint(it, 65f) }
            } else {
                DEFAULT_CONTROL_FREQUENCIES_HZ.map { targetHz ->
                    val boost = when {
                        targetHz <= oldSorted.first().frequencyHz -> oldSorted.first().boostPercent
                        targetHz >= oldSorted.last().frequencyHz -> oldSorted.last().boostPercent * 0.5f
                        else -> {
                            val idx = oldSorted.indexOfLast { it.frequencyHz <= targetHz }.coerceAtLeast(0)
                            val left = oldSorted[idx]
                            val right = oldSorted[(idx + 1).coerceAtMost(oldSorted.lastIndex)]
                            val span = (right.frequencyHz - left.frequencyHz).coerceAtLeast(1f)
                            val t = ((targetHz - left.frequencyHz) / span).coerceIn(0f, 1f)
                            left.boostPercent + t * (right.boostPercent - left.boostPercent)
                        }
                    }
                    FrequencyControlPoint(targetHz, boost.coerceIn(0f, 100f))
                }
            }
        }

        val migratedThresholds = if (config.thresholdPoints.size == DEFAULT_CONTROL_FREQUENCIES_HZ.size) {
            config.thresholdPoints
        } else {
            DEFAULT_CONTROL_FREQUENCIES_HZ.map { FrequencyControlPoint(it, config.thresholdDb) }
        }

        return config.copy(
            controlPoints = migratedBoosts,
            thresholdPoints = migratedThresholds
        )
    }

    val activePresetId: Flow<String?> = context.crusherDataStore.data.map { prefs ->
        prefs[Keys.ACTIVE_PRESET_ID] ?: DefaultPresets.SubbassOnly.id
    }

    suspend fun saveActiveConfig(config: BassEngineConfig, presetId: String? = null) {
        context.crusherDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_CONFIG] = json.encodeToString(config)
            if (presetId != null) {
                prefs[Keys.ACTIVE_PRESET_ID] = presetId
            } else {
                prefs.remove(Keys.ACTIVE_PRESET_ID)
            }
        }
    }

    suspend fun saveCustomPreset(name: String, config: BassEngineConfig): BassPreset {
        val newPreset = BassPreset(
            id = "custom_${UUID.randomUUID()}",
            name = name.trim(),
            config = config,
            isBuiltIn = false
        )
        context.crusherDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_PRESETS]?.let {
                runCatching { json.decodeFromString<List<BassPreset>>(it) }.getOrDefault(emptyList())
            }.orEmpty()
            val updated = current + newPreset
            prefs[Keys.CUSTOM_PRESETS] = json.encodeToString(updated)
            prefs[Keys.ACTIVE_CONFIG] = json.encodeToString(config)
            prefs[Keys.ACTIVE_PRESET_ID] = newPreset.id
        }
        return newPreset
    }

    suspend fun deleteCustomPreset(presetId: String) {
        context.crusherDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_PRESETS]?.let {
                runCatching { json.decodeFromString<List<BassPreset>>(it) }.getOrDefault(emptyList())
            }.orEmpty()
            val updated = current.filterNot { it.id == presetId }
            prefs[Keys.CUSTOM_PRESETS] = json.encodeToString(updated)
            if (prefs[Keys.ACTIVE_PRESET_ID] == presetId) {
                prefs.remove(Keys.ACTIVE_PRESET_ID)
            }
        }
    }
}
