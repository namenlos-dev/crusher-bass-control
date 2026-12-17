package com.crusher.basscontrol.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.crusher.basscontrol.data.BassPreset
import com.crusher.basscontrol.data.PluginBlock
import com.crusher.basscontrol.data.PluginBlockType
import com.crusher.basscontrol.data.PluginCodec
import com.crusher.basscontrol.data.PluginConditionKind
import com.crusher.basscontrol.data.PluginRule
import com.crusher.basscontrol.data.PluginRuntimeEngine
import com.crusher.basscontrol.data.PluginTrigger
import com.crusher.basscontrol.data.PluginTriggerKind
import com.crusher.basscontrol.ui.theme.CrusherColors
import java.util.UUID

// Strict Companion Obsidian & Brushed-Aluminum Palette (zero emojis)
private val TriggerAccent = CrusherColors.ThresholdAmber       // #D4A359 Champagne Gold
private val LogicAccent = Color(0xFF9CA3AF)                    // Brushed Steel
private val BassAccent = CrusherColors.AccentOrange            // #ECEEF2 Platinum
private val SystemAccent = CrusherColors.ConnectedGreen        // #34D399 Emerald

private fun blockAccentColor(type: PluginBlockType): Color = when (type) {
    PluginBlockType.IF_ELSE, PluginBlockType.WAIT_DELAY, PluginBlockType.CYCLE_PRESETS -> LogicAccent
    PluginBlockType.APPLY_PRESET, PluginBlockType.TOGGLE_BASS, PluginBlockType.ADJUST_PARAMETER -> BassAccent
    PluginBlockType.MEDIA_CONTROL, PluginBlockType.LAUNCH_TARGET,
    PluginBlockType.SHOW_NOTIFICATION, PluginBlockType.AUDIO_FEEDBACK -> SystemAccent
}

private fun blockShortLabel(type: PluginBlockType): String = when (type) {
    PluginBlockType.IF_ELSE -> "IF / ELSE"
    PluginBlockType.WAIT_DELAY -> "WAIT (MS)"
    PluginBlockType.CYCLE_PRESETS -> "CYCLE PRESETS"
    PluginBlockType.APPLY_PRESET -> "APPLY PRESET"
    PluginBlockType.TOGGLE_BASS -> "BASS ON / OFF"
    PluginBlockType.ADJUST_PARAMETER -> "ADJUST +/-"
    PluginBlockType.MEDIA_CONTROL -> "MEDIA / VOL"
    PluginBlockType.LAUNCH_TARGET -> "LAUNCH APP / URL"
    PluginBlockType.SHOW_NOTIFICATION -> "NOTIFICATION"
    PluginBlockType.AUDIO_FEEDBACK -> "CHIME / TTS"
}

private fun triggerShortLabel(kind: PluginTriggerKind): String = when (kind) {
    PluginTriggerKind.VOICE_PHRASE -> "Voice Phrase"
    PluginTriggerKind.BUTTON_SINGLE -> "Button 1x"
    PluginTriggerKind.BUTTON_DOUBLE -> "Button 2x"
    PluginTriggerKind.BUTTON_TRIPLE -> "Button 3x"
    PluginTriggerKind.BUTTON_LONG -> "Button Hold"
    PluginTriggerKind.WHEEL_UP -> "Wheel Up"
    PluginTriggerKind.WHEEL_DOWN -> "Wheel Down"
    PluginTriggerKind.ON_CONNECT -> "On Connect"
    PluginTriggerKind.BATTERY_BELOW -> "Battery < %"
}

private fun conditionShortLabel(kind: PluginConditionKind): String = when (kind) {
    PluginConditionKind.BASS_IS_ON -> "Bass Is On"
    PluginConditionKind.ACTIVE_PRESET_IS -> "Active Preset"
    PluginConditionKind.BATTERY_BELOW -> "Headset Bat < %"
    PluginConditionKind.MEDIA_CATEGORY_IS -> "Media Category"
    PluginConditionKind.DEVICE_BATTERY_BELOW -> "Phone Bat < %"
    PluginConditionKind.DEVICE_CHARGING -> "Phone Charging"
    PluginConditionKind.FOREGROUND_APP_IS -> "Foreground App"
    PluginConditionKind.TIME_BETWEEN -> "Time Between"
}

/** Identifies a drop target inside the block tree (root list or an IF_ELSE branch). */
private data class DropZoneKey(
    val parentBlockId: String?, // null = root
    val branch: String,         // "ROOT" | "THEN" | "ELSE"
    val index: Int
)

private fun containsBlockId(block: PluginBlock, targetId: String): Boolean {
    if (block.id == targetId) return true
    return block.thenBlocks.any { containsBlockId(it, targetId) } ||
        block.elseBlocks.any { containsBlockId(it, targetId) }
}

