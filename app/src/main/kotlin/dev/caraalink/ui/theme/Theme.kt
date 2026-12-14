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
    // Shared with Nighthawk Drive and the car screen: one theme for everything (Drive → Ajustes → Apariencia).
    private val p get() = dev.csilvestre.drive.theme.NhThemes.current
    val Background get() = Color(p.bg)
    val Tile get() = Color(p.tile)
    val TileBorder get() = Color(p.border)
    val Track get() = Color(p.track)
    val Teal get() = Color(p.accent)
    val Cyan get() = Color(p.steel)
    val Amber get() = Color(p.warn)
    val Orange = Color(0xFFF97316)
    val Text get() = Color(p.text)
    val Muted get() = Color(p.muted)
    val GlowTeal get() = Color(p.glow)
    val GlowAmber = Color(0xFF2A1D0A)
    val GlowIdle get() = Color(p.track)
}

private fun scheme() = darkColorScheme(
    primary = Dash.Teal, onPrimary = Color(dev.csilvestre.drive.theme.NhThemes.current.onAccent),
    primaryContainer = Dash.GlowTeal, onPrimaryContainer = Dash.Text,
    secondary = Dash.Cyan, onSecondary = Color(0xFF121619),
    tertiary = Dash.Amber, onTertiary = Color(0xFF1A0F02),
    tertiaryContainer = Dash.GlowAmber, onTertiaryContainer = Color(0xFFFDE68A),
    error = Dash.Amber, onError = Color(0xFF1A0F02),
    background = Dash.Background, onBackground = Dash.Text,
    surface = Dash.Background, onSurface = Dash.Text,
    surfaceVariant = Dash.Track, onSurfaceVariant = Dash.Muted,
    surfaceContainerLowest = Dash.Background, surfaceContainerLow = Dash.Background,
    surfaceContainer = Dash.Tile, surfaceContainerHigh = Dash.Track, surfaceContainerHighest = Dash.TileBorder,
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
    dev.csilvestre.drive.theme.NhThemes.load(androidx.compose.ui.platform.LocalContext.current)
    MaterialTheme(colorScheme = scheme(), typography = Type, content = content)
}
