package com.medai.assistant.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Palette: deep sea teal with a marigold accent (marigold is the flower of Tamil festivals).
val DeepTeal = Color(0xFF0B3B46)
val Lagoon = Color(0xFF12797F)
val LagoonBright = Color(0xFF2FB5AE)
val MintMist = Color(0xFFE4F3F0)
val Marigold = Color(0xFFF2A93B)
val MarigoldSoft = Color(0xFFFFF1D6)
val Paper = Color(0xFFF4F9F8)
val Ink = Color(0xFF0E1B1F)
val Fog = Color(0xFF5B7076)

// Kept for backwards compatibility with older references.
val MedBlue = DeepTeal
val MedTeal = Lagoon
val MedLightBlue = MintMist
val MedSurfaceLight = Paper

private val LightColorScheme = lightColorScheme(
    primary = Lagoon,
    onPrimary = Color.White,
    primaryContainer = MintMist,
    onPrimaryContainer = DeepTeal,
    secondary = Marigold,
    onSecondary = Ink,
    secondaryContainer = MarigoldSoft,
    onSecondaryContainer = Color(0xFF5A3A00),
    tertiary = DeepTeal,
    background = Paper,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFE9F1F0),
    onSurfaceVariant = Fog,
    outline = Color(0xFFB7CAC8),
    outlineVariant = Color(0xFFD5E3E1),
    error = Color(0xFFC62F3E)
)

private val DarkColorScheme = darkColorScheme(
    primary = LagoonBright,
    onPrimary = Color(0xFF00201F),
    primaryContainer = Color(0xFF0F4A50),
    onPrimaryContainer = Color(0xFFCDEFEA),
    secondary = Color(0xFFFFC76A),
    onSecondary = Color(0xFF3A2500),
    secondaryContainer = Color(0xFF4D3708),
    onSecondaryContainer = Color(0xFFFFE2A8),
    tertiary = Color(0xFF8FD6D0),
    background = Color(0xFF081A1E),
    onBackground = Color(0xFFE6F1EF),
    surface = Color(0xFF0F2429),
    onSurface = Color(0xFFE6F1EF),
    surfaceVariant = Color(0xFF16323A),
    onSurfaceVariant = Color(0xFF9DB6B8),
    outline = Color(0xFF3C5B61),
    outlineVariant = Color(0xFF244249),
    error = Color(0xFFFF8A94)
)

// Different corner sizes for different jobs instead of one radius everywhere.
private val MedShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp)
)

private val Display = FontFamily.Serif

private val MedTypography = Typography(
    displaySmall = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.5).sp),
    headlineLarge = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp),
    titleLarge = TextStyle(fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = 0.2.sp)
)

@Composable
fun MedAiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = MedTypography,
        shapes = MedShapes,
        content = content
    )
}
