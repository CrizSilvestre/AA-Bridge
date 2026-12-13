@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.csilvestre.drive.ui

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.csilvestre.drive.analysis.*
import dev.csilvestre.drive.data.*
import dev.csilvestre.drive.service.TripService
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** A grid row that spans every column: headers, notes, buttons. */
private val FULL: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> androidx.compose.foundation.lazy.grid.GridItemSpan =
    { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }

/** Nighthawk palette, same values as Nighthawk Link. */
object NH {
    val Bg = Color(0xFF0A0B0C)
    val Tile = Color(0xFF141619)
    val Border = Color(0xFF26292D)
    val Track = Color(0xFF1C1F23)
    val Lime = Color(0xFFC6F432)
    val Steel = Color(0xFFA9B8C4)
    val Amber = Color(0xFFFBBF24)
    val Red = Color(0xFFF87171)
    val Text = Color(0xFFECEEF0)
    val Muted = Color(0xFF8E969E)
}

private val scheme = darkColorScheme(
    primary = NH.Lime, onPrimary = Color(0xFF141A02), secondary = NH.Steel,
    background = NH.Bg, onBackground = NH.Text, surface = NH.Bg, onSurface = NH.Text,
    surfaceVariant = NH.Track, onSurfaceVariant = NH.Muted, surfaceContainer = NH.Tile,
    surfaceContainerHigh = Color(0xFF181B1E), outline = NH.Border, error = NH.Red,
)

class DriveActivity : ComponentActivity() {
    private val askPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = scheme) { DriveApp(::requestPerms) } }
    }

    private fun requestPerms() {
        askPerms.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS))
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Inicio", Icons.Rounded.Speed),
    TRIPS("Viajes", Icons.Rounded.Route),
    FUEL("Combustible", Icons.Rounded.LocalGasStation),
    SERVICE("Mantenimiento", Icons.Rounded.Build),
}

@Composable
private fun DriveApp(requestPerms: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { DriveDatabase.get(ctx).dao() }
    LaunchedEffect(Unit) { Seed.ensure(dao) }
    var tab by remember { mutableStateOf(Tab.HOME) }
    var openTrip by remember { mutableStateOf<Long?>(null) }

    val wide = isWide()
    Scaffold(
        containerColor = NH.Bg,
        bottomBar = {
            if (openTrip == null && !wide) NavigationBar(containerColor = NH.Tile) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = null) }, label = { Text(t.label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = NH.Bg, indicatorColor = NH.Lime,
                            unselectedIconColor = NH.Muted, unselectedTextColor = NH.Muted, selectedTextColor = NH.Lime,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        Row(Modifier.padding(pad).fillMaxSize()) {
        if (wide && openTrip == null) NavigationRail(containerColor = NH.Tile, header = {
            Spacer(Modifier.height(8.dp))
            IconTile(Icons.Rounded.Speed, NH.Lime, 44)
            Spacer(Modifier.height(8.dp))
        }) {
            Spacer(Modifier.weight(1f))
            Tab.entries.forEach { t ->
                NavigationRailItem(
                    selected = tab == t, onClick = { tab = t },
                    icon = { Icon(t.icon, contentDescription = null) }, label = { Text(t.label, fontSize = 11.sp) },
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = NH.Bg, indicatorColor = NH.Lime,
                        unselectedIconColor = NH.Muted, unselectedTextColor = NH.Muted, selectedTextColor = NH.Lime,
                    ),
                )
                Spacer(Modifier.height(6.dp))
            }
            Spacer(Modifier.weight(1f))
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            val id = openTrip
            if (id != null) TripDetail(dao, id) { openTrip = null }
            else when (tab) {
                Tab.HOME -> HomeScreen(dao, requestPerms) { openTrip = it }
                Tab.TRIPS -> TripsScreen(dao) { openTrip = it }
                Tab.FUEL -> FuelScreen(dao)
                Tab.SERVICE -> ServiceScreen(dao)
            }
        }
        }
    }
}

/** Landscape on a phone, a tablet, or the car screen when the phone is mirrored. */
@Composable
private fun isWide(): Boolean {
    val c = androidx.compose.ui.platform.LocalConfiguration.current
    return c.screenWidthDp > c.screenHeightDp && c.screenWidthDp >= 600
}

// ---------- shared pieces ----------

