package com.mrfeng.kivotoschat.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFA9C9FA),
    onPrimary = Color(0xFF163460),
    primaryContainer = Color(0xFF243C5B),
    onPrimaryContainer = Color(0xFFD7E7FF),
    secondary = Color(0xFFB6C4D8),
    onSecondary = Color(0xFF233247),
    secondaryContainer = Color(0xFF303B4B),
    onSecondaryContainer = Color(0xFFDEE7F3),
    tertiary = Color(0xFFA8C9C7),
    onTertiary = Color(0xFF173735),
    tertiaryContainer = Color(0xFF2C4D4B),
    onTertiaryContainer = Color(0xFFC4E8E4),
    background = Color(0xFF101216),
    onBackground = Color(0xFFE8EAEE),
    surface = Color(0xFF191C21),
    onSurface = Color(0xFFE8EAEE),
    surfaceDim = Color(0xFF101216),
    surfaceBright = Color(0xFF353940),
    surfaceContainerLowest = Color(0xFF0C0E11),
    surfaceContainerLow = Color(0xFF171A1F),
    surfaceContainer = Color(0xFF20242A),
    surfaceContainerHigh = Color(0xFF292D34),
    surfaceContainerHighest = Color(0xFF333840),
    surfaceVariant = Color(0xFF292D34),
    onSurfaceVariant = Color(0xFFAFB6C1),
    outline = Color(0xFF818995),
    outlineVariant = Color(0xFF363D47),
    inverseSurface = Color(0xFFE8EAEE),
    inverseOnSurface = Color(0xFF292D34),
    inversePrimary = Color(0xFF285EA8),
    surfaceTint = Color(0xFFA9C9FA)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF285EA8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6EFFC),
    onPrimaryContainer = Color(0xFF204C87),
    secondary = Color(0xFF53647A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9EEF5),
    onSecondaryContainer = Color(0xFF304258),
    tertiary = Color(0xFF466D69),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE1F1ED),
    onTertiaryContainer = Color(0xFF244C47),
    background = Color(0xFFF4F5F7),
    onBackground = Color(0xFF20242B),
    surface = Color.White,
    onSurface = Color(0xFF20242B),
    surfaceDim = Color(0xFFE1E4E9),
    surfaceBright = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFAFBFC),
    surfaceContainer = Color(0xFFF0F2F5),
    surfaceContainerHigh = Color(0xFFE9ECF0),
    surfaceContainerHighest = Color(0xFFE2E6EC),
    surfaceVariant = Color(0xFFEEF0F4),
    onSurfaceVariant = Color(0xFF606976),
    outline = Color(0xFF7D8795),
    outlineVariant = Color(0xFFDDE2E9),
    inverseSurface = Color(0xFF292D34),
    inverseOnSurface = Color(0xFFF2F3F5),
    inversePrimary = Color(0xFFA9C9FA),
    surfaceTint = Color(0xFF285EA8)
)

// Message fills stay saturated; dark-theme controls use a lighter, readable accent.
internal val ColorScheme.outgoingMessageContainer: Color
    get() = if (background.luminance() < .5f) Color(0xFF4476B9) else primary
internal val ColorScheme.onOutgoingMessageContainer: Color
    get() = if (background.luminance() < .5f) Color.White else onPrimary

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun KivotosChatTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        shapes = AppShapes,
        content = content
    )
}
