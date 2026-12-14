package dev.csilvestre.drive.analysis

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max

/** The slice of time the dashboard looks at. */
enum class Span(val label: String) { WEEK("Semana"), MONTH("Mes"), YEAR("Año"), ALL("Todo") }

/** [from] inclusive, [to] exclusive, in epoch ms. */
data class Range(val from: Long, val to: Long, val label: String) {
    operator fun contains(t: Long) = t in from until to
}

/** What the analysis needs from a trip, without the database. */
data class TripLite(
    val id: Long,
    val startedAt: Long,
    val endedAt: Long,
    val distanceM: Double,
    val idleMs: Long,
    val maxSpeedKmh: Double,
    val fuelScore: Int?,
) {
    val minutes get() = (endedAt - startedAt) / 60_000.0
    val km get() = distanceM / 1000.0
}

data class Bucket(
    val from: Long,
    val to: Long,
    /** Short label under the bar ("12", "L", "dic"). */
    val label: String,
    /** Long label for the selected bar ("Viernes 12 de diciembre"). */
    val title: String,
    val trips: Int,
    val km: Double,
    val minutes: Double,
    /** Average score weighted by distance; null with no scored trips. */
    val score: Double?,
)

enum class Metric(val label: String, val unit: String) {
    KM("Distancia", "km"), TRIPS("Viajes", ""), MINUTES("Tiempo", "min"), SCORE("Puntaje", "");

    fun of(b: Bucket): Double? = when (this) {
        KM -> b.km
        TRIPS -> b.trips.toDouble()
        MINUTES -> b.minutes
        SCORE -> b.score
    }
}

data class PeriodSummary(
    val trips: Int,
    val km: Double,
    val minutes: Double,
    val idleMinutes: Double,
    val score: Double?,
    val maxSpeedKmh: Double,
    val best: TripLite?,
    val longest: TripLite?,
    val fastest: TripLite?,
)

/** Calendar maths for the dashboard. Pure Kotlin: the time zone is a parameter so it can be tested. */
class Periods(private val tz: TimeZone = TimeZone.getDefault(), private val locale: Locale = Locale("es")) {

    private fun cal(ms: Long) = Calendar.getInstance(tz, locale).apply {
        firstDayOfWeek = Calendar.MONDAY
        minimalDaysInFirstWeek = 4
        timeInMillis = ms
    }

    private fun Calendar.startOfDay() = apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    private val months = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
    private val days = listOf("Domingo", "Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado")
    private val dayLetters = listOf("D", "L", "M", "X", "J", "V", "S")

