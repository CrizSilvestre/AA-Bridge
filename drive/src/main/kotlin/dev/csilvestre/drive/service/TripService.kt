package dev.csilvestre.drive.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.csilvestre.drive.R
import dev.csilvestre.drive.analysis.*
import dev.csilvestre.drive.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/** What the dashboard (phone or car screen) shows while a trip runs. */
data class LiveTrip(
    val tripId: Long,
    val startedAt: Long,
    val speedKmh: Double = 0.0,
    val distanceM: Double = 0.0,
    val accelG: Double = 0.0,
    val score: Int = 100,
    val events: Int = 0,
    val idleMs: Long = 0,
    val gpsOk: Boolean = false,
    val lastTip: String? = null,
)

/**
 * Records one trip in the foreground: GPS at 1 Hz, gyroscope yaw rate, events, score, and
 * samples saved in batches every 2 s so a crash loses at most that much.
 */
class TripService : Service(), LocationListener, SensorEventListener {

    companion object {
        private const val CHANNEL = "nighthawk_drive"
        private const val NOTIF_ID = 4117
        const val ACTION_START = "dev.csilvestre.drive.START"
        const val ACTION_STOP = "dev.csilvestre.drive.STOP"
        const val EXTRA_AUTO = "auto"

        private val _live = MutableStateFlow<LiveTrip?>(null)
        /** Null when no trip is recording. */
        val live: StateFlow<LiveTrip?> = _live

        fun start(context: Context, auto: Boolean = false) {
            // Without location the service couldn't go foreground and Android would kill the app.
            if (!hasLocationPermission(context)) return
            val i = Intent(context, TripService::class.java).setAction(ACTION_START).putExtra(EXTRA_AUTO, auto)
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, TripService::class.java).setAction(ACTION_STOP))
        }

        fun hasLocationPermission(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var dao: DriveDao
    private var tripId = 0L
    private var startedAt = 0L
    private val th = DriveThresholds()
    private val acc = TripAccumulator(th)
    private val events = mutableListOf<DriveEvent>()
    private lateinit var detector: EventDetector
    private val gate = AlertGate()
    private val pending = mutableListOf<Sample>()
    private var lastFix: GpsFix? = null
    private var lastTip: String? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val gravity = FloatArray(3)
    private var haveGravity = false
    private var flushJob: Job? = null
    @Volatile private var recording = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { finishTrip(); return START_NOT_STICKY }
            else -> if (!recording) beginTrip()
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun beginTrip() {
        if (!hasLocationPermission(this)) { stopSelf(); return }
        CarBluetoothReceiver.dismiss(this)
        startInForeground()
        recording = true
        dao = DriveDatabase.get(this).dao()
        detector = EventDetector(th, ::onEvent, ::onIdleNow)
        startedAt = System.currentTimeMillis()
        runBlocking(Dispatchers.IO) {
            // A trip left open by a crash is closed with what it has, never lost.
            dao.openTrips().forEach { closeTrip(it) }
            val v = Seed.ensure(dao)
            tripId = dao.insertTrip(Trip(vehicleId = v.id, startedAt = startedAt))
        }
        _live.value = LiveTrip(tripId, startedAt)

        val lm = getSystemService(LocationManager::class.java)
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
        val sm = getSystemService(SensorManager::class.java)
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        sm.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }

        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale("es", "MX")
        }
        flushJob = scope.launch {
            while (isActive) { delay(2000); flushSamples() }
        }
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Nighthawk Drive", NotificationManager.IMPORTANCE_LOW))
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TripService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_drive)
            .setContentTitle("Nighthawk Drive")
            .setContentText("Registrando el viaje")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Terminar viaje", stop)
            .build()
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
    }

    override fun onLocationChanged(loc: Location) {
        if (!recording) return
        if (loc.hasAccuracy() && loc.accuracy > 30f) return // too vague to trust speed or distance
        val fix = GpsFix(
            tMs = loc.time.takeIf { it > 0 } ?: System.currentTimeMillis(),
            lat = loc.latitude, lon = loc.longitude,
            speedKmh = if (loc.hasSpeed()) loc.speed * 3.6 else 0.0,
            accuracyM = loc.accuracy,
            altM = if (loc.hasAltitude()) loc.altitude else null,
        )
        lastFix = fix
        acc.onFix(fix)
        detector.onFix(fix)
        synchronized(pending) {
            pending += Sample(tripId, fix.tMs, fix.lat, fix.lon, fix.altM, fix.speedKmh, detector.accelG, detector.lateralG)
        }
        publish(gpsOk = true)
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_GRAVITY -> { e.values.copyInto(gravity, 0, 0, 3); haveGravity = true }
            Sensor.TYPE_GYROSCOPE -> if (haveGravity) {
                // Yaw rate = rotation about the vertical, whatever the phone's angle in its mount.
                val gNorm = kotlin.math.sqrt(gravity[0] * gravity[0] + gravity[1] * gravity[1] + gravity[2] * gravity[2])
                if (gNorm > 1f) {
                    val yaw = (e.values[0] * gravity[0] + e.values[1] * gravity[1] + e.values[2] * gravity[2]) / gNorm
                    detector.onYawRate(yaw.toDouble())
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun currentSummary() = TripSummary(
        distanceKm = acc.distanceM / 1000.0,
        durationMs = acc.durationMs,
        idleMs = acc.idleMs,
        harshAccels = events.count { it.type == EventType.HARSH_ACCEL },
        harshBrakes = events.count { it.type == EventType.HARSH_BRAKE },
        harshCorners = events.count { it.type == EventType.HARSH_CORNER },
        cruiseSpreadKmh = acc.cruiseSpreadKmh,
        overspeedFraction = acc.overspeedFraction,
    )

    private fun publish(gpsOk: Boolean) {
        val f = lastFix
        _live.value = LiveTrip(
            tripId = tripId, startedAt = startedAt,
            speedKmh = f?.speedKmh ?: 0.0,
            distanceM = acc.distanceM,
            accelG = detector.accelG,
            score = FuelEfficiencyScore.compute(currentSummary()).score,
            events = events.size,
            idleMs = acc.idleMs,
            gpsOk = gpsOk,
            lastTip = lastTip,
        )
    }

    private fun onEvent(e: DriveEvent) {
        events += e
        val f = lastFix
        scope.launch(Dispatchers.IO) {
            dao.insertEvent(Event(0, tripId, e.type.name, e.startMs, e.durationMs, e.peak, e.severity.name, f?.lat, f?.lon))
        }
        val tip = when (e.type) {
            EventType.HARSH_ACCEL -> "Aceleración fuerte. Suave con el acelerador ahorra combustible."
            EventType.HARSH_BRAKE -> "Frenada fuerte. Deja más distancia y anticipa."
            EventType.HARSH_CORNER -> "Curva tomada rápido."
            EventType.OVERSPEED -> "Velocidad alta sostenida. Sobre 110 el consumo sube bastante."
            EventType.LONG_IDLE -> null // already said while it happened
        }
        tip?.let { say(e.type.name, e.severity, it) }
        publish(gpsOk = true)
    }

    private fun onIdleNow(ms: Long) {
        say("IDLE", Severity.INFO, "Llevas más de un minuto detenido con el motor encendido.")
    }

    private fun say(kind: String, severity: Severity, text: String) {
        lastTip = text
        if (severity == Severity.INFO && kind != "IDLE") return // info-level events are shown, not spoken
        if (!gate.allow(kind, severity, System.currentTimeMillis())) return
        if (ttsReady && DrivePrefs.voice(this)) tts?.speak(text, TextToSpeech.QUEUE_ADD, null, kind)
    }

    private suspend fun flushSamples() {
        val batch = synchronized(pending) { pending.toList().also { pending.clear() } }
        if (batch.isNotEmpty() && tripId != 0L) dao.insertSamples(batch)
    }

    private suspend fun closeTrip(t: Trip) {
        // Rebuild an interrupted trip from its saved samples.
        val samples = dao.samples(t.id)
        if (samples.size < 2) { dao.deleteEvents(t.id); dao.deleteTrip(t.id); return }
        val a = TripAccumulator(th)
        samples.forEach { s -> if (s.lat != null && s.lon != null) a.onFix(GpsFix(s.tMs, s.lat, s.lon, s.gpsSpeedKmh ?: 0.0)) }
        val ev = dao.events(t.id)
        val summary = TripSummary(
            a.distanceM / 1000.0, a.durationMs, a.idleMs,
            ev.count { it.type == "HARSH_ACCEL" }, ev.count { it.type == "HARSH_BRAKE" }, ev.count { it.type == "HARSH_CORNER" },
            a.cruiseSpreadKmh, a.overspeedFraction,
        )
        saveTotals(t, a, summary, samples.last().tMs)
    }

    private suspend fun saveTotals(t: Trip, a: TripAccumulator, s: TripSummary, endedAt: Long) {
        val score = FuelEfficiencyScore.compute(s)
        dao.updateTrip(
            t.copy(
                endedAt = endedAt, distanceM = a.distanceM, movingMs = a.movingMs, idleMs = a.idleMs,
                maxSpeedKmh = a.maxSpeedKmh, avgMovingKmh = a.avgMovingKmh, cruiseSpreadKmh = a.cruiseSpreadKmh,
                overspeedFraction = a.overspeedFraction, fuelScore = score.score,
                scoreReasons = score.reasons.joinToString("|") { "${it.first}:${it.second}" },
            ),
        )
    }

    private fun finishTrip() {
        if (!recording) { stopSelf(); return }
        recording = false
        getSystemService(LocationManager::class.java).removeUpdates(this)
        getSystemService(SensorManager::class.java).unregisterListener(this)
        flushJob?.cancel()
        val end = lastFix?.tMs ?: System.currentTimeMillis()
        detector.flush(end)
        val summary = currentSummary()
        val id = tripId
        runBlocking(Dispatchers.IO) {
            flushSamples()
            val t = dao.trip(id) ?: return@runBlocking
            // A trip that never moved (opened by mistake) is not worth keeping.
            if (acc.distanceM < 100) {
                dao.deleteSamples(id); dao.deleteEvents(id); dao.deleteTrip(id)
            } else {
                saveTotals(t, acc, summary, end)
            }
        }
        _live.value = null
        tts?.shutdown()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (recording) finishTrip()
        scope.cancel()
        super.onDestroy()
    }
}