private fun extractBlockById(blocks: List<PluginBlock>, targetId: String): Pair<PluginBlock?, List<PluginBlock>> {
    var extracted: PluginBlock? = null
    val out = mutableListOf<PluginBlock>()
    for (b in blocks) {
        if (b.id == targetId) {
            extracted = b
            continue
        }
        val (fromThen, newThen) = if (b.thenBlocks.isNotEmpty()) extractBlockById(b.thenBlocks, targetId) else null to b.thenBlocks
        if (fromThen != null) extracted = fromThen
        val (fromElse, newElse) = if (b.elseBlocks.isNotEmpty()) extractBlockById(b.elseBlocks, targetId) else null to b.elseBlocks
        if (fromElse != null) extracted = fromElse
        out += b.copy(thenBlocks = newThen, elseBlocks = newElse)
    }
    return extracted to out
}

private fun insertBlockAtZone(
    blocks: List<PluginBlock>,
    zone: DropZoneKey,
    blockToInsert: PluginBlock
): List<PluginBlock> {
    if (zone.parentBlockId == null) {
        val m = blocks.toMutableList()
        val idx = zone.index.coerceIn(0, m.size)
        m.add(idx, blockToInsert)
        return m
    }
    return blocks.map { b ->
        if (b.id == zone.parentBlockId && b.type == PluginBlockType.IF_ELSE) {
            if (zone.branch == "THEN") {
                val m = b.thenBlocks.toMutableList()
                m.add(zone.index.coerceIn(0, m.size), blockToInsert)
                b.copy(thenBlocks = m)
            } else {
                val m = b.elseBlocks.toMutableList()
                m.add(zone.index.coerceIn(0, m.size), blockToInsert)
                b.copy(elseBlocks = m)
            }
        } else {
            b.copy(
                thenBlocks = insertBlockAtZone(b.thenBlocks, zone, blockToInsert),
                elseBlocks = insertBlockAtZone(b.elseBlocks, zone, blockToInsert)
            )
        }
    }
}

private fun moveBlockToZone(
    rootBlocks: List<PluginBlock>,
    draggedBlockId: String,
    zone: DropZoneKey
): List<PluginBlock> {
    val (extracted, withoutDragged) = extractBlockById(rootBlocks, draggedBlockId)
    if (extracted == null) return rootBlocks
    // Prevent dropping an IF/ELSE container inside itself or its own descendants
    if (zone.parentBlockId != null && containsBlockId(extracted, zone.parentBlockId)) {
        return rootBlocks
    }
    return insertBlockAtZone(withoutDragged, zone, extracted)
}

/**
 * Full-screen Visual Block Plugin Builder for Android.
 * - Matches Companion obsidian/aluminum design system with zero emojis.
 * - Hoists local editable state to prevent Compose TextField cursor jumping on async saves.
 * - Supports true pointer Drag-and-Drop reordering & arbitrary nested IF / ELSE blocks.
 */
