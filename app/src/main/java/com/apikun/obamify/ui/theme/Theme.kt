package com.apikun.obamify.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// obamify dark-modern palette: deep navy surfaces + campaign blue accents
val NavyBackground = Color(0xFF0F121A)
val NavySurface = Color(0xFF171C26)
val NavySurfaceVariant = Color(0xFF1E2532)
val NavyOutline = Color(0xFF2C3648)
val CampaignBlue = Color(0xFF3B82F6)
val CampaignBlueDark = Color(0xFF2563EB)
val SkyBlue = Color(0xFF93C5FD)
val Amber = Color(0xFFF59E0B)
val TextPrimary = Color(0xFFE7EAF0)
val TextSecondary = Color(0xFF9AA4B5)

private val DarkColors = darkColorScheme(
    primary = CampaignBlue,
    onPrimary = Color.White,
    primaryContainer = CampaignBlueDark,
    onPrimaryContainer = Color.White,
    secondary = SkyBlue,
    onSecondary = NavyBackground,
    secondaryContainer = NavySurfaceVariant,
    onSecondaryContainer = TextPrimary,
    tertiary = Amber,
    onTertiary = NavyBackground,
    background = NavyBackground,
    onBackground = TextPrimary,
    surface = NavySurface,
    onSurface = TextPrimary,
    surfaceVariant = NavySurfaceVariant,
    onSurfaceVariant = TextSecondary,
    outline = NavyOutline,
    error = Color(0xFFF87171),
    onError = NavyBackground,
)

private val ObamifyTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
    ),
)

@Composable
fun ObamifyTheme(content: @Composable () -> Unit) {
    // The app ships a dark-modern look regardless of system setting
    MaterialTheme(
        colorScheme = DarkColors,
        typography = ObamifyTypography,
        content = content,
    )
}
