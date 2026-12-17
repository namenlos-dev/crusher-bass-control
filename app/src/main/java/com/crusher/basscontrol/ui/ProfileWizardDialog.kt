package com.crusher.basscontrol.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.crusher.basscontrol.audio.SpectrumBin
import com.crusher.basscontrol.data.BassControlMode
import com.crusher.basscontrol.data.BassEngineConfig
import com.crusher.basscontrol.data.DEFAULT_CONTROL_FREQUENCIES_HZ
import com.crusher.basscontrol.data.FrequencyControlPoint
import com.crusher.basscontrol.data.ThresholdMode
import com.crusher.basscontrol.ui.components.SpectrumCurveEditorCard
import com.crusher.basscontrol.ui.theme.CrusherColors
import kotlin.math.roundToInt

enum class WizardStep1Choice { SUB, KICK, BLEND }
enum class WizardStep2Choice { WARM, CLARITY }

/**
 * Pure computation mapping the 4-step Personal Bass Profile Wizard choices into a BassEngineConfig.
 */
fun buildWizardBassConfig(
    baseConfig: BassEngineConfig,
    step1: WizardStep1Choice,
    step2: WizardStep2Choice,
    dropIntensityPercent: Int
): BassEngineConfig {
    val subCurve = floatArrayOf(100f, 98f, 94f, 86f, 46f, 26f, 14f, 6f, 0f, 0f)
    val kickCurve = floatArrayOf(54f, 70f, 82f, 92f, 100f, 94f, 78f, 36f, 12f, 4f)

    val curve = FloatArray(10)
    val attackMs: Float
    val releaseMs: Float
    when (step1) {
        WizardStep1Choice.SUB -> {
            subCurve.copyInto(curve)
            attackMs = 34f
            releaseMs = 400f
        }
        WizardStep1Choice.KICK -> {
            kickCurve.copyInto(curve)
            attackMs = 24f
            releaseMs = 205f
        }
        WizardStep1Choice.BLEND -> {
            for (i in 0 until 10) curve[i] = (subCurve[i] + kickCurve[i]) * 0.5f
            attackMs = 28f
            releaseMs = 300f
        }
    }

    if (step2 == WizardStep2Choice.WARM) {
        curve[7] = (curve[7] + 18f).coerceAtMost(100f)
        curve[8] = (curve[8] + 22f).coerceAtMost(100f)
        curve[9] = (curve[9] + 16f).coerceAtMost(100f)
    } else {
        curve[7] *= 0.30f
        curve[8] *= 0.15f
        curve[9] = 0f
    }

    val frac = (dropIntensityPercent.coerceIn(0, 100) / 100f)
    val thresholdDb = -16f - frac * 26f
    val sensitivity = (0.85f - frac * 0.70f).coerceIn(0f, 1f)
    val gainScale = 0.60f + frac * 0.45f

    val controlPts = DEFAULT_CONTROL_FREQUENCIES_HZ.mapIndexed { idx, hz ->
        FrequencyControlPoint(hz, (curve[idx] * gainScale).coerceIn(0f, 100f))
    }
    val thresholdPts = DEFAULT_CONTROL_FREQUENCIES_HZ.map { hz ->
        FrequencyControlPoint(hz, thresholdDb)
    }

    return baseConfig.copy(
        controlPoints = controlPts,
        thresholdPoints = thresholdPts,
        controlMode = BassControlMode.AUTO_THRESHOLD,
        thresholdMode = if (step1 == WizardStep1Choice.KICK) ThresholdMode.KICK else ThresholdMode.BOOST,
        thresholdDb = thresholdDb,
        autoThresholdSensitivity = sensitivity,
        attackMs = attackMs,
        releaseMs = releaseMs
    )
}

