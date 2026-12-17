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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.crusher.basscontrol.data.PluginConditionKind
import com.crusher.basscontrol.data.PluginRule
import com.crusher.basscontrol.data.PluginTrigger
import com.crusher.basscontrol.data.PluginTriggerKind
import com.crusher.basscontrol.ui.theme.CrusherColors
import java.util.UUID

private val BlockTriggerColor = Color(0xFFF59E0B) // Scratch Event Hat Amber
private val BlockLogicColor = Color(0xFFA855F7)   // Scratch Control Purple
private val BlockBassColor = Color(0xFF06B6D4)    // Bass DSP Cyan
private val BlockSystemColor = Color(0xFF10B981)  // System / Feedback Emerald

private fun blockColor(type: PluginBlockType): Color = when (type) {
    PluginBlockType.IF_ELSE, PluginBlockType.WAIT_DELAY, PluginBlockType.CYCLE_PRESETS -> BlockLogicColor
    PluginBlockType.APPLY_PRESET, PluginBlockType.TOGGLE_BASS, PluginBlockType.ADJUST_PARAMETER -> BlockBassColor
    PluginBlockType.MEDIA_CONTROL, PluginBlockType.LAUNCH_TARGET,
    PluginBlockType.SHOW_NOTIFICATION, PluginBlockType.AUDIO_FEEDBACK -> BlockSystemColor
}

private fun blockShortLabel(type: PluginBlockType): String = when (type) {
    PluginBlockType.IF_ELSE -> "IF / ELSE"
    PluginBlockType.WAIT_DELAY -> "WAIT (ms)"
    PluginBlockType.CYCLE_PRESETS -> "CYCLE PRESETS"
    PluginBlockType.APPLY_PRESET -> "APPLY PRESET"
    PluginBlockType.TOGGLE_BASS -> "BASS ON/OFF"
    PluginBlockType.ADJUST_PARAMETER -> "ADJUST +/-"
    PluginBlockType.MEDIA_CONTROL -> "MEDIA / VOL"
    PluginBlockType.LAUNCH_TARGET -> "LAUNCH APP/URL"
    PluginBlockType.SHOW_NOTIFICATION -> "NOTIFICATION"
    PluginBlockType.AUDIO_FEEDBACK -> "CHIME / TTS"
}

private fun triggerShortLabel(kind: PluginTriggerKind): String = when (kind) {
    PluginTriggerKind.VOICE_PHRASE -> "Voice Phrase"
    PluginTriggerKind.BUTTON_SINGLE -> "Button 1×"
    PluginTriggerKind.BUTTON_DOUBLE -> "Button 2×"
    PluginTriggerKind.BUTTON_TRIPLE -> "Button 3×"
    PluginTriggerKind.BUTTON_LONG -> "Button Hold"
    PluginTriggerKind.WHEEL_UP -> "Wheel Up"
    PluginTriggerKind.WHEEL_DOWN -> "Wheel Down"
    PluginTriggerKind.ON_CONNECT -> "On Connect"
    PluginTriggerKind.BATTERY_BELOW -> "Battery < %"
}

