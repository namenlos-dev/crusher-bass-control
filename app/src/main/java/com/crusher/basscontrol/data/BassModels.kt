package com.crusher.basscontrol.data

import kotlinx.serialization.Serializable

/**
 * 10-band EQ control point frequencies (in Hz) across the 20–200 Hz bass spectrum.
 */
val DEFAULT_CONTROL_FREQUENCIES_HZ: List<Float> = listOf(
    20f, 28f, 36f, 45f, 55f, 70f, 85f, 105f, 130f, 165f
)

@Serializable
enum class BassControlMode {
    MANUAL,
    AUTO_THRESHOLD,
    FULL_AUTO
}

@Serializable
enum class AutoBassProfile(val displayName: String) {
    AUTO("Auto EQ"),
    BALANCED("Balanced"),
    ONLY_SUBBASS("Only Subbass"),
    DEEP_BASS("Tiefbass"),
    KICK_BASS("Kick-Bass"),
    KICK_PUNCH("Kick-Punch"),
    MID_BASS("Mid-Bass"),
    WARM("Warm")
}

@Serializable
enum class CrusherWheelAction(val displayName: String) {
    CYCLE_AUTO_PROFILES("Modi/Presets"),
    VOLUME("Lautstärke"),
    AUTO_SENSITIVITY("Sensitivität")
}

@Serializable
enum class ThresholdMode(val displayName: String) {
    AUTO("Auto"),
    BOOST("Boost"),
    KICK("Kick"),
    SOFT("Soft"),
    FPM("FPM")
}

@Serializable
enum class AppLanguage(val shortCode: String, val nativeName: String) {
    SYSTEM("AUTO", "System"),
    DE("DE", "Deutsch"),
    EN("EN", "English"),
    ES("ES", "Español"),
    FR("FR", "Français")
}

@Serializable
data class FrequencyControlPoint(
    val frequencyHz: Float,
    val boostPercent: Float // 0f..100f
)

@Serializable
data class BassEngineConfig(
    val controlPoints: List<FrequencyControlPoint> = DEFAULT_CONTROL_FREQUENCIES_HZ.map {
        FrequencyControlPoint(it, 65f)
    },
    val thresholdPoints: List<FrequencyControlPoint> = DEFAULT_CONTROL_FREQUENCIES_HZ.map {
        FrequencyControlPoint(it, -32f)
    },
    val controlMode: BassControlMode = BassControlMode.FULL_AUTO,
    val autoProfile: AutoBassProfile = AutoBassProfile.AUTO,
    val thresholdMode: ThresholdMode = ThresholdMode.AUTO,
    val wheelControlEnabled: Boolean = false,
    val wheelAction: CrusherWheelAction = CrusherWheelAction.AUTO_SENSITIVITY,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val dspBassBoost: Boolean = false,
    val spatial3dEnabled: Boolean = false,
    val onsetDropBoost: Boolean = false,
    val hapticStabilizer: Boolean = false,
    val explosionAftershock: Boolean = false,
    val onsetSensitivity: Float = 1.8f,
    val onsetBoostStrength: Float = 22f,
    val stabilizerTarget: Float = 88f,
    val stabilizerMaxGain: Float = 1.45f,
    val aftershockThreshold: Float = 76f,
    val aftershockDecayMs: Float = 420f,
    val hapticBalance: Float = 0f,               // -1f (Left) .. 0f (Center) .. +1f (Right)
    val notificationHapticsEnabled: Boolean = false,
    val notificationPulseIntensity: Int = 82,    // 10 .. 100
    val notificationPulseFreqHz: Float = 45f,    // 20 .. 120 Hz
    val notificationTtsEnabled: Boolean = false,
    val notificationTtsLanguage: String = "system",
    val notificationAllowedPackages: List<String> = emptyList(),
    val thresholdDb: Float = -32f,               // Master offset / average: -55 dB .. 0 dB
    val autoThresholdSensitivity: Float = 0.45f, // 0f (more bass triggers) .. 1f (only hardest peaks)
    val attackMs: Float = 25f,                   // 5 ms .. 300 ms
    val releaseMs: Float = 180f                  // 20 ms .. 800 ms
) {
    val isAutoThresholdActive: Boolean
        get() = controlMode == BassControlMode.AUTO_THRESHOLD || controlMode == BassControlMode.FULL_AUTO

    val isFullAutoActive: Boolean
        get() = controlMode == BassControlMode.FULL_AUTO

    companion object {
        const val MIN_DB = -60f
        const val MAX_DB = 0f
        const val MIN_THRESHOLD_DB = -55f
        const val MAX_THRESHOLD_DB = 0f
        const val MIN_ATTACK_MS = 5f
        const val MAX_ATTACK_MS = 300f
        const val MIN_RELEASE_MS = 20f
        const val MAX_RELEASE_MS = 800f
        const val SPECTRUM_MIN_HZ = 20f
        const val SPECTRUM_MAX_HZ = 200f
    }
}

