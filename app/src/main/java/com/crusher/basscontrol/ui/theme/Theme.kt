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
    // Matte Obsidian & Brushed-Aluminum Companion Palette
    val Background = Color(0xFF0A0B0D)
    val Surface = Color(0xFF141518)
    val SurfaceElevated = Color(0xFF1C1E23)
    val Border = Color(0xFF252830)

    // Brushed Platinum / Silver primary accents
    val AccentOrange = Color(0xFFECEEF2)
    val AccentOrangeSoft = Color(0x2EECEEF2)
    val AccentBlue = Color(0xFFD1D5DB)
    val AccentBlueSoft = Color(0x28D1D5DB)

    // Warm champagne gold for threshold contrast & emerald for live status
    val ThresholdAmber = Color(0xFFD4A359)
    val ConnectedGreen = Color(0xFF34D399)
    val ConnectedGreenBg = Color(0xFF101D17)
    val ConnectedGreenBorder = Color(0xFF1F4030)
    val WarningOrange = Color(0xFFD4A359)

    val TextPrimary = Color(0xFFF3F4F6)
    val TextSecondary = Color(0xFF8B909C)
    val TextMuted = Color(0xFF606572)
}

private val CrusherDarkColorScheme = darkColorScheme(
    primary = CrusherColors.AccentOrange,
    onPrimary = Color(0xFF0A0B0D),
    primaryContainer = Color(0xFF23262E),
    onPrimaryContainer = Color(0xFFF3F4F6),
    secondary = CrusherColors.AccentBlue,
    onSecondary = Color(0xFF0A0B0D),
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
        fontWeight = FontWeight.SemiBold,
        fontSize = 21.sp,
        letterSpacing = (-0.3).sp,
        color = CrusherColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        letterSpacing = 1.4.sp,
        color = CrusherColors.TextSecondary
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