@Composable
private fun Header(title: String, subtitle: String? = null, inset: Int = 20) {
    Column(Modifier.padding(start = inset.dp, end = inset.dp, top = 20.dp, bottom = 8.dp)) {
        Text("NIGHTHAWK DRIVE", color = NH.Lime, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
        Text(title, color = NH.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        if (subtitle != null) Text(subtitle, color = NH.Muted, fontSize = 14.sp)
    }
}

@Composable
private fun TileBox(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier
        .background(NH.Tile, RoundedCornerShape(16.dp))
        .border(1.dp, NH.Border, RoundedCornerShape(16.dp))
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .padding(16.dp)
    Column(m, content = content)
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier, unit: String? = null) {
    TileBox(modifier) {
        Text(label, color = NH.Muted, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = NH.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (unit != null) Text(" $unit", color = NH.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

private fun scoreColor(s: Int?) = when {
    s == null -> NH.Muted
    s >= 85 -> NH.Lime
    s >= 65 -> NH.Amber
    else -> NH.Red
}

@Composable
private fun ScoreRing(score: Int?, size: Int, label: String) {
    val sweep by animateFloatAsState((score ?: 0) / 100f * 270f, label = "score")
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = size * 0.07f
            val inset = stroke * 1.2f
            val arcSize = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            drawArc(NH.Track, 135f, 270f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(scoreColor(score), 135f, sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(score?.toString() ?: "—", color = NH.Text, fontSize = (size / 3.6).sp, fontWeight = FontWeight.Bold)
            Text(label, color = NH.Muted, fontSize = 12.sp)
        }
    }
}

private fun fmtKm(m: Double?) = if (m == null) "0" else String.format(Locale.US, if (m < 10_000) "%.1f" else "%.0f", m / 1000)
private fun fmtDur(ms: Long?): String {
    val m = ((ms ?: 0) / 60_000)
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}
private val dateFmt = SimpleDateFormat("EEE d MMM · HH:mm", Locale("es"))

private fun eventLabel(type: String) = when (type) {
    "HARSH_ACCEL" -> "Aceleración brusca"
    "HARSH_BRAKE" -> "Frenada brusca"
    "HARSH_CORNER" -> "Curva brusca"
    "LONG_IDLE" -> "Ralentí prolongado"
    "OVERSPEED" -> "Velocidad alta sostenida"
    else -> type
}

private fun eventIcon(type: String) = when (type) {
    "HARSH_ACCEL" -> Icons.Rounded.TrendingUp
    "HARSH_BRAKE" -> Icons.Rounded.TrendingDown
    "HARSH_CORNER" -> Icons.Rounded.TurnRight
    "LONG_IDLE" -> Icons.Rounded.HourglassBottom
    else -> Icons.Rounded.Speed
}

// ---------- Home ----------

@Composable
private fun HomeScreen(dao: DriveDao, requestPerms: () -> Unit, openTrip: (Long) -> Unit) {
    val ctx = LocalContext.current
    val live by TripService.live.collectAsState()
    val trips by dao.tripsFlow().collectAsState(initial = emptyList())
    val vehicle by dao.vehicleFlow().collectAsState(initial = null)
    val weekStart = remember {
        Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -7) }.timeInMillis
    }
    val week by dao.totalsSince(weekStart).collectAsState(initial = TripTotals(0, 0.0, 0, null))

    val hero: @Composable () -> Unit = {
        Header(if (live != null) "En viaje" else "Listo para salir", vehicle?.name)
        val l = live
        if (l != null) LivePanel(l) else IdlePanel(trips.firstOrNull())
        Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            val recording = live != null
            Button(
                onClick = {
                    if (recording) TripService.stop(ctx)
                    else if (!TripService.hasLocationPermission(ctx)) requestPerms()
                    else TripService.start(ctx)
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (recording) NH.Track else NH.Lime, contentColor = if (recording) NH.Text else NH.Bg),
            ) {
                Icon(if (recording) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (recording) "Terminar viaje" else "Iniciar viaje", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    val side: @Composable () -> Unit = {
        Text("Últimos 7 días", color = NH.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 8.dp))
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("Viajes", "${week.trips}", Modifier.weight(1f))
            Stat("Distancia", fmtKm(week.distanceM), Modifier.weight(1f), "km")
            Stat("Puntaje", week.avgScore?.toInt()?.toString() ?: "—", Modifier.weight(1f))
        }
        TileBox(Modifier.padding(20.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Info, null, tint = NH.Steel, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Modo teléfono", color = NH.Text, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Medimos con GPS y giroscopio: aceleraciones, frenadas, curvas, ralentí y velocidad. " +
                    "RPM, temperatura y el puntaje de cuidado del motor llegan cuando conectes un adaptador OBD-II. " +
                    "Pon el teléfono en un soporte firme.",
                color = NH.Muted, fontSize = 13.sp, lineHeight = 18.sp,
            )
        }
        if (trips.isNotEmpty()) {
            Text("Último viaje", color = NH.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 20.dp, bottom = 8.dp))
            TripRow(trips.first(), Modifier.padding(horizontal = 20.dp)) { openTrip(trips.first().id) }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (isWide()) {
        // Landscape: the trip on the left, the summary on the right, each scrolling on its own.
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1.1f).fillMaxHeight().verticalScroll(rememberScrollState())) { hero() }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 12.dp)) { side() }
        }
    } else {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { hero(); side() }
    }
}

@Composable
private fun IdlePanel(last: Trip?) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ScoreRing(last?.fuelScore, 200, "último puntaje")
        Spacer(Modifier.height(8.dp))
        Text(
            if (last == null) "Inicia tu primer viaje para ver tu puntaje" else "Eficiencia de manejo · ${fmtKm(last.distanceM)} km",
            color = NH.Muted, fontSize = 13.sp,
        )
    }
}

