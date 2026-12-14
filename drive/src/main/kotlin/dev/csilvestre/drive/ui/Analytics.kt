package dev.csilvestre.drive.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.csilvestre.drive.analysis.*
import dev.csilvestre.drive.data.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/** What the Viajes dashboard is looking at; kept by DriveApp so Inicio can open it on a period. */
internal class StatsState {
    var span by mutableStateOf(Span.MONTH)
    var offset by mutableIntStateOf(0)
    var metric by mutableStateOf(Metric.KM)
    var selected by mutableStateOf<Int?>(null)

    fun show(span: Span) { this.span = span; offset = 0; selected = null }
}

private enum class SortBy(val label: String) { RECENT("Recientes"), SCORE("Puntaje"), DISTANCE("Distancia") }

private fun Trip.lite() = TripLite(id, startedAt, endedAt ?: startedAt, distanceM, idleMs, maxSpeedKmh, fuelScore)

internal fun fmtMinutes(min: Double): String {
    val m = min.toLong()
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

private fun fmtValue(metric: Metric, v: Double?): String = when {
    v == null -> "—"
    metric == Metric.KM -> String.format(Locale.US, if (v < 100) "%.1f km" else "%,.0f km", v)
    metric == Metric.TRIPS -> "${v.toInt()} viaje${if (v.toInt() == 1) "" else "s"}"
    metric == Metric.MINUTES -> fmtMinutes(v)
    else -> "${v.toInt()} pts"
}

/** A round axis top: 37 -> 40, 140 -> 150, 0.8 -> 1. */
private fun niceMax(v: Double): Double {
    if (v <= 0) return 1.0
    val mag = 10.0.pow(kotlin.math.floor(log10(v)))
    val n = v / mag
    val step = when { n <= 1 -> 1.0; n <= 2 -> 2.0; n <= 2.5 -> 2.5; n <= 5 -> 5.0; else -> 10.0 }
    return step * mag
}

@Composable
internal fun TripsDashboard(
    dao: DriveDao,
    state: StatsState,
    open: (Long) -> Unit,
    openMap: (List<Long>, String) -> Unit,
) {
    val periods = remember { Periods() }
    val allTrips by live<List<Trip>?>("trips", null) { dao.tripsFlow() }
    val vehicle by live<Vehicle?>("vehicle", null) { dao.vehicleFlow() }
    val vid = vehicle?.id ?: -1L
    val fills by live("fills:$vid", emptyList()) { dao.fillsFlow(vid) }
    var sort by remember { mutableStateOf(SortBy.RECENT) }
    val now = remember(state.span, state.offset) { System.currentTimeMillis() }

    val trips = allTrips ?: return
    if (trips.isEmpty()) {
        Column { Header("Viajes"); EmptyState(Icons.Rounded.Route, "Aún no hay viajes", "Inicia uno desde Inicio o conecta el carro con el registro automático. Aquí verás tus estadísticas por semana, mes y año.") }
        return
    }
    val lite = remember(trips) { trips.map { it.lite() } }
    val first = lite.minOf { it.startedAt }
    val range = remember(state.span, state.offset, first) { periods.range(state.span, state.offset, now, first) }
    val inRange = remember(lite, range) { lite.filter { it.startedAt in range } }
    val prev = remember(state.span, state.offset) { periods.previous(state.span, state.offset, now) }
    val prevTrips = remember(lite, prev) { prev?.let { r -> lite.filter { it.startedAt in r } } }
    val buckets = remember(inRange, range, state.span) { periods.buckets(state.span, range, inRange) }
    val sel = state.selected?.takeIf { it in buckets.indices }
    val shown = remember(inRange, sel, sort) {
        val base = sel?.let { b -> inRange.filter { it.startedAt in buckets[b].from until buckets[b].to } } ?: inRange
        when (sort) {
            SortBy.RECENT -> base.sortedByDescending { it.startedAt }
            SortBy.SCORE -> base.sortedWith(compareByDescending<TripLite> { it.fuelScore ?: -1 }.thenByDescending { it.km })
            SortBy.DISTANCE -> base.sortedByDescending { it.distanceM }
        }
    }
    val byId = remember(trips) { trips.associateBy { it.id } }
    val summary = remember(inRange) { periods.summary(inRange) }
    val prevSummary = remember(prevTrips) { prevTrips?.let { periods.summary(it) } }
    var eventCounts by remember { mutableStateOf<List<TypeCount>>(emptyList()) }
    LaunchedEffect(range, trips.size) { eventCounts = dao.eventCounts(range.from, range.to) }
    val economy = remember(fills) { FuelEconomy.average(fills.map { FuelFillIn(it.odometerKm, it.liters, it.fullTank, it.priceTotal) }) }
    val paid = remember(fills, range) { fills.filter { it.at in range }.sumOf { it.priceTotal ?: 0.0 } }
    val prevPaid = remember(fills, prev) { prev?.let { r -> fills.filter { it.at in r }.sumOf { f -> f.priceTotal ?: 0.0 } } }

    LazyVerticalGrid(
        GridCells.Adaptive(340.dp), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = FULL) { Header("Viajes", "${trips.size} registrados", inset = 10) }
        item(span = FULL) {
            PeriodPicker(state, range.label, canGoBack = range.from > first)
        }
        item(span = FULL) { KpiGrid(summary, prevSummary, economy, paid, prevPaid) }
        if (inRange.isEmpty()) {
            item(span = FULL) {
                EmptyState(Icons.Rounded.EventBusy, "Sin viajes en ${range.label.lowercase()}", "Cambia el periodo con las flechas o elige otro arriba.")
            }
        } else {
            item(span = FULL) { ChartCard(state, buckets, sel) }
            item { EventsCard(eventCounts, summary.km) }
            item { HoursCard(periods.byHour(inRange)) }
            item { WeekdayCard(periods.byWeekday(inRange)) }
            item { RecordsCard(summary, open) }
            item(span = FULL) {
                val ids = (sel?.let { b -> inRange.filter { it.startedAt in buckets[b].from until buckets[b].to } } ?: inRange).map { it.id }
                val label = sel?.let { buckets[it].title } ?: range.label
                MapButton(ids.size) { openMap(ids, label) }
            }
            item(span = FULL) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (sel != null) "${buckets[sel].title} · ${shown.size}" else "Viajes del periodo · ${shown.size}",
                            color = NH.Text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (sel != null) Text(
                            "Quitar filtro", color = NH.Lime, fontSize = 13.sp,
                            modifier = Modifier.clip(RoundedCornerShape(50)).clickable { state.selected = null }.padding(8.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SortBy.entries.forEach { s -> Pill(s.label, sort == s) { sort = s } }
                    }
                }
            }
            items(shown, key = { it.id }) { t -> byId[t.id]?.let { TripRow(it, Modifier.padding(horizontal = 10.dp)) { open(t.id) } } }
        }
    }
}

