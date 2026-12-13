package dev.csilvestre.drive.data

import android.content.Context

/** Nighthawk Drive's own switches. Lives in the app's default preferences so Nighthawk Link sees the same values. */
object DrivePrefs {
    private fun prefs(c: Context) = c.getSharedPreferences(c.packageName + "_preferences", Context.MODE_PRIVATE)

    /** Shared with Nighthawk Link's settings screen (same key). */
    fun autoWithLink(c: Context) = prefs(c).getBoolean("drive_auto_trip", true)
    fun setAutoWithLink(c: Context, v: Boolean) = prefs(c).edit().putBoolean("drive_auto_trip", v).apply()

    fun voice(c: Context) = prefs(c).getBoolean("drive_voice", true)
    fun setVoice(c: Context, v: Boolean) = prefs(c).edit().putBoolean("drive_voice", v).apply()

    /** The car's Bluetooth (the UNI-T's audio), or null when not set. */
    fun carBtAddress(c: Context): String? = prefs(c).getString("drive_bt_address", null)
    fun carBtName(c: Context): String? = prefs(c).getString("drive_bt_name", null)
    fun setCarBt(c: Context, address: String?, name: String?) =
        prefs(c).edit().putString("drive_bt_address", address).putString("drive_bt_name", name).apply()

    fun stopOnBtDisconnect(c: Context) = prefs(c).getBoolean("drive_bt_stop", true)
    fun setStopOnBtDisconnect(c: Context, v: Boolean) = prefs(c).edit().putBoolean("drive_bt_stop", v).apply()
}
