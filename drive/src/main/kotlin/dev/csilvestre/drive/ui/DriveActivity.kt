@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.csilvestre.drive.ui

import android.Manifest
import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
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
import androidx.compose.ui.draw.clip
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
internal val FULL: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> androidx.compose.foundation.lazy.grid.GridItemSpan =
    { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }

/** Nighthawk palette, same values as Nighthawk Link. */
/**
 * The active theme's colours (Ajustes → Apariencia). "Lime" is the accent whatever its hue; the
 * name stayed from the first, lime-only palette. Reads are Compose state, so a theme change repaints.
 */
object NH {
    // A theme change fades from the old palette to the new one (ThemeFade drives [t]).
    private var from by mutableStateOf(dev.csilvestre.drive.theme.NhThemes.NIGHTHAWK)
    private var to by mutableStateOf<dev.csilvestre.drive.theme.NhPalette?>(null)
    private var t by mutableFloatStateOf(1f)
    private fun c(f: (dev.csilvestre.drive.theme.NhPalette) -> Int): Color {
        val target = to ?: dev.csilvestre.drive.theme.NhThemes.current
        return if (t >= 1f) Color(f(target)) else androidx.compose.ui.graphics.lerp(Color(f(from)), Color(f(target)), t)
    }
    val Bg get() = c { it.bg }
    val Tile get() = c { it.tile }
    val Border get() = c { it.border }
    val Track get() = c { it.track }
    val Lime get() = c { it.accent }
    val OnAccent get() = c { it.onAccent }
    val Glow get() = c { it.glow }
    val Steel get() = c { it.steel }
    val Amber get() = c { it.warn }
    val Red get() = c { it.bad }
    val Text get() = c { it.text }
    val Muted get() = c { it.muted }

    /** Put once at the root: when the theme changes, every colour eases over to it. */
    @Composable
    fun ThemeFade() {
        val target = dev.csilvestre.drive.theme.NhThemes.current
        LaunchedEffect(target) {
            val old = to
            to = target
            if (old == null || old === target) return@LaunchedEffect
            from = old
            androidx.compose.animation.core.animate(0f, 1f, animationSpec = androidx.compose.animation.core.tween(420)) { v, _ -> t = v }
        }
    }
}

internal fun nhScheme() = darkColorScheme(
    primary = NH.Lime, onPrimary = NH.OnAccent, secondary = NH.Steel,
    background = NH.Bg, onBackground = NH.Text, surface = NH.Bg, onSurface = NH.Text,
    surfaceVariant = NH.Track, onSurfaceVariant = NH.Muted, surfaceContainer = NH.Tile,
    surfaceContainerHigh = NH.Track, outline = NH.Border, error = NH.Red,
)

class DriveActivity : ComponentActivity() {
    private val askPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dev.csilvestre.drive.theme.NhThemes.load(this)
        setContent { NH.ThemeFade(); MaterialTheme(colorScheme = nhScheme()) { DriveApp(::requestPerms) } }
    }

    private fun requestPerms() {
        askPerms.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS))
    }
}

internal enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Inicio", Icons.Rounded.Speed),
    TRIPS("Viajes", Icons.Rounded.Route),
    FUEL("Gasolina", Icons.Rounded.LocalGasStation),
    SERVICE("Servicio", Icons.Rounded.Build),
    SETTINGS("Ajustes", Icons.Rounded.Tune),
}

@Composable
internal fun DriveApp(requestPerms: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { DriveDatabase.get(ctx).dao() }
    LaunchedEffect(Unit) { Seed.ensure(dao) }
    var tab by remember { mutableStateOf(Tab.HOME) }
    var openTrip by remember { mutableStateOf<Long?>(null) }
    var mapReq by remember { mutableStateOf<Pair<List<Long>, String>?>(null) }
    val stats = remember { StatsState() }

    // A full-screen map covers everything, bars included.
    mapReq?.let { (ids, title) -> MapScreen(dao, ids, title) { mapReq = null }; return }

    val wide = isWide()
    // Back closes a trip first, then returns to Inicio, then leaves the app.
    androidx.activity.compose.BackHandler(enabled = openTrip != null || tab != Tab.HOME) {
        if (openTrip != null) openTrip = null else tab = Tab.HOME
    }
    Scaffold(
        containerColor = NH.Bg,
        bottomBar = {
            if (openTrip == null && !wide) NavigationBar(containerColor = NH.Tile) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = null) }, label = { Text(t.label, fontSize = 11.sp, maxLines = 1, softWrap = false) },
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
            // Warm the shared queries once, so every tab opens with its data already there.
            live<List<Trip>?>("trips", null) { dao.tripsFlow() }
            live<Vehicle?>("vehicle", null) { dao.vehicleFlow() }
            val id = openTrip
            androidx.compose.animation.Crossfade(id to tab, animationSpec = androidx.compose.animation.core.tween(180), label = "screen") { (shownId, shownTab) ->
            if (shownId != null) TripDetail(dao, shownId, back = { openTrip = null }, openMap = { ids, title -> mapReq = ids to title })
            else when (shownTab) {
                Tab.HOME -> HomeScreen(dao, requestPerms, openTrip = { openTrip = it }, openStats = { stats.show(dev.csilvestre.drive.analysis.Span.WEEK); tab = Tab.TRIPS })
                Tab.TRIPS -> TripsDashboard(dao, stats, open = { openTrip = it }, openMap = { ids, title -> mapReq = ids to title })
                Tab.FUEL -> FuelScreen(dao)
                Tab.SERVICE -> ServiceScreen(dao)
                Tab.SETTINGS -> SettingsScreen(dao)
            }
            }
        }
        }
    }
}

