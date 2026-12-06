package net.uluca.mobility.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Restarts automatic backups, ContentObserverService, and periodic LiveLocationService after phone reboot.
 */
class BootAndChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val prefs = context.getSharedPreferences("uluca_mobility", Context.MODE_PRIVATE)
        val token = prefs.getString("api_token", "") ?: ""
        if (token.isBlank()) return

        val intervalMin = prefs.getInt("auto_sync_interval", 15).toLong()
        PhoneSyncWorker.schedulePeriodic(context, intervalMin)

        if (prefs.getBoolean("auto_backup_enabled", true)) {
            val observerIntent = Intent(context, ContentObserverService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(observerIntent)
            } else {
                context.startService(observerIntent)
            }
        }

        if (prefs.getBoolean("live_location_enabled", true)) {
            val locInterval = prefs.getInt("location_interval", 10)
            val locIntent = Intent(context, LiveLocationService::class.java)
                .putExtra("interval_minutes", locInterval)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(locIntent)
            } else {
                context.startService(locIntent)
            }
        }
    }
}
