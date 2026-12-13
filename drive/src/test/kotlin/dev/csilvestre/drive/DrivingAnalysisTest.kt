package dev.csilvestre.drive

import dev.csilvestre.drive.analysis.*
import org.junit.Assert.*
import org.junit.Test

class DrivingAnalysisTest {
    /** Fixes 1 s apart along a straight line heading north, at the given speeds. */
    private fun drive(speeds: List<Double>, startMs: Long = 0): List<GpsFix> {
        var lat = 18.5
        return speeds.mapIndexed { i, v ->
            if (i > 0) lat += (v / 3.6) / 111_320.0
            GpsFix(startMs + i * 1000L, lat, -68.4, v)
        }
    }

    private fun events(speeds: List<Double>, th: DriveThresholds = DriveThresholds()): List<DriveEvent> {
        val out = mutableListOf<DriveEvent>()
        val d = EventDetector(th, { out += it })
        val fixes = drive(speeds)
        fixes.forEach(d::onFix)
        d.flush(fixes.last().tMs)
        return out
    }

    @Test fun `gentle driving has no events`() {
        assertTrue(events((0..60).map { minOf(it * 2.0, 60.0) }).isEmpty())
    }

    @Test fun `hard braking is detected`() {
        // 60 km/h, then -16 km/h per second (0.45 g) down to 0.
        val e = events(List(5) { 60.0 } + listOf(44.0, 28.0, 12.0, 0.0) + List(3) { 0.0 })
        assertEquals(EventType.HARSH_BRAKE, e.single().type)
        assertTrue(e.single().peak >= 0.35)
    }

    @Test fun `one noisy fix is not an event`() {
        val e = events(List(5) { 50.0 } + listOf(38.0) + List(5) { 38.0 })
        assertTrue(e.none { it.type == EventType.HARSH_BRAKE })
    }

    @Test fun `hard acceleration is detected`() {
        val e = events(listOf(0.0, 12.0, 24.0, 36.0, 46.0, 50.0, 50.0, 50.0))
        assertEquals(EventType.HARSH_ACCEL, e.single().type)
    }

    @Test fun `long idle fires once while happening and once at the end`() {
        var live = 0
        val out = mutableListOf<DriveEvent>()
        val d = EventDetector(DriveThresholds(longIdleMs = 10_000), { out += it }, { live++ })
        val fixes = drive(List(20) { 0.0 } + List(3) { 20.0 })
        fixes.forEach(d::onFix)
        assertEquals(1, live)
        assertEquals(EventType.LONG_IDLE, out.single().type)
    }

    @Test fun `hard cornering uses speed times yaw rate`() {
        val out = mutableListOf<DriveEvent>()
        val d = EventDetector(DriveThresholds(), { out += it })
        d.onYawRate(0.3) // 0.3 rad/s at 50 km/h = 0.42 g
        drive(List(6) { 50.0 }).forEach(d::onFix)
        d.onYawRate(0.0)
        drive(List(3) { 50.0 }, 6000).forEach(d::onFix)
        assertEquals(EventType.HARSH_CORNER, out.single().type)
    }

    @Test fun `distance ignores parked GPS jitter`() {
        val acc = TripAccumulator()
        drive(List(60) { 36.0 }).forEach(acc::onFix) // 10 m/s for 59 s
        assertEquals(590.0, acc.distanceM, 5.0)
        val parked = TripAccumulator()
        (0 until 30).forEach { parked.onFix(GpsFix(it * 1000L, 18.5 + (it % 2) * 0.00003, -68.4, 0.5)) }
        assertEquals(0.0, parked.distanceM, 0.01)
        assertEquals(29_000L, parked.idleMs)
    }

    @Test fun `clean trip scores 100 and penalties are explained`() {
        val clean = TripSummary(20.0, 1_800_000, 60_000, 0, 0, 0, 2.0, 0.0)
        assertEquals(100, FuelEfficiencyScore.compute(clean).score)
        val rough = clean.copy(harshAccels = 4, harshBrakes = 3, idleMs = 600_000)
        val b = FuelEfficiencyScore.compute(rough)
        assertTrue(b.score in 60..95)
        assertEquals("Frenadas bruscas", b.reasons.first { it.first.startsWith("Frenadas") }.first)
    }

    @Test fun `score never goes below zero`() {
        val awful = TripSummary(2.0, 600_000, 500_000, 30, 30, 30, 30.0, 0.9)
        assertEquals(0, FuelEfficiencyScore.compute(awful).score)
    }

    @Test fun `fuel economy uses full to full spans`() {
        val fills = listOf(
            FuelFillIn(1000.0, 40.0, true, 12_000.0),
            FuelFillIn(1200.0, 10.0, false, 3_000.0),
            FuelFillIn(1500.0, 30.0, true, 9_000.0),
        )
        val e = FuelEconomy.spans(fills).single()
        assertEquals(500.0, e.km, 0.01)
        assertEquals(12.5, e.kmPerL, 0.01)
        assertEquals(24.0, e.costPerKm!!, 0.01)
        assertNull(FuelEconomy.average(fills.take(1)))
    }

    @Test fun `maintenance is due by km or by date, whichever first`() {
        val day = 86_400_000L
        assertEquals(DueState.OK, MaintenanceCalc.due(5000.0, 180, 10_000.0, 0, 12_000.0, 30 * day).state)
        assertEquals(DueState.SOON, MaintenanceCalc.due(5000.0, 180, 10_000.0, 0, 14_700.0, 30 * day).state)
        assertEquals(DueState.DUE, MaintenanceCalc.due(5000.0, 180, 10_000.0, 0, 12_000.0, 200 * day).state)
    }

    @Test fun `alert gate limits nagging but lets critical through`() {
        val g = AlertGate(minGapMs = 90_000, sameKindGapMs = 300_000)
        assertTrue(g.allow("brake", Severity.CAUTION, 0))
        assertFalse(g.allow("accel", Severity.CAUTION, 30_000))
        assertTrue(g.allow("accel", Severity.CAUTION, 100_000))
        assertFalse(g.allow("brake", Severity.CAUTION, 200_000))
        assertTrue(g.allow("temp", Severity.CRITICAL, 200_001))
    }
}
