package com.pixeltune.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Midnight, from Apods: pure black and silver, always dark (OLED friendly).
 * Colours, corners, card edges and type match Apods' Midnight theme.
 */
object Midnight {
    val Background = Color(0xFF000000)
    val Surface = Color(0xFF0B0B0B)
    val Elevated = Color(0xFF141414)
    val High = Color(0xFF1C1C1C)
    val Highest = Color(0xFF262626)
    val Outline = Color(0xFF333333)
    val Silver = Color(0xFFF2F2F2)
    val Muted = Color(0xFF8F8F8F)

    /** Midnight cards are near-black on black, so a fine even edge keeps them apart. */
    val CardEdge = Color.White.copy(alpha = 0.09f)

    val ReadyGreen = Color(0xFF30D158)
    val WarningAmber = Color(0xFFFF9F0A)
    val ErrorRed = Color(0xFFFF453A)
}

val MidnightScheme = darkColorScheme(
    primary = Midnight.Silver,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF2A2A2A),
    onPrimaryContainer = Midnight.Silver,
    secondary = Color(0xFFB4B4B4),
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF242424),
    onSecondaryContainer = Color(0xFFE6E6E6),
    tertiary = Midnight.ReadyGreen,
    onTertiary = Color(0xFF00290C),
    tertiaryContainer = Color(0xFF0F351B),
    onTertiaryContainer = Color(0xFFC4FAD0),
    background = Midnight.Background,
    onBackground = Midnight.Silver,
    surface = Midnight.Surface,
    onSurface = Midnight.Silver,
    surfaceVariant = Midnight.Elevated,
    onSurfaceVariant = Midnight.Muted,
    surfaceContainerLowest = Midnight.Background,
    surfaceContainerLow = Midnight.Surface,
    surfaceContainer = Midnight.Elevated,
    surfaceContainerHigh = Midnight.High,
    surfaceContainerHighest = Midnight.Highest,
    outline = Midnight.Outline,
    outlineVariant = Midnight.High,
    error = Midnight.ErrorRed,
    onError = Color.White,
    errorContainer = Color(0xFF3A1416),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val MidnightShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

private fun style(weight: FontWeight, size: Int, line: Int, tracking: Double) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp
)

/** Apods' type scale: tight, editorial headings and compact labels. */
private val MidnightTypography = Typography(
    headlineMedium = style(FontWeight.Bold, 26, 32, -0.65),
    titleLarge = style(FontWeight.SemiBold, 19, 24, -0.28),
    titleMedium = style(FontWeight.SemiBold, 16, 22, 0.0),
    titleSmall = style(FontWeight.SemiBold, 14, 20, 0.0),
    bodyLarge = style(FontWeight.Normal, 15, 22, 0.0),
    bodyMedium = style(FontWeight.Normal, 14, 20, 0.0),
    bodySmall = style(FontWeight.Normal, 12, 16, 0.12),
    labelLarge = style(FontWeight.SemiBold, 13, 18, 0.15),
    labelMedium = style(FontWeight.Medium, 12, 16, 0.24),
    labelSmall = style(FontWeight.Medium, 11, 14, 0.33)
)

/** Uppercase tracked micro-header that separates sections. */
val SectionLabelStyle = style(FontWeight.SemiBold, 11, 14, 1.1)

@Composable
fun PixelTuneTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MidnightScheme,
        shapes = MidnightShapes,
        typography = MidnightTypography
    ) { ProvideMotion(content) }
}
