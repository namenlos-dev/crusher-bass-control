package com.crusher.basscontrol.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.crusher.basscontrol.audio.SpectrumBin
import com.crusher.basscontrol.data.BassEngineConfig
import com.crusher.basscontrol.data.FrequencyControlPoint
import com.crusher.basscontrol.ui.theme.CrusherColors
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Interactive 20 Hz – 200 Hz real-time FFT spectrum visualizer overlaid with
 * a touch-draggable 10-band EQ boost curve AND a 10-point multipoint threshold curve.
 */
@Composable
fun SpectrumCurveEditorCard(
    spectrum: List<SpectrumBin>,
    controlPoints: List<FrequencyControlPoint>,
    thresholdPoints: List<FrequencyControlPoint>,
    thresholdDb: Float,
    thresholdModeLabel: String?,
    isAutoThreshold: Boolean,
    isFullAuto: Boolean,
    signatureLabel: String?,
    onUpdateControlPoint: (index: Int, boostPercent: Float) -> Unit,
    onUpdateThresholdPoint: (index: Int, thresholdDb: Float) -> Unit,
    title: String = "Live-Spektrum & Boost-Kurve",
    slidersShowLabel: String = "10-Band",
    slidersHideLabel: String = "Slider aus",
    boostTabLabel: String = "Boost-Kurve (%)",
    thresholdTabLabel: String = "Threshold-Kurve (dB)",
    modifier: Modifier = Modifier
) {
    var activePointIndex by remember { mutableIntStateOf(-1) }
    var editingThreshold by remember { mutableStateOf(false) }
    var showPrecisionSliders by remember { mutableStateOf(false) }

    val latestBoostPoints by rememberUpdatedState(controlPoints)
    val latestThresholdPoints by rememberUpdatedState(thresholdPoints)
    val latestEditingThreshold by rememberUpdatedState(editingThreshold)
    val latestBoostCallback by rememberUpdatedState(onUpdateControlPoint)
    val latestThresholdCallback by rememberUpdatedState(onUpdateThresholdPoint)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, CrusherColors.Border, RoundedCornerShape(18.dp))
            .padding(14.dp)
    ) {
        // Card header (no subtitle below title)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            TextButton(onClick = { showPrecisionSliders = !showPrecisionSliders }) {
                Text(
                    text = if (showPrecisionSliders) slidersHideLabel else slidersShowLabel,
                    fontSize = 12.sp,
                    color = CrusherColors.AccentBlue,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        // Toggle which curve to drag on the Canvas: Boost (%) vs Multipoint Threshold (dB)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = !editingThreshold,
                onClick = {
                    editingThreshold = false
                    activePointIndex = -1
                },
                label = { Text(boostTabLabel, fontSize = 12.sp, maxLines = 1, softWrap = false) },
                modifier = Modifier.weight(1f),
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = CrusherColors.SurfaceElevated,
                    labelColor = CrusherColors.TextSecondary,
                    selectedContainerColor = CrusherColors.AccentOrangeSoft,
                    selectedLabelColor = Color.White
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = !editingThreshold,
                    borderColor = CrusherColors.Border,
                    selectedBorderColor = CrusherColors.AccentOrange
                )
            )
            FilterChip(
                selected = editingThreshold,
                onClick = {
                    editingThreshold = true
                    activePointIndex = -1
                },
                label = { Text(thresholdTabLabel, fontSize = 12.sp, maxLines = 1, softWrap = false) },
                modifier = Modifier.weight(1f),
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = CrusherColors.SurfaceElevated,
                    labelColor = CrusherColors.TextSecondary,
                    selectedContainerColor = CrusherColors.AccentBlueSoft,
                    selectedLabelColor = Color.White
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = editingThreshold,
                    borderColor = CrusherColors.Border,
                    selectedBorderColor = CrusherColors.AccentBlue
                )
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Main Interactive Visualizer + 10-Band Boost Curve + 10-Point Threshold Curve Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(235.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF000000))
                .border(1.dp, CrusherColors.Border, RoundedCornerShape(14.dp))
        ) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val padH = 16.dp.toPx()
                            val padTop = 18.dp.toPx()
                            val padBottom = 22.dp.toPx()
                            val plotW = (size.width - padH * 2).coerceAtLeast(1f)
                            val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                            val pts = if (latestEditingThreshold) latestThresholdPoints else latestBoostPoints

                            val nearest = findNearestControlPoint(offset.x, pts, padH, plotW)
                            if (nearest >= 0) {
                                if (latestEditingThreshold) {
                                    latestThresholdCallback(nearest, yToDb(offset.y, padTop, plotH))
                                } else {
                                    latestBoostCallback(nearest, yToBoost(offset.y, padTop, plotH))
                                }
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                val padH = 16.dp.toPx()
                                val padTop = 18.dp.toPx()
                                val padBottom = 22.dp.toPx()
                                val plotW = (size.width - padH * 2).coerceAtLeast(1f)
                                val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                                val pts = if (latestEditingThreshold) latestThresholdPoints else latestBoostPoints

                                val idx = findNearestControlPoint(offset.x, pts, padH, plotW)
                                activePointIndex = idx
                                if (idx >= 0) {
                                    if (latestEditingThreshold) {
                                        latestThresholdCallback(idx, yToDb(offset.y, padTop, plotH))
                                    } else {
                                        latestBoostCallback(idx, yToBoost(offset.y, padTop, plotH))
                                    }
                                }
                            },
                            onDragEnd = { activePointIndex = -1 },
                            onDragCancel = { activePointIndex = -1 },
                            onDrag = { change, _ ->
                                val idx = activePointIndex
                                if (idx >= 0) {
                                    change.consume()
                                    val padTop = 18.dp.toPx()
                                    val padBottom = 22.dp.toPx()
                                    val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                                    if (latestEditingThreshold) {
                                        latestThresholdCallback(idx, yToDb(change.position.y, padTop, plotH))
                                    } else {
                                        latestBoostCallback(idx, yToBoost(change.position.y, padTop, plotH))
                                    }
                                }
                            }
                        )
                    }
            ) {
                val padH = 16.dp.toPx()
                val padTop = 18.dp.toPx()
                val padBottom = 22.dp.toPx()
                val plotW = (size.width - padH * 2).coerceAtLeast(1f)
                val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                val plotBottom = padTop + plotH

                // 1. Horizontal grid lines
                val gridColor = Color(0xFF161B24)
                for (step in 0..4) {
                    val y = padTop + plotH * (step / 4f)
                    drawLine(
                        color = gridColor,
                        start = Offset(padH, y),
                        end = Offset(padH + plotW, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                // 2. Vertical frequency grid lines
                for (pt in controlPoints) {
                    val x = freqToX(pt.frequencyHz, padH, plotW)
                    drawLine(
                        color = gridColor,
                        start = Offset(x, padTop),
                        end = Offset(x, plotBottom),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                // 3. Real-time FFT spectrum bars (Blue below threshold, Orange when triggering)
                if (spectrum.isNotEmpty()) {
                    val barCount = spectrum.size
                    for (i in spectrum.indices) {
                        val bin = spectrum[i]
                        val x = freqToX(bin.frequencyHz, padH, plotW)
                        val nextX = if (i < barCount - 1) {
                            freqToX(spectrum[i + 1].frequencyHz, padH, plotW)
                        } else {
                            padH + plotW
                        }
                        val barWidth = ((nextX - x) * 0.78f).coerceIn(2.dp.toPx(), 14.dp.toPx())
                        val barHeight = (bin.normalizedLevel * plotH).coerceAtLeast(1.dp.toPx())
                        val barTop = plotBottom - barHeight

                        val barBrush = if (bin.isTriggering) {
                            Brush.verticalGradient(
                                colors = listOf(
                                    CrusherColors.AccentOrange,
                                    CrusherColors.AccentOrange.copy(alpha = 0.25f)
                                ),
                                startY = barTop,
                                endY = plotBottom
                            )
                        } else {
                            Brush.verticalGradient(
                                colors = listOf(
                                    CrusherColors.AccentBlue.copy(alpha = 0.82f),
                                    CrusherColors.AccentBlue.copy(alpha = 0.14f)
                                ),
                                startY = barTop,
                                endY = plotBottom
                            )
                        }

                        drawRoundRect(
                            brush = barBrush,
                            topLeft = Offset(x - barWidth / 2f, barTop),
                            size = Size(barWidth, barHeight),
                            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                        )
                    }
                }

                // 4. 10-Band Boost Curve Path + Translucent Orange Fill
                if (controlPoints.isNotEmpty()) {
                    val curvePath = Path()
                    val fillPath = Path()

                    val startX = freqToX(BassEngineConfig.SPECTRUM_MIN_HZ, padH, plotW)
                    val firstY = boostToY(controlPoints.first().boostPercent, padTop, plotH)
                    curvePath.moveTo(startX, firstY)
                    fillPath.moveTo(startX, plotBottom)
                    fillPath.lineTo(startX, firstY)

                    controlPoints.forEach { pt ->
                        val px = freqToX(pt.frequencyHz, padH, plotW)
                        val py = boostToY(pt.boostPercent, padTop, plotH)
                        curvePath.lineTo(px, py)
                        fillPath.lineTo(px, py)
                    }

                    val endX = freqToX(BassEngineConfig.SPECTRUM_MAX_HZ, padH, plotW)
                    curvePath.lineTo(endX, plotBottom)
                    fillPath.lineTo(endX, plotBottom)
                    fillPath.close()

                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                CrusherColors.AccentOrange.copy(alpha = if (!editingThreshold) 0.28f else 0.12f),
                                CrusherColors.AccentOrange.copy(alpha = 0.02f)
                            ),
                            startY = padTop,
                            endY = plotBottom
                        )
                    )

                    drawPath(
                        path = curvePath,
                        color = if (!editingThreshold) CrusherColors.AccentOrange else CrusherColors.AccentOrange.copy(alpha = 0.55f),
                        style = Stroke(
                            width = if (!editingThreshold) 2.5.dp.toPx() else 1.6.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )

                    if (!editingThreshold) {
                        controlPoints.forEachIndexed { index, pt ->
                            val px = freqToX(pt.frequencyHz, padH, plotW)
                            val py = boostToY(pt.boostPercent, padTop, plotH)
                            val isActive = index == activePointIndex

                            drawCircle(
                                color = CrusherColors.AccentOrange.copy(alpha = if (isActive) 0.45f else 0.22f),
                                radius = if (isActive) 13.dp.toPx() else 8.dp.toPx(),
                                center = Offset(px, py)
                            )
                            drawCircle(
                                color = Color.White,
                                radius = if (isActive) 6.dp.toPx() else 4.2.dp.toPx(),
                                center = Offset(px, py)
                            )
                            drawCircle(
                                color = CrusherColors.AccentOrange,
                                radius = if (isActive) 3.5.dp.toPx() else 2.4.dp.toPx(),
                                center = Offset(px, py)
                            )
                        }
                    }
                }

                // 5. 10-Point Multipoint Threshold Curve (Dashed Amber or Electric Blue when editing)
                if (thresholdPoints.isNotEmpty()) {
                    val thrPath = Path()
                    val startX = freqToX(BassEngineConfig.SPECTRUM_MIN_HZ, padH, plotW)
                    val firstTy = dbToY(thresholdPoints.first().boostPercent, padTop, plotH)
                    thrPath.moveTo(startX, firstTy)

                    thresholdPoints.forEach { pt ->
                        val px = freqToX(pt.frequencyHz, padH, plotW)
                        val py = dbToY(pt.boostPercent, padTop, plotH)
                        thrPath.lineTo(px, py)
                    }

                    val endX = freqToX(BassEngineConfig.SPECTRUM_MAX_HZ, padH, plotW)
                    val lastTy = dbToY(thresholdPoints.last().boostPercent, padTop, plotH)
                    thrPath.lineTo(endX, lastTy)

                    val thrColor = if (editingThreshold) CrusherColors.AccentBlue else CrusherColors.ThresholdAmber
                    drawPath(
                        path = thrPath,
                        color = thrColor,
                        style = Stroke(
                            width = if (editingThreshold) 2.5.dp.toPx() else 1.8.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                        )
                    )

                    thresholdPoints.forEachIndexed { index, pt ->
                        val px = freqToX(pt.frequencyHz, padH, plotW)
                        val py = dbToY(pt.boostPercent, padTop, plotH)
                        val isActive = editingThreshold && index == activePointIndex

                        if (editingThreshold) {
                            drawCircle(
                                color = CrusherColors.AccentBlue.copy(alpha = if (isActive) 0.45f else 0.25f),
                                radius = if (isActive) 13.dp.toPx() else 8.dp.toPx(),
                                center = Offset(px, py)
                            )
                            drawCircle(
                                color = Color.White,
                                radius = if (isActive) 6.dp.toPx() else 4.2.dp.toPx(),
                                center = Offset(px, py)
                            )
                            drawCircle(
                                color = CrusherColors.AccentBlue,
                                radius = if (isActive) 3.5.dp.toPx() else 2.4.dp.toPx(),
                                center = Offset(px, py)
                            )
                        } else {
                            drawCircle(
                                color = CrusherColors.ThresholdAmber,
                                radius = 2.8.dp.toPx(),
                                center = Offset(px, py)
                            )
                        }
                    }
                }
            }

            // Active drag tooltip badge
            val activePts = if (editingThreshold) thresholdPoints else controlPoints
            if (activePointIndex in activePts.indices) {
                val pt = activePts[activePointIndex]
                val tipText = if (editingThreshold) {
                    "THR ${pt.frequencyHz.roundToInt()} Hz → ${pt.boostPercent.roundToInt()} dB"
                } else {
                    "${pt.frequencyHz.roundToInt()} Hz → ${pt.boostPercent.roundToInt()}%"
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (editingThreshold) CrusherColors.AccentBlue else CrusherColors.AccentOrange)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = tipText,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.Black
                    )
                }
            }

            // Top-left Threshold Mode & Full-Auto signature pill badges
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xCC000000))
                        .border(1.dp, CrusherColors.ThresholdAmber.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    val thrText = when {
                        isAutoThreshold && !thresholdModeLabel.isNullOrBlank() ->
                            "$thresholdModeLabel (${thresholdDb.roundToInt()} dB)"
                        isAutoThreshold -> "AUTO ${thresholdDb.roundToInt()} dB"
                        else -> "THR ${thresholdDb.roundToInt()} dB"
                    }
                    Text(
                        text = thrText,
                        style = MaterialTheme.typography.labelSmall,
                        color = CrusherColors.ThresholdAmber,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                if (isFullAuto && !signatureLabel.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xCC061626))
                            .border(1.dp, CrusherColors.AccentBlue.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = signatureLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = CrusherColors.AccentBlue,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Clean 2x5 grid showing either Boost (%) or Threshold (dB) per band
        val readoutPoints = if (editingThreshold) thresholdPoints else controlPoints
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            val rows = readoutPoints.chunked(5)
            rows.forEachIndexed { rowIndex, rowPoints ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    rowPoints.forEachIndexed { colIndex, pt ->
                        val globalIdx = rowIndex * 5 + colIndex
                        val isSelected = globalIdx == activePointIndex
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    when {
                                        isSelected && editingThreshold -> CrusherColors.AccentBlueSoft
                                        isSelected -> CrusherColors.AccentOrangeSoft
                                        else -> CrusherColors.SurfaceElevated
                                    }
                                )
                                .padding(horizontal = 2.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "${pt.frequencyHz.roundToInt()}Hz",
                                style = MaterialTheme.typography.labelSmall,
                                color = CrusherColors.TextSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = if (editingThreshold) {
                                    "${pt.boostPercent.roundToInt()}dB"
                                } else {
                                    "${pt.boostPercent.roundToInt()}%"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (editingThreshold) {
                                    CrusherColors.AccentBlue
                                } else if (pt.boostPercent > 0f) {
                                    CrusherColors.TextPrimary
                                } else {
                                    CrusherColors.TextMuted
                                },
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }

        // Optional precision sliders for all 10 bands (Boost or Threshold depending on toggle)
        if (showPrecisionSliders) {
            Spacer(modifier = Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                readoutPoints.forEachIndexed { idx, pt ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "${pt.frequencyHz.roundToInt()} Hz",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        if (editingThreshold) {
                            Slider(
                                value = pt.boostPercent,
                                onValueChange = { onUpdateThresholdPoint(idx, it) },
                                valueRange = BassEngineConfig.MIN_THRESHOLD_DB..BassEngineConfig.MAX_THRESHOLD_DB,
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = CrusherColors.AccentBlue,
                                    activeTrackColor = CrusherColors.AccentBlue,
                                    inactiveTrackColor = CrusherColors.Border
                                )
                            )
                            Text(
                                text = "${pt.boostPercent.roundToInt()} dB",
                                style = MaterialTheme.typography.labelMedium,
                                color = CrusherColors.AccentBlue
                            )
                        } else {
                            Slider(
                                value = pt.boostPercent,
                                onValueChange = { onUpdateControlPoint(idx, it) },
                                valueRange = 0f..100f,
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = CrusherColors.AccentOrange,
                                    activeTrackColor = CrusherColors.AccentOrange,
                                    inactiveTrackColor = CrusherColors.Border
                                )
                            )
                            Text(
                                text = "${pt.boostPercent.roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun freqToX(freqHz: Float, padH: Float, plotW: Float): Float {
    val minLog = ln(BassEngineConfig.SPECTRUM_MIN_HZ.toDouble())
    val maxLog = ln(BassEngineConfig.SPECTRUM_MAX_HZ.toDouble())
    val clamped = freqHz.coerceIn(BassEngineConfig.SPECTRUM_MIN_HZ, BassEngineConfig.SPECTRUM_MAX_HZ)
    val norm = ((ln(clamped.toDouble()) - minLog) / (maxLog - minLog)).toFloat()
    return padH + norm * plotW
}

private fun boostToY(boostPercent: Float, padTop: Float, plotH: Float): Float {
    val norm = (boostPercent / 100f).coerceIn(0f, 1f)
    return padTop + plotH * (1f - norm)
}

private fun yToBoost(y: Float, padTop: Float, plotH: Float): Float {
    val norm = 1f - ((y - padTop) / plotH).coerceIn(0f, 1f)
    return (norm * 100f).coerceIn(0f, 100f)
}

private fun dbToY(db: Float, padTop: Float, plotH: Float): Float {
    val norm = ((db - BassEngineConfig.MIN_DB) / (BassEngineConfig.MAX_DB - BassEngineConfig.MIN_DB))
        .coerceIn(0f, 1f)
    return padTop + plotH * (1f - norm)
}

private fun yToDb(y: Float, padTop: Float, plotH: Float): Float {
    val norm = 1f - ((y - padTop) / plotH).coerceIn(0f, 1f)
    val db = BassEngineConfig.MIN_DB + norm * (BassEngineConfig.MAX_DB - BassEngineConfig.MIN_DB)
    return db.coerceIn(BassEngineConfig.MIN_THRESHOLD_DB, BassEngineConfig.MAX_THRESHOLD_DB)
}

private fun findNearestControlPoint(
    touchX: Float,
    points: List<FrequencyControlPoint>,
    padH: Float,
    plotW: Float
): Int {
    if (points.isEmpty()) return -1
    var bestIndex = -1
    var bestDist = Float.MAX_VALUE
    points.forEachIndexed { index, pt ->
        val px = freqToX(pt.frequencyHz, padH, plotW)
        val dist = abs(touchX - px)
        if (dist < bestDist) {
            bestDist = dist
            bestIndex = index
        }
    }
    return bestIndex
}
