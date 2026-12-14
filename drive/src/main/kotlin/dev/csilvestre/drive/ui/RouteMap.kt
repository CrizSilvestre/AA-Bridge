package dev.csilvestre.drive.ui

import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.csilvestre.drive.data.DriveDao
import dev.csilvestre.drive.data.Event
import dev.csilvestre.drive.data.RoutePoint
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.overlay.TilesOverlay
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Esri's dark grey canvas: a map drawn dark on purpose (CARTO's now needs a key, and a light map
 * turned dark by inverting looked muddy). Base and street names come as two layers, z/y/x order.
 */
private class EsriCanvas(name: String, layer: String, ext: String) : OnlineTileSourceBase(
    name, 1, 16, 256, ext,
    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/$layer/MapServer/tile/"),
    "© Esri · OpenStreetMap",
) {
    override fun getTileURLString(index: Long): String =
        baseUrl + MapTileIndex.getZoom(index) + "/" + MapTileIndex.getY(index) + "/" + MapTileIndex.getX(index)
}
private val DARK_BASE = EsriCanvas("NighthawkDarkBase", "World_Dark_Gray_Base", "")
private val DARK_LABELS = EsriCanvas("NighthawkDarkLabels", "World_Dark_Gray_Reference", "")

/** Pulls Esri's grey down to the theme's near-black, so the map sits in the card like the rest. */
private fun themedDark(bg: Color): android.graphics.ColorMatrixColorFilter {
    val k = 0.62f
    val r = bg.red * 255 * 0.9f; val g = bg.green * 255 * 0.9f; val b = bg.blue * 255 * 0.9f
    return android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix(floatArrayOf(
        k, 0f, 0f, 0f, r - 8f,
        0f, k, 0f, 0f, g - 8f,
        0f, 0f, k, 0f, b - 8f,
        0f, 0f, 0f, 1f, 0f,
    )))
}

/** Steel crawling in town, lime at normal speed, amber from 110 km/h: the same as the legend. */
internal fun speedColor(kmh: Double?): Color = when {
    kmh == null || kmh < 30 -> NH.Steel
    kmh >= 110 -> NH.Amber
    else -> NH.Lime
}

/** At most [max] points per route: enough for the shape, light enough for a year of trips. */
internal fun thin(points: List<RoutePoint>, max: Int): List<RoutePoint> {
    if (points.size <= max) return points
    val step = points.size.toDouble() / max
    return List(max) { points[(it * step).toInt()] } + points.last()
}

private fun dot(fill: Color, sizePx: Int, ring: Color = NH.Bg) = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(fill.toArgb())
    setStroke((sizePx / 4.5f).toInt().coerceAtLeast(2), ring.toArgb())
    setSize(sizePx, sizePx)
}

/**
 * An event on the map: a coloured disc with the event's own icon (the same as in the list), a
 * dark ring so it reads over the route, and a soft halo. Big enough to see and to tap.
 */
private fun badge(ctx: android.content.Context, icon: Painter, color: Color, density: Float, dp: Int = 30): android.graphics.drawable.BitmapDrawable {
    val px = (dp * density).toInt()
    val bmp = ImageBitmap(px, px)
    CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(bmp), Size(px.toFloat(), px.toFloat())) {
        val r = size.minDimension / 2
        drawCircle(color.copy(alpha = 0.22f), r)
        drawCircle(NH.Bg, r * 0.80f)
        drawCircle(color, r * 0.68f)
        inset(r * 0.52f) { with(icon) { draw(size, colorFilter = ColorFilter.tint(Color(0xFF15110A))) } }
    }
    return android.graphics.drawable.BitmapDrawable(ctx.resources, bmp.asAndroidBitmap())
}

private val EVENT_TYPES = listOf("HARSH_BRAKE", "HARSH_ACCEL", "HARSH_CORNER", "OVERSPEED", "LONG_IDLE")

/**
 * Routes on a dark street map. Offline the tiles simply don't load and the routes are drawn over
 * a dark grid, so it still works without signal.
 */