@Composable
fun VisualPluginBuilderDialog(
    plugins: List<PluginRule>,
    presets: List<BassPreset>,
    strings: AppStrings,
    onSavePlugins: (List<PluginRule>) -> Unit,
    onExportShareCode: (PluginRule) -> String,
    onExportJson: (PluginRule) -> String,
    onParseImported: (String) -> Result<PluginRule>,
    onTestRun: (PluginRule) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    // Local hoisted state prevents async DataStore round-trips from resetting TextField cursor positions
    var localPlugins by remember { mutableStateOf(plugins) }
    var selectedRuleId by remember { mutableStateOf(plugins.firstOrNull()?.id) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var importInput by remember { mutableStateOf("") }

    // Active snap target for click-to-snap from palette (null = Root; Pair(ifBlockId, "THEN"|"ELSE"))
    var activeSnapTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    // True pointer drag-and-drop state
    var draggingBlockId by remember { mutableStateOf<String?>(null) }
    var draggingBlockLabel by remember { mutableStateOf("") }
    var hoveredZone by remember { mutableStateOf<DropZoneKey?>(null) }
    val dropZoneBounds = remember { mutableStateMapOf<DropZoneKey, Rect>() }

    val selectedRule = localPlugins.firstOrNull { it.id == selectedRuleId }

    fun commitPlugins(next: List<PluginRule>) {
        localPlugins = next
        onSavePlugins(next)
    }

    fun updateRule(updated: PluginRule) {
        commitPlugins(localPlugins.map { if (it.id == updated.id) updated else it })
    }

    fun findZoneAt(windowPos: Offset): DropZoneKey? {
        // Prefer deepest (nested) drop zone if overlapping
        return dropZoneBounds.entries
            .filter { (_, rect) -> rect.inflate(18f).contains(windowPos) }
            .maxByOrNull { (k, _) -> if (k.parentBlockId != null) 2 else 1 }
            ?.key
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val rule = selectedRule ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(onExportJson(rule).toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                Toast.makeText(context, "Plugin .json saved", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val importJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()?.let { content ->
                importInput = content
            }
        }
    }

    fun createNewRule() {
        val defaultPreset = presets.firstOrNull()?.name ?: "Club Punch"
        val newRule = PluginRule(
            id = "plugin_${UUID.randomUUID().toString().take(8)}",
            name = "Automation ${localPlugins.size + 1}",
            enabled = true,
            trigger = PluginTrigger(kind = PluginTriggerKind.VOICE_PHRASE, phrase = "party mode"),
            blocks = listOf(
                PluginBlock(
                    id = "blk_${UUID.randomUUID().toString().take(6)}",
                    type = PluginBlockType.APPLY_PRESET,
                    presetName = defaultPreset
                ),
                PluginBlock(
                    id = "blk_${UUID.randomUUID().toString().take(6)}",
                    type = PluginBlockType.AUDIO_FEEDBACK,
                    feedbackKind = "CHIME"
                )
            )
        )
        commitPlugins(localPlugins + newRule)
        selectedRuleId = newRule.id
        activeSnapTarget = null
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.92f),
            shape = RoundedCornerShape(18.dp),
            color = CrusherColors.Background,
            border = BorderStroke(1.dp, CrusherColors.Border)
        ) {
            Column(
                modifier = Modifier
                    .padding(14.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.pluginBuilderTitle,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = CrusherColors.TextPrimary
                        )
                        Text(
                            text = "${localPlugins.size} Rules  •  AST v1  •  Drag handle to reorder or nest",
                            fontSize = 11.sp,
                            color = CrusherColors.TextSecondary
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text(strings.btnBack, color = CrusherColors.AccentOrange)
                    }
                }

                // Active Drag Indicator Banner
                if (draggingBlockId != null) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = TriggerAccent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, TriggerAccent)
                    ) {
                        Text(
                            text = "Dragging: $draggingBlockLabel  —  drop onto any highlighted snap slot",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TriggerAccent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                // Rule Management Toolbar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Button(
                        onClick = { createNewRule() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CrusherColors.AccentOrange,
                            contentColor = Color(0xFF0A0B0D)
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1.4f)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                        Text(" ${strings.pluginNewRule.removePrefix("+ ")}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            importInput = ""
                            showImportDialog = true
                        },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(strings.btnImport, fontSize = 11.sp, color = CrusherColors.TextPrimary, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { if (selectedRule != null) showExportDialog = true },
                        enabled = selectedRule != null,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(strings.btnExport, fontSize = 11.sp, color = CrusherColors.TextPrimary, maxLines = 1)
                    }
                }

                // Horizontal Rule Selector Chips
                if (localPlugins.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = CrusherColors.Surface,
                        border = BorderStroke(1.dp, CrusherColors.Border)
                    ) {
                        Text(
                            text = strings.pluginEmptyHint,
                            fontSize = 12.sp,
                            color = CrusherColors.TextSecondary,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        localPlugins.forEach { rule ->
                            val isSel = rule.id == selectedRule?.id
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSel) CrusherColors.SurfaceElevated else CrusherColors.Surface,
                                border = BorderStroke(
                                    width = if (isSel) 1.5.dp else 1.dp,
                                    color = if (isSel) TriggerAccent else CrusherColors.Border
                                ),
                                modifier = Modifier.clickable {
                                    selectedRuleId = rule.id
                                    activeSnapTarget = null
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(if (rule.enabled) SystemAccent else CrusherColors.TextMuted)
                                    )
                                    Text(
                                        text = rule.name,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                        color = CrusherColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Active Rule Visual Block Canvas
                if (selectedRule != null) {
                    key(selectedRule.id) {
                        HorizontalDivider(color = CrusherColors.Border)

                        // Rule Title + Enable Switch
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = selectedRule.name,
                                onValueChange = { updateRule(selectedRule.copy(name = it.take(64))) },
                                singleLine = true,
                                label = { Text("Rule Name", fontSize = 10.sp) },
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = selectedRule.enabled,
                                onCheckedChange = { updateRule(selectedRule.copy(enabled = it)) },
                                colors = SwitchDefaults.colors(checkedThumbColor = SystemAccent)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onTestRun(selectedRule) },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = SystemAccent, modifier = Modifier.size(14.dp))
                                Text(" ${strings.pluginTestRun}", fontSize = 11.sp, color = SystemAccent)
                            }
                            OutlinedButton(
                                onClick = {
                                    val dup = selectedRule.copy(
                                        id = "plugin_${UUID.randomUUID().toString().take(8)}",
                                        name = "${selectedRule.name.take(54)} (Copy)"
                                    )
                                    commitPlugins(localPlugins + dup)
                                    selectedRuleId = dup.id
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = CrusherColors.TextPrimary, modifier = Modifier.size(13.dp))
                                Text(" ${strings.pluginDuplicate}", fontSize = 11.sp, color = CrusherColors.TextPrimary)
                            }
                            OutlinedButton(
                                onClick = {
                                    val remaining = localPlugins.filterNot { it.id == selectedRule.id }
                                    commitPlugins(remaining)
                                    selectedRuleId = remaining.firstOrNull()?.id
                                    activeSnapTarget = null
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Delete", tint = Color(0xFFFF5252), modifier = Modifier.size(14.dp))
                            }
                        }

                        // 1. TRIGGER HAT BLOCK
                        TriggerHatBlockCard(
                            trigger = selectedRule.trigger,
                            label = strings.pluginTriggerLabel,
                            onChange = { updateRule(selectedRule.copy(trigger = it)) }
                        )

                        // 2. DRAGGABLE & NESTABLE BLOCK STACK
                        BlockStackEditor(
                            blocks = selectedRule.blocks,
                            parentBlockId = null,
                            branchName = "ROOT",
                            presets = presets,
                            depth = 0,
                            draggingBlockId = draggingBlockId,
                            hoveredZone = hoveredZone,
                            activeSnapTarget = activeSnapTarget,
                            onSelectSnapTarget = { activeSnapTarget = it },
                            onRegisterDropZone = { zone, rect -> dropZoneBounds[zone] = rect },
                            onStartDrag = { id, lbl ->
                                draggingBlockId = id
                                draggingBlockLabel = lbl
                            },
                            onDragMove = { windowPos ->
                                hoveredZone = findZoneAt(windowPos)
                            },
                            onEndDrag = {
                                val dragged = draggingBlockId
                                val target = hoveredZone
                                if (dragged != null && target != null) {
                                    val moved = moveBlockToZone(selectedRule.blocks, dragged, target)
                                    updateRule(selectedRule.copy(blocks = moved))
                                }
                                draggingBlockId = null
                                draggingBlockLabel = ""
                                hoveredZone = null
                            },
                            onUpdateBlocks = { updateRule(selectedRule.copy(blocks = it)) }
                        )

                        // 3. CLICK-TO-SNAP BLOCK PALETTE (snaps to Root or selected IF/ELSE branch)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val targetLabel = activeSnapTarget?.let { (_, br) -> "Target: $br Branch" } ?: "Target: Main Stack"
                            Text(
                                text = "${strings.pluginAddBlock}  ($targetLabel)",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CrusherColors.TextSecondary
                            )
                            if (activeSnapTarget != null) {
                                Text(
                                    text = "Reset to Main",
                                    fontSize = 11.sp,
                                    color = TriggerAccent,
                                    modifier = Modifier.clickable { activeSnapTarget = null }
                                )
                            }
                        }
                        BlockPaletteGrid(
                            onSnapBlock = { blockType ->
                                val fresh = createDefaultBlock(blockType, presets)
                                val target = activeSnapTarget
                                val updatedBlocks = if (target == null) {
                                    selectedRule.blocks + fresh
                                } else {
                                    insertBlockAtZone(
                                        selectedRule.blocks,
                                        DropZoneKey(target.first, target.second, Int.MAX_VALUE),
                                        fresh
                                    )
                                }
                                updateRule(selectedRule.copy(blocks = updatedBlocks))
                            }
                        )
                    }
                }
            }
        }
    }

    // Export Plugin Dialog (Share Code + .json)
    if (showExportDialog && selectedRule != null) {
        val shareCode = remember(selectedRule) { runCatching { onExportShareCode(selectedRule) }.getOrDefault("") }
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            containerColor = CrusherColors.Surface,
            title = { Text("${strings.btnExport}: ${selectedRule.name}", color = CrusherColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = shareCode.ifEmpty { "Fix validation errors (e.g. empty voice phrase) before exporting." },
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = CrusherColors.TextSecondary,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(CrusherColors.Background)
                            .padding(8.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (shareCode.isNotEmpty()) {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Crusher Plugin", shareCode))
                                    Toast.makeText(context, "Share code copied", Toast.LENGTH_SHORT).show()
                                }
                            },
                            enabled = shareCode.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Copy Code", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                exportJsonLauncher.launch("${selectedRule.name.replace(" ", "_")}.crusherplugin.json")
                            },
                            enabled = shareCode.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save .json", fontSize = 11.sp, color = CrusherColors.TextPrimary)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("OK", color = CrusherColors.AccentOrange)
                }
            }
        )
    }

    // Import Plugin Dialog (Share Code or .json with validation preview)
    if (showImportDialog) {
        val parsed = remember(importInput) {
            if (importInput.isBlank()) null else onParseImported(importInput)
        }
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            containerColor = CrusherColors.Surface,
            title = { Text(strings.btnImport, color = CrusherColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = importInput,
                        onValueChange = { importInput = it },
                        label = { Text("CRUSHER_PLUGIN1:... or JSON", fontSize = 11.sp) },
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = { importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Load .json file", fontSize = 11.sp, color = CrusherColors.TextPrimary)
                    }
                    parsed?.onSuccess { rule ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = CrusherColors.Background,
                            border = BorderStroke(1.dp, SystemAccent)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("Valid Plugin: ${rule.name}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = SystemAccent)
                                Text(
                                    text = "Trigger: ${triggerShortLabel(rule.trigger.kind)}  •  ${rule.blocks.size} blocks",
                                    fontSize = 11.sp,
                                    color = CrusherColors.TextSecondary
                                )
                            }
                        }
                    }?.onFailure { err ->
                        Text(
                            text = err.message ?: "Invalid plugin format",
                            fontSize = 11.sp,
                            color = Color(0xFFFF5252)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        parsed?.getOrNull()?.let { imported ->
                            val withFreshId = imported.copy(id = "plugin_${UUID.randomUUID().toString().take(8)}")
                            commitPlugins(localPlugins + withFreshId)
                            selectedRuleId = withFreshId.id
                            showImportDialog = false
                        }
                    },
                    enabled = parsed?.isSuccess == true
                ) {
                    Text(strings.btnImport)
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) {
                    Text(strings.btnCancel, color = CrusherColors.TextSecondary)
                }
            }
        )
    }
}

