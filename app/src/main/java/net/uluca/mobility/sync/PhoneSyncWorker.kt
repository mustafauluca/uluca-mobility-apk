package net.uluca.mobility.sync

import android.content.Context
import android.os.Environment
import android.provider.CalendarContract
import android.provider.Telephony
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

class PhoneSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private val client = OkHttpClient()

    override suspend fun doWork(): Result {
        val prefs = net.uluca.mobility.crypto.SecurePrefs.get(applicationContext)
        val serverUrl = prefs.getString("server_url", "https://uluca.net/mobility") ?: return Result.failure()
        val apiToken = prefs.getString("api_token", "") ?: ""
        if (!serverUrl.startsWith("https://") || apiToken.length < 32) return Result.failure()

        val lastSyncMs = prefs.getLong("last_sync_epoch_ms", 0L)

        val contactsArr = JSONArray().apply {
            for (c in ContactsBridge.readLocalContacts(applicationContext)) {
                put(JSONObject().apply {
                    put("fullName", c.fullName)
                    put("phone", c.phone)
                    put("email", c.email)
                    put("categoryName", c.categoryName)
                })
            }
        }

        val smsArray = readRecentSms(lastSyncMs)
        val filesArray = collectModifiedFiles(lastSyncMs)
        val calendarArray = readRecentCalendarEvents()

        val payload = JSONObject().apply {
            put("deviceName", android.os.Build.MODEL)
            put("contacts", contactsArr)
            put("smsMessages", smsArray)
            put("vaultFiles", filesArray)
            put("calendarEvents", calendarArray)
        }

        val req = Request.Builder()
            .url("${serverUrl.trimEnd('/')}/index.php?route=/api/android/sync")
            .header("Authorization", "Bearer $apiToken")
            .header("X-Uluca-Device-Token", apiToken)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return Result.retry()
            prefs.edit().putLong("last_sync_epoch_ms", System.currentTimeMillis()).apply()
        }
        return Result.success()
    }

    private fun readRecentSms(sinceMs: Long): JSONArray {
        val arr = JSONArray()
        val selection = if (sinceMs > 0L) "${Telephony.Sms.DATE} >= ?" else null
        val selectionArgs = if (sinceMs > 0L) arrayOf(sinceMs.toString()) else null

        val cursor = applicationContext.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE),
            selection,
            selectionArgs,
            "${Telephony.Sms.DATE} DESC LIMIT 50"
        ) ?: return arr

        cursor.use { c ->
            while (c.moveToNext()) {
                val obj = JSONObject()
                obj.put("threadAddress", c.getString(0) ?: "")
                obj.put("body", c.getString(1) ?: "")
                obj.put("sentAt", Instant.ofEpochMilli(c.getLong(2)).toString())
                obj.put("direction", if (c.getInt(3) == 2) "outgoing" else "incoming")
                arr.put(obj)
            }
        }
        return arr
    }

    private fun collectModifiedFiles(sinceMs: Long): JSONArray {
        val arr = JSONArray()
        val root = Environment.getExternalStorageDirectory()
        val folderMap = listOf(
            "DCIM" to "dcim",
            "Download" to "downloads",
            "Documents" to "docs",
            "Music" to "media",
            "Movies" to "media"
        )
        for ((dirName, bucket) in folderMap) {
            val dir = File(root, dirName)
            if (!dir.exists()) continue
            dir.walkTopDown()
                .filter { it.isFile && (sinceMs == 0L || it.lastModified() >= sinceMs) }
                .take(30)
                .forEach { file ->
                    arr.put(JSONObject().apply {
                        put("folder", bucket)
                        put("fileName", file.name)
                        put("sizeBytes", file.length())
                        put("devicePath", file.absolutePath)
                    })
                }
        }
        return arr
    }

    private fun readRecentCalendarEvents(): JSONArray {
        val arr = JSONArray()
        val cursor = applicationContext.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            arrayOf(
                CalendarContract.Events._ID,
                CalendarContract.Events.TITLE,
                CalendarContract.Events.EVENT_LOCATION,
                CalendarContract.Events.DTSTART,
                CalendarContract.Events.DTEND
            ),
            null,
            null,
            "${CalendarContract.Events.DTSTART} DESC LIMIT 25"
        ) ?: return arr

        cursor.use { c ->
            while (c.moveToNext()) {
                val title = c.getString(1) ?: continue
                arr.put(JSONObject().apply {
                    put("uid", "android-cal-${c.getLong(0)}@uluca.net")
                    put("title", title)
                    put("location", c.getString(2) ?: "")
                    put("startAt", Instant.ofEpochMilli(c.getLong(3)).toString())
                    put("endAt", Instant.ofEpochMilli(c.getLong(4)).toString())
                })
            }
        }
        return arr
    }

    companion object {
        fun schedulePeriodic(context: Context, intervalMinutes: Long = 15L) {
            val safeMinutes = maxOf(15L, intervalMinutes)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val syncWork = PeriodicWorkRequestBuilder<PhoneSyncWorker>(safeMinutes, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "uluca_mobility_sync",
                ExistingPeriodicWorkPolicy.UPDATE,
                syncWork
            )
        }

        fun enqueueImmediate(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val immediate = OneTimeWorkRequestBuilder<PhoneSyncWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "uluca_mobility_immediate_sync",
                ExistingWorkPolicy.REPLACE,
                immediate
            )
        }
    }
}
