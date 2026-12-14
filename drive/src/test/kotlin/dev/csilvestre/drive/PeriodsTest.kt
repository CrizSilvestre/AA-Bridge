package dev.csilvestre.drive

import dev.csilvestre.drive.analysis.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class PeriodsTest {
    private val tz = TimeZone.getTimeZone("America/Santo_Domingo")
    private val p = Periods(tz)

    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0) =
        Calendar.getInstance(tz).apply { clear(); set(y, m - 1, d, h, min) }.timeInMillis

    private fun trip(id: Long, start: Long, km: Double, score: Int?, minutes: Int = 15) =
        TripLite(id, start, start + minutes * 60_000L, km * 1000, 60_000, 80.0, score)

    // Saturday 13 December 2026, evening.
    private val now = at(2026, 12, 13, 19)

    @Test fun `week starts on Monday and has seven daily bars`() {
        val r = p.range(Span.WEEK, 0, now, null)
        assertEquals(at(2026, 12, 7, 0), r.from)
        assertEquals(at(2026, 12, 14, 0), r.to)
        val b = p.buckets(Span.WEEK, r, emptyList())
        assertEquals(listOf("L", "M", "X", "J", "V", "S", "D"), b.map { it.label })
        assertEquals("Esta semana", r.label)
    }

    @Test fun `month navigation goes back a calendar month`() {
        val r = p.range(Span.MONTH, 1, now, null)
        assertEquals(at(2026, 11, 1, 0), r.from)
        assertEquals(at(2026, 12, 1, 0), r.to)
        assertEquals("Noviembre 2026", r.label)
        assertEquals(30, p.buckets(Span.MONTH, r, emptyList()).size)
    }

    @Test fun `year has twelve monthly bars and all starts at the first trip's month`() {
        val y = p.range(Span.YEAR, 0, now, null)
        assertEquals(12, p.buckets(Span.YEAR, y, emptyList()).size)
        val all = p.range(Span.ALL, 0, now, at(2026, 9, 18))
        assertEquals(at(2026, 9, 1, 0), all.from)
        assertEquals(listOf("sep", "oct", "nov", "dic"), p.buckets(Span.ALL, all, emptyList()).map { it.label })
    }

    @Test fun `trips land in the right day and the score is weighted by distance`() {
        val trips = listOf(
            trip(1, at(2026, 12, 11, 7), 14.0, 100),
            trip(2, at(2026, 12, 11, 17), 2.0, 40),
            trip(3, at(2026, 12, 12, 10), 4.0, 90),
        )
        val b = p.buckets(Span.WEEK, p.range(Span.WEEK, 0, now, null), trips)
        val fri = b[4]
        assertEquals(2, fri.trips)
        assertEquals(16.0, fri.km, 1e-9)
        assertEquals((100 * 14 + 40 * 2) / 16.0, fri.score!!, 1e-9)
        assertNull(b[0].score)
    }

    @Test fun `summary picks records and ignores tiny hops for best trip`() {
        val trips = listOf(
            trip(1, at(2026, 12, 1), 0.4, 100),
            trip(2, at(2026, 12, 2), 14.0, 97),
            trip(3, at(2026, 12, 3), 60.0, 80, minutes = 50),
        )
        val s = p.summary(trips)
        assertEquals(2L, s.best!!.id)
        assertEquals(3L, s.longest!!.id)
        assertEquals(74.4, s.km, 1e-9)
    }

    @Test fun `hour and weekday histograms`() {
        val trips = listOf(trip(1, at(2026, 12, 11, 6, 30), 10.0, 90), trip(2, at(2026, 12, 11, 17), 5.0, 90))
        val h = p.byHour(trips)
        assertEquals(1, h[6]); assertEquals(1, h[17]); assertEquals(2, h.sum())
        assertEquals(15.0, p.byWeekday(trips)[4], 1e-9) // Friday
    }

    @Test fun `delta against previous period`() {
        assertEquals(0.5, Periods.delta(150.0, 100.0)!!, 1e-9)
        assertNull(Periods.delta(10.0, 0.0))
    }

    @Test fun `last months for fuel spend`() {
        val m = p.lastMonths(now, 6)
        assertEquals(listOf("jul", "ago", "sep", "oct", "nov", "dic"), m.map { it.label })
        assertTrue(now in m.last())
    }
}
