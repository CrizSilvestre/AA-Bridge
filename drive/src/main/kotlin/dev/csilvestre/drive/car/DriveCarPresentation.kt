package dev.csilvestre.drive.car

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.view.Display
import dev.csilvestre.drive.data.DriveDatabase
import dev.csilvestre.drive.service.TripService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Nighthawk Drive on the car screen. Android Auto keeps running underneath while this is shown. */
class DriveCarPresentation(
    context: Context,
    display: Display,
    private val onAndroidAuto: (() -> Unit)?,
) : Presentation(context, display) {

    private val scope = MainScope()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lateinit var view: DriveDashView
        dev.csilvestre.drive.theme.NhThemes.load(context)
        view = DriveDashView(context, onToggleTrip = { toggleTrip(view) }, onAndroidAuto = onAndroidAuto)
        view.hasPermission = TripService.hasLocationPermission(context)
        setContentView(view)

        scope.launch { TripService.live.collect { view.live = it } }
        val dao = DriveDatabase.get(context).dao()
        scope.launch(Dispatchers.Main) {
            dao.tripsFlow().collect { trips ->
                val last = trips.firstOrNull()
                view.lastScore = last?.fuelScore
                view.lastKm = last?.distanceM
                view.invalidate()
            }
        }
        scope.launch(Dispatchers.Main) {
            dao.totalsSince(System.currentTimeMillis() - 7 * 86_400_000L).collect { t ->
                view.weekKm = t.distanceM ?: 0.0
                view.weekTrips = t.trips
                view.invalidate()
            }
        }
    }

    private fun toggleTrip(view: DriveDashView) {
        if (TripService.live.value != null) { TripService.stop(context); return }
        if (!TripService.hasLocationPermission(context)) {
            view.hasPermission = false
            view.notice = "Falta el permiso de ubicación: ábrelo en el teléfono una vez."
            return
        }
        try {
            TripService.start(context)
        } catch (e: Exception) {
            // Android may refuse a location service started without the phone app open.
            view.notice = "Android no dejó iniciarlo desde el carro. Inícialo en el teléfono."
        }
    }

    override fun onStop() {
        scope.cancel()
        super.onStop()
    }
}
