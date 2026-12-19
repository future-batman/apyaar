package com.apyaar.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB39DFF),
    secondary = Color(0xFF8AB8FF),
    background = Color(0xFF12101C),
    surface = Color(0xFF1C1930),
    surfaceVariant = Color(0xFF272244)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF7C4DFF),
    secondary = Color(0xFF3D8BFF),
    background = Color(0xFFFAF8FF),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFEDE7FF)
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