@Composable
private fun LivePanel(l: dev.csilvestre.drive.service.LiveTrip) {
    // Tick every second so the trip time runs even while GPS is still searching.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); now = System.currentTimeMillis() } }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (l.gpsOk) NH.Lime else NH.Amber, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(if (l.gpsOk) "GPS activo" else "Buscando GPS…", color = NH.Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${l.speedKmh.toInt()}", color = NH.Text, fontSize = 72.sp, fontWeight = FontWeight.Bold)
                Text("km/h", color = NH.Muted, fontSize = 14.sp)
            }
            ScoreRing(l.score, 140, "puntaje")
        }
        Spacer(Modifier.height(12.dp))
        AccelBar(l.accelG)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("Distancia", fmtKm(l.distanceM), Modifier.weight(1f), "km")
            Stat("Tiempo", fmtDur(now - l.startedAt), Modifier.weight(1f))
            Stat("Eventos", "${l.events}", Modifier.weight(1f))
        }
        l.lastTip?.let {
            Spacer(Modifier.height(10.dp))
            TileBox(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Lightbulb, null, tint = NH.Lime, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(it, color = NH.Text, fontSize = 14.sp)
                }
            }
        }
    }
}

/** Centre = steady; right = accelerating; left = braking. Turns amber, then red, near the event limits. */
@Composable
private fun AccelBar(g: Double) {
    val v = (g / 0.5).coerceIn(-1.0, 1.0).toFloat()
    val color = when {
        g >= 0.30 || g <= -0.35 -> NH.Red
        g >= 0.18 || g <= -0.22 -> NH.Amber
        else -> NH.Lime
    }
    Column(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            val h = size.height
            drawRoundRect(NH.Track, size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2))
            val mid = size.width / 2
            val end = mid + v * mid
            drawRoundRect(
                color, topLeft = Offset(minOf(mid, end), 0f), size = Size(kotlin.math.abs(end - mid).coerceAtLeast(4f), h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2),
            )
            drawLine(NH.Muted, Offset(mid, 0f), Offset(mid, h), strokeWidth = 2f)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Frenando", color = NH.Muted, fontSize = 11.sp)
            Text("Acelerando", color = NH.Muted, fontSize = 11.sp)
        }
    }
}

// ---------- Trips ----------

@Composable
private fun TripRow(t: Trip, modifier: Modifier = Modifier, onClick: () -> Unit) {
    TileBox(modifier.fillMaxWidth(), onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).border(3.dp, scoreColor(t.fuelScore), CircleShape), contentAlignment = Alignment.Center) {
                Text(t.fuelScore?.toString() ?: "—", color = NH.Text, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(dateFmt.format(Date(t.startedAt)).replaceFirstChar { it.uppercase() }, color = NH.Text, fontWeight = FontWeight.SemiBold)
                Text("${fmtKm(t.distanceM)} km · ${fmtDur((t.endedAt ?: t.startedAt) - t.startedAt)} · máx ${t.maxSpeedKmh.toInt()} km/h", color = NH.Muted, fontSize = 13.sp)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = NH.Muted)
        }
    }
}

