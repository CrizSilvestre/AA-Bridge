package dev.csilvestre.drive.car

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import dev.csilvestre.drive.service.LiveTrip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The DRIVE dashboard for the car's wide screen (1920x720 on the UNI-T), drawn by hand so it
 * renders the same at any size and costs the encoder almost nothing. Big glanceable numbers,
 * three columns: speed, the trip, then clock, tip and buttons.
 */
@SuppressLint("ViewConstructor")
class DriveDashView(
    context: Context,
    private val onToggleTrip: () -> Unit,
    /** Null when there is no Android Auto session to go back to. */
    private val onAndroidAuto: (() -> Unit)?,
) : View(context) {

    var live: LiveTrip? = null
        set(v) { field = v; invalidate() }
    var lastScore: Int? = null
    var lastKm: Double? = null
    var weekKm: Double = 0.0
    var weekTrips: Int = 0
    var hasPermission = true
    /** A one-off message (e.g. Android refused to start the trip); shown in the tip card. */
    var notice: String? = null
        set(v) { field = v; invalidate() }

    // The phone's theme (Ajustes → Apariencia), read on every frame.
    private val pal get() = dev.csilvestre.drive.theme.NhThemes.current
    private val bg get() = pal.bg
    private val tile get() = pal.tile
    private val border get() = pal.border
    private val track get() = pal.track
    private val lime get() = pal.accent
    private val steel get() = pal.steel
    private val amber get() = pal.warn
    private val red get() = pal.bad
    private val text get() = pal.text
    private val muted get() = pal.muted

    private val bold = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)

    private data class Button(val rect: RectF, val action: () -> Unit)
    private val buttons = mutableListOf<Button>()
    private var pressed: Button? = null

    private val clockFmt = SimpleDateFormat("HH:mm", Locale.US)
    private val dateFmt = SimpleDateFormat("EEEE d 'de' MMMM", Locale("es"))

    // Redraw twice a second for the clock and trip time; the encoder also wants fresh frames.
    private val ticker = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { invalidate(); ticker.postDelayed(this, 500) }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); ticker.post(tick) }
    override fun onDetachedFromWindow() { ticker.removeCallbacks(tick); super.onDetachedFromWindow() }

    private fun scoreColor(s: Int?) = when {
        s == null -> muted
        s >= 85 -> lime
        s >= 65 -> amber
        else -> red
    }

    private fun txt(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface = medium, align: Paint.Align = Paint.Align.LEFT, spacing: Float = 0f) {
        tp.textSize = size; tp.color = color; tp.typeface = face; tp.textAlign = align; tp.letterSpacing = spacing
        c.drawText(s, x, y, tp)
        tp.letterSpacing = 0f
    }

    private fun roundRect(c: Canvas, r: RectF, color: Int, radius: Float, outline: Int? = border) {
        fill.color = color
        c.drawRoundRect(r, radius, radius, fill)
        if (outline != null) {
            stroke.color = outline; stroke.strokeWidth = 2f; stroke.strokeCap = Paint.Cap.BUTT
            c.drawRoundRect(r, radius, radius, stroke)
            stroke.strokeCap = Paint.Cap.ROUND
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val u = h / 720f
        val pad = 36 * u
        c.drawColor(bg)
        buttons.clear()
        val l = live

        // ---- Column 1: speed gauge ----
        val r = (h - 2 * pad) / 2f * 0.94f
        val cx = pad + r + 8 * u
        val cy = h / 2f + 14 * u
        val arc = RectF(cx - r, cy - r, cx + r, cy + r)
        val speed = l?.speedKmh ?: 0.0
        stroke.strokeWidth = 26 * u
        stroke.color = track
        c.drawArc(arc, 135f, 270f, false, stroke)
        if (l != null) {
            stroke.color = if (speed >= 110) amber else lime
            c.drawArc(arc, 135f, (min(speed, 180.0) / 180.0 * 270.0).toFloat(), false, stroke)
        }
        // Ticks every 20 km/h, labels every 40.
        for (k in 0..9) {
            val a = Math.toRadians(135.0 + k * 30.0)
            val r1 = r - 30 * u
            val r2 = r - (if (k % 2 == 0) 52 else 42) * u
            stroke.strokeWidth = 3 * u; stroke.color = if (k % 2 == 0) muted else border
            c.drawLine(cx + (r1 * cos(a)).toFloat(), cy + (r1 * sin(a)).toFloat(), cx + (r2 * cos(a)).toFloat(), cy + (r2 * sin(a)).toFloat(), stroke)
            if (k % 2 == 0) {
                val r3 = r - 80 * u
                txt(c, "${k * 20}", cx + (r3 * cos(a)).toFloat(), cy + (r3 * sin(a)).toFloat() + 9 * u, 24 * u, muted, align = Paint.Align.CENTER)
            }
        }
        txt(c, if (l != null) "${speed.toInt()}" else "—", cx, cy + 50 * u, 168 * u, text, bold, Paint.Align.CENTER)
        txt(c, "km/h", cx, cy + 100 * u, 30 * u, muted, align = Paint.Align.CENTER)
        // GPS state under the gauge opening.
        val gpsColor = when { l == null -> muted; l.gpsOk -> lime; else -> amber }
        fill.color = gpsColor
        c.drawCircle(cx - 52 * u, cy + r * 0.80f - 8 * u, 7 * u, fill)
        txt(c, when { l == null -> "Sin viaje"; l.gpsOk -> "GPS activo"; else -> "Buscando GPS" }, cx - 38 * u, cy + r * 0.80f, 24 * u, muted)

        // ---- Column 3 bounds (right): clock, tip, buttons ----
        val rightW = w * 0.27f
        val rx0 = w - pad - rightW
        // ---- Column 2 (middle): the trip ----
        val mx0 = cx + r + 56 * u
        val mx1 = rx0 - 40 * u
        txt(c, "NIGHTHAWK DRIVE", mx0, pad + 26 * u, 24 * u, lime, bold, spacing = 0.18f)
        val status = if (l != null) "En viaje · ${fmtDur(System.currentTimeMillis() - l.startedAt)}" else "Listo para salir"
        txt(c, status, mx0, pad + 76 * u, 44 * u, text, bold)

        val ringR = 118 * u
        val rcx = mx0 + ringR + 10 * u
        val rcy = pad + 120 * u + ringR + 20 * u
        val score = if (l != null) l.score else lastScore
        stroke.strokeWidth = 20 * u
        stroke.color = track
        val ring = RectF(rcx - ringR, rcy - ringR, rcx + ringR, rcy + ringR)
        c.drawArc(ring, 135f, 270f, false, stroke)
        if (score != null) {
            stroke.color = scoreColor(score)
            c.drawArc(ring, 135f, score / 100f * 270f, false, stroke)
        }
        txt(c, score?.toString() ?: "—", rcx, rcy + 30 * u, 92 * u, text, bold, Paint.Align.CENTER)
        txt(c, if (l != null) "puntaje" else "último viaje", rcx, rcy + 72 * u, 24 * u, muted, align = Paint.Align.CENTER)

        // Stat tiles to the right of the ring.
        val tx0 = rcx + ringR + 36 * u
        val tileH = 88 * u
        val gap = 14 * u
        val stats = if (l != null) listOf(
            "Distancia" to "${fmtKm(l.distanceM)} km",
            "Eventos" to "${l.events}",
            "Ralentí" to fmtDur(l.idleMs),
        ) else listOf(
            "Último viaje" to (lastKm?.let { "${fmtKm(it)} km" } ?: "—"),
            "Últimos 7 días" to "${fmtKm(weekKm)} km · $weekTrips",
            "Motor (OBD)" to "Sin adaptador",
        )
        stats.forEachIndexed { i, (label, value) ->
            val top = rcy - ringR - 6 * u + i * (tileH + gap)
            val rr = RectF(tx0, top, mx1, top + tileH)
            roundRect(c, rr, tile, 18 * u)
            txt(c, label, rr.left + 22 * u, rr.top + 32 * u, 22 * u, muted)
            txt(c, value, rr.left + 22 * u, rr.top + 72 * u, 36 * u, text, bold)
        }

        // Accel bar across the bottom of the middle column.
        val by = h - pad - 54 * u
        val bar = RectF(mx0, by, mx1, by + 24 * u)
        roundRect(c, bar, track, 12 * u, null)
        if (l != null) {
            val g = l.accelG
            val v = (g / 0.5).coerceIn(-1.0, 1.0).toFloat()
            val mid = bar.centerX()
            val end = mid + v * bar.width() / 2f
            fill.color = when {
                g >= 0.30 || g <= -0.35 -> red
                g >= 0.18 || g <= -0.22 -> amber
                else -> lime
            }
            val left = min(mid, end); val right = maxOf(mid, end).coerceAtLeast(left + 6 * u)
            c.drawRoundRect(RectF(left, bar.top, right, bar.bottom), 12 * u, 12 * u, fill)
        }
        stroke.strokeWidth = 3 * u; stroke.color = muted
        c.drawLine(bar.centerX(), bar.top - 6 * u, bar.centerX(), bar.bottom + 6 * u, stroke)
        txt(c, "Frenando", bar.left, bar.bottom + 36 * u, 22 * u, muted)
        txt(c, "Acelerando", bar.right, bar.bottom + 36 * u, 22 * u, muted, align = Paint.Align.RIGHT)

        // ---- Column 3 ----
        val now = Date()
        txt(c, clockFmt.format(now), w - pad, pad + 78 * u, 92 * u, text, bold, Paint.Align.RIGHT)
        txt(c, dateFmt.format(now).replaceFirstChar { it.uppercase() }, w - pad, pad + 118 * u, 24 * u, muted, align = Paint.Align.RIGHT)

        val tipText = notice ?: when {
            !hasPermission -> "Abre Nighthawk Drive en el teléfono y permite la ubicación para registrar viajes."
            l?.lastTip != null -> l.lastTip
            l != null -> "Manejo suave y constante: así se gana puntaje y se ahorra combustible."
            else -> "Pulsa Iniciar viaje. Si lo activaste en Ajustes, empieza solo al conectar el carro."
        }
        val btnH = 96 * u
        val btnGap = 16 * u
        val nButtons = if (onAndroidAuto != null) 2 else 1
        val buttonsTop = h - pad - nButtons * btnH - (nButtons - 1) * btnGap
        val tipTop = pad + 150 * u
        val tipRect = RectF(rx0, tipTop, w - pad, buttonsTop - 22 * u)
        if (tipRect.height() > 80 * u) {
            roundRect(c, tipRect, tile, 18 * u)
            fill.color = if (notice != null) amber else lime
            c.drawRoundRect(RectF(tipRect.left, tipRect.top + 18 * u, tipRect.left + 6 * u, tipRect.bottom - 18 * u), 3 * u, 3 * u, fill)
            tp.textSize = 28 * u; tp.color = text; tp.typeface = medium; tp.textAlign = Paint.Align.LEFT
            val inner = (tipRect.width() - 52 * u).toInt().coerceAtLeast(1)
            val layout = StaticLayout.Builder.obtain(tipText, 0, tipText.length, tp, inner)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(6 * u, 1f)
                .setMaxLines(((tipRect.height() - 40 * u) / (40 * u)).toInt().coerceAtLeast(1))
                .setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            c.save()
            c.translate(tipRect.left + 30 * u, tipRect.top + (tipRect.height() - layout.height) / 2f)
            layout.draw(c)
            c.restore()
        }

        var bTop = buttonsTop
        val tripBtn = RectF(rx0, bTop, w - pad, bTop + btnH)
        val recording = l != null
        drawButton(c, tripBtn, if (recording) "Terminar viaje" else "Iniciar viaje", primary = !recording, u = u)
        buttons += Button(tripBtn, onToggleTrip)
        if (onAndroidAuto != null) {
            bTop += btnH + btnGap
            val aaBtn = RectF(rx0, bTop, w - pad, bTop + btnH)
            drawButton(c, aaBtn, "Android Auto", primary = false, u = u)
            buttons += Button(aaBtn, onAndroidAuto)
        }
    }

    private fun drawButton(c: Canvas, r: RectF, label: String, primary: Boolean, u: Float) {
        val isPressed = pressed?.rect == r
        val color = when {
            primary && isPressed -> pal.accentDeep
            primary -> lime
            isPressed -> border
            else -> track
        }
        roundRect(c, r, color, r.height() / 2f, if (primary) null else border)
        txt(c, label, r.centerX(), r.centerY() + 13 * u, 36 * u, if (primary) bg else text, bold, Paint.Align.CENTER)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = buttons.firstOrNull { it.rect.contains(e.x, e.y) }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val b = pressed
                pressed = null
                invalidate()
                if (b != null && b.rect.contains(e.x, e.y)) { notice = null; b.action() }
                return true
            }
            MotionEvent.ACTION_CANCEL -> { pressed = null; invalidate(); return true }
        }
        return true
    }

    private fun fmtKm(m: Double) = String.format(Locale.US, if (m < 100_000) "%.1f" else "%.0f", m / 1000)
    private fun fmtDur(ms: Long): String {
        val m = ms / 60_000
        return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
    }
}
