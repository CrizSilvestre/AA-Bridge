package dev.csilvestre.drive.analysis

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Pure-Kotlin driving analysis: no Android types, so all of it is unit-tested on the JVM.
 *
 * Phone mode inputs:
 *  - GPS fixes (~1 Hz): position and Doppler speed. Longitudinal acceleration comes from the
 *    speed change between fixes, which does not depend on how the phone sits in its mount.
 *  - Yaw rate: the gyroscope projected onto gravity (the vertical axis), so it also does not
 *    depend on mounting. Lateral acceleration = speed x yaw rate.
 * OBD mode will add RPM, coolant, load and so on to the same samples later.
 */

const val G = 9.80665

enum class EventType { HARSH_ACCEL, HARSH_BRAKE, HARSH_CORNER, LONG_IDLE, OVERSPEED }

enum class Severity { INFO, CAUTION, WARNING, CRITICAL }

/** Where a number came from. A trip never shows an estimate as a measurement. */
enum class DataKind { MEASURED, CALCULATED, ESTIMATED, NONE }

/**
 * Thresholds are per vehicle profile, never universal. Defaults are conservative
 * values for a passenger SUV; calibration from real trips can tune them later.
 */
data class DriveThresholds(
    val harshAccelG: Double = 0.30,
    val harshBrakeG: Double = 0.35,
    val harshCornerG: Double = 0.35,
    /** Each fix stands for ~1 s, so 1500 needs two fixes in a row: one noisy fix doesn't count. */
    val sustainMs: Long = 1500,
    val idleSpeedKmh: Double = 2.0,
    val longIdleMs: Long = 60_000,
    val overspeedKmh: Double = 110.0,
    val overspeedMs: Long = 20_000,
)

data class GpsFix(val tMs: Long, val lat: Double, val lon: Double, val speedKmh: Double, val accuracyM: Float = 5f, val altM: Double? = null)

data class DriveEvent(
    val type: EventType,
    val startMs: Long,
    val durationMs: Long,
    val peak: Double,
    val severity: Severity,
)

fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2) * sin(dLat / 2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * r * asin(sqrt(min(1.0, a)))
}

/**
 * Turns the GPS and yaw streams into events. Feed fixes in time order; [onEvent] fires when an
 * event ends (so its duration and peak are known), except idle, which also fires once when it
 * crosses the threshold, so the driver can be told while it is happening.
 */