@Serializable
data class BassPreset(
    val id: String,
    val name: String,
    val config: BassEngineConfig,
    val isBuiltIn: Boolean = false
)

object DefaultPresets {
    private fun points(vararg boosts: Float): List<FrequencyControlPoint> =
        DEFAULT_CONTROL_FREQUENCIES_HZ.mapIndexed { i, hz ->
            FrequencyControlPoint(hz, boosts.getOrElse(i) { 0f })
        }

    val SubbassOnly = BassPreset(
        id = "builtin_subbass_only",
        name = "Subbass Only (20–45 Hz)",
        isBuiltIn = true,
        config = BassEngineConfig(
            controlPoints = points(100f, 100f, 96f, 88f, 32f, 8f, 0f, 0f, 0f, 0f),
            controlMode = BassControlMode.AUTO_THRESHOLD,
            thresholdDb = -30f,
            attackMs = 20f,
            releaseMs = 210f
        )
    )

    val CinemaMode = BassPreset(
        id = "builtin_cinema",
        name = "Kinomodus",
        isBuiltIn = true,
        config = BassEngineConfig(
            controlPoints = points(98f, 95f, 90f, 82f, 70f, 55f, 42f, 30f, 18f, 8f),
            controlMode = BassControlMode.AUTO_THRESHOLD,
            thresholdDb = -35f,
            attackMs = 35f,
            releaseMs = 340f
        )
    )

    val Linear = BassPreset(
        id = "builtin_linear",
        name = "Linear",
        isBuiltIn = true,
        config = BassEngineConfig(
            controlPoints = points(65f, 65f, 65f, 65f, 65f, 65f, 65f, 65f, 65f, 65f),
            controlMode = BassControlMode.AUTO_THRESHOLD,
            thresholdDb = -32f,
            attackMs = 25f,
            releaseMs = 180f
        )
    )

    val ClubPunch = BassPreset(
        id = "builtin_club_punch",
        name = "Club Punch",
        isBuiltIn = true,
        config = BassEngineConfig(
            controlPoints = points(70f, 82f, 94f, 96f, 90f, 76f, 55f, 35f, 15f, 5f),
            controlMode = BassControlMode.AUTO_THRESHOLD,
            thresholdDb = -28f,
            attackMs = 12f,
            releaseMs = 135f
        )
    )

    val all: List<BassPreset> = listOf(SubbassOnly, CinemaMode, Linear, ClubPunch)
}

@Serializable
data class CustomEqPreset(
    val id: String,
    val name: String,
    val gainsDb: List<Float>, // 5 bands: [60, 250, 1000, 4000, 12000] Hz (-12f..+12f)
    val isBuiltIn: Boolean = false
)

object DefaultCustomEqPresets {
    val all: List<CustomEqPreset> = listOf(
        CustomEqPreset("eq_flat", "Flat", listOf(0f, 0f, 0f, 0f, 0f), true),
        CustomEqPreset("eq_bass", "Bass Boost", listOf(7f, 3f, 0f, 1f, 2f), true),
        CustomEqPreset("eq_vshape", "V-Shape", listOf(6f, -2f, -3f, 2f, 5f), true),
        CustomEqPreset("eq_warm", "Warm", listOf(4f, 3f, 1f, -1f, -2f), true),
        CustomEqPreset("eq_vocal", "Vocal Clarity", listOf(-2f, -1f, 4f, 5f, 2f), true),
        CustomEqPreset("eq_treble", "Treble Air", listOf(0f, 0f, 1f, 4f, 7f), true)
    )
}