@Composable
internal fun Pill(label: String, selected: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) NH.Lime else NH.Tile, tween(220), label = "pill")
    val edge by animateColorAsState(if (selected) NH.Lime else NH.Border, tween(220), label = "pillEdge")
    val fg by animateColorAsState(if (selected) NH.Bg else NH.Text, tween(220), label = "pillText")
    Row(
        Modifier.clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, edge, RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = fg, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)) }
        Text(label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PeriodPicker(state: StatsState, label: String, canGoBack: Boolean) {
    Column(Modifier.padding(horizontal = 10.dp)) {
        // Segmented control.
        // Segmented control with a sliding highlight.
        BoxWithConstraints(
            Modifier.fillMaxWidth().background(NH.Tile, RoundedCornerShape(14.dp)).border(1.dp, NH.Border, RoundedCornerShape(14.dp)).padding(4.dp),
        ) {
            val w = maxWidth / Span.entries.size
            val x by animateDpAsState(w * state.span.ordinal, spring(dampingRatio = 0.82f, stiffness = 500f), label = "seg")
            Box(Modifier.offset(x = x).width(w).height(40.dp).background(NH.Lime, RoundedCornerShape(10.dp)))
            Row {
                Span.entries.forEach { s ->
                    val on = state.span == s
                    val fg by animateColorAsState(if (on) NH.Bg else NH.Muted, tween(220), label = "segText")
                    Box(
                        Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(10.dp)).clickable { state.show(s) },
                        contentAlignment = Alignment.Center,
                    ) { Text(s.label, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val arrows = state.span != Span.ALL
            IconButton(onClick = { state.offset++; state.selected = null }, enabled = arrows && canGoBack) {
                Icon(Icons.Rounded.ChevronLeft, "Anterior", tint = if (arrows && canGoBack) NH.Text else NH.Track)
            }
            Text(label, color = NH.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButton(onClick = { state.offset--; state.selected = null }, enabled = arrows && state.offset > 0) {
                Icon(Icons.Rounded.ChevronRight, "Siguiente", tint = if (arrows && state.offset > 0) NH.Text else NH.Track)
            }
        }
    }
}

/** A stat with its change against the previous period. [goodUp]: null = neutral colour. */
@Composable
private fun Kpi(label: String, value: String, unit: String?, delta: Double?, goodUp: Boolean?, modifier: Modifier, prefix: String? = null) {
    TileBox(modifier) {
        Text(label, color = NH.Muted, fontSize = 12.sp, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            // Never wrap: a wrapped "RD$ 31,416" showed only "RD$". Long numbers get a smaller size.
            if (prefix != null) Text("$prefix ", color = NH.Muted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 3.dp), maxLines = 1, softWrap = false)
            val size = when { value.length > 7 -> 15.sp; value.length > 5 -> 17.sp; else -> 19.sp }
            Text(value, color = NH.Text, fontSize = size, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
            if (unit != null) Text(" $unit", color = NH.Muted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 3.dp), maxLines = 1)
        }
        if (delta != null && kotlin.math.abs(delta) >= 0.005) {
            val up = delta > 0
            val color = when (goodUp) { null -> NH.Steel; up -> NH.Lime; else -> NH.Red }
            Text("${if (up) "▲" else "▼"} ${String.format(Locale.US, "%.0f", kotlin.math.abs(delta) * 100)} %", color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        } else Text(" ", fontSize = 11.sp)
    }
}

@Composable
private fun money(v: Double) = if (v < 100_000) miles(v) else String.format(Locale.US, "%.0fk", v / 1000)

@Composable
private fun KpiGrid(s: PeriodSummary, p: PeriodSummary?, economy: Economy?, paid: Double, prevPaid: Double?) {
    Column(Modifier.padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Kpi("Viajes", "${s.trips}", null, p?.let { Periods.delta(s.trips.toDouble(), it.trips.toDouble()) }, null, Modifier.weight(1f))
            Kpi("Distancia", String.format(Locale.US, if (s.km < 100) "%.1f" else "%,.0f", s.km), "km", p?.let { Periods.delta(s.km, it.km) }, null, Modifier.weight(1f))
            Kpi("Al volante", if (s.minutes >= 60) String.format(Locale.US, "%.1f", s.minutes / 60) else "${s.minutes.toInt()}", if (s.minutes >= 60) "h" else "min", p?.let { Periods.delta(s.minutes, it.minutes) }, null, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Kpi("Puntaje", s.score?.toInt()?.toString() ?: "—", null, p?.score?.let { ps -> s.score?.let { Periods.delta(it, ps) } }, true, Modifier.weight(1f))
            Kpi("Ralentí", if (s.idleMinutes >= 60) String.format(Locale.US, "%.1f", s.idleMinutes / 60) else "${s.idleMinutes.toInt()}", if (s.idleMinutes >= 60) "h" else "min", p?.let { Periods.delta(s.idleMinutes, it.idleMinutes) }, false, Modifier.weight(1f))
            // Spending: what the fill-ups of the period cost, or an estimate from your real km/L.
            val est = economy?.costPerKm?.let { it * s.km }
            Kpi(
                if (paid > 0) "Gasolina pagada" else "Gasto est.",
                when { paid > 0 -> money(paid); est != null -> money(est); else -> "—" },
                null, if (paid > 0 && prevPaid != null && prevPaid > 0) Periods.delta(paid, prevPaid) else null, false, Modifier.weight(1f),
                prefix = if (paid > 0 || est != null) "RD$" else null,
            )
        }
    }
}

@Composable
private fun ChartCard(state: StatsState, buckets: List<Bucket>, sel: Int?) {
    TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth().animateContentSize()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            Metric.entries.forEach { m ->
                val on = state.metric == m
                val bg by animateColorAsState(if (on) NH.Lime else NH.Track, tween(220), label = "metric")
                val fg by animateColorAsState(if (on) NH.Bg else NH.Muted, tween(220), label = "metricText")
                Text(
                    m.label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(bg)
                        .clickable { state.metric = m }.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        val b = sel?.let { buckets[it] }
        Column(Modifier.height(44.dp)) {
            if (b != null) {
                Text(b.title.replaceFirstChar { it.uppercase() }, color = NH.Muted, fontSize = 12.sp)
                Text(
                    "${fmtValue(state.metric, state.metric.of(b))}  ·  ${b.trips} viaje${if (b.trips == 1) "" else "s"}" +
                        (b.score?.let { "  ·  puntaje ${it.toInt()}" } ?: ""),
                    color = NH.Lime, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                )
            } else {
                val values = buckets.mapNotNull { state.metric.of(it) }.filter { it > 0 }
                val total = if (state.metric == Metric.SCORE) values.takeIf { it.isNotEmpty() }?.average() else values.sum()
                Text(if (state.metric == Metric.SCORE) "Promedio del periodo" else "Total del periodo", color = NH.Muted, fontSize = 12.sp)
                Text(fmtValue(state.metric, total), color = NH.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(8.dp))
        BarChart(buckets, state.metric, sel) { state.selected = if (state.selected == it) null else it }
        Text(
            if (sel == null) "Toca una barra para ver ese día y filtrar la lista." else "Toca de nuevo la barra para quitar el filtro.",
            color = NH.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun BarChart(buckets: List<Bucket>, metric: Metric, selected: Int?, onTap: (Int) -> Unit) {
    val values = buckets.map { metric.of(it) ?: 0.0 }
    val top = if (metric == Metric.SCORE) 100.0 else niceMax(values.maxOrNull() ?: 0.0)
    val nonZero = values.filter { it > 0 }
    val avg = if (nonZero.isEmpty()) null else nonZero.average()
    val density = LocalDensity.current
    val labelPaint = remember(density) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = NH.Muted.toArgb(); textSize = with(density) { 10.sp.toPx() }; textAlign = android.graphics.Paint.Align.CENTER
        }
    }
    val axisPaint = remember(density) {
        android.graphics.Paint(labelPaint).apply { textAlign = android.graphics.Paint.Align.LEFT }
    }
    // With 28-31 bars only some days get a label.
    val every = when { buckets.size > 20 -> 5; buckets.size > 12 -> 2; else -> 1 }
    Canvas(
        Modifier.fillMaxWidth().height(180.dp).pointerInput(buckets, metric) {
            detectTapGestures { o ->
                val axisW = 30.dp.toPx()
                val i = ((o.x - axisW) / ((size.width - axisW) / buckets.size)).toInt()
                if (i in buckets.indices) onTap(i)
            }
        },
    ) {
        val axisW = 30.dp.toPx()
        val labelH = 18.dp.toPx()
        val topPad = 14.dp.toPx() // room for the top axis value inside the chart
        val base = size.height - labelH
        val chartH = base - topPad
        val slot = (size.width - axisW) / buckets.size
        val barW = (slot * 0.62f).coerceAtMost(28.dp.toPx())
        // Grid + axis values.
        for (k in 0..2) {
            val y = base - chartH * k / 2f
            drawLine(NH.Track, Offset(axisW, y), Offset(size.width, y), 1f)
            val v = top * k / 2
            drawIntoCanvas { it.nativeCanvas.drawText(if (v >= 1000) "${(v / 1000).toInt()}k" else "${v.toInt()}", 0f, y - 3.dp.toPx(), axisPaint) }
        }
        values.forEachIndexed { i, v ->
            val cx = axisW + slot * i + slot / 2
            val h = (v / top).toFloat().coerceIn(0f, 1f) * chartH
            val color = when {
                v <= 0 -> NH.Track
                metric == Metric.SCORE -> scoreColor(v.toInt())
                else -> NH.Lime
            }.let { c -> if (selected != null && selected != i && v > 0) c.copy(alpha = 0.3f) else c }
            if (selected == i) drawRoundRect(NH.Lime.copy(alpha = 0.10f), Offset(axisW + slot * i, topPad), Size(slot, chartH), CornerRadius(6.dp.toPx()))
            val barH = if (v <= 0) 3.dp.toPx() else h.coerceAtLeast(4.dp.toPx())
            drawRoundRect(color, Offset(cx - barW / 2, base - barH), Size(barW, barH), CornerRadius(minOf(barW / 2, 6.dp.toPx())))
            if (i % every == 0 || i == selected || (every > 1 && i == buckets.lastIndex && (buckets.lastIndex % every) >= every / 2 + 1)) {
                labelPaint.color = (if (i == selected) NH.Lime else NH.Muted).toArgb()
                drawIntoCanvas { it.nativeCanvas.drawText(buckets[i].label, cx, size.height - 3.dp.toPx(), labelPaint) }
            }
        }
        avg?.let {
            val y = base - (it / top).toFloat().coerceIn(0f, 1f) * chartH
            drawLine(NH.Steel.copy(alpha = 0.7f), Offset(axisW, y), Offset(size.width, y), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        }
    }
    avg?.let {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Canvas(Modifier.width(18.dp).height(2.dp)) { drawLine(NH.Steel, Offset(0f, 0f), Offset(size.width, 0f), 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))) }
            Text("  promedio de los días con viaje: ${fmtValue(metric, it)}", color = NH.Muted, fontSize = 11.sp)
        }
    }
}

@Composable
internal fun CardTitle(title: String, icon: ImageVector, trailing: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = NH.Lime, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, color = NH.Text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, color = NH.Muted, fontSize = 12.sp)
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun EventsCard(counts: List<TypeCount>, km: Double) {
    val order = listOf("HARSH_BRAKE", "HARSH_ACCEL", "HARSH_CORNER", "OVERSPEED", "LONG_IDLE")
    val map = counts.associate { it.type to it.n }
    val total = map.values.sum()
    val maxN = (map.values.maxOrNull() ?: 0).coerceAtLeast(1)
    TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth()) {
        CardTitle("Eventos", Icons.Rounded.Warning, if (km > 0) String.format(Locale.US, "%.1f por 100 km", total * 100 / km) else null)
        if (total == 0) Text("Ningún evento en este periodo. Manejo de diez.", color = NH.Lime, fontSize = 14.sp)
        order.forEach { type ->
            val n = map[type] ?: 0
            if (n == 0 && total > 0) return@forEach
            if (total == 0) return@forEach
            Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTile(eventIcon(type), if (type == "LONG_IDLE") NH.Steel else NH.Amber, 34)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row {
                        Text(eventLabel(type), color = NH.Text, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("$n", color = NH.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.fillMaxWidth().height(5.dp).background(NH.Track, RoundedCornerShape(3.dp))) {
                        Box(Modifier.fillMaxWidth(n / maxN.toFloat()).fillMaxHeight().background(if (type == "LONG_IDLE") NH.Steel else NH.Amber, RoundedCornerShape(3.dp)))
                    }
                }
            }
        }
    }
}

@Composable
internal fun MiniBars(values: List<Double>, labels: List<String>, highlight: Int?, labelEvery: Int = 1) {
    val maxV = (values.maxOrNull() ?: 0.0).coerceAtLeast(1e-9)
    Row(Modifier.fillMaxWidth().height(90.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        values.forEachIndexed { i, v ->
            Box(
                Modifier.weight(1f).fillMaxHeight((v / maxV).toFloat().coerceAtLeast(0.03f))
                    .background(if (v <= 0) NH.Track else if (i == highlight) NH.Lime else NH.Lime.copy(alpha = 0.45f), RoundedCornerShape(3.dp)),
            )
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        labels.forEachIndexed { i, l ->
            Text(if (i % labelEvery == 0) l else "", color = if (i == highlight) NH.Lime else NH.Muted, fontSize = 10.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1)
        }
    }
}

@Composable
private fun HoursCard(hours: IntArray) {
    val peak = hours.indices.maxByOrNull { hours[it] }
    TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth()) {
        CardTitle("¿A qué hora manejas?", Icons.Rounded.Schedule, peak?.takeIf { hours[it] > 0 }?.let { "más a las ${it}:00" })
        MiniBars(hours.map { it.toDouble() }, (0..23).map { "$it" }, peak, labelEvery = 6)
    }
}

@Composable
private fun WeekdayCard(km: DoubleArray) {
    val peak = km.indices.maxByOrNull { km[it] }
    val names = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")
    TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth()) {
        CardTitle("Kilómetros por día", Icons.Rounded.CalendarViewWeek, peak?.takeIf { km[it] > 0 }?.let { "más los ${names[it]}" })
        MiniBars(km.toList(), listOf("L", "M", "X", "J", "V", "S", "D"), peak)
    }
}

@Composable
private fun RecordsCard(s: PeriodSummary, open: (Long) -> Unit) {
    val date = SimpleDateFormat("d MMM", Locale("es"))
    TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth()) {
        CardTitle("Récords del periodo", Icons.Rounded.EmojiEvents)
        @Composable fun row(icon: ImageVector, tint: Color, title: String, t: TripLite?, value: String) {
            if (t == null) return
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { open(t.id) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(icon, tint, 34)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = NH.Muted, fontSize = 12.sp)
                    Text(value, color = NH.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
                Text(date.format(Date(t.startedAt)), color = NH.Muted, fontSize = 12.sp)
                Icon(Icons.Rounded.ChevronRight, null, tint = NH.Muted, modifier = Modifier.size(18.dp))
            }
        }
        row(Icons.Rounded.Star, NH.Lime, "Mejor manejo", s.best, "${s.best?.fuelScore} pts · ${String.format(Locale.US, "%.1f", s.best?.km ?: 0.0)} km")
        row(Icons.Rounded.Route, NH.Steel, "Viaje más largo", s.longest, "${String.format(Locale.US, "%.1f", s.longest?.km ?: 0.0)} km · ${fmtMinutes(s.longest?.minutes ?: 0.0)}")
        row(Icons.Rounded.Speed, NH.Amber, "Velocidad máxima", s.fastest, "${s.fastest?.maxSpeedKmh?.toInt()} km/h")
    }
}

@Composable
private fun MapButton(n: Int, onClick: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(NH.Tile).border(1.dp, NH.Border, RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(Icons.Rounded.Map, NH.Lime, 44)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Ver las rutas en el mapa", color = NH.Text, fontWeight = FontWeight.SemiBold)
            Text("$n viaje${if (n == 1) "" else "s"} juntos, coloreados por velocidad", color = NH.Muted, fontSize = 13.sp)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = NH.Muted)
    }
}
