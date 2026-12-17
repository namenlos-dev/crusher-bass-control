package com.crusher.basscontrol.data

import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/**
 * Snapshot of live headset & host device state readable by Plugin Logic (IF / ELSE) blocks
 * and interpolated into TTS / Notification templates via {variable} tokens.
 */
data class PluginRuntimeState(
    val activePresetName: String? = null,
    val isBassActive: Boolean = true,
    val batteryPercent: Int? = null,
    val mediaCategory: MediaContextCategory? = null,
    val currentTime: String = "",
    val currentDate: String = "",
    val deviceBatteryPercent: Int? = null,
    val isDeviceCharging: Boolean = false,
    val foregroundApp: String? = null
)

/**
 * Host callbacks invoked by Plugin Action blocks on Android (or in unit tests).
 */
interface PluginActionHost {
    fun getState(): PluginRuntimeState
    fun applyPresetByName(presetName: String)
    fun setBassState(action: String) // "TOGGLE" | "ON" | "OFF"
    fun adjustParameter(paramTarget: String, delta: Float)
    fun performMediaControl(mediaAction: String)
    fun launchTarget(targetUri: String)
    fun showNotification(title: String, message: String)
    fun playAudioFeedback(feedbackKind: String, message: String)
}

/**
 * Result summary of executing a single plugin rule.
 */
data class PluginExecutionResult(
    val ruleId: String,
    val executedSteps: Int,
    val stoppedByStepLimit: Boolean = false,
    val skippedDueToRecursion: Boolean = false
)

/**
 * Safe, non-blocking runtime for Visual Block-Based Plugin Rules.
 * Enforces recursion guards, max step limits, max nesting depth, and clamped delays.
 */
