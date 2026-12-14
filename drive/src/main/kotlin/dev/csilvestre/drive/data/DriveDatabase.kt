package dev.csilvestre.drive.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

/*
 * Local-only storage (offline first). Nullable sample columns mean "not available from this
 * source": a phone-only trip has no RPM, and that is stored as null, never as 0.
 */

@Entity
data class Vehicle(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val make: String,
    val model: String,
    val year: Int,
    val engine: String,
    val displacementCc: Int?,
    val fuelType: String,
    val turbo: Boolean,
    val transmission: String,
    /** Odometer when the app started tracking; trips add their distance on top. */
    val odometerStartKm: Double,
    val tankLiters: Double?,
    val redlineRpm: Int?,
)

@Entity(indices = [Index("vehicleId"), Index("startedAt")])
data class Trip(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val startedAt: Long,
    val endedAt: Long? = null,
    val distanceM: Double = 0.0,
    val movingMs: Long = 0,
    val idleMs: Long = 0,
    val maxSpeedKmh: Double = 0.0,
    val avgMovingKmh: Double = 0.0,
    val cruiseSpreadKmh: Double = 0.0,
    val overspeedFraction: Double = 0.0,
    /** PHONE now; OBD or BOTH once an adapter is connected. */
    val source: String = "PHONE",
    val fuelScore: Int? = null,
    /** Only with OBD. */
    val engineScore: Int? = null,
    /** "label:points|label:points", the reasons the score lost points. */
    val scoreReasons: String = "",
)

@Entity(primaryKeys = ["tripId", "tMs"], indices = [Index("tripId")])
data class Sample(
    val tripId: Long,
    val tMs: Long,
    val lat: Double?,
    val lon: Double?,
    val altM: Double?,
    val gpsSpeedKmh: Double?,
    val accelLongG: Double?,
    val accelLatG: Double?,
    // OBD columns, null until the adapter module exists and the car answers them.
    val rpm: Double? = null,
    val obdSpeedKmh: Double? = null,
    val coolantC: Double? = null,
    val loadPct: Double? = null,
    val throttlePct: Double? = null,
    val mapKpa: Double? = null,
    val voltage: Double? = null,
)

@Entity(indices = [Index("tripId")])
data class Event(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tripId: Long,
    val type: String,
    val startMs: Long,
    val durationMs: Long,
    val peak: Double,
    val severity: String,
    val lat: Double?,
    val lon: Double?,
)

@Entity(indices = [Index("vehicleId")])
data class FuelFill(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val at: Long,
    val odometerKm: Double,
    val liters: Double,
    val priceTotal: Double?,
    val fullTank: Boolean,
)

@Entity(indices = [Index("vehicleId")])
data class MaintenanceItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val name: String,
    val intervalKm: Double?,
    val intervalDays: Long?,
    val lastKm: Double?,
    val lastAt: Long?,
    val notes: String = "",
)

data class TypeCount(val type: String, val n: Int)

/** A sample without the sensor columns: enough to draw a route. */
data class RoutePoint(val tripId: Long, val tMs: Long, val lat: Double?, val lon: Double?, val gpsSpeedKmh: Double?)

data class TripTotals(val trips: Int, val distanceM: Double?, val movingMs: Long?, val avgScore: Double?)

@Dao
interface DriveDao {
    // Vehicles
    @Insert suspend fun insertVehicle(v: Vehicle): Long
    @Update suspend fun updateVehicle(v: Vehicle)
    @Query("SELECT * FROM Vehicle ORDER BY id LIMIT 1") suspend fun firstVehicle(): Vehicle?
    @Query("SELECT * FROM Vehicle ORDER BY id LIMIT 1") fun vehicleFlow(): Flow<Vehicle?>

    // Trips
    @Insert suspend fun insertTrip(t: Trip): Long
    @Update suspend fun updateTrip(t: Trip)
    @Query("SELECT * FROM Trip WHERE id = :id") suspend fun trip(id: Long): Trip?
    @Query("SELECT * FROM Trip WHERE endedAt IS NOT NULL ORDER BY startedAt DESC") fun tripsFlow(): Flow<List<Trip>>
    @Query("SELECT * FROM Trip WHERE endedAt IS NULL") suspend fun openTrips(): List<Trip>
    @Query("DELETE FROM Trip WHERE id = :id") suspend fun deleteTrip(id: Long)
    @Query("SELECT COALESCE(SUM(distanceM), 0) FROM Trip WHERE vehicleId = :vehicleId AND endedAt IS NOT NULL")
    fun totalDistanceFlow(vehicleId: Long): Flow<Double>
    @Query(
        "SELECT COUNT(*) AS trips, SUM(distanceM) AS distanceM, SUM(movingMs) AS movingMs, AVG(fuelScore) AS avgScore " +
            "FROM Trip WHERE endedAt IS NOT NULL AND startedAt >= :since"
    )
    fun totalsSince(since: Long): Flow<TripTotals>

    // Samples (written in batches)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertSamples(s: List<Sample>)
    @Query("SELECT * FROM Sample WHERE tripId = :tripId ORDER BY tMs") suspend fun samples(tripId: Long): List<Sample>
    @Query("DELETE FROM Sample WHERE tripId = :tripId") suspend fun deleteSamples(tripId: Long)

    // Events
    @Insert suspend fun insertEvent(e: Event): Long
    @Query("SELECT * FROM Event WHERE tripId = :tripId ORDER BY startMs") fun eventsFlow(tripId: Long): Flow<List<Event>>
    @Query("SELECT * FROM Event WHERE tripId = :tripId ORDER BY startMs") suspend fun events(tripId: Long): List<Event>
    @Query("DELETE FROM Event WHERE tripId = :tripId") suspend fun deleteEvents(tripId: Long)