/** Landscape on a phone, a tablet, or the car screen when the phone is mirrored. */
@Composable
internal fun isWide(): Boolean {
    val c = androidx.compose.ui.platform.LocalConfiguration.current
    return c.screenWidthDp > c.screenHeightDp && c.screenWidthDp >= 600
}

// ---------- shared pieces ----------

@Composable
internal fun Header(title: String, subtitle: String? = null, inset: Int = 20) {
    Column(Modifier.padding(start = inset.dp, end = inset.dp, top = 20.dp, bottom = 8.dp)) {
        Text("NIGHTHAWK DRIVE", color = NH.Lime, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
        Text(title, color = NH.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        if (subtitle != null) Text(subtitle, color = NH.Muted, fontSize = 14.sp)
    }
}

@Composable
internal fun TileBox(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier
        .background(NH.Tile, RoundedCornerShape(16.dp))
        .border(1.dp, NH.Border, RoundedCornerShape(16.dp))
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .padding(16.dp)
    Column(m, content = content)
}

@Composable
internal fun Stat(label: String, value: String, modifier: Modifier = Modifier, unit: String? = null) {
    TileBox(modifier) {
        Text(label, color = NH.Muted, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = NH.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (unit != null) Text(" $unit", color = NH.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

internal fun scoreColor(s: Int?) = when {
    s == null -> NH.Muted
    s >= 85 -> NH.Lime
    s >= 65 -> NH.Amber
    else -> NH.Red
}

@Composable
internal fun ScoreRing(score: Int?, size: Int, label: String) {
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

internal fun fmtKm(m: Double?) = if (m == null) "0" else String.format(Locale.US, if (m < 10_000) "%.1f" else "%.0f", m / 1000)
internal fun fmtDur(ms: Long?): String {
    val m = ((ms ?: 0) / 60_000)
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}
internal val dateFmt = SimpleDateFormat("EEE d MMM · HH:mm", Locale("es"))

internal fun eventLabel(type: String) = when (type) {
    "HARSH_ACCEL" -> "Aceleración brusca"
    "HARSH_BRAKE" -> "Frenada brusca"
    "HARSH_CORNER" -> "Curva brusca"
    "LONG_IDLE" -> "Ralentí prolongado"
    "OVERSPEED" -> "Velocidad alta sostenida"
    else -> type
}

internal fun eventDetail(e: Event) = when (e.type) {
    "LONG_IDLE" -> fmtDur(e.durationMs)
    "OVERSPEED" -> "máx ${e.peak.toInt()} km/h · ${e.durationMs / 1000} s"
    else -> String.format(Locale.US, "%.2f g", kotlin.math.abs(e.peak))
}

internal fun eventIcon(type: String) = when (type) {
    "HARSH_ACCEL" -> Icons.Rounded.TrendingUp
    "HARSH_BRAKE" -> Icons.Rounded.TrendingDown
    "HARSH_CORNER" -> Icons.Rounded.TurnRight
    "LONG_IDLE" -> Icons.Rounded.HourglassBottom
    else -> Icons.Rounded.Speed
}

// ---------- Home ----------

@Composable
internal fun HomeScreen(dao: DriveDao, requestPerms: () -> Unit, openTrip: (Long) -> Unit, openStats: () -> Unit) {
    val ctx = LocalContext.current
    val live by TripService.live.collectAsState()
    val trips = (live<List<Trip>?>("trips", null) { dao.tripsFlow() }.value ?: emptyList())
    val vehicle by live<Vehicle?>("vehicle", null) { dao.vehicleFlow() }
    val weekStart = remember {
        Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -7); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    }
    val week by live("week:${weekStart / 3_600_000}", TripTotals(0, 0.0, 0, null)) { dao.totalsSince(weekStart) }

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
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Últimos 7 días", color = NH.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("Ver estadísticas", color = NH.Lime, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = openStats).padding(8.dp))
        }
        Row(Modifier.padding(horizontal = 20.dp).clickable(onClick = openStats), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
internal fun IdlePanel(last: Trip?) {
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
internal fun LivePanel(l: dev.csilvestre.drive.service.LiveTrip) {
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
internal fun AccelBar(g: Double) {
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
internal fun TripRow(t: Trip, modifier: Modifier = Modifier, onClick: () -> Unit) {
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
internal fun TripDetail(dao: DriveDao, id: Long, back: () -> Unit, openMap: (List<Long>, String) -> Unit) {
    var trip by remember { mutableStateOf<Trip?>(null) }
    var samples by remember { mutableStateOf<List<Sample>>(emptyList()) }
    val events by live("events:$id", emptyList()) { dao.eventsFlow(id) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(id) { trip = dao.trip(id); samples = dao.samples(id) }
    val t = trip
    val vehicle by live<Vehicle?>("vehicle", null) { dao.vehicleFlow() }
    val vid = vehicle?.id ?: -1L
    val fills by live("fills:$vid", emptyList()) { dao.fillsFlow(vid) }
    val economy = remember(fills) { FuelEconomy.average(fills.map { FuelFillIn(it.odometerKm, it.liters, it.fullTank, it.priceTotal) }) }

    val topBar: @Composable () -> Unit = {
        Row(Modifier.padding(start = 8.dp, top = 12.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", tint = NH.Text) }
            Column(Modifier.weight(1f)) {
                Text(t?.let { dateFmt.format(Date(it.startedAt)).replaceFirstChar { c -> c.uppercase() } } ?: "", color = NH.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                if (t?.endedAt != null) Text(
                    "${SimpleDateFormat("HH:mm", Locale.US).format(Date(t.startedAt))} – ${SimpleDateFormat("HH:mm", Locale.US).format(Date(t.endedAt))}",
                    color = NH.Muted, fontSize = 13.sp,
                )
            }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.DeleteOutline, "Borrar viaje", tint = NH.Muted) }
        }
    }
    if (t == null) { topBar(); return }

    val summary: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ScoreRing(t.fuelScore, 170, "eficiencia")
        }
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("Distancia", fmtKm(t.distanceM), Modifier.weight(1f), "km")
            Stat("Duración", fmtDur((t.endedAt ?: t.startedAt) - t.startedAt), Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("Vel. media", "${t.avgMovingKmh.toInt()}", Modifier.weight(1f), "km/h")
            Stat("Vel. máx", "${t.maxSpeedKmh.toInt()}", Modifier.weight(1f), "km/h")
            Stat("Ralentí", fmtDur(t.idleMs), Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        // What this trip cost, from your own measured km/L.
        TileBox(Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Rounded.LocalGasStation, if (economy != null) NH.Lime else NH.Steel, 40)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Consumo estimado", color = NH.Muted, fontSize = 12.sp)
                    if (economy != null) {
                        val km = t.distanceM / 1000
                        Text(
                            String.format(Locale.US, "%.1f L", km / economy.kmPerL) + (economy.costPerKm?.let { " · RD$ ${miles(km * it)}" } ?: ""),
                            color = NH.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                        )
                        Text(String.format(Locale.US, "Con tu rendimiento real de %.1f km/L", economy.kmPerL), color = NH.Muted, fontSize = 12.sp)
                    } else Text("Anota dos tanques llenos en Gasolina para estimarlo.", color = NH.Muted, fontSize = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        val reasons = t.scoreReasons.split("|").filter { it.contains(":") }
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
    val charts: @Composable () -> Unit = {
        val route = remember(samples) { samples.filter { it.lat != null && it.lon != null }.map { RoutePoint(it.tripId, it.tMs, it.lat, it.lon, it.gpsSpeedKmh) } }
        if (route.size > 2) {
            RouteMapCard(route, events) { openMap(listOf(id), dateFmt.format(Date(t.startedAt)).replaceFirstChar { c -> c.uppercase() }) }
            Spacer(Modifier.height(10.dp))
        }
        if (samples.size > 2) { SpeedChart(samples, events); Spacer(Modifier.height(10.dp)) }
        Text("Eventos (${events.size})", color = NH.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 8.dp))
        if (events.isEmpty()) Text("Ninguno en este viaje.", color = NH.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp))
        events.forEach { e ->
            TileBox(Modifier.padding(horizontal = 20.dp, vertical = 5.dp).fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(eventIcon(e.type), if (e.severity == "INFO") NH.Steel else NH.Amber, 40)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(eventLabel(e.type), color = NH.Text, fontWeight = FontWeight.SemiBold)
                        val detail = eventDetail(e)
                        Text("${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(e.startMs))} · $detail", color = NH.Muted, fontSize = 13.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    Column(Modifier.fillMaxSize()) {
        topBar()
        if (isWide()) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { summary(); Spacer(Modifier.height(24.dp)) }
                Column(Modifier.weight(1.2f).fillMaxHeight().verticalScroll(rememberScrollState())) { charts() }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                summary(); Spacer(Modifier.height(10.dp)); charts()
            }
        }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false }, containerColor = NH.Tile,
        icon = { IconTile(Icons.Rounded.DeleteOutline, NH.Red, 52) },
        title = { Text("¿Borrar este viaje?") },
        text = { Text("Se borran su ruta, sus eventos y su puntaje. No se puede deshacer.", color = NH.Muted) },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                scope.launch { dao.deleteSamples(id); dao.deleteEvents(id); dao.deleteTrip(id); back() }
            }) { Text("Borrar", color = NH.Red) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
    )
}

/** Speed over time, with event markers. */
@Composable
internal fun SpeedChart(samples: List<Sample>, events: List<Event>) {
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
            // Soft fill under the curve, then the line on top.
            val area = Path().apply {
                addPath(path)
                lineTo(w, h); lineTo(0f, h); close()
            }
            drawPath(area, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(NH.Lime.copy(alpha = 0.28f), Color.Transparent)))
            drawPath(path, NH.Lime, style = Stroke(4f, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            events.forEach { e ->
                val x = ((e.startMs - t0).toFloat() / span * w).coerceIn(0f, w)
                drawCircle(if (e.severity == "INFO") NH.Steel else NH.Amber, 6f, Offset(x, h - 6f))
            }
        }
    }
}

// ---------- Fuel ----------

@Composable
internal fun FuelScreen(dao: DriveDao) {
    val vehicle by live<Vehicle?>("vehicle", null) { dao.vehicleFlow() }
    val v = vehicle ?: return
    val fills by live("fills:${v.id}", emptyList()) { dao.fillsFlow(v.id) }
    val driven by live("driven:${v.id}", 0.0) { dao.totalDistanceFlow(v.id) }
    val economy = remember(fills) { FuelEconomy.average(fills.map { FuelFillIn(it.odometerKm, it.liters, it.fullTank, it.priceTotal) }) }
    var adding by remember { mutableStateOf(false) }
    var editingFill by remember { mutableStateOf<FuelFill?>(null) }
    val scope = rememberCoroutineScope()
    val estOdo = v.odometerStartKm + driven / 1000.0

    LazyVerticalGrid(GridCells.Adaptive(340.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = FULL) { Header("Combustible", "Consumo real con tus tanqueadas", inset = 10) }
        item(span = FULL) {
            Row(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("Rendimiento", economy?.let { String.format(Locale.US, "%.1f", it.kmPerL) } ?: "—", Modifier.weight(1f), "km/L")
                Stat("Costo por km", economy?.costPerKm?.let { String.format(Locale.US, "RD$ %.1f", it) } ?: "—", Modifier.weight(1f), "/km")
            }
        }
        item(span = FULL) {
            Text(
                if (economy == null) "Llena el tanque completo dos veces y anota cada tanqueada: con eso sale tu consumo real, sin OBD."
                else "Medido en ${economy.km.toInt()} km y ${String.format(Locale.US, "%.0f", economy.liters)} L (método tanque lleno a tanque lleno).",
                color = NH.Muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp),
            )
        }
        if (fills.isNotEmpty()) {
            item { FuelSpendCard(fills) }
            item { FuelTankCard(fills) }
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
            TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth(), onClick = { editingFill = f }) {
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
    if (adding) FillDialog(null, estOdo, { adding = false }) { at, odo, liters, price, full ->
        scope.launch { dao.insertFill(FuelFill(0, v.id, at, odo, liters, price, full)) }
        adding = false
    }
    editingFill?.let { f ->
        FillDialog(f, estOdo, { editingFill = null }) { at, odo, liters, price, full ->
            scope.launch { dao.updateFill(f.copy(at = at, odometerKm = odo, liters = liters, priceTotal = price, fullTank = full)) }
            editingFill = null
        }
    }
}

/** A date button that opens the Nighthawk calendar. Past dates and today only. */
@Composable
internal fun DateField(value: Long, onChange: (Long) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Icon(Icons.Rounded.CalendarMonth, null, tint = NH.Lime, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(fullDate.format(Date(value)).replaceFirstChar { it.uppercase() }, color = NH.Text, modifier = Modifier.weight(1f))
        Text("Cambiar", color = NH.Lime, fontSize = 13.sp)
    }
    if (picking) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = localToUtcDay(value),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= localToUtcDay(System.currentTimeMillis())
            },
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onChange(utcDayToLocalNoon(it)) }
                    picking = false
                }) { Text("Listo") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancelar") } },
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

@Composable
internal fun NumberField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun FillDialog(existing: FuelFill?, estOdo: Double, dismiss: () -> Unit, save: (at: Long, odo: Double, liters: Double, price: Double?, full: Boolean) -> Unit) {
    fun num(d: Double?) = d?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: ""
    var at by remember { mutableStateOf(existing?.at ?: System.currentTimeMillis()) }
    var odo by remember { mutableStateOf(existing?.odometerKm?.let(::num) ?: estOdo.toLong().toString()) }
    var liters by remember { mutableStateOf(num(existing?.liters)) }
    var price by remember { mutableStateOf(num(existing?.priceTotal)) }
    var full by remember { mutableStateOf(existing?.fullTank ?: true) }
    val o = odo.replace(",", "").toDoubleOrNull()
    val l = liters.replace(",", ".").toDoubleOrNull()
    AlertDialog(
        onDismissRequest = dismiss, containerColor = NH.Tile,
        icon = { IconTile(Icons.Rounded.LocalGasStation, NH.Lime, 52) },
        title = { Text(if (existing == null) "Tanqueada" else "Editar tanqueada") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("¿Cuándo echaste combustible?", color = NH.Muted, fontSize = 13.sp)
                DateField(at) { at = it }
                NumberField("Odómetro ese día (km)", odo) { odo = it }
                NumberField("Litros", liters) { liters = it }
                NumberField("Total pagado RD$ (opcional)", price) { price = it }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { full = !full }) {
                    Checkbox(full, { full = it }, colors = CheckboxDefaults.colors(checkedColor = NH.Lime, checkmarkColor = NH.Bg))
                    Text("Llené el tanque completo")
                }
                if (existing == null) Text("Odómetro estimado por tus viajes: ${miles(estOdo)} km. Si la anotas otro día, pon el del día que tanqueaste.", color = NH.Muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = o != null && l != null && l > 0, onClick = { save(at, o!!, l!!, price.replace(",", "").toDoubleOrNull(), full) }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancelar") } },
    )
}

// ---------- Maintenance ----------

/** Same look as the selected tab: icon on a soft rounded tile, tinted by state. */
@Composable
internal fun IconTile(icon: ImageVector, tint: Color, size: Int = 48) {
    Box(
        Modifier.size(size.dp).background(tint.copy(alpha = 0.14f), RoundedCornerShape((size * 0.32).dp)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size((size * 0.52).dp)) }
}

internal fun serviceIcon(name: String): ImageVector {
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

internal val fullDate = SimpleDateFormat("EEEE d 'de' MMMM yyyy", Locale("es"))
internal val shortDate = SimpleDateFormat("d MMM yyyy", Locale("es"))

/** The date picker works in UTC midnights; we store local time at noon so the day never shifts. */
internal fun localToUtcDay(ms: Long): Long {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    return java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply {
        clear(); set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}
internal fun utcDayToLocalNoon(utc: Long): Long {
    val u = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = utc }
    return Calendar.getInstance().apply {
        clear(); set(u.get(Calendar.YEAR), u.get(Calendar.MONTH), u.get(Calendar.DAY_OF_MONTH), 12, 0)
    }.timeInMillis
}

internal fun miles(v: Double) = String.format(Locale.US, "%,d", v.toLong())

@Composable
internal fun Chip(label: String, color: Color) {
    Text(
        label, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.background(color.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
internal fun ServiceScreen(dao: DriveDao) {
    val vehicle by live<Vehicle?>("vehicle", null) { dao.vehicleFlow() }
    val v = vehicle ?: return
    val items by live("items:${v.id}", emptyList()) { dao.itemsFlow(v.id) }
    val driven by live("driven:${v.id}", 0.0) { dao.totalDistanceFlow(v.id) }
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
        AlertDialog(
            onDismissRequest = { editing = null }, containerColor = NH.Tile,
            icon = { IconTile(serviceIcon(m.name), NH.Lime, 52) },
            title = { Text(m.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("¿Cuándo se hizo y con cuántos km?", color = NH.Muted)
                    DateField(doneAt) { doneAt = it }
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
internal fun EmptyState(icon: ImageVector, title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        IconTile(icon, NH.Lime, 84)
        Spacer(Modifier.height(18.dp))
        Text(title, color = NH.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(body, color = NH.Muted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

// ---------- Settings ----------

@Composable
internal fun SectionTitle(text: String) {
    Text(text.uppercase(), color = NH.Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp,
        modifier = Modifier.padding(start = 24.dp, top = 18.dp, bottom = 8.dp))
}

@Composable
internal fun SettingRow(
    icon: ImageVector, title: String, subtitle: String?, tint: Color = NH.Lime, enabled: Boolean = true,
    onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().let { if (onClick != null && enabled) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon, if (enabled) tint else NH.Muted, 44)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) NH.Text else NH.Muted, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, color = NH.Muted, fontSize = 13.sp, lineHeight = 17.sp)
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
        else if (onClick != null) Icon(Icons.Rounded.ChevronRight, null, tint = NH.Muted)
    }
}

@Composable
internal fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth()
            .background(NH.Tile, RoundedCornerShape(16.dp)).border(1.dp, NH.Border, RoundedCornerShape(16.dp))
            .padding(vertical = 4.dp),
        content = content,
    )
}

@Composable
internal fun NhSwitch(checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Switch(
        checked = checked, onCheckedChange = onChange, enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = NH.Bg, checkedTrackColor = NH.Lime,
            uncheckedThumbColor = NH.Muted, uncheckedTrackColor = NH.Track, uncheckedBorderColor = NH.Border,
        ),
    )
}

@SuppressLint("MissingPermission")
@Composable
internal fun SettingsScreen(dao: DriveDao) {
    val ctx = LocalContext.current
    val db = remember { DriveDatabase.get(ctx) }
    val scope = rememberCoroutineScope()
    val vehicle by live<Vehicle?>("vehicle", null) { dao.vehicleFlow() }
    val vehicleId = vehicle?.id ?: -1L
    val driven by live("driven:$vehicleId", 0.0) { dao.totalDistanceFlow(vehicleId) }
    var autoLink by remember { mutableStateOf(DrivePrefs.autoWithLink(ctx)) }
    var voice by remember { mutableStateOf(DrivePrefs.voice(ctx)) }
    var btName by remember { mutableStateOf(DrivePrefs.carBtName(ctx)) }
    var btStop by remember { mutableStateOf(DrivePrefs.stopOnBtDisconnect(ctx)) }
    var pickBt by remember { mutableStateOf(false) }
    var editVehicle by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }

    fun toast(msg: String) = android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show()

    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = "Guardando respaldo…"
        scope.launch {
            val msg = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri)!!.use { Backup.export(db, it) }
                }
            }.fold({ "Respaldo guardado: ${it.trips} viajes, ${it.fills} tanqueadas." }, { "No se pudo guardar: ${it.message}" })
            busy = null; toast(msg)
        }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = "Restaurando…"
        scope.launch {
            val msg = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)!!.use { Backup.import(db, it) }
                }
            }.fold({ "Restaurado: ${it.trips} viajes, ${it.fills} tanqueadas, ${it.items} servicios." }, {
                if (it is Backup.BadFile) it.message ?: "Archivo no válido." else "No se pudo restaurar: ${it.message}"
            })
            busy = null; toast(msg)
        }
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val msg = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri)!!.use { TripCsv.export(dao, it) }
                }
            }.fold({ "$it viajes exportados. Ábrelo con Excel o Google Sheets." }, { "No se pudo exportar: ${it.message}" })
            toast(msg)
        }
    }
    val btPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) pickBt = true else toast("Sin el permiso de Bluetooth no puedo ver tu carro.")
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item { Header("Ajustes") }

        item { SectionTitle("Apariencia") }
        item { ThemePicker() }

        item { SectionTitle("Vehículo") }
        item {
            SettingsGroup {
                val v = vehicle
                SettingRow(
                    Icons.Rounded.DirectionsCar, v?.name ?: "—",
                    v?.let { "${it.make} ${it.model} ${it.year} · ${it.engine} · ${it.transmission}" },
                    onClick = { editVehicle = true },
                )
                HorizontalDivider(color = NH.Border, modifier = Modifier.padding(start = 74.dp))
                SettingRow(
                    Icons.Rounded.Speed, "Odómetro",
                    v?.let { "${miles(it.odometerStartKm + driven / 1000)} km · tanque ${it.tankLiters?.let { t -> "${t.toInt()} L" } ?: "—"}" },
                    onClick = { editVehicle = true },
                )
            }
        }

        item { SectionTitle("Viaje automático") }
        item {
            SettingsGroup {
                SettingRow(
                    Icons.Rounded.Link, "Con Nighthawk Link",
                    "Empieza al conectar la pantalla del carro y termina al desconectar.",
                    onClick = { autoLink = !autoLink; DrivePrefs.setAutoWithLink(ctx, autoLink) },
                ) { NhSwitch(autoLink) { autoLink = it; DrivePrefs.setAutoWithLink(ctx, it) } }
                HorizontalDivider(color = NH.Border, modifier = Modifier.padding(start = 74.dp))
                SettingRow(
                    Icons.Rounded.Bluetooth, "Bluetooth del carro",
                    btName?.let { "$it · al conectarse te aviso para iniciar con un toque" } ?: "Elige el Bluetooth del carro para que te avise al encenderlo.",
                    onClick = {
                        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED) pickBt = true
                        else btPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    },
                )
                HorizontalDivider(color = NH.Border, modifier = Modifier.padding(start = 74.dp))
                SettingRow(
                    Icons.Rounded.PowerSettingsNew, "Terminar al apagar el carro",
                    "Cuando el Bluetooth del carro se desconecta, el viaje se cierra solo.",
                    enabled = btName != null,
                    onClick = { btStop = !btStop; DrivePrefs.setStopOnBtDisconnect(ctx, btStop) },
                ) { NhSwitch(btStop, enabled = btName != null) { btStop = it; DrivePrefs.setStopOnBtDisconnect(ctx, it) } }
            }
        }

        item { SectionTitle("Alertas") }
        item {
            SettingsGroup {
                SettingRow(
                    Icons.Rounded.RecordVoiceOver, "Consejos por voz",
                    "Frenadas, arrancadas y ralentí. Máximo uno cada 90 segundos.",
                    onClick = { voice = !voice; DrivePrefs.setVoice(ctx, voice) },
                ) { NhSwitch(voice) { voice = it; DrivePrefs.setVoice(ctx, it) } }
            }
        }

        item { SectionTitle("Tus datos") }
        item {
            SettingsGroup {
                SettingRow(
                    Icons.Rounded.Backup, "Guardar respaldo",
                    "Un archivo con todo: viajes, tanqueadas y mantenimiento. Guárdalo en Drive antes de cambiar de teléfono.",
                    onClick = { saveBackup.launch(Backup.fileName("nighthawk-drive", "json")) },
                )
                HorizontalDivider(color = NH.Border, modifier = Modifier.padding(start = 74.dp))
                SettingRow(
                    Icons.Rounded.SettingsBackupRestore, "Restaurar respaldo",
                    "Reemplaza lo que hay en este teléfono por el archivo.", tint = NH.Amber,
                    onClick = { confirmRestore = true },
                )
                HorizontalDivider(color = NH.Border, modifier = Modifier.padding(start = 74.dp))
                SettingRow(
                    Icons.Rounded.TableChart, "Exportar viajes a Excel",
                    "Un CSV con fecha, km, tiempo, velocidades, puntaje y eventos.", tint = NH.Steel,
                    onClick = { saveCsv.launch(Backup.fileName("nighthawk-viajes", "csv")) },
                )
            }
        }

        item {
            Column(Modifier.fillMaxWidth().padding(top = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("NIGHTHAWK DRIVE", color = NH.Lime, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                Text("Edición CSilvestre · todo se guarda en tu teléfono", color = NH.Muted, fontSize = 12.sp)
            }
        }
    }

    busy?.let {
        Dialog(onDismissRequest = {}) {
            Row(Modifier.background(NH.Tile, RoundedCornerShape(16.dp)).padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = NH.Lime, modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(16.dp))
                Text(it, color = NH.Text)
            }
        }
    }

    if (confirmRestore) AlertDialog(
        onDismissRequest = { confirmRestore = false }, containerColor = NH.Tile,
        icon = { IconTile(Icons.Rounded.SettingsBackupRestore, NH.Amber, 52) },
        title = { Text("¿Restaurar respaldo?") },
        text = { Text("Se borran los viajes, tanqueadas y servicios de este teléfono y se reemplazan por los del archivo. No se puede deshacer.", color = NH.Muted) },
        confirmButton = {
            TextButton(onClick = { confirmRestore = false; openBackup.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }) {
                Text("Elegir archivo", color = NH.Amber)
            }
        },
        dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Cancelar") } },
    )

    if (pickBt) {
        val devices = remember {
            runCatching {
                ctx.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter?.bondedDevices
                    ?.map { (it.name ?: it.address) to it.address }?.sortedBy { it.first.lowercase() }
            }.getOrNull() ?: emptyList()
        }
        AlertDialog(
            onDismissRequest = { pickBt = false }, containerColor = NH.Tile,
            icon = { IconTile(Icons.Rounded.Bluetooth, NH.Lime, 52) },
            title = { Text("Bluetooth del carro") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    if (devices.isEmpty()) Text("No hay equipos emparejados. Empareja el teléfono con el carro primero.", color = NH.Muted)
                    devices.forEach { (name, address) ->
                        val selected = DrivePrefs.carBtAddress(ctx) == address
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                DrivePrefs.setCarBt(ctx, address, name); btName = name; pickBt = false
                            }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected, null, colors = RadioButtonDefaults.colors(selectedColor = NH.Lime))
                            Spacer(Modifier.width(8.dp))
                            Text(name, color = NH.Text)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { DrivePrefs.setCarBt(ctx, null, null); btName = null; pickBt = false }) { Text("Ninguno") }
            },
            dismissButton = { TextButton(onClick = { pickBt = false }) { Text("Cancelar") } },
        )
    }

    if (editVehicle) vehicle?.let { v ->
        var name by remember { mutableStateOf(v.name) }
        var tank by remember { mutableStateOf(v.tankLiters?.toInt()?.toString() ?: "") }
        var odo by remember { mutableStateOf((v.odometerStartKm + driven / 1000).toLong().toString()) }
        AlertDialog(
            onDismissRequest = { editVehicle = false }, containerColor = NH.Tile,
            icon = { IconTile(Icons.Rounded.DirectionsCar, NH.Lime, 52) },
            title = { Text("Tu vehículo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Nombre") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    NumberField("Odómetro actual (km)", odo) { odo = it }
                    NumberField("Tanque (litros)", tank) { tank = it }
                    Text("${v.make} ${v.model} ${v.year} · ${v.engine} · ${v.fuelType}", color = NH.Muted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val k = odo.replace(",", "").toDoubleOrNull()
                    scope.launch {
                        dao.updateVehicle(
                            v.copy(
                                name = name.trim().ifEmpty { v.name },
                                tankLiters = tank.replace(",", ".").toDoubleOrNull() ?: v.tankLiters,
                                odometerStartKm = k?.let { it - driven / 1000 } ?: v.odometerStartKm,
                            ),
                        )
                    }
                    editVehicle = false
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { editVehicle = false }) { Text("Cancelar") } },
        )
    }
}

