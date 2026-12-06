package net.uluca.mobility.sync

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Sends encrypted live GPS coordinates to uluca.net/mobility/api/android/location
 * at configured intervals: 1, 5, 10, 30, 60 (1h), 120 (2h), 360 (6h), 720 (12h), 1440 (24h) minutes.
 */
class LiveLocationService : Service() {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val client = OkHttpClient()
    private var loopJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = net.uluca.mobility.crypto.SecurePrefs.get(this)
        val intervalMinutes = intent?.getIntExtra("interval_minutes", prefs.getInt("location_interval", 10))
            ?: prefs.getInt("location_interval", 10)
        prefs.edit().putInt("location_interval", intervalMinutes).apply()

        startForegroundNotification(intervalMinutes)
        loopJob?.cancel()
        loopJob = scope.launch {
            while (isActive) {
                sendCurrentLocation(intervalMinutes)
                delay(intervalMinutes.coerceAtLeast(1) * 60_000L)
            }
        }
        return START_STICKY
    }

    private fun startForegroundNotification(intervalMinutes: Int) {
        val channelId = "uluca_live_location"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Canlı Konum Senkronizasyonu", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val label = if (intervalMinutes >= 60) "${intervalMinutes / 60} saat" else "$intervalMinutes dakika"
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Uluca Mobility Canlı Konum")
            .setContentText("Her $label periyodunda şifreli konum gönderiliyor")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
        startForeground(4041, notification)
    }

    @SuppressLint("MissingPermission")
    private fun sendCurrentLocation(intervalMinutes: Int) {
        val prefs = net.uluca.mobility.crypto.SecurePrefs.get(this)
        val serverUrl = prefs.getString("server_url", "https://uluca.net/mobility") ?: return
        val apiToken = prefs.getString("api_token", "") ?: ""
        if (!serverUrl.startsWith("https://") || apiToken.length < 32) return

        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val loc: Location = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            ?: return

        val payload = JSONObject().apply {
            put("deviceId", Build.MODEL.lowercase().replace(" ", "-"))
            put("deviceName", Build.MODEL)
            put("latitude", loc.latitude)
            put("longitude", loc.longitude)
            put("accuracyMeters", loc.accuracy.toDouble())
            put("intervalMinutes", intervalMinutes)
            put("placeLabel", "Android GPS")
        }

        val req = Request.Builder()
            .url("${serverUrl.trimEnd('/')}/index.php?route=/api/android/location")
            .header("Authorization", "Bearer $apiToken")
            .header("X-Uluca-Device-Token", apiToken)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        runCatching { client.newCall(req).execute().close() }
    }

    override fun onDestroy() {
        loopJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