class PluginRuntimeEngine(
    private val host: PluginActionHost,
    private val maxStepsPerRun: Int = 48,
    private val delayFn: suspend (Long) -> Unit = { delay(it) }
) {
    private val activeRuleIds = ConcurrentHashMap.newKeySet<String>()
    private val cycleIndices = ConcurrentHashMap<String, Int>()

    /**
     * Finds enabled rules matching a voice transcript phrase (case-insensitive substring).
     */
    fun matchVoiceRules(rules: List<PluginRule>, transcript: String): List<PluginRule> {
        val norm = transcript.lowercase().trim()
        if (norm.isEmpty()) return emptyList()
        return rules.filter { rule ->
            rule.enabled &&
                rule.trigger.kind == PluginTriggerKind.VOICE_PHRASE &&
                rule.trigger.phrase.trim().isNotEmpty() &&
                norm.contains(rule.trigger.phrase.trim().lowercase())
        }
    }

    /**
     * Finds enabled rules matching a hardware event trigger kind (button press, wheel, connect).
     */
    fun matchEventRules(rules: List<PluginRule>, kind: PluginTriggerKind): List<PluginRule> {
        return rules.filter { it.enabled && it.trigger.kind == kind }
    }

    /**
     * Finds enabled rules whose BATTERY_BELOW trigger crossed downward into the threshold.
     */
    fun matchBatteryDropRules(
        rules: List<PluginRule>,
        previousBattery: Int?,
        newBattery: Int
    ): List<PluginRule> {
        return rules.filter { rule ->
            if (!rule.enabled || rule.trigger.kind != PluginTriggerKind.BATTERY_BELOW) return@filter false
            val thr = rule.trigger.thresholdPercent.coerceIn(1, 99)
            val wasAbove = previousBattery == null || previousBattery >= thr
            wasAbove && newBattery < thr
        }
    }

    /**
     * Executes a single validated plugin rule safely with recursion guard and step cap.
     */
    suspend fun executeRule(rule: PluginRule): PluginExecutionResult {
        val valid = PluginCodec.validateRule(rule).getOrElse {
            return PluginExecutionResult(rule.id, executedSteps = 0)
        }
        if (!activeRuleIds.add(valid.id)) {
            return PluginExecutionResult(valid.id, executedSteps = 0, skippedDueToRecursion = true)
        }
        val stepCounter = intArrayOf(0)
        val hitLimit = booleanArrayOf(false)
        try {
            executeBlockList(valid.id, valid.blocks, depth = 0, stepCounter = stepCounter, hitLimit = hitLimit)
        } finally {
            activeRuleIds.remove(valid.id)
        }
        return PluginExecutionResult(
            ruleId = valid.id,
            executedSteps = stepCounter[0],
            stoppedByStepLimit = hitLimit[0]
        )
    }

    private suspend fun executeBlockList(
        ruleId: String,
        blocks: List<PluginBlock>,
        depth: Int,
        stepCounter: IntArray,
        hitLimit: BooleanArray
    ) {
        if (depth > PluginCodec.MAX_NESTING_DEPTH) return
        for (block in blocks) {
            if (stepCounter[0] >= maxStepsPerRun) {
                hitLimit[0] = true
                return
            }
            stepCounter[0] += 1
            when (block.type) {
                PluginBlockType.IF_ELSE -> {
                    val branch = if (evaluateCondition(block)) block.thenBlocks else block.elseBlocks
                    executeBlockList(ruleId, branch, depth + 1, stepCounter, hitLimit)
                }
                PluginBlockType.WAIT_DELAY -> {
                    val ms = block.delayMs.coerceIn(PluginCodec.MIN_DELAY_MS, PluginCodec.MAX_DELAY_MS)
                    delayFn(ms.toLong())
                }
                PluginBlockType.CYCLE_PRESETS -> {
                    if (block.presetNames.isNotEmpty()) {
                        val key = "$ruleId:${block.id}"
                        val nextIdx = (cycleIndices[key] ?: 0) % block.presetNames.size
                        cycleIndices[key] = (nextIdx + 1) % block.presetNames.size
                        host.applyPresetByName(block.presetNames[nextIdx])
                    }
                }
                PluginBlockType.APPLY_PRESET -> {
                    if (block.presetName.isNotBlank()) {
                        host.applyPresetByName(block.presetName.trim())
                    }
                }
                PluginBlockType.TOGGLE_BASS -> {
                    host.setBassState(block.bassAction)
                }
                PluginBlockType.ADJUST_PARAMETER -> {
                    host.adjustParameter(block.paramTarget, block.delta)
                }
                PluginBlockType.MEDIA_CONTROL -> {
                    host.performMediaControl(block.mediaAction)
                }
                PluginBlockType.LAUNCH_TARGET -> {
                    if (block.targetUri.isNotBlank()) {
                        host.launchTarget(block.targetUri.trim())
                    }
                }
                PluginBlockType.SHOW_NOTIFICATION -> {
                    val state = host.getState()
                    host.showNotification(
                        interpolateVariables(block.title.ifBlank { "Crusher Automation" }, state),
                        interpolateVariables(block.message, state)
                    )
                }
                PluginBlockType.AUDIO_FEEDBACK -> {
                    val state = host.getState()
                    host.playAudioFeedback(block.feedbackKind, interpolateVariables(block.message, state))
                }
            }
        }
    }

    private fun evaluateCondition(block: PluginBlock): Boolean {
        val state = host.getState()
        return when (block.conditionKind) {
            PluginConditionKind.BASS_IS_ON -> state.isBassActive
            PluginConditionKind.ACTIVE_PRESET_IS -> {
                val expected = block.conditionValue.trim()
                expected.isNotEmpty() &&
                    state.activePresetName?.equals(expected, ignoreCase = true) == true
            }
            PluginConditionKind.BATTERY_BELOW -> {
                val pct = state.batteryPercent ?: return false
                pct < block.conditionInt.coerceIn(1, 100)
            }
            PluginConditionKind.MEDIA_CATEGORY_IS -> {
                val expected = block.conditionValue.trim().uppercase()
                state.mediaCategory?.name.equals(expected, ignoreCase = true)
            }
            PluginConditionKind.DEVICE_BATTERY_BELOW -> {
                val pct = state.deviceBatteryPercent ?: return false
                pct < block.conditionInt.coerceIn(1, 100)
            }
            PluginConditionKind.DEVICE_CHARGING -> state.isDeviceCharging
            PluginConditionKind.FOREGROUND_APP_IS -> {
                val expected = block.conditionValue.trim()
                val actual = state.foregroundApp.orEmpty()
                expected.isNotEmpty() && actual.contains(expected, ignoreCase = true)
            }
            PluginConditionKind.TIME_BETWEEN -> {
                isTimeBetween(state.currentTime, block.conditionValue, block.conditionValue2)
            }
        }
    }

    companion object {
        val AVAILABLE_VARIABLES = listOf(
            "{time}",
            "{date}",
            "{device_battery}",
            "{device_charging}",
            "{foreground_app}",
            "{headset_battery}",
            "{active_preset}",
            "{bass_state}"
        )

        fun interpolateVariables(template: String, state: PluginRuntimeState): String {
            if (!template.contains("{")) return template
            val nowTime = state.currentTime.ifBlank {
                java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            }
            val nowDate = state.currentDate.ifBlank {
                java.time.LocalDate.now().toString()
            }
            return template
                .replace("{time}", nowTime, ignoreCase = true)
                .replace("{date}", nowDate, ignoreCase = true)
                .replace("{device_battery}", state.deviceBatteryPercent?.toString() ?: "unknown", ignoreCase = true)
                .replace("{device_charging}", if (state.isDeviceCharging) "charging" else "discharging", ignoreCase = true)
                .replace("{foreground_app}", state.foregroundApp?.ifBlank { null } ?: "unknown", ignoreCase = true)
                .replace("{headset_battery}", state.batteryPercent?.toString() ?: "unknown", ignoreCase = true)
                .replace("{active_preset}", state.activePresetName?.ifBlank { null } ?: "Custom", ignoreCase = true)
                .replace("{bass_state}", if (state.isBassActive) "ON" else "OFF", ignoreCase = true)
        }

        fun isTimeBetween(currentHHmm: String, startHHmm: String, endHHmm: String): Boolean {
            val cur = parseMinutesOfDay(currentHHmm.ifBlank {
                java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            }) ?: return false
            val start = parseMinutesOfDay(startHHmm) ?: return false
            val end = parseMinutesOfDay(endHHmm) ?: return false
            return if (start <= end) {
                cur in start..end
            } else {
                // Overnight range (e.g. 22:00 to 07:00)
                cur >= start || cur <= end
            }
        }

        private fun parseMinutesOfDay(hhmm: String): Int? {
            val parts = hhmm.trim().split(":")
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return h * 60 + m
        }
    }
}