@Composable
private fun TripsScreen(dao: DriveDao, open: (Long) -> Unit) {
    val trips by dao.tripsFlow().collectAsState(initial = emptyList())
    LazyVerticalGrid(GridCells.Adaptive(340.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = FULL) { Header("Viajes", "${trips.size} registrados", inset = 10) }
        if (trips.isEmpty()) item(span = FULL) {
            EmptyState(
                Icons.Rounded.Route, "Aún no hay viajes",
                "Inicia uno desde Inicio o conecta el carro con el registro automático. Los viajes de menos de 100 m no se guardan.",
            )
        }
        if (trips.size >= 2) item(span = FULL) { WeeklyChart(trips) }
        items(trips, key = { it.id }) { t -> TripRow(t, Modifier.padding(horizontal = 10.dp)) { open(t.id) } }
    }
}

/** Average score per week for the last 8 weeks: the habit trend. */
@Composable
private fun WeeklyChart(trips: List<Trip>) {
    val weekMs = 7 * 86_400_000L
    val now = System.currentTimeMillis()
    val weeks = (7 downTo 0).map { w ->
        val from = now - (w + 1) * weekMs
        val to = now - w * weekMs
        trips.filter { it.startedAt in from until to }.mapNotNull { it.fuelScore }.takeIf { it.isNotEmpty() }?.average()
    }
    TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth()) {
        Text("Tendencia (8 semanas)", color = NH.Muted, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().height(90.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            weeks.forEach { s ->
                Box(
                    Modifier.weight(1f).fillMaxHeight(((s ?: 0.0) / 100.0).toFloat().coerceAtLeast(0.04f))
                        .background(if (s == null) NH.Track else scoreColor(s.toInt()), RoundedCornerShape(6.dp)),
                )
            }
        }
    }
}

