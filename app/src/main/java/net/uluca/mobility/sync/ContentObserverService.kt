package net.uluca.mobility.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Telephony
import androidx.core.app.NotificationCompat

/**
 * Watches Contacts, SMS, MediaStore (DCIM), and Calendar for automatic immediate backup to uluca.net/mobility.
 */
class ContentObserverService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingDebounce: Runnable? = null

    private val observer = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            super.onChange(selfChange, uri)
            pendingDebounce?.let { mainHandler.removeCallbacks(it) }
            val task = Runnable { PhoneSyncWorker.enqueueImmediate(applicationContext) }
            pendingDebounce = task
            mainHandler.postDelayed(task, 5_000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Uluca Mobility Otomatik Yedekleme")
            .setContentText("Rehber, SMS, DCIM ve Takvim değişiklikleri otomatik eşitleniyor")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()
        startForeground(3021, notif)

        val resolver = contentResolver
        listOf(
            ContactsContract.Contacts.CONTENT_URI,
            Telephony.Sms.CONTENT_URI,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            CalendarContract.Events.CONTENT_URI
        ).forEach { uri ->
            runCatching { resolver.registerContentObserver(uri, true, observer) }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { contentResolver.unregisterContentObserver(observer) }
        pendingDebounce?.let { mainHandler.removeCallbacks(it) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Otomatik Yedekleme Servisi",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "uluca_mobility_autosync"
    }
}