    // Fuel
    @Insert suspend fun insertFill(f: FuelFill): Long
    @Query("DELETE FROM FuelFill WHERE id = :id") suspend fun deleteFill(id: Long)
    @Update suspend fun updateFill(f: FuelFill)
    @Query("SELECT * FROM FuelFill WHERE vehicleId = :vehicleId ORDER BY odometerKm DESC") fun fillsFlow(vehicleId: Long): Flow<List<FuelFill>>

    // Maintenance
    @Insert suspend fun insertItem(m: MaintenanceItem): Long
    @Update suspend fun updateItem(m: MaintenanceItem)
    @Query("DELETE FROM MaintenanceItem WHERE id = :id") suspend fun deleteItem(id: Long)
    @Query("SELECT * FROM MaintenanceItem WHERE vehicleId = :vehicleId ORDER BY name") fun itemsFlow(vehicleId: Long): Flow<List<MaintenanceItem>>
    @Query("SELECT COUNT(*) FROM MaintenanceItem WHERE vehicleId = :vehicleId") suspend fun itemCount(vehicleId: Long): Int

    // Backup and export
    @Query("SELECT * FROM Vehicle") suspend fun allVehicles(): List<Vehicle>
    @Query("SELECT * FROM Trip ORDER BY startedAt") suspend fun allTrips(): List<Trip>
    @Query("SELECT * FROM Event ORDER BY tripId, startMs") suspend fun allEvents(): List<Event>
    @Query("SELECT * FROM FuelFill ORDER BY at") suspend fun allFills(): List<FuelFill>
    @Query("SELECT * FROM MaintenanceItem") suspend fun allItems(): List<MaintenanceItem>
    @Query("SELECT COUNT(*) FROM Event WHERE tripId = :tripId AND type = :type") suspend fun eventCount(tripId: Long, type: String): Int
    @Query(
        "SELECT e.type AS type, COUNT(*) AS n FROM Event e JOIN Trip t ON t.id = e.tripId " +
            "WHERE t.endedAt IS NOT NULL AND t.startedAt >= :from AND t.startedAt < :to GROUP BY e.type"
    )
    suspend fun eventCounts(from: Long, to: Long): List<TypeCount>
    @Query("SELECT tripId, tMs, lat, lon, gpsSpeedKmh FROM Sample WHERE tripId = :tripId AND lat IS NOT NULL ORDER BY tMs")
    suspend fun route(tripId: Long): List<RoutePoint>
    @Query("DELETE FROM Sample") suspend fun wipeSamples()
    @Query("DELETE FROM Event") suspend fun wipeEvents()
    @Query("DELETE FROM Trip") suspend fun wipeTrips()
    @Query("DELETE FROM FuelFill") suspend fun wipeFills()
    @Query("DELETE FROM MaintenanceItem") suspend fun wipeItems()
    @Query("DELETE FROM Vehicle") suspend fun wipeVehicles()
}

@Database(entities = [Vehicle::class, Trip::class, Sample::class, Event::class, FuelFill::class, MaintenanceItem::class], version = 1, exportSchema = false)
abstract class DriveDatabase : RoomDatabase() {
    abstract fun dao(): DriveDao

    companion object {
        @Volatile private var instance: DriveDatabase? = null

        fun get(context: Context): DriveDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, DriveDatabase::class.java, "nighthawk-drive.db")
                .build().also { instance = it }
        }
    }
}

/** First-run defaults: the Changan UNI-T and a basic maintenance plan. Everything is editable. */
object Seed {
    suspend fun ensure(dao: DriveDao): Vehicle {
        dao.firstVehicle()?.let { return it }
        val v = Vehicle(
            name = "Silvs Nighthawk", make = "Changan", model = "UNI-T", year = 2024,
            engine = "1.5T", displacementCc = 1494, fuelType = "Gasolina", turbo = true,
            transmission = "Automática DCT 7", odometerStartKm = 24_674.0, tankLiters = 58.0, redlineRpm = null,
        )
        val id = dao.insertVehicle(v)
        if (dao.itemCount(id) == 0) {
            // Typical intervals for a 1.5T; replace with the owner's manual or the dealer's plan.
            listOf(
                MaintenanceItem(vehicleId = id, name = "Cambio de aceite y filtro", intervalKm = 5_000.0, intervalDays = 180, lastKm = null, lastAt = null),
                MaintenanceItem(vehicleId = id, name = "Filtro de aire del motor", intervalKm = 10_000.0, intervalDays = 365, lastKm = null, lastAt = null),
                MaintenanceItem(vehicleId = id, name = "Filtro de cabina (A/C)", intervalKm = 10_000.0, intervalDays = 365, lastKm = null, lastAt = null),
                MaintenanceItem(vehicleId = id, name = "Bujías", intervalKm = 30_000.0, intervalDays = null, lastKm = null, lastAt = null),
                MaintenanceItem(vehicleId = id, name = "Líquido de frenos", intervalKm = 40_000.0, intervalDays = 730, lastKm = null, lastAt = null),
                MaintenanceItem(vehicleId = id, name = "Refrigerante", intervalKm = 40_000.0, intervalDays = 730, lastKm = null, lastAt = null),
                MaintenanceItem(vehicleId = id, name = "Aceite de transmisión DCT", intervalKm = 60_000.0, intervalDays = null, lastKm = null, lastAt = null),
                MaintenanceItem(vehicleId = id, name = "Rotación de neumáticos", intervalKm = 10_000.0, intervalDays = null, lastKm = null, lastAt = null),
                MaintenanceItem(vehicleId = id, name = "Batería (revisión)", intervalKm = null, intervalDays = 365, lastKm = null, lastAt = null),
            ).forEach { dao.insertItem(it) }
        }
        return v.copy(id = id)
    }
}