class EventDetector(
    private val th: DriveThresholds = DriveThresholds(),
    private val onEvent: (DriveEvent) -> Unit,
    private val onIdleNow: (Long) -> Unit = {},
) {
    private var last: GpsFix? = null
    /** Smoothed longitudinal acceleration in g. */
    var accelG = 0.0
        private set
    var lateralG = 0.0
        private set
    private var yawRate = 0.0

    private class Run(val type: EventType, val startMs: Long, var peak: Double, var lastMs: Long)
    private var accelRun: Run? = null
    private var cornerRun: Run? = null
    private var idleStart: Long? = null
    private var idleAnnounced = false
    private var overStart: Long? = null
    private var overPeak = 0.0

    /** Latest yaw rate in rad/s around the vertical axis (from the gyroscope). */
    fun onYawRate(radPerS: Double) {
        yawRate = radPerS
    }

    fun onFix(fix: GpsFix) {
        val prev = last
        last = fix
        if (prev == null) return
        val dt = (fix.tMs - prev.tMs) / 1000.0
        if (dt <= 0.2 || dt > 5.0) return // duplicate or a gap: no reliable derivative

        val raw = ((fix.speedKmh - prev.speedKmh) / 3.6) / dt / G
        // Light smoothing: GPS speed is already filtered, heavy smoothing would hide real braking.
        accelG = accelG * 0.3 + raw * 0.7
        lateralG = (fix.speedKmh / 3.6) * yawRate / G

        trackAccel(fix.tMs)
        trackCorner(fix.tMs, fix.speedKmh)
        trackIdle(fix.tMs, fix.speedKmh)
        trackOverspeed(fix.tMs, fix.speedKmh)
    }

    private fun trackAccel(t: Long) {
        val type = when {
            accelG >= th.harshAccelG -> EventType.HARSH_ACCEL
            accelG <= -th.harshBrakeG -> EventType.HARSH_BRAKE
            else -> null
        }
        val run = accelRun
        if (type != null && run?.type == type) {
            run.peak = max(run.peak, abs(accelG)); run.lastMs = t
        } else {
            run?.let { finish(it, if (it.type == EventType.HARSH_ACCEL) th.harshAccelG else th.harshBrakeG) }
            accelRun = type?.let { Run(it, t, abs(accelG), t) }
        }
    }

    private fun trackCorner(t: Long, speedKmh: Double) {
        val hard = speedKmh > 15 && abs(lateralG) >= th.harshCornerG
        val run = cornerRun
        if (hard && run != null) {
            run.peak = max(run.peak, abs(lateralG)); run.lastMs = t
        } else if (hard) {
            cornerRun = Run(EventType.HARSH_CORNER, t, abs(lateralG), t)
        } else if (run != null) {
            finish(run, th.harshCornerG); cornerRun = null
        }
    }

    private fun finish(run: Run, threshold: Double) {
        // Each fix over threshold stands for about one second of driving.
        val duration = run.lastMs - run.startMs + 1000L
        if (duration < th.sustainMs) return
        onEvent(DriveEvent(run.type, run.startMs, duration, run.peak, gSeverity(run.peak, threshold)))
    }

    private fun gSeverity(peak: Double, threshold: Double) = when {
        peak >= threshold * 1.8 -> Severity.WARNING
        peak >= threshold * 1.3 -> Severity.CAUTION
        else -> Severity.INFO
    }

    private fun trackIdle(t: Long, speedKmh: Double) {
        if (speedKmh < th.idleSpeedKmh) {
            val s = idleStart ?: t.also { idleStart = it }
            if (!idleAnnounced && t - s >= th.longIdleMs) {
                idleAnnounced = true
                onIdleNow(t - s)
            }
        } else {
            endIdle(t)
        }
    }

    private fun endIdle(t: Long) {
        val s = idleStart ?: return
        idleStart = null
        idleAnnounced = false
        val d = t - s
        if (d >= th.longIdleMs) {
            val sev = if (d >= th.longIdleMs * 5) Severity.CAUTION else Severity.INFO
            onEvent(DriveEvent(EventType.LONG_IDLE, s, d, d / 1000.0, sev))
        }
    }

    private fun trackOverspeed(t: Long, speedKmh: Double) {
        if (speedKmh > th.overspeedKmh) {
            if (overStart == null) { overStart = t; overPeak = speedKmh } else overPeak = max(overPeak, speedKmh)
        } else {
            endOverspeed(t)
        }
    }

    private fun endOverspeed(t: Long) {
        val s = overStart ?: return
        overStart = null
        val d = t - s
        if (d >= th.overspeedMs) {
            val sev = if (overPeak > th.overspeedKmh + 20) Severity.WARNING else Severity.CAUTION
            onEvent(DriveEvent(EventType.OVERSPEED, s, d, overPeak, sev))
        }
    }

    /** Closes anything still open when the trip ends. */
    fun flush(tMs: Long) {
        accelRun?.let { finish(it, if (it.type == EventType.HARSH_ACCEL) th.harshAccelG else th.harshBrakeG) }
        accelRun = null
        cornerRun?.let { finish(it, th.harshCornerG) }
        cornerRun = null
        endIdle(tMs)
        endOverspeed(tMs)
    }
}

/** Running totals for one trip. */
class TripAccumulator(private val th: DriveThresholds = DriveThresholds()) {
    var distanceM = 0.0; private set
    var movingMs = 0L; private set
    var idleMs = 0L; private set
    var maxSpeedKmh = 0.0; private set
    var startMs: Long? = null; private set
    var endMs: Long? = null; private set
    private var last: GpsFix? = null
    /** Cruise speed spread: std-dev of speed in 30 s windows above 40 km/h. */
    private val window = ArrayDeque<Double>()
    private var windowStart = 0L
    private val cruiseSpreads = mutableListOf<Double>()
    private var overspeedMs = 0L

