package dev.csilvestre.drive.data

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import androidx.room.withTransaction
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One file with everything (vehicle, trips with their GPS samples, events, fills, maintenance),
 * streamed so a year of trips doesn't have to fit in memory. Restoring replaces what's on the phone.
 */
object Backup {
    private const val FORMAT = "nighthawk-drive-backup"
    private const val VERSION = 1

    data class Counts(val trips: Int, val fills: Int, val items: Int)

    suspend fun export(db: DriveDatabase, out: OutputStream): Counts {
        val dao = db.dao()
        val trips = dao.allTrips()
        val fills = dao.allFills()
        val items = dao.allItems()
        JsonWriter(OutputStreamWriter(out, Charsets.UTF_8)).use { w ->
            w.beginObject()
            w.name("format").value(FORMAT)
            w.name("version").value(VERSION.toLong())
            w.name("exportedAt").value(System.currentTimeMillis())
            w.name("vehicles").beginArray()
            dao.allVehicles().forEach { v ->
                w.beginObject()
                w.name("id").value(v.id); w.name("name").value(v.name); w.name("make").value(v.make)
                w.name("model").value(v.model); w.name("year").value(v.year.toLong()); w.name("engine").value(v.engine)
                w.name("displacementCc").value(v.displacementCc?.toLong()); w.name("fuelType").value(v.fuelType)
                w.name("turbo").value(v.turbo); w.name("transmission").value(v.transmission)
                w.name("odometerStartKm").value(v.odometerStartKm); w.name("tankLiters").value(v.tankLiters)
                w.name("redlineRpm").value(v.redlineRpm?.toLong())
                w.endObject()
            }
            w.endArray()
            w.name("trips").beginArray()
            trips.forEach { t ->
                w.beginObject()
                w.name("id").value(t.id); w.name("vehicleId").value(t.vehicleId); w.name("startedAt").value(t.startedAt)
                w.name("endedAt").value(t.endedAt); w.name("distanceM").value(t.distanceM); w.name("movingMs").value(t.movingMs)
                w.name("idleMs").value(t.idleMs); w.name("maxSpeedKmh").value(t.maxSpeedKmh); w.name("avgMovingKmh").value(t.avgMovingKmh)
                w.name("cruiseSpreadKmh").value(t.cruiseSpreadKmh); w.name("overspeedFraction").value(t.overspeedFraction)
                w.name("source").value(t.source); w.name("fuelScore").value(t.fuelScore?.toLong())
                w.name("engineScore").value(t.engineScore?.toLong()); w.name("scoreReasons").value(t.scoreReasons)
                // Samples as compact rows: [tMs, lat, lon, alt, speed, accelLong, accelLat, rpm, obdSpeed, coolant, load, throttle, map, volt]
                w.name("samples").beginArray()
                dao.samples(t.id).forEach { s ->
                    w.beginArray()
                    w.value(s.tMs)
                    listOf(s.lat, s.lon, s.altM, s.gpsSpeedKmh, s.accelLongG, s.accelLatG, s.rpm, s.obdSpeedKmh, s.coolantC, s.loadPct, s.throttlePct, s.mapKpa, s.voltage)
                        .forEach { if (it == null) w.nullValue() else w.value(it) }
                    w.endArray()
                }
                w.endArray()
                w.endObject()
            }
            w.endArray()
            w.name("events").beginArray()
            dao.allEvents().forEach { e ->
                w.beginObject()
                w.name("tripId").value(e.tripId); w.name("type").value(e.type); w.name("startMs").value(e.startMs)
                w.name("durationMs").value(e.durationMs); w.name("peak").value(e.peak); w.name("severity").value(e.severity)
                w.name("lat").value(e.lat); w.name("lon").value(e.lon)
                w.endObject()
            }
            w.endArray()
            w.name("fills").beginArray()
            fills.forEach { f ->
                w.beginObject()
                w.name("vehicleId").value(f.vehicleId); w.name("at").value(f.at); w.name("odometerKm").value(f.odometerKm)
                w.name("liters").value(f.liters); w.name("priceTotal").value(f.priceTotal); w.name("fullTank").value(f.fullTank)
                w.endObject()
            }
            w.endArray()
            w.name("maintenance").beginArray()
            items.forEach { m ->
                w.beginObject()
                w.name("vehicleId").value(m.vehicleId); w.name("name").value(m.name); w.name("intervalKm").value(m.intervalKm)
                w.name("intervalDays").value(m.intervalDays); w.name("lastKm").value(m.lastKm); w.name("lastAt").value(m.lastAt)
                w.name("notes").value(m.notes)
                w.endObject()
            }
            w.endArray()
            w.endObject()
        }
        return Counts(trips.size, fills.size, items.size)
    }

