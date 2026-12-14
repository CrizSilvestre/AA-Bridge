package dev.csilvestre.drive.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.csilvestre.drive.theme.NhPalette
import dev.csilvestre.drive.theme.NhThemes

/**
 * Ajustes → Apariencia: one card per theme, each drawn in its own colours (a tiny Inicio screen:
 * score ring, a stat bar, the button), so you can compare before picking.
 */
@Composable
internal fun ThemePicker() {
    val ctx = LocalContext.current
    val current = NhThemes.current
    Column {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(NhThemes.all, key = { it.id }) { p -> ThemeCard(p, p.id == current.id) { NhThemes.set(ctx, p) } }
        }
        // Fixed height and a cross-fade, so switching themes never moves the page.
        androidx.compose.animation.Crossfade(current, Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp).fillMaxWidth().height(58.dp), label = "hint") { p ->
            Column {
                Text(p.name, color = NH.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(p.hint, color = NH.Muted, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2)
            }
        }
        Text(
            "Cambia también la pantalla del carro y Nighthawk Link.",
            color = NH.Muted.copy(alpha = 0.75f), fontSize = 12.sp, maxLines = 1,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
    }
}

@Composable
private fun ThemeCard(p: NhPalette, selected: Boolean, onClick: () -> Unit) {
    val accent = Color(p.accent)
    // Same border width always (no jump); only the colour eases in.
    val ring by animateColorAsState(if (selected) accent else Color(p.border), tween(300), label = "ring")
    val lift by androidx.compose.animation.core.animateFloatAsState(if (selected) 1f else 0.96f, tween(300), label = "lift")
    Column(
        Modifier.width(118.dp).graphicsLayer { scaleX = lift; scaleY = lift }.clip(RoundedCornerShape(18.dp))
            .background(Color(p.bg))
            .border(2.dp, ring, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(10.dp),
    ) {
        // Mini Inicio.
        Box(Modifier.fillMaxWidth().height(92.dp).background(Color(p.tile), RoundedCornerShape(12.dp))) {
            Canvas(Modifier.fillMaxSize().padding(10.dp)) {
                val d = size.height * 0.62f
                val tl = Offset((size.width - d) / 2, 0f)
                val sw = 5.dp.toPx()
                drawArc(Color(p.track), 135f, 270f, false, tl, Size(d, d), style = Stroke(sw, cap = StrokeCap.Round))
                drawArc(accent, 135f, 205f, false, tl, Size(d, d), style = Stroke(sw, cap = StrokeCap.Round))
                val y = size.height - 12.dp.toPx()
                drawRoundRect(accent, Offset(0f, y), Size(size.width, 12.dp.toPx()), CornerRadius(6.dp.toPx()))
                // Bars.
                val bw = 5.dp.toPx(); val base = y - 5.dp.toPx()
                listOf(0.35f, 0.6f, 0.45f).forEachIndexed { i, h ->
                    drawRoundRect(if (i == 1) accent else Color(p.steel).copy(alpha = 0.5f), Offset(i * (bw + 3.dp.toPx()), base - 18.dp.toPx() * h), Size(bw, 18.dp.toPx() * h), CornerRadius(2.dp.toPx()))
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                selected, Modifier.align(Alignment.TopEnd).padding(6.dp),
                enter = androidx.compose.animation.scaleIn(tween(220)) + androidx.compose.animation.fadeIn(tween(220)),
                exit = androidx.compose.animation.scaleOut(tween(180)) + androidx.compose.animation.fadeOut(tween(180)),
            ) {
                Box(Modifier.size(20.dp).background(accent, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Check, null, tint = Color(p.onAccent), modifier = Modifier.size(14.dp))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(accent, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(p.name, color = Color(p.text), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
