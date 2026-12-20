package com.apyaar.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// APYAAR colours: violet and blue for watching, pink for nudges, amber and teal for games.
val ApyaarViolet = Color(0xFF7C5CFF)
val ApyaarBlue = Color(0xFF3D8BFF)
val ApyaarPink = Color(0xFFFF5C9D)
val ApyaarAmber = Color(0xFFFFB020)
val ApyaarTeal = Color(0xFF19C3A6)

val HeroGradient = Brush.linearGradient(listOf(Color(0xFF6A47F5), Color(0xFF2D6FE0)))
val AvatarGradient = Brush.linearGradient(listOf(ApyaarViolet, ApyaarPink))

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB7A4FF),
    onPrimary = Color(0xFF1E0F5C),
    primaryContainer = Color(0xFF3B2A7A),
    onPrimaryContainer = Color(0xFFE6DEFF),
    secondary = Color(0xFF8CBBFF),
    onSecondary = Color(0xFF00305F),
    secondaryContainer = Color(0xFF1C3D68),
    onSecondaryContainer = Color(0xFFD6E6FF),
    tertiary = Color(0xFFFF8FBF),
    onTertiary = Color(0xFF5B0030),
    tertiaryContainer = Color(0xFF6E1A48),
    onTertiaryContainer = Color(0xFFFFD9E8),
    background = Color(0xFF0F0C1D),
    onBackground = Color(0xFFEAE6FA),
    surface = Color(0xFF171330),
    onSurface = Color(0xFFEAE6FA),
    surfaceVariant = Color(0xFF241E45),
    onSurfaceVariant = Color(0xFFC9C3E6),
    outline = Color(0xFF8E88B3),
    surfaceDim = Color(0xFF0F0C1D),
    surfaceBright = Color(0xFF30295A),
    surfaceContainerLowest = Color(0xFF0B0917),
    surfaceContainerLow = Color(0xFF141029),
    surfaceContainer = Color(0xFF1A1536),
    surfaceContainerHigh = Color(0xFF221C44),
    surfaceContainerHighest = Color(0xFF2B2452)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF6A47F5),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE6DEFF),
    onPrimaryContainer = Color(0xFF22005D),
    secondary = Color(0xFF2D6FE0),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD8E6FF),
    onSecondaryContainer = Color(0xFF00214A),
    tertiary = Color(0xFFD6336F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD9E6),
    onTertiaryContainer = Color(0xFF3E001D),
    background = Color(0xFFF8F6FF),
    onBackground = Color(0xFF1B1730),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B1730),
    surfaceVariant = Color(0xFFEDE8FF),
    onSurfaceVariant = Color(0xFF49446A),
    outline = Color(0xFF7A74A0),
    surfaceDim = Color(0xFFDDD6F2),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F2FF),
    surfaceContainer = Color(0xFFF0EBFF),
    surfaceContainerHigh = Color(0xFFE9E3FF),
    surfaceContainerHighest = Color(0xFFE2DBFF)
)

private val ApyaarShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp)
)

@Composable
fun ApyaarTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        shapes = ApyaarShapes,
        content = content
    )
}