@Composable
private fun TripDetail(dao: DriveDao, id: Long, back: () -> Unit) {
    var trip by remember { mutableStateOf<Trip?>(null) }
    var samples by remember { mutableStateOf<List<Sample>>(emptyList()) }
    val events by dao.eventsFlow(id).collectAsState(initial = emptyList())
    LaunchedEffect(id) { trip = dao.trip(id); samples = dao.samples(id) }
    val t = trip
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.padding(start = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", tint = NH.Text) }
                Text(t?.let { dateFmt.format(Date(it.startedAt)).replaceFirstChar { c -> c.uppercase() } } ?: "", color = NH.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (t == null) return@LazyColumn
        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                ScoreRing(t.fuelScore, 170, "eficiencia")
            }
        }
        item {
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("Distancia", fmtKm(t.distanceM), Modifier.weight(1f), "km")
                Stat("Duración", fmtDur((t.endedAt ?: t.startedAt) - t.startedAt), Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("Vel. media", "${t.avgMovingKmh.toInt()}", Modifier.weight(1f), "km/h")
                Stat("Vel. máx", "${t.maxSpeedKmh.toInt()}", Modifier.weight(1f), "km/h")
                Stat("Ralentí", fmtDur(t.idleMs), Modifier.weight(1f))
            }
        }
        if (samples.size > 2) item { SpeedChart(samples, events) }
        val reasons = t.scoreReasons.split("|").filter { it.contains(":") }
        item {
            TileBox(Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
                Text("Qué restó puntos", color = NH.Muted, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                if (reasons.isEmpty()) Text("Nada. Manejo suave y constante.", color = NH.Lime)
                reasons.forEach {
                    val (label, pts) = it.split(":")
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(label, color = NH.Text, modifier = Modifier.weight(1f))
                        Text("−$pts", color = NH.Amber, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        item { Text("Eventos (${events.size})", color = NH.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 20.dp, top = 6.dp)) }
        items(events, key = { it.id }) { e ->
            TileBox(Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(eventIcon(e.type), null, tint = if (e.severity == "INFO") NH.Steel else NH.Amber, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(eventLabel(e.type), color = NH.Text, fontWeight = FontWeight.SemiBold)
                        val detail = when (e.type) {
                            "LONG_IDLE" -> fmtDur(e.durationMs)
                            "OVERSPEED" -> "máx ${e.peak.toInt()} km/h · ${e.durationMs / 1000} s"
                            else -> String.format(Locale.US, "%.2f g", e.peak)
                        }
                        Text("${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(e.startMs))} · $detail", color = NH.Muted, fontSize = 13.sp)
                    }
                }
            }
        }
        item {
            TextButton(
                onClick = { kotlinx.coroutines.MainScope().launch { dao.deleteSamples(id); dao.deleteEvents(id); dao.deleteTrip(id); back() } },
                modifier = Modifier.padding(horizontal = 12.dp),
            ) { Text("Borrar este viaje", color = NH.Red) }
        }
    }
}

/** Speed over time, with event markers. */
@Composable
private fun SpeedChart(samples: List<Sample>, events: List<Event>) {
    val t0 = samples.first().tMs
    val span = (samples.last().tMs - t0).coerceAtLeast(1)
    val maxV = (samples.maxOf { it.gpsSpeedKmh ?: 0.0 }.coerceAtLeast(20.0) / 20).let { kotlin.math.ceil(it) * 20 }
    TileBox(Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
        Row {
            Text("Velocidad", color = NH.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("máx eje ${maxV.toInt()} km/h", color = NH.Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val w = size.width; val h = size.height
            for (i in 1..3) drawLine(NH.Track, Offset(0f, h * i / 4), Offset(w, h * i / 4), 1f)
            val path = Path()
            samples.forEachIndexed { i, s ->
                val x = (s.tMs - t0).toFloat() / span * w
                val y = h - ((s.gpsSpeedKmh ?: 0.0) / maxV).toFloat() * h
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, NH.Lime, style = Stroke(3f))
            events.forEach { e ->
                val x = ((e.startMs - t0).toFloat() / span * w).coerceIn(0f, w)
                drawCircle(if (e.severity == "INFO") NH.Steel else NH.Amber, 6f, Offset(x, h - 6f))
            }
        }
    }
}

// ---------- Fuel ----------

@Composable
private fun FuelScreen(dao: DriveDao) {
    val vehicle by dao.vehicleFlow().collectAsState(initial = null)
    val v = vehicle ?: return
    val fills by dao.fillsFlow(v.id).collectAsState(initial = emptyList())
    val driven by dao.totalDistanceFlow(v.id).collectAsState(initial = 0.0)
    val economy = remember(fills) { FuelEconomy.average(fills.map { FuelFillIn(it.odometerKm, it.liters, it.fullTank, it.priceTotal) }) }
    var adding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val estOdo = v.odometerStartKm + driven / 1000.0

    LazyVerticalGrid(GridCells.Adaptive(340.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = FULL) { Header("Combustible", "Consumo real con tus tanqueadas", inset = 10) }
        item(span = FULL) {
            Row(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("Rendimiento", economy?.let { String.format(Locale.US, "%.1f", it.kmPerL) } ?: "—", Modifier.weight(1f), "km/L")
                Stat("Costo por km", economy?.costPerKm?.let { String.format(Locale.US, "%.1f", it) } ?: "—", Modifier.weight(1f), "RD$")
            }
        }
        item(span = FULL) {
            Text(
                if (economy == null) "Llena el tanque completo dos veces y anota cada tanqueada: con eso sale tu consumo real, sin OBD."
                else "Medido en ${economy.km.toInt()} km y ${String.format(Locale.US, "%.0f", economy.liters)} L (método tanque lleno a tanque lleno).",
                color = NH.Muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp),
            )
        }
        item(span = FULL) {
            Button(
                onClick = { adding = true }, modifier = Modifier.padding(horizontal = 10.dp).fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = NH.Lime, contentColor = NH.Bg),
            ) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp)); Text("Anotar tanqueada", fontWeight = FontWeight.SemiBold) }
        }
        if (fills.isEmpty()) item(span = FULL) {
            EmptyState(Icons.Rounded.LocalGasStation, "Sin tanqueadas", "Anota cada vez que eches combustible. Con dos tanques llenos sale tu consumo real.")
        }
        items(fills, key = { it.id }) { f ->
            TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(Icons.Rounded.LocalGasStation, if (f.fullTank) NH.Lime else NH.Steel)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${String.format(Locale.US, "%.1f", f.liters)} L · ${miles(f.odometerKm)} km", color = NH.Text, fontWeight = FontWeight.SemiBold)
                        Text(
                            SimpleDateFormat("d MMM yyyy", Locale("es")).format(Date(f.at)) +
                                (f.priceTotal?.let { " · RD$${it.toInt()}" } ?: "") + if (f.fullTank) " · lleno" else " · parcial",
                            color = NH.Muted, fontSize = 13.sp,
                        )
                    }
                    IconButton(onClick = { scope.launch { dao.deleteFill(f.id) } }) { Icon(Icons.Rounded.DeleteOutline, "Borrar", tint = NH.Muted) }
                }
            }
        }
    }
    if (adding) FillDialog(estOdo, { adding = false }) { odo, liters, price, full ->
        scope.launch { dao.insertFill(FuelFill(0, v.id, System.currentTimeMillis(), odo, liters, price, full)) }
        adding = false
    }
}

