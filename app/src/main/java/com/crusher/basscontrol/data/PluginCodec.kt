package com.crusher.basscontrol.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64
import java.util.UUID

/**
 * Cross-platform serializer & strict validator for Visual Block-Based Plugin Rules.
 * Produces identical "CRUSHER_PLUGIN1:<base64url>" share codes and pretty JSON as desktop-python.
 */
object PluginCodec {
    const val SHARE_PREFIX = "CRUSHER_PLUGIN1:"
    const val CURRENT_SCHEMA_VERSION = 1
    const val MAX_BLOCKS_PER_RULE = 64
    const val MAX_NESTING_DEPTH = 4
    const val MIN_DELAY_MS = 50
    const val MAX_DELAY_MS = 10_000

    private val validBassActions = setOf("TOGGLE", "ON", "OFF")
    private val validMediaActions = setOf("PLAY_PAUSE", "NEXT", "PREVIOUS", "VOLUME_UP", "VOLUME_DOWN")
    private val validFeedbackKinds = setOf("CHIME", "TTS")
    private val validParamTargets = setOf(
        "THRESHOLD_DB", "ATTACK_MS", "RELEASE_MS",
        "BAND_0", "BAND_1", "BAND_2", "BAND_3", "BAND_4",
        "BAND_5", "BAND_6", "BAND_7", "BAND_8", "BAND_9"
    )

    private val compactJson = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
        prettyPrint = false
    }

    private val prettyJson = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
        prettyPrint = true
    }

    fun exportJson(rule: PluginRule): String {
        val validated = validateRule(rule).getOrThrow()
        return prettyJson.encodeToString(validated)
    }

    fun exportShareCode(rule: PluginRule): String {
        val validated = validateRule(rule).getOrThrow()
        val raw = compactJson.encodeToString(validated).toByteArray(Charsets.UTF_8)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        return "$SHARE_PREFIX$encoded"
    }

    fun importFromString(input: String): Result<PluginRule> = runCatching {
        val trimmed = input.trim()
        require(trimmed.isNotEmpty()) { "Empty plugin input" }

        val jsonText = if (trimmed.startsWith(SHARE_PREFIX, ignoreCase = true)) {
            val b64 = trimmed.substring(SHARE_PREFIX.length).trim()
            require(b64.isNotEmpty()) { "Missing Base64 payload" }
            val padded = b64 + "=".repeat((4 - (b64.length % 4)) % 4)
            String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
        } else {
            trimmed
        }

        // Strict structural pre-check for required top-level fields
        val element = compactJson.parseToJsonElement(jsonText)
        require(element is JsonObject) { "Plugin JSON must be an object" }
        require("schemaVersion" in element && "type" in element && "trigger" in element && "blocks" in element) {
            "Missing required plugin fields (schemaVersion, type, trigger, blocks)"
        }
        val blocksEl = element["blocks"]
        require(blocksEl is JsonArray) { "Plugin 'blocks' must be an array" }

        val rule = compactJson.decodeFromString<PluginRule>(jsonText)
        validateRule(rule).getOrThrow().copy(
            id = rule.id.trim().ifEmpty { "plugin_${UUID.randomUUID().toString().take(8)}" }
        )
    }

    fun validateRule(rule: PluginRule): Result<PluginRule> = runCatching {
        require(rule.schemaVersion == CURRENT_SCHEMA_VERSION) {
            "Unsupported plugin schemaVersion: ${rule.schemaVersion}"
        }
        require(rule.type == "crusher_plugin") {
            "Invalid plugin type: ${rule.type}"
        }
        val cleanName = rule.name.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 64) {
            "Plugin name must be 1..64 characters"
        }

        val trigger = rule.trigger
        if (trigger.kind == PluginTriggerKind.VOICE_PHRASE) {
            require(trigger.phrase.trim().isNotEmpty()) {
                "Voice phrase trigger requires a non-empty phrase"
            }
        }
        val cleanTrigger = trigger.copy(
            phrase = trigger.phrase.trim().take(64),
            thresholdPercent = trigger.thresholdPercent.coerceIn(1, 99)
        )

        val counter = intArrayOf(0)
        val cleanBlocks = validateBlocks(rule.blocks, depth = 0, totalCounter = counter)

        rule.copy(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            type = "crusher_plugin",
            id = rule.id.trim().ifEmpty { "plugin_${UUID.randomUUID().toString().take(8)}" },
            name = cleanName,
            trigger = cleanTrigger,
            blocks = cleanBlocks
        )
    }

    private fun validateBlocks(
        blocks: List<PluginBlock>,
        depth: Int,
        totalCounter: IntArray
    ): List<PluginBlock> {
        require(depth <= MAX_NESTING_DEPTH) {
            "Plugin block nesting exceeds max depth ($MAX_NESTING_DEPTH)"
        }
        return blocks.map { block ->
            totalCounter[0] += 1
            require(totalCounter[0] <= MAX_BLOCKS_PER_RULE) {
                "Plugin exceeds max block count ($MAX_BLOCKS_PER_RULE)"
            }
            require(!block.delta.isNaN() && !block.delta.isInfinite()) {
                "Block delta must be a finite number"
            }
            val cleanId = block.id.trim().ifEmpty { "blk_${UUID.randomUUID().toString().take(6)}" }
            val cleanBass = block.bassAction.uppercase().let {
                require(it in validBassActions) { "Invalid bassAction: $it" }
                it
            }
            val cleanMedia = block.mediaAction.uppercase().let {
                require(it in validMediaActions) { "Invalid mediaAction: $it" }
                it
            }
            val cleanFeedback = block.feedbackKind.uppercase().let {
                require(it in validFeedbackKinds) { "Invalid feedbackKind: $it" }
                it
            }
            val cleanParam = block.paramTarget.uppercase().let {
                require(it in validParamTargets) { "Invalid paramTarget: $it" }
                it
            }
            val cleanThen = if (block.type == PluginBlockType.IF_ELSE) {
                validateBlocks(block.thenBlocks, depth + 1, totalCounter)
            } else {
                emptyList()
            }
            val cleanElse = if (block.type == PluginBlockType.IF_ELSE) {
                validateBlocks(block.elseBlocks, depth + 1, totalCounter)
            } else {
                emptyList()
            }

            block.copy(
                id = cleanId,
                delayMs = block.delayMs.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS),
                conditionInt = block.conditionInt.coerceIn(1, 100),
                bassAction = cleanBass,
                mediaAction = cleanMedia,
                feedbackKind = cleanFeedback,
                paramTarget = cleanParam,
                delta = block.delta.coerceIn(-1000f, 1000f),
                presetNames = block.presetNames.map { it.trim() }.filter { it.isNotEmpty() }.take(12),
                thenBlocks = cleanThen,
                elseBlocks = cleanElse
            )
        }
    }
}
