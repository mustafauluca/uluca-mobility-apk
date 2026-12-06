package net.uluca.mobility.chat

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Keeps Bluetooth Classic SPP/BLE and Wi-Fi Direct / Multicast Mesh active in emergencies
 * even when base stations are down and the screen is locked.
 */
class MeshRelayService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startMeshNotification()
        MeshNetworkEngine.get(applicationContext).startAllTransports()
        return START_STICKY
    }

    private fun startMeshNotification() {
        val channelId = "uluca_mesh_relay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Acil Mesh & Telsiz Köprüsü", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Uluca Acil Mesh Aktif")
            .setContentText("Bluetooth + Wi-Fi Mesh ve sunucu senkronizasyonu dinlemede")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()
        startForeground(4043, notification)
    }

    override fun onDestroy() {
        MeshNetworkEngine.get(applicationContext).stopOfflineTransports()
        super.onDestroy()
    }
}
