package com.crusher.basscontrol.voice

import com.crusher.basscontrol.data.MediaContextCategory
import com.crusher.basscontrol.data.PluginActionHost
import com.crusher.basscontrol.data.PluginBlock
import com.crusher.basscontrol.data.PluginBlockType
import com.crusher.basscontrol.data.PluginCodec
import com.crusher.basscontrol.data.PluginConditionKind
import com.crusher.basscontrol.data.PluginRule
import com.crusher.basscontrol.data.PluginRuntimeEngine
import com.crusher.basscontrol.data.PluginRuntimeState
import com.crusher.basscontrol.data.PluginTrigger
import com.crusher.basscontrol.data.PluginTriggerKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginEngineTest {

    @Test
    fun pluginCodec_roundTripsShareCodeAndJsonAndRejectsInvalidAst() {
        val rule = PluginRule(
            id = "plugin_party",
            name = "Party Boost",
            enabled = true,
            trigger = PluginTrigger(kind = PluginTriggerKind.VOICE_PHRASE, phrase = "party mode"),
            blocks = listOf(
                PluginBlock(
                    id = "b1",
                    type = PluginBlockType.IF_ELSE,
                    conditionKind = PluginConditionKind.BATTERY_BELOW,
                    conditionInt = 25,
                    thenBlocks = listOf(
                        PluginBlock(id = "b2", type = PluginBlockType.AUDIO_FEEDBACK, feedbackKind = "TTS", message = "Low battery")
                    ),
                    elseBlocks = listOf(
                        PluginBlock(id = "b3", type = PluginBlockType.APPLY_PRESET, presetName = "Club Punch"),
                        PluginBlock(id = "b4", type = PluginBlockType.ADJUST_PARAMETER, paramTarget = "THRESHOLD_DB", delta = -4f)
                    )
                )
            )
        )

        val code = PluginCodec.exportShareCode(rule)
        assertTrue(code.startsWith("CRUSHER_PLUGIN1:"))
        val fromCode = PluginCodec.importFromString(code).getOrThrow()
        assertEquals("Party Boost", fromCode.name)
        assertEquals(PluginTriggerKind.VOICE_PHRASE, fromCode.trigger.kind)
        assertEquals("party mode", fromCode.trigger.phrase)
        assertEquals(1, fromCode.blocks.size)
        assertEquals(2, fromCode.blocks[0].elseBlocks.size)

        val json = PluginCodec.exportJson(rule)
        val fromJson = PluginCodec.importFromString(json).getOrThrow()
        assertEquals(rule.name, fromJson.name)

        // Strict validation rejects bad schema, missing fields, invalid block types, and empty voice phrases
        assertTrue(PluginCodec.importFromString("CRUSHER_PLUGIN1:%%%bad%%%").isFailure)
        assertTrue(PluginCodec.importFromString("{\"schemaVersion\":99,\"type\":\"crusher_plugin\",\"trigger\":{},\"blocks\":[]}").isFailure)
        assertTrue(PluginCodec.importFromString("{\"schemaVersion\":1,\"type\":\"crusher_plugin\",\"name\":\"X\"}").isFailure)
        assertTrue(
            PluginCodec.validateRule(
                rule.copy(trigger = PluginTrigger(kind = PluginTriggerKind.VOICE_PHRASE, phrase = "   "))
            ).isFailure
        )
    }

    @Test
    fun pluginRuntime_executesIfElseCycleStepCapAndTriggersSafely() = runBlocking {
        val log = mutableListOf<String>()
        var state = PluginRuntimeState(
            activePresetName = "Linear",
            isBassActive = true,
            batteryPercent = 80,
            mediaCategory = MediaContextCategory.MUSIC
        )
        val host = object : PluginActionHost {
            override fun getState(): PluginRuntimeState = state
            override fun applyPresetByName(presetName: String) {
                state = state.copy(activePresetName = presetName)
                log += "preset:$presetName"
            }
            override fun setBassState(action: String) {
                log += "bass:$action"
            }
            override fun adjustParameter(paramTarget: String, delta: Float) {
                log += "adj:$paramTarget:$delta"
            }
            override fun performMediaControl(mediaAction: String) {
                log += "media:$mediaAction"
            }
            override fun launchTarget(targetUri: String) {
                log += "launch:$targetUri"
            }
            override fun showNotification(title: String, message: String) {
                log += "notif:$title"
            }
            override fun playAudioFeedback(feedbackKind: String, message: String) {
                log += "fb:$feedbackKind"
            }
        }

        val engine = PluginRuntimeEngine(host, maxStepsPerRun = 5, delayFn = {})

        // 1. Trigger matching (voice + battery drop)
        val cycleRule = PluginRule(
            id = "rule_cycle",
            name = "Cycle",
            enabled = true,
            trigger = PluginTrigger(kind = PluginTriggerKind.VOICE_PHRASE, phrase = "switch bass"),
            blocks = listOf(
                PluginBlock(
                    id = "c1",
                    type = PluginBlockType.CYCLE_PRESETS,
                    presetNames = listOf("Club Punch", "Kinomodus")
                ),
                PluginBlock(
                    id = "if1",
                    type = PluginBlockType.IF_ELSE,
                    conditionKind = PluginConditionKind.MEDIA_CATEGORY_IS,
                    conditionValue = "MUSIC",
                    thenBlocks = listOf(PluginBlock(id = "t1", type = PluginBlockType.AUDIO_FEEDBACK, feedbackKind = "CHIME")),
                    elseBlocks = listOf(PluginBlock(id = "e1", type = PluginBlockType.TOGGLE_BASS, bassAction = "OFF"))
                )
            )
        )
        assertEquals(1, engine.matchVoiceRules(listOf(cycleRule), "please switch bass now").size)
        val res1 = engine.executeRule(cycleRule)
        assertFalse(res1.stoppedByStepLimit)
        assertEquals(listOf("preset:Club Punch", "fb:CHIME"), log)

        // Second run cycles to next preset
        log.clear()
        engine.executeRule(cycleRule)
        assertEquals(listOf("preset:Kinomodus", "fb:CHIME"), log)

        // 2. Step limit cap prevents runaway execution
        val longRule = PluginRule(
            id = "rule_long",
            name = "Too Many Steps",
            enabled = true,
            trigger = PluginTrigger(kind = PluginTriggerKind.ON_CONNECT),
            blocks = List(12) { i ->
                PluginBlock(id = "s$i", type = PluginBlockType.ADJUST_PARAMETER, paramTarget = "BAND_0", delta = 1f)
            }
        )
        val resCap = engine.executeRule(longRule)
        assertTrue(resCap.stoppedByStepLimit)
        assertEquals(5, resCap.executedSteps)

        // 3. Battery drop hysteresis trigger
        val batRule = PluginRule(
            id = "rule_bat",
            name = "Low Bat",
            enabled = true,
            trigger = PluginTrigger(kind = PluginTriggerKind.BATTERY_BELOW, thresholdPercent = 20),
            blocks = emptyList()
        )
        assertEquals(1, engine.matchBatteryDropRules(listOf(batRule), previousBattery = 22, newBattery = 18).size)
        assertEquals(0, engine.matchBatteryDropRules(listOf(batRule), previousBattery = 18, newBattery = 15).size)
    }

    @Test
    fun systemInfoVariables_nestedIfElse_multiPresetPack_andPersistencePreservation() = runBlocking {
        // 1. Variable interpolation & overnight TIME_BETWEEN + DEVICE_BATTERY_BELOW + FOREGROUND_APP_IS
        val spoken = mutableListOf<String>()
        val notifLog = mutableListOf<String>()
        val sysState = PluginRuntimeState(
            activePresetName = "Club Punch",
            isBassActive = true,
            batteryPercent = 72,
            mediaCategory = MediaContextCategory.MUSIC,
            currentTime = "23:30",
            currentDate = "2026-12-17",
            deviceBatteryPercent = 18,
            isDeviceCharging = false,
            foregroundApp = "Spotify"
        )
        val host = object : PluginActionHost {
            override fun getState(): PluginRuntimeState = sysState
            override fun applyPresetByName(presetName: String) {}
            override fun setBassState(action: String) {}
            override fun adjustParameter(paramTarget: String, delta: Float) {}
            override fun performMediaControl(mediaAction: String) {}
            override fun launchTarget(targetUri: String) {}
            override fun showNotification(title: String, message: String) {
                notifLog += "$title|$message"
            }
            override fun playAudioFeedback(feedbackKind: String, message: String) {
                spoken += message
            }
        }
        val engine = PluginRuntimeEngine(host, delayFn = {})

        val nestedRule = PluginRule(
            id = "rule_sys_nested",
            name = "Night Low-Bat Check",
            enabled = true,
            trigger = PluginTrigger(kind = PluginTriggerKind.ON_CONNECT),
            blocks = listOf(
                PluginBlock(
                    id = "outer_if",
                    type = PluginBlockType.IF_ELSE,
                    conditionKind = PluginConditionKind.TIME_BETWEEN,
                    conditionValue = "22:00",
                    conditionValue2 = "07:00",
                    thenBlocks = listOf(
                        PluginBlock(
                            id = "inner_if",
                            type = PluginBlockType.IF_ELSE,
                            conditionKind = PluginConditionKind.DEVICE_BATTERY_BELOW,
                            conditionInt = 20,
                            thenBlocks = listOf(
                                PluginBlock(
                                    id = "tts1",
                                    type = PluginBlockType.AUDIO_FEEDBACK,
                                    feedbackKind = "TTS",
                                    message = "It is {time}, phone battery is {device_battery}%, app {foreground_app}"
                                )
                            ),
                            elseBlocks = emptyList()
                        )
                    ),
                    elseBlocks = emptyList()
                ),
                PluginBlock(
                    id = "app_if",
                    type = PluginBlockType.IF_ELSE,
                    conditionKind = PluginConditionKind.FOREGROUND_APP_IS,
                    conditionValue = "Spotify",
                    thenBlocks = listOf(
                        PluginBlock(
                            id = "n1",
                            type = PluginBlockType.SHOW_NOTIFICATION,
                            title = "{active_preset}",
                            message = "Headset {headset_battery}% Bass {bass_state}"
                        )
                    ),
                    elseBlocks = emptyList()
                )
            )
        )

        engine.executeRule(nestedRule)
        assertEquals(listOf("It is 23:30, phone battery is 18%, app Spotify"), spoken)
        assertEquals(listOf("Club Punch|Headset 72% Bass ON"), notifLog)

        // 2. Multi-preset pack export/import round-trip
        val pack = com.crusher.basscontrol.data.DefaultPresets.all.take(2)
        val packCode = com.crusher.basscontrol.data.PresetShareCodec.exportPresetsShareCode(pack)
        assertTrue(packCode.startsWith("CRUSHER_PACK1:"))
        val importedPack = com.crusher.basscontrol.data.PresetShareCodec.importPresetsFromString(packCode).getOrThrow()
        assertEquals(2, importedPack.size)
        assertEquals(pack[0].name, importedPack[0].name)
        assertEquals(pack[1].name, importedPack[1].name)

        // 3. applyingPresetTuning preserves all global user settings across preset switches
        val userCfg = com.crusher.basscontrol.data.BassEngineConfig(
            hapticProtectionEnabled = true,
            autoContextEnabled = true,
            contextPresetMap = mapOf("MUSIC" to "builtin_club_punch"),
            hapticBalance = -0.35f,
            notificationTtsEnabled = true
        )
        val merged = userCfg.applyingPresetTuning(pack[1].config)
        assertTrue(merged.hapticProtectionEnabled)
        assertTrue(merged.autoContextEnabled)
        assertEquals("builtin_club_punch", merged.contextPresetMap["MUSIC"])
        assertEquals(-0.35f, merged.hapticBalance, 0.001f)
        assertTrue(merged.notificationTtsEnabled)
    }
}