@Composable
internal fun RouteMap(
    routes: List<List<RoutePoint>>,
    events: List<Event>,
    modifier: Modifier = Modifier,
    interactive: Boolean,
    onEvent: (Event) -> Unit = {},
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val corner = if (interactive) 0f else 12f * density
    val icons = EVENT_TYPES.associateWith { rememberVectorPainter(eventIcon(it)) }
    Box(modifier) {
        AndroidView(
            modifier = Modifier.matchParentSize(),
            factory = {
                Configuration.getInstance().apply {
                    userAgentValue = ctx.packageName
                    osmdroidBasePath = File(ctx.cacheDir, "osmdroid")
                    osmdroidTileCache = File(ctx.cacheDir, "osmdroid/tiles")
                }
                val mapView = MapView(ctx).apply {
                    setTileSource(DARK_BASE)
                    // Street names on top, as their own layer (kept out of the colour filter so they stay crisp).
                    overlayManager.add(0, TilesOverlay(MapTileProviderBasic(ctx, DARK_LABELS), ctx).apply {
                        loadingBackgroundColor = android.graphics.Color.TRANSPARENT
                        loadingLineColor = android.graphics.Color.TRANSPARENT
                    })
                    setMultiTouchControls(interactive)
                    zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                    isTilesScaledToDpi = true
                    isVerticalMapRepetitionEnabled = false
                    minZoomLevel = 3.0
                    maxZoomLevel = 19.0
                    overlayManager.tilesOverlay.loadingBackgroundColor = NH.Bg.toArgb()
                    overlayManager.tilesOverlay.loadingLineColor = NH.Track.toArgb()
                    setBackgroundColor(NH.Bg.toArgb())
                    if (!interactive) setOnTouchListener { _, _ -> true }
                }
                // Compose doesn't clip Android views to their box, and the map paints tiles past its
                // edges. A plain container that clips (with rounded corners) keeps it inside its card.
                android.widget.FrameLayout(ctx).apply {
                    clipChildren = true
                    clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, corner)
                        }
                    }
                    addView(mapView, android.widget.FrameLayout.LayoutParams(-1, -1))
                }
            },
            update = { box ->
                val map = box.getChildAt(0) as MapView
                map.overlayManager.tilesOverlay.setColorFilter(themedDark(NH.Bg))
                map.overlayManager.tilesOverlay.loadingBackgroundColor = NH.Bg.toArgb()
                map.overlayManager.tilesOverlay.loadingLineColor = NH.Track.toArgb()
                // Keep the street-name layer, rebuild everything we draw.
                map.overlays.removeAll { it !is TilesOverlay }
                val all = mutableListOf<GeoPoint>()
                val routeWidth = (if (routes.size > 1) 2.5f else 3.5f) * density
                routes.forEach { pts ->
                    if (pts.size < 2) return@forEach
                    val geo = pts.map { GeoPoint(it.lat!!, it.lon!!) }
                    all += geo
                    // Soft glow under the line.
                    map.overlays += Polyline(map).apply {
                        setPoints(geo)
                        outlinePaint.color = NH.Lime.copy(alpha = 0.14f).toArgb()
                        outlinePaint.strokeWidth = routeWidth * 2.4f
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                        outlinePaint.strokeJoin = Paint.Join.ROUND
                        isEnabled = true
                        infoWindow = null
                    }
                    // Then the line, one piece per colour run.
                    var runStart = 0
                    for (i in 1..pts.size) {
                        val end = i == pts.size || speedColor(pts[i].gpsSpeedKmh) != speedColor(pts[runStart].gpsSpeedKmh)
                        if (end) {
                            val seg = geo.subList(runStart, minOf(i + 1, geo.size))
                            if (seg.size >= 2) map.overlays += Polyline(map).apply {
                                setPoints(seg)
                                outlinePaint.color = speedColor(pts[runStart].gpsSpeedKmh).toArgb()
                                outlinePaint.strokeWidth = routeWidth
                                outlinePaint.strokeCap = Paint.Cap.ROUND
                                outlinePaint.strokeJoin = Paint.Join.ROUND
                                infoWindow = null
                            }
                            runStart = i
                        }
                    }
                }
                if (routes.size == 1) routes.first().takeIf { it.size >= 2 }?.let { pts ->
                    listOf(pts.first() to NH.Steel, pts.last() to NH.Lime).forEach { (p, c) ->
                        map.overlays += Marker(map).apply {
                            position = GeoPoint(p.lat!!, p.lon!!)
                            icon = dot(c, (16 * density).toInt())
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                            infoWindow = null
                            setOnMarkerClickListener { _, _ -> true }
                        }
                    }
                }
                events.filter { it.lat != null && it.lon != null }.forEach { e ->
                    map.overlays += Marker(map).apply {
                        position = GeoPoint(e.lat!!, e.lon!!)
                        val c = if (e.severity == "INFO") NH.Steel else NH.Amber
                        icon = badge(ctx, icons[e.type] ?: icons.getValue("HARSH_BRAKE"), c, density, if (interactive) 34 else 28)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        infoWindow = null
                        setOnMarkerClickListener { _, _ -> onEvent(e); true }
                    }
                }
                // Frame the routes once per data set, so zooming in and tapping an event doesn't snap back.
                if (all.isNotEmpty() && map.tag !== routes) {
                    map.tag = routes
                    val box = BoundingBox.fromGeoPointsSafe(all).increaseByScale(1.15f)
                    val fit = {
                        if (box.latitudeSpan < 1e-4 && box.longitudeSpanWithDateLine < 1e-4) {
                            map.controller.setZoom(16.0); map.controller.setCenter(box.centerWithDateLine)
                        } else map.zoomToBoundingBox(box, false, (24 * density).toInt())
                    }
                    if (map.width > 0) fit() else map.addOnFirstLayoutListener { _, _, _, _, _ -> fit() }
                }
                map.invalidate()
            },
            onRelease = { (it.getChildAt(0) as MapView).onDetach() },
        )
        // The tile licence asks for this credit wherever the map shows.
        Text(
            "© Esri · OpenStreetMap", color = NH.Muted, fontSize = 9.sp,
            modifier = Modifier.align(Alignment.BottomEnd).background(NH.Bg.copy(alpha = 0.7f), RoundedCornerShape(topStart = 6.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun MapLegend(modifier: Modifier = Modifier, single: Boolean) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        @Composable fun item(c: Color, label: String) {
            Box(Modifier.size(8.dp).background(c, CircleShape)); Text(" $label   ", color = NH.Muted, fontSize = 11.sp)
        }
        item(NH.Steel, "< 30 km/h"); item(NH.Lime, "normal"); item(NH.Amber, "≥ 110")
        if (single) {
            Box(Modifier.size(14.dp).background(NH.Amber, CircleShape), contentAlignment = Alignment.Center) {
                Icon(androidx.compose.material.icons.Icons.Rounded.Warning, null, tint = Color(0xFF15110A), modifier = Modifier.size(9.dp))
            }
            Text(" evento", color = NH.Muted, fontSize = 11.sp)
        }
    }
}

/** Card version inside the trip detail: tap to open the map full screen. */
@Composable
internal fun RouteMapCard(route: List<RoutePoint>, events: List<Event>, open: () -> Unit) {
    TileBox(Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ruta", color = NH.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            MapLegend(single = true)
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(240.dp).background(NH.Bg, RoundedCornerShape(12.dp))) {
            RouteMap(listOf(route), events, Modifier.matchParentSize(), interactive = false)
            // Catches the tap (the map itself is not interactive here, so the page scrolls freely).
            Box(Modifier.matchParentSize().clickable(onClick = open))
            Row(
                Modifier.align(Alignment.TopEnd).padding(8.dp).background(NH.Bg.copy(alpha = 0.8f), RoundedCornerShape(50))
                    .border(1.dp, NH.Border, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.OpenInFull, null, tint = NH.Lime, modifier = Modifier.size(14.dp))
                Text(" Abrir mapa", color = NH.Text, fontSize = 12.sp)
            }
        }
    }
}