    class BadFile(msg: String) : Exception(msg)

    /** Replaces everything on the phone with the file's contents. Throws [BadFile] if it isn't a Nighthawk Drive backup. */
    suspend fun import(db: DriveDatabase, input: InputStream): Counts {
        val vehicles = mutableListOf<Vehicle>()
        val trips = mutableListOf<Pair<Trip, List<Sample>>>()
        val events = mutableListOf<Event>()
        val fills = mutableListOf<FuelFill>()
        val items = mutableListOf<MaintenanceItem>()
        var format: String? = null
        JsonReader(InputStreamReader(input, Charsets.UTF_8)).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "format" -> format = r.nextString()
                    "vehicles" -> r.array { vehicles += r.obj().let { o ->
                        Vehicle(o.l("id"), o.s("name"), o.s("make"), o.s("model"), o.l("year").toInt(), o.s("engine"),
                            o.ln("displacementCc")?.toInt(), o.s("fuelType"), o.b("turbo"), o.s("transmission"),
                            o.d("odometerStartKm"), o.dn("tankLiters"), o.ln("redlineRpm")?.toInt())
                    } }
                    "trips" -> r.array { trips += readTrip(r) }
                    "events" -> r.array { events += r.obj().let { o ->
                        Event(0, o.l("tripId"), o.s("type"), o.l("startMs"), o.l("durationMs"), o.d("peak"), o.s("severity"), o.dn("lat"), o.dn("lon"))
                    } }
                    "fills" -> r.array { fills += r.obj().let { o ->
                        FuelFill(0, o.l("vehicleId"), o.l("at"), o.d("odometerKm"), o.d("liters"), o.dn("priceTotal"), o.b("fullTank"))
                    } }
                    "maintenance" -> r.array { items += r.obj().let { o ->
                        MaintenanceItem(0, o.l("vehicleId"), o.s("name"), o.dn("intervalKm"), o.ln("intervalDays"), o.dn("lastKm"), o.ln("lastAt"), o["notes"] as? String ?: "")
                    } }
                    else -> r.skipValue()
                }
            }
            r.endObject()
        }
        if (format != FORMAT) throw BadFile("Este archivo no es un respaldo de Nighthawk Drive.")
        if (vehicles.isEmpty()) throw BadFile("El respaldo no trae ningún vehículo.")
        val dao = db.dao()
        db.withTransaction {
            dao.wipeSamples(); dao.wipeEvents(); dao.wipeTrips(); dao.wipeFills(); dao.wipeItems(); dao.wipeVehicles()
            vehicles.forEach { dao.insertVehicle(it) }
            trips.forEach { (t, s) -> dao.insertTrip(t); s.chunked(1000).forEach { dao.insertSamples(it) } }
            events.forEach { dao.insertEvent(it) }
            fills.forEach { dao.insertFill(it) }
            items.forEach { dao.insertItem(it) }
        }
        return Counts(trips.size, fills.size, items.size)
    }

    private fun readTrip(r: JsonReader): Pair<Trip, List<Sample>> {
        val o = mutableMapOf<String, Any?>()
        val samples = mutableListOf<Sample>()
        r.beginObject()
        while (r.hasNext()) {
            val name = r.nextName()
            if (name == "samples") {
                r.array {
                    r.beginArray()
                    val t = r.nextLong()
                    val v = DoubleArray(13) { Double.NaN }
                    var i = 0
                    while (r.hasNext()) {
                        if (r.peek() == JsonToken.NULL) r.nextNull() else if (i < 13) v[i] = r.nextDouble() else r.skipValue()
                        i++
                    }
                    r.endArray()
                    fun g(k: Int) = v[k].takeUnless { it.isNaN() }
                    samples += Sample(0, t, g(0), g(1), g(2), g(3), g(4), g(5), g(6), g(7), g(8), g(9), g(10), g(11), g(12))
                }
            } else o[name] = r.value()
        }
        r.endObject()
        val trip = Trip(
            o.l("id"), o.l("vehicleId"), o.l("startedAt"), o.ln("endedAt"), o.d("distanceM"), o.l("movingMs"), o.l("idleMs"),
            o.d("maxSpeedKmh"), o.d("avgMovingKmh"), o.d("cruiseSpreadKmh"), o.d("overspeedFraction"), o.s("source"),
            o.ln("fuelScore")?.toInt(), o.ln("engineScore")?.toInt(), o["scoreReasons"] as? String ?: "",
        )
        return trip to samples.map { it.copy(tripId = trip.id) }
    }

    // --- tiny JSON helpers ---
    private inline fun JsonReader.array(each: () -> Unit) { beginArray(); while (hasNext()) each(); endArray() }
    private fun JsonReader.obj(): Map<String, Any?> {
        val m = mutableMapOf<String, Any?>()
        beginObject(); while (hasNext()) m[nextName()] = value(); endObject()
        return m
    }
    private fun JsonReader.value(): Any? = when (peek()) {
        JsonToken.NULL -> { nextNull(); null }
        JsonToken.BOOLEAN -> nextBoolean()
        JsonToken.NUMBER -> nextString().toDouble()
        JsonToken.STRING -> nextString()
        else -> { skipValue(); null }
    }
    private fun Map<String, Any?>.s(k: String) = this[k] as? String ?: throw BadFile("Falta el dato \"$k\" en el respaldo.")
    private fun Map<String, Any?>.dn(k: String) = (this[k] as? Double)
    private fun Map<String, Any?>.d(k: String) = dn(k) ?: 0.0
    private fun Map<String, Any?>.ln(k: String) = dn(k)?.toLong()
    private fun Map<String, Any?>.l(k: String) = ln(k) ?: 0L
    private fun Map<String, Any?>.b(k: String) = this[k] as? Boolean ?: false

    fun fileName(prefix: String, ext: String) =
        "$prefix-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.$ext"
}