/**
 * Full-screen Scratch-style snap-together Visual Block Plugin Builder for Android.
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
    var selectedRuleId by remember(plugins) { mutableStateOf(plugins.firstOrNull()?.id) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var importInput by remember { mutableStateOf("") }

    val selectedRule = plugins.firstOrNull { it.id == selectedRuleId }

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

    fun updateRule(updated: PluginRule) {
        onSavePlugins(plugins.map { if (it.id == updated.id) updated else it })
    }

    fun createNewRule() {
        val defaultPreset = presets.firstOrNull()?.name ?: "Club Punch"
        val newRule = PluginRule(
            id = "plugin_${UUID.randomUUID().toString().take(8)}",
            name = "My Automation ${plugins.size + 1}",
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
        onSavePlugins(plugins + newRule)
        selectedRuleId = newRule.id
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
                            text = "${plugins.size} Rules • Scratch Block AST v1",
                            fontSize = 11.sp,
                            color = CrusherColors.TextSecondary
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text(strings.btnBack, color = CrusherColors.AccentOrange)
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
                        Text(strings.pluginNewRule, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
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
                if (plugins.isEmpty()) {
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
                        plugins.forEach { rule ->
                            val isSel = rule.id == selectedRule?.id
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSel) CrusherColors.SurfaceElevated else CrusherColors.Surface,
                                border = BorderStroke(
                                    width = if (isSel) 1.5.dp else 1.dp,
                                    color = if (isSel) BlockTriggerColor else CrusherColors.Border
                                ),
                                modifier = Modifier.clickable { selectedRuleId = rule.id }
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
                                            .background(if (rule.enabled) BlockSystemColor else CrusherColors.TextMuted)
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
                    HorizontalDivider(color = CrusherColors.Border)

                    // Rule Title + Enable + Duplicate + Test + Delete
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
                            colors = SwitchDefaults.colors(checkedThumbColor = BlockSystemColor)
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
                            Text("▶ ${strings.pluginTestRun}", fontSize = 11.sp, color = BlockSystemColor)
                        }
                        OutlinedButton(
                            onClick = {
                                val dup = selectedRule.copy(
                                    id = "plugin_${UUID.randomUUID().toString().take(8)}",
                                    name = "${selectedRule.name.take(54)} (Copy)"
                                )
                                onSavePlugins(plugins + dup)
                                selectedRuleId = dup.id
                            },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(strings.pluginDuplicate, fontSize = 11.sp, color = CrusherColors.TextPrimary)
                        }
                        OutlinedButton(
                            onClick = {
                                val remaining = plugins.filterNot { it.id == selectedRule.id }
                                onSavePlugins(remaining)
                                selectedRuleId = remaining.firstOrNull()?.id
                            },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("✕", fontSize = 11.sp, color = Color(0xFFFF5252))
                        }
                    }

                    // 1. SCRATCH HAT BLOCK (TRIGGER)
                    TriggerHatBlockCard(
                        trigger = selectedRule.trigger,
                        label = strings.pluginTriggerLabel,
                        onChange = { updateRule(selectedRule.copy(trigger = it)) }
                    )

                    // 2. SNAPPED BLOCK STACK
                    BlockStackEditor(
                        blocks = selectedRule.blocks,
                        presets = presets,
                        depth = 0,
                        onUpdateBlocks = { updateRule(selectedRule.copy(blocks = it)) }
                    )

                    // 3. CLICK-TO-SNAP BLOCK PALETTE
                    Text(
                        text = strings.pluginAddBlock,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CrusherColors.TextSecondary
                    )
                    BlockPaletteGrid(
                        onSnapBlock = { blockType ->
                            val fresh = createDefaultBlock(blockType, presets)
                            updateRule(selectedRule.copy(blocks = selectedRule.blocks + fresh))
                        }
                    )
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
                            border = BorderStroke(1.dp, BlockSystemColor)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("✓ Valid Plugin: ${rule.name}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = BlockSystemColor)
                                Text(
                                    text = "Trigger: ${triggerShortLabel(rule.trigger.kind)} • ${rule.blocks.size} blocks",
                                    fontSize = 11.sp,
                                    color = CrusherColors.TextSecondary
                                )
                            }
                        }
                    }?.onFailure { err ->
                        Text(
                            text = "✗ ${err.message ?: "Invalid plugin format"}",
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
                            onSavePlugins(plugins + withFreshId)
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
        message = "Automation triggered",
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
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 8.dp, bottomEnd = 8.dp),
        color = BlockTriggerColor.copy(alpha = 0.16f),
        border = BorderStroke(1.5.dp, BlockTriggerColor)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "⚡ $label",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = BlockTriggerColor
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PluginTriggerKind.entries.forEach { kind ->
                    val active = trigger.kind == kind
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (active) BlockTriggerColor else CrusherColors.Surface,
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
                    Text("Battery < ${trigger.thresholdPercent}%", fontSize = 12.sp, color = CrusherColors.TextPrimary)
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
private fun BlockStackEditor(
    blocks: List<PluginBlock>,
    presets: List<BassPreset>,
    depth: Int,
    onUpdateBlocks: (List<PluginBlock>) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        blocks.forEachIndexed { index, block ->
            // Scratch Snap Notch Connector
            Box(
                modifier = Modifier
                    .padding(start = 18.dp)
                    .width(18.dp)
                    .height(5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(blockColor(block.type).copy(alpha = 0.7f))
            )
            SnappedBlockCard(
                block = block,
                presets = presets,
                depth = depth,
                canMoveUp = index > 0,
                canMoveDown = index < blocks.lastIndex,
                onMoveUp = {
                    val mutable = blocks.toMutableList()
                    val item = mutable.removeAt(index)
                    mutable.add(index - 1, item)
                    onUpdateBlocks(mutable)
                },
                onMoveDown = {
                    val mutable = blocks.toMutableList()
                    val item = mutable.removeAt(index)
                    mutable.add(index + 1, item)
                    onUpdateBlocks(mutable)
                },
                onDelete = {
                    onUpdateBlocks(blocks.filterIndexed { i, _ -> i != index })
                },
                onUpdate = { updated ->
                    onUpdateBlocks(blocks.mapIndexed { i, b -> if (i == index) updated else b })
                }
            )
        }
    }
}

@Composable
private fun SnappedBlockCard(
    block: PluginBlock,
    presets: List<BassPreset>,
    depth: Int,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    onUpdate: (PluginBlock) -> Unit
) {
    val accent = blockColor(block.type)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(1.2.dp, accent)
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = blockShortLabel(block.type),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (canMoveUp) {
                        Text("▲", fontSize = 12.sp, color = CrusherColors.TextPrimary, modifier = Modifier.clickable { onMoveUp() }.padding(4.dp))
                    }
                    if (canMoveDown) {
                        Text("▼", fontSize = 12.sp, color = CrusherColors.TextPrimary, modifier = Modifier.clickable { onMoveDown() }.padding(4.dp))
                    }
                    Text("✕", fontSize = 12.sp, color = Color(0xFFFF5252), modifier = Modifier.clickable { onDelete() }.padding(4.dp))
                }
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
                                color = if (sel) accent else CrusherColors.Surface,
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
                                color = if (sel) accent else CrusherColors.Surface,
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
                                color = if (sel) accent else CrusherColors.Surface,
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
                    OutlinedTextField(
                        value = block.presetNames.joinToString(", "),
                        onValueChange = { raw ->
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
                                color = if (sel) accent else CrusherColors.Surface,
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
                        label = { Text("Message", fontSize = 10.sp) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                PluginBlockType.AUDIO_FEEDBACK -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("CHIME", "TTS").forEach { kind ->
                            val sel = block.feedbackKind == kind
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) accent else CrusherColors.Surface,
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
                            label = { Text("TTS Spoken Text", fontSize = 10.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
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
                                color = if (sel) accent else CrusherColors.Surface,
                                modifier = Modifier.clickable { onUpdate(block.copy(conditionKind = ck)) }
                            ) {
                                Text(
                                    ck.name,
                                    fontSize = 9.5.sp,
                                    color = if (sel) Color(0xFF0A0B0D) else CrusherColors.TextPrimary,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    when (block.conditionKind) {
                        PluginConditionKind.ACTIVE_PRESET_IS, PluginConditionKind.MEDIA_CATEGORY_IS -> {
                            OutlinedTextField(
                                value = block.conditionValue,
                                onValueChange = { onUpdate(block.copy(conditionValue = it)) },
                                singleLine = true,
                                label = {
                                    Text(
                                        if (block.conditionKind == PluginConditionKind.MEDIA_CATEGORY_IS)
                                            "Category (MUSIC / VIDEO / VOICE)"
                                        else "Preset Name",
                                        fontSize = 10.sp
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        PluginConditionKind.BATTERY_BELOW -> {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Battery < ${block.conditionInt}%", fontSize = 11.sp, color = CrusherColors.TextPrimary)
                                OutlinedButton(onClick = { onUpdate(block.copy(conditionInt = (block.conditionInt - 5).coerceIn(5, 95))) }) { Text("-5%", fontSize = 10.sp) }
                                OutlinedButton(onClick = { onUpdate(block.copy(conditionInt = (block.conditionInt + 5).coerceIn(5, 95))) }) { Text("+5%", fontSize = 10.sp) }
                            }
                        }
                        PluginConditionKind.BASS_IS_ON -> Unit
                    }

                    if (depth < 2) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp)
                                .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                .padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("THEN", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = accent)
                                Text(
                                    "+ Add Action",
                                    fontSize = 10.sp,
                                    color = BlockBassColor,
                                    modifier = Modifier.clickable {
                                        onUpdate(block.copy(thenBlocks = block.thenBlocks + createDefaultBlock(PluginBlockType.TOGGLE_BASS, presets)))
                                    }
                                )
                            }
                            BlockStackEditor(
                                blocks = block.thenBlocks,
                                presets = presets,
                                depth = depth + 1,
                                onUpdateBlocks = { onUpdate(block.copy(thenBlocks = it)) }
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp)
                                .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                .padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("ELSE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = accent)
                                Text(
                                    "+ Add Action",
                                    fontSize = 10.sp,
                                    color = BlockBassColor,
                                    modifier = Modifier.clickable {
                                        onUpdate(block.copy(elseBlocks = block.elseBlocks + createDefaultBlock(PluginBlockType.AUDIO_FEEDBACK, presets)))
                                    }
                                )
                            }
                            BlockStackEditor(
                                blocks = block.elseBlocks,
                                presets = presets,
                                depth = depth + 1,
                                onUpdateBlocks = { onUpdate(block.copy(elseBlocks = it)) }
                            )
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
                    val c = blockColor(type)
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSnapBlock(type) },
                        shape = RoundedCornerShape(10.dp),
                        color = c.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, c.copy(alpha = 0.7f))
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