private fun createDefaultBlock(type: PluginBlockType, presets: List<BassPreset>): PluginBlock {
    val firstPreset = presets.firstOrNull()?.name ?: "Club Punch"
    val secondPreset = presets.getOrNull(1)?.name ?: "Kinomodus"
    return PluginBlock(
        id = "blk_${UUID.randomUUID().toString().take(6)}",
        type = type,
        conditionKind = PluginConditionKind.BASS_IS_ON,
        conditionValue = firstPreset,
        conditionValue2 = "07:00",
        conditionInt = 25,
        delayMs = 500,
        presetNames = listOf(firstPreset, secondPreset),
        presetName = firstPreset,
        bassAction = "TOGGLE",
        paramTarget = "THRESHOLD_DB",
        delta = -3f,
        mediaAction = "PLAY_PAUSE",
        targetUri = "https://open.spotify.com",
        title = "Crusher ANC 2",
        message = "Time is {time}, phone battery {device_battery}%",
        feedbackKind = "CHIME"
    )
}

@Composable
private fun TriggerHatBlockCard(
    trigger: PluginTrigger,
    label: String,
    onChange: (PluginTrigger) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 8.dp, bottomEnd = 8.dp),
        color = CrusherColors.Surface,
        border = BorderStroke(1.5.dp, TriggerAccent)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = TriggerAccent
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PluginTriggerKind.entries.forEach { kind ->
                    val active = trigger.kind == kind
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (active) TriggerAccent else CrusherColors.SurfaceElevated,
                        modifier = Modifier.clickable { onChange(trigger.copy(kind = kind)) }
                    ) {
                        Text(
                            text = triggerShortLabel(kind),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (active) Color(0xFF0A0B0D) else CrusherColors.TextPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            if (trigger.kind == PluginTriggerKind.VOICE_PHRASE) {
                OutlinedTextField(
                    value = trigger.phrase,
                    onValueChange = { onChange(trigger.copy(phrase = it.take(64))) },
                    singleLine = true,
                    label = { Text("Spoken Phrase (e.g. 'party mode')", fontSize = 10.sp) },
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (trigger.kind == PluginTriggerKind.BATTERY_BELOW) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Headset Battery < ${trigger.thresholdPercent}%", fontSize = 12.sp, color = CrusherColors.TextPrimary)
                    OutlinedButton(onClick = { onChange(trigger.copy(thresholdPercent = (trigger.thresholdPercent - 5).coerceIn(5, 95))) }) {
                        Text("-5%", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { onChange(trigger.copy(thresholdPercent = (trigger.thresholdPercent + 5).coerceIn(5, 95))) }) {
                        Text("+5%", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun DropSlot(
    zone: DropZoneKey,
    isDragging: Boolean,
    isHovered: Boolean,
    onRegisterDropZone: (DropZoneKey, Rect) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isDragging) 14.dp else 4.dp)
            .onGloballyPositioned { coords -> onRegisterDropZone(zone, coords.boundsInWindow()) },
        contentAlignment = Alignment.CenterStart
    ) {
        if (isDragging) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isHovered) 5.dp else 2.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (isHovered) TriggerAccent else CrusherColors.Border)
            )
        } else {
            Box(
                modifier = Modifier
                    .padding(start = 18.dp)
                    .width(16.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(CrusherColors.Border)
            )
        }
    }
}

@Composable
private fun BlockStackEditor(
    blocks: List<PluginBlock>,
    parentBlockId: String?,
    branchName: String,
    presets: List<BassPreset>,
    depth: Int,
    draggingBlockId: String?,
    hoveredZone: DropZoneKey?,
    activeSnapTarget: Pair<String, String>?,
    onSelectSnapTarget: (Pair<String, String>?) -> Unit,
    onRegisterDropZone: (DropZoneKey, Rect) -> Unit,
    onStartDrag: (String, String) -> Unit,
    onDragMove: (Offset) -> Unit,
    onEndDrag: () -> Unit,
    onUpdateBlocks: (List<PluginBlock>) -> Unit
) {
    val isDragging = draggingBlockId != null
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val topZone = DropZoneKey(parentBlockId, branchName, 0)
        DropSlot(topZone, isDragging, hoveredZone == topZone, onRegisterDropZone)

        blocks.forEachIndexed { index, block ->
            key(block.id) {
                SnappedBlockCard(
                    block = block,
                    presets = presets,
                    depth = depth,
                    isBeingDragged = draggingBlockId == block.id,
                    draggingBlockId = draggingBlockId,
                    hoveredZone = hoveredZone,
                    activeSnapTarget = activeSnapTarget,
                    onSelectSnapTarget = onSelectSnapTarget,
                    onRegisterDropZone = onRegisterDropZone,
                    onStartDrag = onStartDrag,
                    onDragMove = onDragMove,
                    onEndDrag = onEndDrag,
                    onDelete = {
                        onUpdateBlocks(blocks.filterNot { it.id == block.id })
                    },
                    onUpdate = { updated ->
                        onUpdateBlocks(blocks.map { if (it.id == block.id) updated else it })
                    }
                )
                val afterZone = DropZoneKey(parentBlockId, branchName, index + 1)
                DropSlot(afterZone, isDragging, hoveredZone == afterZone, onRegisterDropZone)
            }
        }
    }
}