@Composable
fun PersonalBassProfileWizardDialog(
    baseConfig: BassEngineConfig,
    liveSpectrum: List<SpectrumBin>,
    liveLevel: Int,
    strings: AppStrings,
    onPreviewConfig: (BassEngineConfig) -> Unit,
    onStartDemoLoop: (String) -> Unit,
    onStopDemoLoop: () -> Unit,
    onSaveAndApply: (name: String, config: BassEngineConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var step by remember { mutableIntStateOf(0) }
    var step1 by remember { mutableStateOf(WizardStep1Choice.SUB) }
    var step2 by remember { mutableStateOf(WizardStep2Choice.CLARITY) }
    var dropIntensity by remember { mutableIntStateOf(65) }
    var useLiveAudio by remember { mutableStateOf(false) }
    var activeLoop by remember { mutableStateOf("sub_drop") }
    var presetName by remember { mutableStateOf("Personal Profile") }
    var saved by remember { mutableStateOf(false) }

    val previewConfig = remember(step1, step2, dropIntensity) {
        buildWizardBassConfig(baseConfig, step1, step2, dropIntensity)
    }

    LaunchedEffect(previewConfig) {
        onPreviewConfig(previewConfig)
    }

    LaunchedEffect(useLiveAudio, activeLoop) {
        if (useLiveAudio) {
            onStopDemoLoop()
        } else {
            onStartDemoLoop(activeLoop)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onStopDemoLoop()
            if (!saved) {
                onPreviewConfig(baseConfig)
            }
        }
    }

    val animatedLevel by animateFloatAsState(
        targetValue = (liveLevel / 100f).coerceIn(0f, 1f),
        label = "wizardLiveLevel"
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(20.dp))
                .background(CrusherColors.Surface)
                .border(1.dp, CrusherColors.Border, RoundedCornerShape(20.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val stepTitles = listOf(
                strings.wizardStep1Title,
                strings.wizardStep2Title,
                strings.wizardStep3Title,
                strings.wizardStep4Title
            )
            val stepDescs = listOf(
                strings.wizardStep1Desc,
                strings.wizardStep2Desc,
                strings.wizardStep3Desc,
                strings.wizardStep4Desc
            )

            Text(
                text = stepTitles[step],
                style = MaterialTheme.typography.titleLarge,
                fontSize = 17.sp
            )
            Text(
                text = stepDescs[step],
                style = MaterialTheme.typography.bodyMedium,
                color = CrusherColors.TextSecondary
            )

            // Audio Source Toggle (Demo Loops vs Live External Audio)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CrusherColors.SurfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.wizardLiveAudioToggle,
                    fontSize = 12.sp,
                    color = CrusherColors.TextPrimary
                )
                Switch(
                    checked = useLiveAudio,
                    onCheckedChange = { useLiveAudio = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = CrusherColors.AccentBlue
                    )
                )
            }

            if (!useLiveAudio) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "sub_drop" to "Sub Drop",
                        "punchy_kick" to "Kick",
                        "warm_mid" to "Mid-Bass"
                    ).forEach { (kind, label) ->
                        FilterChip(
                            selected = activeLoop == kind,
                            onClick = { activeLoop = kind },
                            label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                            modifier = Modifier.weight(1f),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = CrusherColors.SurfaceElevated,
                                selectedContainerColor = CrusherColors.AccentBlueSoft,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }

            // Step Body
            when (step) {
                0 -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        WizardChoiceTile(
                            title = "A: Sub-Bass (20–45 Hz)",
                            subtitle = "Deep sub-bass boost • Release ~400 ms",
                            selected = step1 == WizardStep1Choice.SUB,
                            onClick = {
                                step1 = WizardStep1Choice.SUB
                                if (!useLiveAudio) activeLoop = "sub_drop"
                            }
                        )
                        WizardChoiceTile(
                            title = "B: Kick-Punch (55–85 Hz)",
                            subtitle = "Tight peaked kick • Fast attack 24 ms • Release 205 ms",
                            selected = step1 == WizardStep1Choice.KICK,
                            onClick = {
                                step1 = WizardStep1Choice.KICK
                                if (!useLiveAudio) activeLoop = "punchy_kick"
                            }
                        )
                        WizardChoiceTile(
                            title = "Blend 50/50",
                            subtitle = "Balanced sub-bass depth + kick impact",
                            selected = step1 == WizardStep1Choice.BLEND,
                            onClick = { step1 = WizardStep1Choice.BLEND }
                        )
                    }
                }

                1 -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        WizardChoiceTile(
                            title = "A: Mid-Bass Warmth (105–165 Hz)",
                            subtitle = "Fuller, warmer upper-bass body",
                            selected = step2 == WizardStep2Choice.WARM,
                            onClick = {
                                step2 = WizardStep2Choice.WARM
                                if (!useLiveAudio) activeLoop = "warm_mid"
                            }
                        )
                        WizardChoiceTile(
                            title = "B: Vocal Clarity",
                            subtitle = "Attenuates upper bass so vocals stay clean",
                            selected = step2 == WizardStep2Choice.CLARITY,
                            onClick = {
                                step2 = WizardStep2Choice.CLARITY
                                if (!useLiveAudio) activeLoop = "warm_mid"
                            }
                        )
                    }
                }

                2 -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(strings.wizardDropIntensity, fontSize = 13.sp, color = CrusherColors.TextPrimary)
                            Text(
                                text = "$dropIntensity%",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = CrusherColors.AccentOrange
                            )
                        }
                        Slider(
                            value = dropIntensity.toFloat(),
                            onValueChange = { dropIntensity = it.roundToInt() },
                            valueRange = 0f..100f,
                            colors = SliderDefaults.colors(
                                thumbColor = CrusherColors.AccentOrange,
                                activeTrackColor = CrusherColors.AccentOrange
                            )
                        )
                        Text(
                            text = "Threshold: ${previewConfig.thresholdDb.roundToInt()} dB  •  Attack: ${previewConfig.attackMs.roundToInt()} ms  •  Release: ${previewConfig.releaseMs.roundToInt()} ms",
                            fontSize = 11.sp,
                            color = CrusherColors.TextSecondary
                        )
                    }
                }

                3 -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SpectrumCurveEditorCard(
                            spectrum = liveSpectrum,
                            controlPoints = previewConfig.controlPoints,
                            thresholdPoints = previewConfig.thresholdPoints,
                            thresholdDb = previewConfig.thresholdDb,
                            thresholdModeLabel = null,
                            isAutoThreshold = false,
                            isFullAuto = false,
                            signatureLabel = null,
                            onUpdateControlPoint = { _, _ -> },
                            onUpdateThresholdPoint = { _, _ -> },
                            title = "10-Band Preview",
                            slidersShowLabel = strings.slidersShow,
                            slidersHideLabel = strings.slidersHide,
                            boostTabLabel = strings.boostCurveTab,
                            thresholdTabLabel = strings.thresholdCurveTab
                        )
                        Text(
                            text = "Threshold: ${previewConfig.thresholdDb.roundToInt()} dB  |  Attack: ${previewConfig.attackMs.roundToInt()} ms  |  Release: ${previewConfig.releaseMs.roundToInt()} ms",
                            fontSize = 11.5.sp,
                            color = CrusherColors.TextPrimary
                        )
                        OutlinedTextField(
                            value = presetName,
                            onValueChange = { presetName = it },
                            label = { Text(strings.presetNameLabel) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Live Haptic Trigger Indicator
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(strings.wizardLiveTrigger, fontSize = 11.sp, color = CrusherColors.TextMuted)
                    Text("$liveLevel / 100", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CrusherColors.AccentOrange)
                }
                LinearProgressIndicator(
                    progress = { animatedLevel },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = CrusherColors.AccentOrange,
                    trackColor = CrusherColors.SurfaceElevated
                )
            }

            // Footer Navigation
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { if (step > 0) step-- else onDismiss() },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(if (step > 0) strings.btnBack else strings.btnCancel, fontSize = 12.sp)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) {
                    Text(strings.btnCancel, fontSize = 12.sp, color = CrusherColors.TextSecondary)
                }
                Button(
                    onClick = {
                        if (step < 3) {
                            step++
                            if (step == 1 && !useLiveAudio) activeLoop = "warm_mid"
                        } else {
                            saved = true
                            onStopDemoLoop()
                            onSaveAndApply(presetName.trim().ifEmpty { "Personal Profile" }, previewConfig)
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CrusherColors.AccentOrange,
                        contentColor = Color(0xFF0A0B0D)
                    )
                ) {
                    Text(
                        text = if (step == 3) strings.btnSave else strings.btnNext,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun WizardChoiceTile(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) CrusherColors.AccentOrangeSoft else CrusherColors.SurfaceElevated)
            .border(
                1.dp,
                if (selected) CrusherColors.AccentOrange else CrusherColors.Border,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = CrusherColors.TextPrimary)
        Text(subtitle, fontSize = 11.sp, color = CrusherColors.TextSecondary)
    }
}
