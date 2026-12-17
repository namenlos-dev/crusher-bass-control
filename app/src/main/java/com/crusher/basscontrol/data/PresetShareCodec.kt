package com.crusher.basscontrol.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64

/**
 * Cross-platform Preset Import / Export codec supporting both compact Base64 share strings
 * ("CRUSHER1:<base64url>") and pretty-printed .json files compatible with the Python Desktop app.
 */
object PresetShareCodec {
    const val SHARE_PREFIX = "CRUSHER1:"
    const val CURRENT_SCHEMA_VERSION = 1

    private val compactJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val prettyJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun toPayload(preset: BassPreset): ShareablePresetPayload = ShareablePresetPayload(
        schemaVersion = CURRENT_SCHEMA_VERSION,
        type = "crusher_preset",
        name = preset.name.trim().ifEmpty { "Imported Preset" },
        controlPoints = preset.config.controlPoints.sortedBy { it.frequencyHz },
        thresholdPoints = preset.config.thresholdPoints.sortedBy { it.frequencyHz },
        thresholdDb = preset.config.thresholdDb,
        attackMs = preset.config.attackMs,
        releaseMs = preset.config.releaseMs,
        controlMode = preset.config.controlMode.name,
        thresholdMode = preset.config.thresholdMode.name,
        autoProfile = preset.config.autoProfile.name,
        autoThresholdSensitivity = preset.config.autoThresholdSensitivity
    )

    fun exportJson(preset: BassPreset): String = prettyJson.encodeToString(toPayload(preset))

    fun exportShareCode(preset: BassPreset): String {
        val raw = compactJson.encodeToString(toPayload(preset)).toByteArray(Charsets.UTF_8)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        return "$SHARE_PREFIX$encoded"
    }

    /**
     * Parses and strictly validates either a Base64 share string ("CRUSHER1:...") or raw JSON text.
     */
    fun importFromString(input: String): Result<BassPreset> = runCatching {
        val trimmed = input.trim()
        require(trimmed.isNotEmpty()) { "Empty preset input" }

        val jsonText = if (trimmed.startsWith(SHARE_PREFIX, ignoreCase = true)) {
            val b64 = trimmed.substring(SHARE_PREFIX.length).trim()
            require(b64.isNotEmpty()) { "Missing Base64 payload" }
            val padded = b64 + "=".repeat((4 - (b64.length % 4)) % 4)
            String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
        } else {
            trimmed
        }

        val payload = compactJson.decodeFromString<ShareablePresetPayload>(jsonText)
        require(payload.schemaVersion == CURRENT_SCHEMA_VERSION) {
            "Unsupported preset schema version: ${payload.schemaVersion}"
        }
        require(payload.type == "crusher_preset") {
            "Invalid preset type: ${payload.type}"
        }
        val cleanName = payload.name.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 64) {
            "Preset name must be 1..64 characters"
        }
        require(payload.controlPoints.size == DEFAULT_CONTROL_FREQUENCIES_HZ.size) {
            "Expected ${DEFAULT_CONTROL_FREQUENCIES_HZ.size} frequency bands, got ${payload.controlPoints.size}"
        }
        require(payload.controlPoints.all { !it.frequencyHz.isNaN() && !it.boostPercent.isNaN() }) {
            "Preset contains invalid NaN values"
        }
        require(!payload.thresholdDb.isNaN() && !payload.attackMs.isNaN() && !payload.releaseMs.isNaN()) {
            "Preset timing/threshold contains invalid NaN values"
        }

        val cleanControl = payload.controlPoints
            .sortedBy { it.frequencyHz }
            .mapIndexed { idx, pt ->
                FrequencyControlPoint(
                    frequencyHz = DEFAULT_CONTROL_FREQUENCIES_HZ[idx],
                    boostPercent = pt.boostPercent.coerceIn(0f, 100f)
                )
            }
        val cleanThrDb = payload.thresholdDb.coerceIn(
            BassEngineConfig.MIN_THRESHOLD_DB,
            BassEngineConfig.MAX_THRESHOLD_DB
        )
        val cleanThrPoints = if (payload.thresholdPoints.size == DEFAULT_CONTROL_FREQUENCIES_HZ.size) {
            payload.thresholdPoints.sortedBy { it.frequencyHz }.mapIndexed { idx, pt ->
                FrequencyControlPoint(
                    frequencyHz = DEFAULT_CONTROL_FREQUENCIES_HZ[idx],
                    boostPercent = pt.boostPercent.coerceIn(
                        BassEngineConfig.MIN_THRESHOLD_DB,
                        BassEngineConfig.MAX_THRESHOLD_DB
                    )
                )
            }
        } else {
            DEFAULT_CONTROL_FREQUENCIES_HZ.map { FrequencyControlPoint(it, cleanThrDb) }
        }

        val controlMode = BassControlMode.entries.firstOrNull {
            it.name.equals(payload.controlMode, ignoreCase = true)
        } ?: BassControlMode.AUTO_THRESHOLD
        val thresholdMode = ThresholdMode.entries.firstOrNull {
            it.name.equals(payload.thresholdMode, ignoreCase = true)
        } ?: ThresholdMode.AUTO
        val autoProfile = AutoBassProfile.entries.firstOrNull {
            it.name.equals(payload.autoProfile, ignoreCase = true)
        } ?: AutoBassProfile.AUTO

        BassPreset(
            id = "imported_preview",
            name = cleanName,
            config = BassEngineConfig(
                controlPoints = cleanControl,
                thresholdPoints = cleanThrPoints,
                controlMode = controlMode,
                thresholdMode = thresholdMode,
                autoProfile = autoProfile,
                thresholdDb = cleanThrDb,
                autoThresholdSensitivity = payload.autoThresholdSensitivity.coerceIn(0f, 1f),
                attackMs = payload.attackMs.coerceIn(BassEngineConfig.MIN_ATTACK_MS, BassEngineConfig.MAX_ATTACK_MS),
                releaseMs = payload.releaseMs.coerceIn(BassEngineConfig.MIN_RELEASE_MS, BassEngineConfig.MAX_RELEASE_MS)
            ),
            isBuiltIn = false
        )
    }
}