    /**
     * The range for [span] moved [offset] steps back from now (0 = current week/month/year).
     * ALL starts at the month of the first trip.
     */
    fun range(span: Span, offset: Int, now: Long, firstTripMs: Long?): Range {
        val c = cal(now).startOfDay()
        return when (span) {
            Span.WEEK -> {
                while (c.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) c.add(Calendar.DAY_OF_MONTH, -1)
                c.add(Calendar.WEEK_OF_YEAR, -offset)
                val from = c.timeInMillis
                val first = cal(from)
                c.add(Calendar.DAY_OF_MONTH, 7)
                val last = cal(c.timeInMillis - 1)
                val label = when (offset) {
                    0 -> "Esta semana"
                    1 -> "Semana pasada"
                    else -> "${first.get(Calendar.DAY_OF_MONTH)} ${months[first.get(Calendar.MONTH)].take(3)} – " +
                        "${last.get(Calendar.DAY_OF_MONTH)} ${months[last.get(Calendar.MONTH)].take(3)}"
                }
                Range(from, c.timeInMillis, label)
            }
            Span.MONTH -> {
                c.set(Calendar.DAY_OF_MONTH, 1)
                c.add(Calendar.MONTH, -offset)
                val from = c.timeInMillis
                val label = "${months[c.get(Calendar.MONTH)].replaceFirstChar { it.uppercase() }} ${c.get(Calendar.YEAR)}"
                c.add(Calendar.MONTH, 1)
                Range(from, c.timeInMillis, label)
            }
            Span.YEAR -> {
                c.set(Calendar.DAY_OF_YEAR, 1)
                c.add(Calendar.YEAR, -offset)
                val from = c.timeInMillis
                val label = "${c.get(Calendar.YEAR)}"
                c.add(Calendar.YEAR, 1)
                Range(from, c.timeInMillis, label)
            }
            Span.ALL -> {
                val start = cal(firstTripMs ?: now).startOfDay().apply { set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
                c.add(Calendar.DAY_OF_MONTH, 1)
                Range(start, c.timeInMillis, "Todo")
            }
        }
    }

    /** The same span, one step earlier: for "vs. the previous period". ALL has none. */
    fun previous(span: Span, offset: Int, now: Long): Range? =
        if (span == Span.ALL) null else range(span, offset + 1, now, null)

    /** One bar per day (week, month) or per month (year, all). */
    fun buckets(span: Span, r: Range, trips: List<TripLite>): List<Bucket> {
        val edges = mutableListOf<Long>()
        val c = cal(r.from)
        val unit = if (span == Span.WEEK || span == Span.MONTH) Calendar.DAY_OF_MONTH else Calendar.MONTH
        while (c.timeInMillis < r.to) { edges += c.timeInMillis; c.add(unit, 1) }
        edges += r.to
        return (0 until edges.size - 1).map { i ->
            val from = edges[i]
            val to = edges[i + 1]
            val inside = trips.filter { it.startedAt in from until to }
            val b = cal(from)
            val label = when (span) {
                Span.WEEK -> dayLetters[b.get(Calendar.DAY_OF_WEEK) - 1]
                Span.MONTH -> "${b.get(Calendar.DAY_OF_MONTH)}"
                Span.YEAR, Span.ALL -> months[b.get(Calendar.MONTH)].take(3)
            }
            val title = when (span) {
                Span.WEEK, Span.MONTH -> "${days[b.get(Calendar.DAY_OF_WEEK) - 1]} ${b.get(Calendar.DAY_OF_MONTH)} de ${months[b.get(Calendar.MONTH)]}"
                Span.YEAR, Span.ALL -> "${months[b.get(Calendar.MONTH)].replaceFirstChar { it.uppercase() }} ${b.get(Calendar.YEAR)}"
            }
            Bucket(from, to, label, title, inside.size, inside.sumOf { it.km }, inside.sumOf { it.minutes }, weightedScore(inside))
        }
    }

    fun summary(trips: List<TripLite>): PeriodSummary = PeriodSummary(
        trips = trips.size,
        km = trips.sumOf { it.km },
        minutes = trips.sumOf { it.minutes },
        idleMinutes = trips.sumOf { it.idleMs } / 60_000.0,
        score = weightedScore(trips),
        maxSpeedKmh = trips.maxOfOrNull { it.maxSpeedKmh } ?: 0.0,
        // A 300 m hop to the corner shop shouldn't count as the best drive.
        best = trips.filter { it.fuelScore != null && it.km >= 2 }.maxWithOrNull(compareBy({ it.fuelScore }, { it.km })),
        longest = trips.maxByOrNull { it.distanceM },
        fastest = trips.maxByOrNull { it.maxSpeedKmh },
    )

    /** Trips per hour of the day, 0..23. */
    fun byHour(trips: List<TripLite>): IntArray {
        val out = IntArray(24)
        trips.forEach { out[cal(it.startedAt).get(Calendar.HOUR_OF_DAY)]++ }
        return out
    }

    /** Kilometres per weekday, Monday first. */
    fun byWeekday(trips: List<TripLite>): DoubleArray {
        val out = DoubleArray(7)
        trips.forEach { out[(cal(it.startedAt).get(Calendar.DAY_OF_WEEK) + 5) % 7] += it.km }
        return out
    }

    /** The last [count] calendar months up to the one holding [now], oldest first. */
    fun lastMonths(now: Long, count: Int): List<Range> {
        val c = cal(now).startOfDay().apply { set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, -(count - 1)) }
        return (0 until count).map {
            val from = c.timeInMillis
            val label = months[c.get(Calendar.MONTH)].take(3)
            c.add(Calendar.MONTH, 1)
            Range(from, c.timeInMillis, label)
        }
    }

    companion object {
        /** Long trips weigh more than short ones: the score of the kilometres, not of the trip count. */
        fun weightedScore(trips: List<TripLite>): Double? {
            val scored = trips.filter { it.fuelScore != null }
            if (scored.isEmpty()) return null
            val w = scored.sumOf { max(it.km, 0.5) }
            return scored.sumOf { it.fuelScore!! * max(it.km, 0.5) } / w
        }

        /** Change against the previous period as a fraction (0.12 = +12 %), or null when there is nothing to compare. */
        fun delta(now: Double, before: Double): Double? = if (before <= 0.0) null else (now - before) / before
    }
}
