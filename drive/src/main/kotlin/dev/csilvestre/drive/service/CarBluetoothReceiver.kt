package dev.csilvestre.drive.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.csilvestre.drive.R
import dev.csilvestre.drive.data.DrivePrefs

/**
 * The car's Bluetooth connecting means the engine is on. Android won't let a background app
 * start location tracking by itself, so we ask with one tap on a notification; Bluetooth
 * dropping (engine off) ends the trip on its own.
 */
class CarBluetoothReceiver : BroadcastReceiver() {

    companion object {
        private const val CHANNEL = "nighthawk_drive_car"
        private const val NOTIF_ID = 4118

        fun dismiss(context: Context) =
            context.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val car = DrivePrefs.carBtAddress(context) ?: return
        val device: BluetoothDevice? = if (android.os.Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
        if (device?.address != car) return
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> if (TripService.live.value == null) askToStart(context)
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                dismiss(context)
                if (TripService.live.value != null && DrivePrefs.stopOnBtDisconnect(context)) TripService.stop(context)
            }
        }
    }

    private fun askToStart(context: Context) {
        if (!TripService.hasLocationPermission(context)) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Carro conectado", NotificationManager.IMPORTANCE_HIGH))
        val start = PendingIntent.getForegroundService(
            context, 2,
            Intent(context, TripService::class.java).setAction(TripService.ACTION_START).putExtra(TripService.EXTRA_AUTO, true),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 3, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_drive)
            .setContentTitle("${DrivePrefs.carBtName(context) ?: "Carro"} conectado")
            .setContentText("Toca Iniciar viaje para registrarlo.")
            .setColor(dev.csilvestre.drive.theme.NhThemes.load(context).accent)
            .setAutoCancel(true)
            .setTimeoutAfter(10 * 60_000L)
            .setContentIntent(start)
            .addAction(0, "Iniciar viaje", start)
            .apply { if (open != null) addAction(0, "Abrir", open) }
            .build()
        nm.notify(NOTIF_ID, n)
    }
}
