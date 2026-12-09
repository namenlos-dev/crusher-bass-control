package com.crusher.basscontrol.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object CrusherColors {
    // Pure Black base with deep dark cards
    val Background = Color(0xFF000000)
    val Surface = Color(0xFF0C0F14)
    val SurfaceElevated = Color(0xFF151A23)
    val Border = Color(0xFF222936)

    // Primary Orange & Electric Blue accents
    val AccentOrange = Color(0xFFFF7A00)
    val AccentOrangeSoft = Color(0x33FF7A00)
    val AccentBlue = Color(0xFF2997FF)
    val AccentBlueSoft = Color(0x332997FF)

    val ThresholdAmber = Color(0xFFFF9E2C)
    val ConnectedGreen = Color(0xFF22C55E)
    val WarningOrange = Color(0xFFFF8C1A)

    val TextPrimary = Color(0xFFF5F7FA)
    val TextSecondary = Color(0xFF98A4B5)
    val TextMuted = Color(0xFF606C7F)
}

private val CrusherDarkColorScheme = darkColorScheme(
    primary = CrusherColors.AccentOrange,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF3D1D00),
    onPrimaryContainer = Color(0xFFFFE0C2),
    secondary = CrusherColors.AccentBlue,
    onSecondary = Color.Black,
    tertiary = CrusherColors.ThresholdAmber,
    background = CrusherColors.Background,
    onBackground = CrusherColors.TextPrimary,
    surface = CrusherColors.Surface,
    onSurface = CrusherColors.TextPrimary,
    surfaceVariant = CrusherColors.SurfaceElevated,
    onSurfaceVariant = CrusherColors.TextSecondary,
    outline = CrusherColors.Border,
    error = Color(0xFFFF5252),
    onError = Color.White
)

private val CrusherTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        letterSpacing = (-0.3).sp,
        color = CrusherColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        color = CrusherColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        color = CrusherColors.TextSecondary
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        color = CrusherColors.TextPrimary
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        color = CrusherColors.TextSecondary
    )
)

@Composable
fun CrusherBassTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CrusherDarkColorScheme,
        typography = CrusherTypography,
        content = content
    )
}