/** Trips as a spreadsheet (opens in Excel or Google Sheets). */
object TripCsv {
    suspend fun export(dao: DriveDao, out: OutputStream): Int {
        val trips = dao.allTrips().filter { it.endedAt != null }
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val time = SimpleDateFormat("HH:mm", Locale.US)
        OutputStreamWriter(out, Charsets.UTF_8).use { w ->
            w.write("﻿") // so Excel reads the accents right
            w.write("fecha,inicio,fin,km,minutos,vel_media_kmh,vel_max_kmh,ralenti_min,puntaje,acel_bruscas,frenadas_bruscas,curvas_bruscas,vel_alta_sostenida\n")
            trips.forEach { t ->
                val cols = listOf(
                    date.format(Date(t.startedAt)), time.format(Date(t.startedAt)), time.format(Date(t.endedAt!!)),
                    String.format(Locale.US, "%.2f", t.distanceM / 1000),
                    ((t.endedAt - t.startedAt) / 60_000).toString(),
                    String.format(Locale.US, "%.1f", t.avgMovingKmh), String.format(Locale.US, "%.1f", t.maxSpeedKmh),
                    String.format(Locale.US, "%.1f", t.idleMs / 60_000.0), t.fuelScore?.toString() ?: "",
                    dao.eventCount(t.id, "HARSH_ACCEL").toString(), dao.eventCount(t.id, "HARSH_BRAKE").toString(),
                    dao.eventCount(t.id, "HARSH_CORNER").toString(), dao.eventCount(t.id, "OVERSPEED").toString(),
                )
                w.write(cols.joinToString(",") + "\n")
            }
        }
        return trips.size
    }
}
