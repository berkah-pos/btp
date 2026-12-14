package id.berkahtigaputeri.basicpos.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = BerkahGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6EDE2),
    onPrimaryContainer = Color(0xFF0B3E30),
    secondary = BerkahAmber,
    onSecondary = Color(0xFF332000),
    secondaryContainer = Color(0xFFFFE9BE),
    onSecondaryContainer = Color(0xFF4A3208),
    tertiary = BerkahTeal,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD7ECEB),
    onTertiaryContainer = Color(0xFF123E40),
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = Color(0xFF87978D),
    outlineVariant = Color(0xFFD0DDD4),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B)
)

private val DarkColors = darkColorScheme(
    primary = BerkahGreenDark,
    onPrimary = Color(0xFF07382B),
    primaryContainer = Color(0xFF174F3E),
    onPrimaryContainer = Color(0xFFD6F2E6),
    secondary = Color(0xFFFFD18A),
    onSecondary = Color(0xFF422B06),
    secondaryContainer = Color(0xFF60451A),
    onSecondaryContainer = Color(0xFFFFE9BE),
    tertiary = Color(0xFF9AD2D1),
    onTertiary = Color(0xFF063739),
    tertiaryContainer = Color(0xFF1B5051),
    onTertiaryContainer = Color(0xFFD7ECEB),
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    outline = Color(0xFF81958A),
    outlineVariant = Color(0xFF40564C),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6)
)

@Composable
fun BerkahPosTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = BerkahTypography,
        shapes = BerkahShapes,
        content = content
    )
}