// ---------- Fuel charts ----------

/** RD$ paid per month, last six months. */
@Composable
internal fun FuelSpendCard(fills: List<FuelFill>) {
    val periods = remember { dev.csilvestre.drive.analysis.Periods() }
    val months = remember { periods.lastMonths(System.currentTimeMillis(), 6) }
    val spend = months.map { m -> fills.filter { it.at in m }.sumOf { it.priceTotal ?: 0.0 } }
    val liters = months.map { m -> fills.filter { it.at in m }.sumOf { it.liters } }
    var sel by remember { mutableStateOf<Int?>(null) }
    val i = sel ?: months.lastIndex
    TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth()) {
        CardTitle("Gasto por mes", Icons.Rounded.Payments)
        Text(months[i].label.replaceFirstChar { it.uppercase() }, color = NH.Muted, fontSize = 12.sp)
        Text("RD$ ${miles(spend[i])}  ·  ${String.format(Locale.US, "%.1f", liters[i])} L", color = NH.Lime, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        val maxV = (spend.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
        Row(Modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            spend.forEachIndexed { k, v ->
                Box(
                    Modifier.weight(1f).fillMaxHeight((v / maxV).toFloat().coerceAtLeast(0.03f))
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (v <= 0) NH.Track else if (k == i) NH.Lime else NH.Lime.copy(alpha = 0.35f))
                        .clickable { sel = k },
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            months.forEachIndexed { k, m -> Text(m.label, color = if (k == i) NH.Lime else NH.Muted, fontSize = 11.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        }
    }
}

/** km/L of each tank (full to full), so you see if the car is drinking more. */
@Composable
internal fun FuelTankCard(fills: List<FuelFill>) {
    val tanks = remember(fills) {
        val sorted = fills.sortedBy { it.odometerKm }
        val out = mutableListOf<Triple<Long, Double, Double>>() // date, km/L, km
        var lastFull: FuelFill? = null
        var liters = 0.0
        for (f in sorted) {
            if (lastFull != null) liters += f.liters
            if (f.fullTank) {
                if (lastFull != null && liters > 0) out += Triple(f.at, (f.odometerKm - lastFull.odometerKm) / liters, f.odometerKm - lastFull.odometerKm)
                lastFull = f; liters = 0.0
            }
        }
        out.takeLast(8)
    }
    val date = SimpleDateFormat("d MMM", Locale("es"))
    TileBox(Modifier.padding(horizontal = 10.dp).fillMaxWidth()) {
        CardTitle("Rendimiento por tanque", Icons.Rounded.Insights, tanks.takeIf { it.size >= 2 }?.let {
            val d = it.last().second - it[it.size - 2].second
            String.format(Locale.US, "%s%.1f km/L vs. el anterior", if (d >= 0) "+" else "", d)
        })
        if (tanks.isEmpty()) {
            Text("Aparece al tener dos tanques llenos anotados.", color = NH.Muted, fontSize = 13.sp)
        } else {
            val maxV = tanks.maxOf { it.second }
            tanks.forEach { (at, kmpl, km) ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(date.format(Date(at)), color = NH.Muted, fontSize = 12.sp, modifier = Modifier.width(52.dp))
                    Box(Modifier.weight(1f).height(18.dp).background(NH.Track, RoundedCornerShape(5.dp))) {
                        Box(Modifier.fillMaxWidth((kmpl / maxV).toFloat()).fillMaxHeight().background(NH.Lime.copy(alpha = 0.8f), RoundedCornerShape(5.dp)))
                    }
                    Text(String.format(Locale.US, " %.1f km/L", kmpl), color = NH.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(84.dp))
                }
            }
            Text("${tanks.size} tanque${if (tanks.size == 1) "" else "s"} medidos · ${miles(tanks.sumOf { it.third })} km", color = NH.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
