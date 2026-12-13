package dev.caraalink.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight

/**
 * Nighthawk palette (CSilvestre edition): stealth matte black like the car, lime when things are
 * fine, amber when something needs you. Names kept from the upstream palette to keep the diff small.
 */
object Dash {
    val Background = Color(0xFF0A0B0C)
    val Tile = Color(0xFF141619)
    val TileBorder = Color(0xFF26292D)
    val Track = Color(0xFF1C1F23)
    val Teal = Color(0xFFC6F432)
    val Cyan = Color(0xFFA9B8C4)
    val Amber = Color(0xFFFBBF24)
    val Orange = Color(0xFFF97316)
    val Text = Color(0xFFECEEF0)
    val Muted = Color(0xFF8E969E)
    val GlowTeal = Color(0xFF1B230A)
    val GlowAmber = Color(0xFF2A1D0A)
    val GlowIdle = Color(0xFF15181B)
}

private val Scheme = darkColorScheme(
    primary = Dash.Teal, onPrimary = Color(0xFF141A02),
    primaryContainer = Dash.GlowTeal, onPrimaryContainer = Color(0xFFE4FF9E),
    secondary = Dash.Cyan, onSecondary = Color(0xFF121619),
    tertiary = Dash.Amber, onTertiary = Color(0xFF1A0F02),
    tertiaryContainer = Dash.GlowAmber, onTertiaryContainer = Color(0xFFFDE68A),
    error = Dash.Amber, onError = Color(0xFF1A0F02),
    background = Dash.Background, onBackground = Dash.Text,
    surface = Dash.Background, onSurface = Dash.Text,
    surfaceVariant = Dash.Track, onSurfaceVariant = Dash.Muted,
    surfaceContainerLowest = Color(0xFF0C0D0F), surfaceContainerLow = Color(0xFF101214),
    surfaceContainer = Dash.Tile, surfaceContainerHigh = Color(0xFF181B1E), surfaceContainerHighest = Color(0xFF1D2024),
    outline = Dash.TileBorder, outlineVariant = Dash.Track,
)

private val Base = Typography()
private val Type = Base.copy(
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.Bold),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.Bold),
)

@Composable
fun AaBridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Type, content = content)
}