@Composable
private fun SystemVariableChipsRow(onInsertToken: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        PluginRuntimeEngine.AVAILABLE_VARIABLES.forEach { token ->
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = CrusherColors.Background,
                border = BorderStroke(1.dp, CrusherColors.Border),
                modifier = Modifier.clickable { onInsertToken(token) }
            ) {
                Text(
                    text = token,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = TriggerAccent,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun SnappedBlockCard(
    block: PluginBlock,
    presets: List<BassPreset>,
    depth: Int,
    isBeingDragged: Boolean,
    draggingBlockId: String?,
    hoveredZone: DropZoneKey?,
    activeSnapTarget: Pair<String, String>?,
    onSelectSnapTarget: (Pair<String, String>?) -> Unit,
    onRegisterDropZone: (DropZoneKey, Rect) -> Unit,
    onStartDrag: (String, String) -> Unit,
    onDragMove: (Offset) -> Unit,
    onEndDrag: () -> Unit,
    onDelete: () -> Unit,
    onUpdate: (PluginBlock) -> Unit
) {
    val accent = blockAccentColor(block.type)
    var handleWindowPos by remember { mutableStateOf(Offset.Zero) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = if (isBeingDragged) CrusherColors.SurfaceElevated else CrusherColors.Surface,
        border = BorderStroke(if (isBeingDragged) 1.6.dp else 1.dp, if (isBeingDragged) TriggerAccent else accent.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Drag Handle (true pointer drag-and-drop)
                    Icon(
                        imageVector = Icons.Rounded.DragIndicator,
                        contentDescription = "Drag block",
                        tint = CrusherColors.TextSecondary,
                        modifier = Modifier
                            .size(20.dp)
                            .onGloballyPositioned { coords ->
                                handleWindowPos = coords.boundsInWindow().center
                            }
                            .pointerInput(block.id) {
                                var pointerWindow = Offset.Zero
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        pointerWindow = handleWindowPos + startOffset
                                        onStartDrag(block.id, blockShortLabel(block.type))
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        pointerWindow += dragAmount
                                        onDragMove(pointerWindow)
                                    },
                                    onDragEnd = { onEndDrag() },
                                    onDragCancel = { onEndDrag() }
                                )
                            }
                    )
                    Text(
                        text = blockShortLabel(block.type),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        color = accent
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Remove block",
                    tint = Color(0xFFFF5252),
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { onDelete() }
                )
            }

            when (block.type) {
                PluginBlockType.APPLY_PRESET -> {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        presets.forEach { p ->
                            val sel = block.presetName.equals(p.name, ignoreCase = true)
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) accent else CrusherColors.SurfaceElevated,
                                modifier = Modifier.clickable { onUpdate(block.copy(presetName = p.name)) }
                            ) {
                                Text(
                                    p.name,
                                    fontSize = 10.sp,
                                    color = if (sel) Color(0xFF0A0B0D) else CrusherColors.TextPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                PluginBlockType.TOGGLE_BASS -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("TOGGLE", "ON", "OFF").forEach { act ->
                            val sel = block.bassAction == act
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) accent else CrusherColors.SurfaceElevated,
                                modifier = Modifier.clickable { onUpdate(block.copy(bassAction = act)) }
                            ) {
                                Text(
                                    act,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (sel) Color(0xFF0A0B0D) else CrusherColors.TextPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                PluginBlockType.ADJUST_PARAMETER -> {
                    val targets = listOf("THRESHOLD_DB", "ATTACK_MS", "RELEASE_MS", "BAND_0", "BAND_2", "BAND_4", "BAND_6", "BAND_8")
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        targets.forEach { t ->
                            val sel = block.paramTarget == t
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) accent else CrusherColors.SurfaceElevated,
                                modifier = Modifier.clickable { onUpdate(block.copy(paramTarget = t)) }
                            ) {
                                Text(
                                    t,
                                    fontSize = 10.sp,
                                    color = if (sel) Color(0xFF0A0B0D) else CrusherColors.TextPrimary,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Delta: ${if (block.delta >= 0) "+" else ""}${block.delta.toInt()}", fontSize = 11.sp, color = CrusherColors.TextPrimary)
                        OutlinedButton(onClick = { onUpdate(block.copy(delta = block.delta - 5f)) }) { Text("-5", fontSize = 10.sp) }
                        OutlinedButton(onClick = { onUpdate(block.copy(delta = block.delta - 1f)) }) { Text("-1", fontSize = 10.sp) }
                        OutlinedButton(onClick = { onUpdate(block.copy(delta = block.delta + 1f)) }) { Text("+1", fontSize = 10.sp) }
                        OutlinedButton(onClick = { onUpdate(block.copy(delta = block.delta + 5f)) }) { Text("+5", fontSize = 10.sp) }
                    }
                }

                PluginBlockType.WAIT_DELAY -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Wait ${block.delayMs} ms", fontSize = 11.sp, color = CrusherColors.TextPrimary)
                        OutlinedButton(onClick = { onUpdate(block.copy(delayMs = (block.delayMs - 250).coerceIn(50, 10_000))) }) { Text("-250", fontSize = 10.sp) }
                        OutlinedButton(onClick = { onUpdate(block.copy(delayMs = (block.delayMs + 250).coerceIn(50, 10_000))) }) { Text("+250", fontSize = 10.sp) }
                    }
                }

                PluginBlockType.CYCLE_PRESETS -> {
                    var rawText by remember(block.id) { mutableStateOf(block.presetNames.joinToString(", ")) }
                    OutlinedTextField(
                        value = rawText,
                        onValueChange = { raw ->
                            rawText = raw
                            onUpdate(block.copy(presetNames = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
                        },
                        singleLine = true,
                        label = { Text("Presets (comma-separated)", fontSize = 10.sp) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                PluginBlockType.MEDIA_CONTROL -> {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("PLAY_PAUSE", "NEXT", "PREVIOUS", "VOLUME_UP", "VOLUME_DOWN").forEach { act ->
                            val sel = block.mediaAction == act
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) accent else CrusherColors.SurfaceElevated,
                                modifier = Modifier.clickable { onUpdate(block.copy(mediaAction = act)) }
                            ) {
                                Text(
                                    act,
                                    fontSize = 10.sp,
                                    color = if (sel) Color(0xFF0A0B0D) else CrusherColors.TextPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                PluginBlockType.LAUNCH_TARGET -> {
                    OutlinedTextField(
                        value = block.targetUri,
                        onValueChange = { onUpdate(block.copy(targetUri = it)) },
                        singleLine = true,
                        label = { Text("URL or Package (e.g. com.spotify.music)", fontSize = 10.sp) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                PluginBlockType.SHOW_NOTIFICATION -> {
                    OutlinedTextField(
                        value = block.title,
                        onValueChange = { onUpdate(block.copy(title = it)) },
                        singleLine = true,
                        label = { Text("Title", fontSize = 10.sp) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = block.message,
                        onValueChange = { onUpdate(block.copy(message = it)) },
                        singleLine = true,
                        label = { Text("Message (supports {time}, {device_battery}, ...)", fontSize = 10.sp) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SystemVariableChipsRow { tok ->
                        onUpdate(block.copy(message = if (block.message.isBlank()) tok else "${block.message} $tok"))
                    }
                }

                PluginBlockType.AUDIO_FEEDBACK -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("CHIME", "TTS").forEach { kind ->
                            val sel = block.feedbackKind == kind
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) accent else CrusherColors.SurfaceElevated,
                                modifier = Modifier.clickable { onUpdate(block.copy(feedbackKind = kind)) }
                            ) {
                                Text(
                                    kind,
                                    fontSize = 10.sp,
                                    color = if (sel) Color(0xFF0A0B0D) else CrusherColors.TextPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    if (block.feedbackKind == "TTS") {
                        OutlinedTextField(
                            value = block.message,
                            onValueChange = { onUpdate(block.copy(message = it)) },
                            singleLine = true,
                            label = { Text("TTS Text (supports {time}, {device_battery}, ...)", fontSize = 10.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        SystemVariableChipsRow { tok ->
                            onUpdate(block.copy(message = if (block.message.isBlank()) tok else "${block.message} $tok"))
                        }
                    }
                }

                PluginBlockType.IF_ELSE -> {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        PluginConditionKind.entries.forEach { ck ->
                            val sel = block.conditionKind == ck
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) TriggerAccent else CrusherColors.SurfaceElevated,
                                modifier = Modifier.clickable { onUpdate(block.copy(conditionKind = ck)) }
                            ) {
                                Text(
                                    conditionShortLabel(ck),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (sel) Color(0xFF0A0B0D) else CrusherColors.TextPrimary,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    when (block.conditionKind) {
                        PluginConditionKind.ACTIVE_PRESET_IS,
                        PluginConditionKind.MEDIA_CATEGORY_IS,
                        PluginConditionKind.FOREGROUND_APP_IS -> {
                            val lbl = when (block.conditionKind) {
                                PluginConditionKind.MEDIA_CATEGORY_IS -> "Category (MUSIC / VIDEO / VOICE)"
                                PluginConditionKind.FOREGROUND_APP_IS -> "App Name (e.g. Spotify, YouTube)"
                                else -> "Preset Name"
                            }
                            OutlinedTextField(
                                value = block.conditionValue,
                                onValueChange = { onUpdate(block.copy(conditionValue = it)) },
                                singleLine = true,
                                label = { Text(lbl, fontSize = 10.sp) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        PluginConditionKind.TIME_BETWEEN -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = block.conditionValue,
                                    onValueChange = { onUpdate(block.copy(conditionValue = it.take(5))) },
                                    singleLine = true,
                                    label = { Text("From (HH:mm)", fontSize = 10.sp) },
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = block.conditionValue2,
                                    onValueChange = { onUpdate(block.copy(conditionValue2 = it.take(5))) },
                                    singleLine = true,
                                    label = { Text("To (HH:mm)", fontSize = 10.sp) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        PluginConditionKind.BATTERY_BELOW,
                        PluginConditionKind.DEVICE_BATTERY_BELOW -> {
                            val prefix = if (block.conditionKind == PluginConditionKind.DEVICE_BATTERY_BELOW) "Phone Battery" else "Headset Battery"
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("$prefix < ${block.conditionInt}%", fontSize = 11.sp, color = CrusherColors.TextPrimary)
                                OutlinedButton(onClick = { onUpdate(block.copy(conditionInt = (block.conditionInt - 5).coerceIn(5, 95))) }) { Text("-5%", fontSize = 10.sp) }
                                OutlinedButton(onClick = { onUpdate(block.copy(conditionInt = (block.conditionInt + 5).coerceIn(5, 95))) }) { Text("+5%", fontSize = 10.sp) }
                            }
                        }

                        PluginConditionKind.BASS_IS_ON,
                        PluginConditionKind.DEVICE_CHARGING -> Unit
                    }

                    // Arbitrary Nested IF (THEN) & ELSE Branches (drag any block in/out or snap from palette)
                    if (depth < PluginCodec.MAX_NESTING_DEPTH) {
                        listOf("THEN" to block.thenBlocks, "ELSE" to block.elseBlocks).forEach { (branch, childBlocks) ->
                            val isSelectedTarget = activeSnapTarget == (block.id to branch)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 8.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(CrusherColors.Background)
                                    .border(
                                        width = if (isSelectedTarget) 1.5.dp else 1.dp,
                                        color = if (isSelectedTarget) TriggerAccent else CrusherColors.Border,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .padding(7.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (branch == "THEN") "IF BODY (THEN)" else "ELSE BODY",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.6.sp,
                                        color = if (isSelectedTarget) TriggerAccent else CrusherColors.TextSecondary
                                    )
                                    Text(
                                        text = if (isSelectedTarget) "Target Active" else "Select for Palette",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isSelectedTarget) TriggerAccent else CrusherColors.AccentOrange,
                                        modifier = Modifier.clickable {
                                            onSelectSnapTarget(if (isSelectedTarget) null else (block.id to branch))
                                        }
                                    )
                                }
                                BlockStackEditor(
                                    blocks = childBlocks,
                                    parentBlockId = block.id,
                                    branchName = branch,
                                    presets = presets,
                                    depth = depth + 1,
                                    draggingBlockId = draggingBlockId,
                                    hoveredZone = hoveredZone,
                                    activeSnapTarget = activeSnapTarget,
                                    onSelectSnapTarget = onSelectSnapTarget,
                                    onRegisterDropZone = onRegisterDropZone,
                                    onStartDrag = onStartDrag,
                                    onDragMove = onDragMove,
                                    onEndDrag = onEndDrag,
                                    onUpdateBlocks = { updatedChildren ->
                                        if (branch == "THEN") {
                                            onUpdate(block.copy(thenBlocks = updatedChildren))
                                        } else {
                                            onUpdate(block.copy(elseBlocks = updatedChildren))
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlockPaletteGrid(onSnapBlock: (PluginBlockType) -> Unit) {
    val rows = PluginBlockType.entries.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                rowItems.forEach { type ->
                    val c = blockAccentColor(type)
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSnapBlock(type) },
                        shape = RoundedCornerShape(10.dp),
                        color = CrusherColors.Surface,
                        border = BorderStroke(1.dp, c.copy(alpha = 0.55f))
                    ) {
                        Text(
                            text = "+ ${blockShortLabel(type)}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