    val durationMs get() = ((endMs ?: 0) - (startMs ?: 0)).coerceAtLeast(0)
    val avgMovingKmh get() = if (movingMs > 0) distanceM / 1000.0 / (movingMs / 3_600_000.0) else 0.0
    val cruiseSpreadKmh get() = if (cruiseSpreads.isEmpty()) 0.0 else cruiseSpreads.average()
    val overspeedFraction get() = if (durationMs > 0) overspeedMs.toDouble() / durationMs else 0.0

    fun onFix(fix: GpsFix) {
        if (startMs == null) startMs = fix.tMs
        endMs = fix.tMs
        val prev = last
        last = fix
        maxSpeedKmh = max(maxSpeedKmh, fix.speedKmh)
        if (prev == null) return
        val dt = fix.tMs - prev.tMs
        if (dt <= 0 || dt > 10_000) return
        // Ignore jitter while parked: GPS wanders a few metres even when still.
        if (fix.speedKmh >= th.idleSpeedKmh || prev.speedKmh >= th.idleSpeedKmh) {
            val d = haversineM(prev.lat, prev.lon, fix.lat, fix.lon)
            if (d < 200) distanceM += d
            movingMs += dt
        } else {
            idleMs += dt
        }
        if (fix.speedKmh > th.overspeedKmh) overspeedMs += dt
        trackCruise(fix)
    }

    private fun trackCruise(fix: GpsFix) {
        if (fix.speedKmh < 40) { window.clear(); windowStart = fix.tMs; return }
        if (window.isEmpty()) windowStart = fix.tMs
        window.addLast(fix.speedKmh)
        if (fix.tMs - windowStart >= 30_000 && window.size >= 10) {
            val mean = window.average()
            cruiseSpreads += sqrt(window.sumOf { (it - mean) * (it - mean) } / window.size)
            window.clear()
            windowStart = fix.tMs
        }
    }
}

/** Inputs to the score, so it can be recomputed and tested without a live trip. */
data class TripSummary(
    val distanceKm: Double,
    val durationMs: Long,
    val idleMs: Long,
    val harshAccels: Int,
    val harshBrakes: Int,
    val harshCorners: Int,
    val cruiseSpreadKmh: Double,
    val overspeedFraction: Double,
)

data class ScoreBreakdown(val score: Int, val reasons: List<Pair<String, Int>>)

/**
 * Fuel Efficiency Score, 0-100. Starts at 100; penalties are normalised per 10 km so a long
 * trip is not punished for being long. Each reason is kept so the app can say what cost points.
 */
object FuelEfficiencyScore {
    fun compute(s: TripSummary): ScoreBreakdown {
        val per10 = 10.0 / max(s.distanceKm, 2.0) // short trips: treat as at least 2 km
        val reasons = mutableListOf<Pair<String, Int>>()
        fun take(label: String, pts: Double, cap: Int) {
            val p = min(pts, cap.toDouble()).toInt()
            if (p > 0) reasons += label to p
        }
        take("Aceleraciones bruscas", s.harshAccels * 5 * per10, 30)
        take("Frenadas bruscas", s.harshBrakes * 4 * per10, 25)
        take("Curvas bruscas", s.harshCorners * 2 * per10, 10)
        val idlePct = if (s.durationMs > 0) s.idleMs * 100.0 / s.durationMs else 0.0
        // Some idle is traffic lights; only the share above 15 % counts.
        take("Tiempo en ralentí", (idlePct - 15).coerceAtLeast(0.0) * 0.6, 20)
        // 3 km/h of spread is steady cruising; 12+ is surging.
        take("Velocidad irregular", (s.cruiseSpreadKmh - 3).coerceAtLeast(0.0) * 1.6, 15)
        take("Velocidad alta sostenida", s.overspeedFraction * 100 * 0.5, 15)
        val score = (100 - reasons.sumOf { it.second }).coerceIn(0, 100)
        return ScoreBreakdown(score, reasons.sortedByDescending { it.second })
    }
}