@Composable
private fun NumberField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun FillDialog(estOdo: Double, dismiss: () -> Unit, save: (Double, Double, Double?, Boolean) -> Unit) {
    var odo by remember { mutableStateOf(estOdo.toInt().toString()) }
    var liters by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var full by remember { mutableStateOf(true) }
    val o = odo.replace(",", ".").toDoubleOrNull()
    val l = liters.replace(",", ".").toDoubleOrNull()
    AlertDialog(
        onDismissRequest = dismiss, containerColor = NH.Tile,
        title = { Text("Tanqueada") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Odómetro (km)", odo) { odo = it }
                NumberField("Litros", liters) { liters = it }
                NumberField("Total pagado RD$ (opcional)", price) { price = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(full, { full = it })
                    Text("Llené el tanque completo")
                }
                Text("Odómetro estimado por tus viajes: ${estOdo.toInt()} km. Corrígelo con el del tablero.", color = NH.Muted, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(enabled = o != null && l != null && l > 0, onClick = { save(o!!, l!!, price.replace(",", ".").toDoubleOrNull(), full) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancelar") } },
    )
}

// ---------- Maintenance ----------

/** Same look as the selected tab: icon on a soft rounded tile, tinted by state. */
@Composable
private fun IconTile(icon: ImageVector, tint: Color, size: Int = 48) {
    Box(
        Modifier.size(size.dp).background(tint.copy(alpha = 0.14f), RoundedCornerShape((size * 0.32).dp)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size((size * 0.52).dp)) }
}

private fun serviceIcon(name: String): ImageVector {
    val n = name.lowercase()
    return when {
        "transmisi" in n || "dct" in n -> Icons.Rounded.Settings
        "aceite" in n -> Icons.Rounded.OilBarrel
        "bater" in n -> Icons.Rounded.BatteryChargingFull
        "buj" in n -> Icons.Rounded.ElectricBolt
        "cabina" in n || "a/c" in n -> Icons.Rounded.AcUnit
        "aire" in n -> Icons.Rounded.Air
        "freno" in n -> Icons.Rounded.WaterDrop
        "refrigerante" in n -> Icons.Rounded.Thermostat
        "neum" in n || "goma" in n -> Icons.Rounded.TireRepair
        else -> Icons.Rounded.Build
    }
}

private val fullDate = SimpleDateFormat("EEEE d 'de' MMMM yyyy", Locale("es"))
private val shortDate = SimpleDateFormat("d MMM yyyy", Locale("es"))

/** The date picker works in UTC midnights; we store local time at noon so the day never shifts. */
private fun localToUtcDay(ms: Long): Long {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    return java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply {
        clear(); set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}
private fun utcDayToLocalNoon(utc: Long): Long {
    val u = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = utc }
    return Calendar.getInstance().apply {
        clear(); set(u.get(Calendar.YEAR), u.get(Calendar.MONTH), u.get(Calendar.DAY_OF_MONTH), 12, 0)
    }.timeInMillis
}

private fun miles(v: Double) = String.format(Locale.US, "%,d", v.toLong())

@Composable
private fun Chip(label: String, color: Color) {
    Text(
        label, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.background(color.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun ServiceScreen(dao: DriveDao) {
    val vehicle by dao.vehicleFlow().collectAsState(initial = null)
    val v = vehicle ?: return
    val items by dao.itemsFlow(v.id).collectAsState(initial = emptyList())
    val driven by dao.totalDistanceFlow(v.id).collectAsState(initial = 0.0)
    val odo = v.odometerStartKm + driven / 1000.0
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<MaintenanceItem?>(null) }
    var editingOdo by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()

    // Share of the interval already used (0..1+), whichever of km or time is further along.
    fun used(m: MaintenanceItem, d: MaintenanceDue): Float? = listOfNotNull(
        if (m.intervalKm != null && d.kmLeft != null) 1 - d.kmLeft / m.intervalKm else null,
        if (m.intervalDays != null && d.daysLeft != null) 1 - d.daysLeft.toDouble() / m.intervalDays else null,
    ).maxOrNull()?.toFloat()

    val rows = items.map { m ->
        val d = MaintenanceCalc.due(m.intervalKm, m.intervalDays, m.lastKm, m.lastAt, odo, now)
        Triple(m, d, used(m, d))
    }.sortedWith(compareBy({ (m, d, _) ->
        when {
            m.lastKm == null && m.lastAt == null -> 2
            d.state == DueState.DUE -> 0
            d.state == DueState.SOON -> 1
            else -> 3
        }
    }, { -(it.third ?: 0f) }))
    val due = rows.count { it.first.lastAt != null && it.second.state == DueState.DUE }
    val soon = rows.count { it.first.lastAt != null && it.second.state == DueState.SOON }
    val never = rows.count { it.first.lastKm == null && it.first.lastAt == null }

    LazyVerticalGrid(GridCells.Adaptive(340.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = FULL) { Header("Mantenimiento", inset = 10) }
        item(span = FULL) {
            TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth(), onClick = { editingOdo = true }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(Icons.Rounded.Speed, NH.Lime, 52)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Odómetro", color = NH.Muted, fontSize = 12.sp)
                        Text("${miles(odo)} km", color = NH.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text("${v.make} ${v.model} ${v.year} · toca para corregir", color = NH.Muted, fontSize = 12.sp)
                    }
                    Icon(Icons.Rounded.Edit, null, tint = NH.Muted, modifier = Modifier.size(20.dp))
                }
            }
        }
        item(span = FULL) {
            Row(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (due > 0) Chip("$due vencido${if (due > 1) "s" else ""}", NH.Red)
                if (soon > 0) Chip("$soon pronto", NH.Amber)
                if (never > 0) Chip("$never sin registro", NH.Steel)
                if (due == 0 && soon == 0 && never == 0) Chip("Todo al día", NH.Lime)
            }
        }
        if (never > 0) item(span = FULL) {
            Text(
                "Toca cada servicio y marca cuándo se hizo por última vez. Los intervalos son típicos de un 1.5T; ajústalos al manual o a tu taller.",
                color = NH.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 10.dp),
            )
        }
        items(rows, key = { it.first.id }) { (m, d, frac) ->
            val neverDone = m.lastKm == null && m.lastAt == null
            val color = when {
                neverDone -> NH.Steel
                d.state == DueState.DUE -> NH.Red
                d.state == DueState.SOON -> NH.Amber
                else -> NH.Lime
            }
            val every = listOfNotNull(m.intervalKm?.let { "${miles(it)} km" }, m.intervalDays?.let { "${it / 30} meses" }).joinToString(" o ")
            TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth(), onClick = { editing = m }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(serviceIcon(m.name), color)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.name, color = NH.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        val status = when {
                            neverDone -> "Sin registro · cada $every"
                            d.state == DueState.DUE -> "Vencido · cada $every"
                            else -> listOfNotNull(
                                d.kmLeft?.let { "faltan ${miles(it)} km" },
                                d.daysLeft?.let { "$it días" },
                            ).joinToString(" · ")
                        }
                        Text(status, color = if (d.state == DueState.DUE && !neverDone) NH.Red else NH.Muted, fontSize = 13.sp)
                        if (!neverDone) {
                            val last = listOfNotNull(m.lastAt?.let { shortDate.format(Date(it)) }, m.lastKm?.let { "${miles(it)} km" }).joinToString(" · ")
                            Text("Último: $last", color = NH.Muted, fontSize = 12.sp)
                        }
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = NH.Muted)
                }
                if (frac != null) {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().height(6.dp).background(NH.Track, RoundedCornerShape(3.dp))) {
                        Box(Modifier.fillMaxWidth(frac.coerceIn(0.02f, 1f)).fillMaxHeight().background(color, RoundedCornerShape(3.dp)))
                    }
                }
            }
        }
    }

    editing?.let { m ->
        var km by remember(m.id) { mutableStateOf(odo.toLong().toString()) }
        var everyKm by remember(m.id) { mutableStateOf(m.intervalKm?.toLong()?.toString() ?: "") }
        var everyMonths by remember(m.id) { mutableStateOf(m.intervalDays?.let { (it / 30).toString() } ?: "") }
        var doneAt by remember(m.id) { mutableStateOf(System.currentTimeMillis()) }
        var pickingDate by remember(m.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { editing = null }, containerColor = NH.Tile,
            icon = { IconTile(serviceIcon(m.name), NH.Lime, 52) },
            title = { Text(m.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("¿Cuándo se hizo y con cuántos km?", color = NH.Muted)
                    OutlinedButton(
                        onClick = { pickingDate = true }, modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.CalendarMonth, null, tint = NH.Lime, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(fullDate.format(Date(doneAt)).replaceFirstChar { it.uppercase() }, color = NH.Text, modifier = Modifier.weight(1f))
                        Text("Cambiar", color = NH.Lime, fontSize = 13.sp)
                    }
                    NumberField("Odómetro ese día (km)", km) { km = it }
                    Text("Intervalo (deja vacío lo que no aplique)", color = NH.Muted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { NumberField("Cada km", everyKm) { everyKm = it } }
                        Box(Modifier.weight(1f)) { NumberField("Cada meses", everyMonths) { everyMonths = it } }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        dao.updateItem(
                            m.copy(
                                lastKm = km.replace(",", "").toDoubleOrNull(), lastAt = doneAt,
                                intervalKm = everyKm.replace(",", "").toDoubleOrNull(),
                                intervalDays = everyMonths.toLongOrNull()?.times(30),
                            ),
                        )
                    }
                    editing = null
                }) { Text("Marcar hecho") }
            },
            dismissButton = {
                TextButton(onClick = {
                    // Save only the interval change, without marking it done.
                    scope.launch {
                        dao.updateItem(m.copy(intervalKm = everyKm.replace(",", "").toDoubleOrNull(), intervalDays = everyMonths.toLongOrNull()?.times(30)))
                    }
                    editing = null
                }) { Text("Solo guardar intervalo") }
            },
        )
        if (pickingDate) {
            val state = rememberDatePickerState(
                initialSelectedDateMillis = localToUtcDay(doneAt),
                selectableDates = object : SelectableDates {
                    // A service can't be done in the future.
                    override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= localToUtcDay(System.currentTimeMillis())
                },
            )
            DatePickerDialog(
                onDismissRequest = { pickingDate = false },
                confirmButton = {
                    TextButton(onClick = {
                        state.selectedDateMillis?.let { doneAt = utcDayToLocalNoon(it) }
                        pickingDate = false
                    }) { Text("Listo") }
                },
                dismissButton = { TextButton(onClick = { pickingDate = false }) { Text("Cancelar") } },
                colors = DatePickerDefaults.colors(containerColor = NH.Tile),
            ) {
                DatePicker(
                    state = state, showModeToggle = true,
                    colors = DatePickerDefaults.colors(
                        containerColor = NH.Tile, selectedDayContainerColor = NH.Lime, selectedDayContentColor = NH.Bg,
                        todayDateBorderColor = NH.Lime, todayContentColor = NH.Lime,
                    ),
                )
            }
        }
    }

    if (editingOdo) {
        var km by remember { mutableStateOf(odo.toLong().toString()) }
        AlertDialog(
            onDismissRequest = { editingOdo = false }, containerColor = NH.Tile,
            icon = { IconTile(Icons.Rounded.Speed, NH.Lime, 52) },
            title = { Text("Odómetro actual") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ponlo como lo marca el tablero. Desde aquí se suman los km de tus viajes.", color = NH.Muted)
                    NumberField("Kilómetros", km) { km = it }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    km.replace(",", "").toDoubleOrNull()?.let { k ->
                        scope.launch { dao.updateVehicle(v.copy(odometerStartKm = k - driven / 1000.0)) }
                    }
                    editingOdo = false
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { editingOdo = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun EmptyState(icon: ImageVector, title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        IconTile(icon, NH.Lime, 84)
        Spacer(Modifier.height(18.dp))
        Text(title, color = NH.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(body, color = NH.Muted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