/** Full-screen map for one trip or every trip of a period. */
@Composable
internal fun MapScreen(dao: DriveDao, tripIds: List<Long>, title: String, close: () -> Unit) {
    BackHandler(onBack = close)
    var routes by remember { mutableStateOf<List<List<RoutePoint>>>(emptyList()) }
    var events by remember { mutableStateOf<List<Event>>(emptyList()) }
    var selected by remember { mutableStateOf<Event?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(tripIds) {
        val perTrip = if (tripIds.size > 1) (20_000 / tripIds.size).coerceIn(150, 1500) else 5000
        routes = tripIds.map { thin(dao.route(it), perTrip) }
        events = if (tripIds.size == 1) dao.events(tripIds.first()) else emptyList()
        loading = false
    }
    Box(Modifier.fillMaxSize().background(NH.Bg)) {
        if (!loading) RouteMap(routes, events, Modifier.fillMaxSize(), interactive = true) { selected = it }
        Row(
            Modifier.fillMaxWidth().background(NH.Bg.copy(alpha = 0.85f)).padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", tint = NH.Text) }
            Column(Modifier.weight(1f)) {
                Text(title, color = NH.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(
                    if (tripIds.size == 1) "Toca un punto ámbar para ver el evento" else "${tripIds.size} viajes",
                    color = NH.Muted, fontSize = 12.sp,
                )
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp)) {
            selected?.let { e ->
                Row(
                    Modifier.fillMaxWidth().background(NH.Tile, RoundedCornerShape(16.dp)).border(1.dp, NH.Border, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconTile(eventIcon(e.type), if (e.severity == "INFO") NH.Steel else NH.Amber, 44)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(eventLabel(e.type), color = NH.Text, fontWeight = FontWeight.SemiBold)
                        Text("${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(e.startMs))} · ${eventDetail(e)}", color = NH.Muted, fontSize = 13.sp)
                    }
                    IconButton(onClick = { selected = null }) { Icon(Icons.Rounded.Close, "Cerrar", tint = NH.Muted) }
                }
                Spacer(Modifier.height(10.dp))
            }
            MapLegend(
                Modifier.background(NH.Bg.copy(alpha = 0.85f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
                single = tripIds.size == 1,
            )
        }
    }
}
