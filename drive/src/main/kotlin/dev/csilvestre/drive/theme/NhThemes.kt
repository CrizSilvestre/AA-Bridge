package dev.csilvestre.drive.theme

import android.content.Context
import androidx.compose.runtime.mutableStateOf

/**
 * One colour set for everything Nighthawk draws: the phone app, Nighthawk Link and the DRIVE
 * dashboard on the car screen. Every theme keeps the matte-black base and changes the accent and
 * the tint of the greys, so the whole interface stays homogeneous with the cabin light you pick on
 * the UNI-T (its ambient lighting can be set to many colours).
 *
 * Plain ARGB ints so canvas views on the car screen can use them without Compose.
 */
data class NhPalette(
    val id: String,
    val name: String,
    val hint: String,
    val accent: Int,
    val accentDeep: Int,
    val onAccent: Int,
    val glow: Int,
    val bg: Int,
    val tile: Int,
    val border: Int,
    val track: Int,
    val text: Int,
    val muted: Int,
    val steel: Int,
    /** Events, warnings. */
    val warn: Int,
    /** Worse than before, errors. */
    val bad: Int,
)

object NhThemes {
    private fun c(hex: Long) = hex.toInt()

    val NIGHTHAWK = NhPalette(
        "nighthawk", "Nighthawk", "Lima sobre negro mate, el original",
        c(0xFFC6F432), c(0xFF8DB31F), c(0xFF141A02), c(0xFF1B230A),
        c(0xFF0A0B0C), c(0xFF141619), c(0xFF26292D), c(0xFF1C1F23),
        c(0xFFECEEF0), c(0xFF8E969E), c(0xFFA9B8C4), c(0xFFFBBF24), c(0xFFF87171),
    )

    val all = listOf(
        NIGHTHAWK,
        NhPalette(
            "hielo", "Azul hielo", "El azul de las pantallas y la luz ambiente de la UNI-T",
            c(0xFF5CC8FF), c(0xFF2B8FCC), c(0xFF02131E), c(0xFF0A1C28),
            c(0xFF080B0F), c(0xFF11161C), c(0xFF222B35), c(0xFF19212A),
            c(0xFFEAF2F8), c(0xFF8694A3), c(0xFFB4C6D6), c(0xFFFBBF24), c(0xFFF87171),
        ),
        NhPalette(
            "sport", "Rojo sport", "Como los detalles rojos del interior deportivo",
            c(0xFFFF4D5A), c(0xFFC42A37), c(0xFF1F0306), c(0xFF2A0B0F),
            c(0xFF0B0A0A), c(0xFF171314), c(0xFF2E2526), c(0xFF211B1C),
            c(0xFFF2ECEC), c(0xFF9A8E8F), c(0xFFC4B4B6), c(0xFFFBBF24), c(0xFFFF9F43),
        ),
        NhPalette(
            "violeta", "Violeta", "Luz ambiente violeta, la más nocturna",
            c(0xFFB491FF), c(0xFF7C5BD6), c(0xFF140A26), c(0xFF1C1430),
            c(0xFF0A090E), c(0xFF15131B), c(0xFF2A2633), c(0xFF1E1B26),
            c(0xFFEEEBF4), c(0xFF968FA3), c(0xFFBEB6D0), c(0xFFFBBF24), c(0xFFF87171),
        ),
        NhPalette(
            "menta", "Menta", "Verde agua, fresco y fácil de leer de día",
            c(0xFF3EE6B8), c(0xFF1FA987), c(0xFF02180F), c(0xFF0A2219),
            c(0xFF080C0B), c(0xFF111816), c(0xFF22302B), c(0xFF192320),
            c(0xFFE8F3EF), c(0xFF8A9C96), c(0xFFADC6BE), c(0xFFFBBF24), c(0xFFF87171),
        ),
        NhPalette(
            "ambar", "Ámbar", "Cálido, como la luz ambiente naranja",
            c(0xFFFFB547), c(0xFFC98A26), c(0xFF1F1200), c(0xFF2A1E0A),
            c(0xFF0C0A08), c(0xFF18150F), c(0xFF302A21), c(0xFF221E17),
            c(0xFFF4EFE8), c(0xFFA0968A), c(0xFFCBBFAE), c(0xFFFF7A59), c(0xFFF87171),
        ),
        NhPalette(
            "plata", "Plata", "Monocromo elegante, como una UNI-T gris",
            c(0xFFE4E9EE), c(0xFF5E6A75), c(0xFF0E1113), c(0xFF1E2226),
            c(0xFF0A0B0C), c(0xFF141619), c(0xFF26292D), c(0xFF1C1F23),
            c(0xFFECEEF0), c(0xFF8E969E), c(0xFF9FB0BF), c(0xFFFBBF24), c(0xFFF87171),
        ),
    )

    private val state = mutableStateOf(NIGHTHAWK)
    private var loaded = false

    /** Read inside composition, so screens repaint the moment the theme changes. */
    val current: NhPalette get() = state.value

    private fun prefs(c: Context) = c.getSharedPreferences(c.packageName + "_preferences", Context.MODE_PRIVATE)

    /** Call from every entry point (phone app, Link, car screen); cheap after the first time. */
    fun load(c: Context): NhPalette {
        if (!loaded) {
            val id = prefs(c).getString("nh_theme", NIGHTHAWK.id)
            state.value = all.firstOrNull { it.id == id } ?: NIGHTHAWK
            loaded = true
        }
        return state.value
    }

    fun set(c: Context, p: NhPalette) {
        prefs(c).edit().putString("nh_theme", p.id).apply()
        state.value = p
        loaded = true
    }
}