/**
 * Real consumption from fill-ups (full-tank method): km between two full fills divided by the
 * litres put in at the second one plus any partial fills in between.
 */
data class FuelFillIn(val odometerKm: Double, val liters: Double, val fullTank: Boolean, val priceTotal: Double? = null)

data class Economy(val kmPerL: Double, val km: Double, val liters: Double, val costPerKm: Double?)

object FuelEconomy {
    /** Fills sorted by odometer. Returns one entry per full-to-full span. */
    fun spans(fills: List<FuelFillIn>): List<Economy> {
        val sorted = fills.sortedBy { it.odometerKm }
        val out = mutableListOf<Economy>()
        var lastFull: FuelFillIn? = null
        var liters = 0.0
        var cost = 0.0
        var costKnown = true
        for (f in sorted) {
            if (lastFull != null) {
                liters += f.liters
                if (f.priceTotal == null) costKnown = false else cost += f.priceTotal
            }
            if (f.fullTank) {
                val lf = lastFull
                if (lf != null && liters > 0) {
                    val km = f.odometerKm - lf.odometerKm
                    if (km > 0) out += Economy(km / liters, km, liters, if (costKnown) cost / km else null)
                }
                lastFull = f
                liters = 0.0; cost = 0.0; costKnown = true
            }
        }
        return out
    }

    fun average(fills: List<FuelFillIn>): Economy? {
        val s = spans(fills)
        if (s.isEmpty()) return null
        val km = s.sumOf { it.km }
        val l = s.sumOf { it.liters }
        val cost = if (s.all { it.costPerKm != null }) s.sumOf { it.costPerKm!! * it.km } / km else null
        return Economy(km / l, km, l, cost)
    }
}

enum class DueState { OK, SOON, DUE }

data class MaintenanceDue(val state: DueState, val kmLeft: Double?, val daysLeft: Long?)

object MaintenanceCalc {
    /** SOON = within 10 % of the interval (at least 500 km / 14 days). */
    fun due(intervalKm: Double?, intervalDays: Long?, lastKm: Double?, lastAtMs: Long?, nowKm: Double?, nowMs: Long): MaintenanceDue {
        val kmLeft = if (intervalKm != null && lastKm != null && nowKm != null) intervalKm - (nowKm - lastKm) else null
        val daysLeft = if (intervalDays != null && lastAtMs != null) intervalDays - (nowMs - lastAtMs) / 86_400_000L else null
        val kmState = kmLeft?.let { if (it <= 0) DueState.DUE else if (it <= max(500.0, intervalKm!! * 0.1)) DueState.SOON else DueState.OK }
        val dayState = daysLeft?.let { if (it <= 0) DueState.DUE else if (it <= max(14L, intervalDays!! / 10)) DueState.SOON else DueState.OK }
        val state = listOfNotNull(kmState, dayState).maxByOrNull { it.ordinal } ?: DueState.OK
        return MaintenanceDue(state, kmLeft, daysLeft)
    }
}

/**
 * Keeps spoken alerts from nagging: at most one every [minGapMs], the same kind at most every
 * [sameKindGapMs]. CRITICAL always passes.
 */
class AlertGate(private val minGapMs: Long = 90_000, private val sameKindGapMs: Long = 300_000) {
    private var lastAny = Long.MIN_VALUE / 2
    private val lastByKind = HashMap<String, Long>()

    fun allow(kind: String, severity: Severity, nowMs: Long): Boolean {
        if (severity == Severity.CRITICAL) { mark(kind, nowMs); return true }
        if (nowMs - lastAny < minGapMs) return false
        if (nowMs - (lastByKind[kind] ?: Long.MIN_VALUE / 2) < sameKindGapMs) return false
        mark(kind, nowMs)
        return true
    }

    private fun mark(kind: String, nowMs: Long) {
        lastAny = nowMs
        lastByKind[kind] = nowMs
    }
}
