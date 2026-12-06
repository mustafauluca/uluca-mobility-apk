package net.uluca.mobility

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.uluca.mobility.chat.ChatScreen
import net.uluca.mobility.crypto.SecurePrefs
import net.uluca.mobility.sync.ContentObserverService
import net.uluca.mobility.sync.LiveLocationService
import net.uluca.mobility.sync.PhoneSyncWorker
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val deepLinkToken = intent?.data?.getQueryParameter("token")
        val deepLinkUrl = intent?.data?.getQueryParameter("url")

        setContent {
            MaterialTheme {
                MobilityBridgeScreen(
                    initialUrl = deepLinkUrl ?: "https://uluca.net/mobility",
                    initialToken = deepLinkToken ?: ""
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MobilityBridgeScreen(initialUrl: String, initialToken: String) {
    val context = LocalContext.current
    val prefs = remember { SecurePrefs.get(context) }
    val scope = rememberCoroutineScope()
    val http = remember { OkHttpClient() }

    var activeSection by remember { mutableIntStateOf(0) }
    var serverUrl by remember { mutableStateOf(prefs.getString("server_url", initialUrl) ?: initialUrl) }
    var loginId by remember { mutableStateOf(prefs.getString("logged_in_user", "") ?: "") }
    var password by remember { mutableStateOf("") }
    var deviceName by remember {
        mutableStateOf(prefs.getString("device_name", Build.MODEL ?: "Android Telefon") ?: "Android Telefon")
    }
    var apiToken by remember {
        mutableStateOf(
            if (initialToken.isNotBlank()) initialToken
            else (prefs.getString("api_token", "") ?: "")
        )
    }
    var loggedDisplayName by remember { mutableStateOf(prefs.getString("logged_display_name", "") ?: "") }
    var storageFolder by remember { mutableStateOf(prefs.getString("storage_folder", "") ?: "") }
    var showTokenField by remember { mutableStateOf(initialToken.isNotBlank()) }
    var statusText by remember {
        mutableStateOf(
            if (apiToken.isNotBlank() && loggedDisplayName.isNotBlank()) {
                "Oturum aktif: $loggedDisplayName ($storageFolder)"
            } else {
                "Site hesabınızla giriş yapın; tüm telefon verileriniz yalnızca kendi klasörünüze şifreli yedeklenir."
            }
        )
    }

    val requiredPermissions = remember {
        buildList {
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.WRITE_CONTACTS)
            add(Manifest.permission.READ_SMS)
            add(Manifest.permission.READ_CALENDAR)
            add(Manifest.permission.WRITE_CALENDAR)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.POST_NOTIFICATIONS)
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }.toTypedArray()
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.count { it }
        statusText = "$granted / ${results.size} çalışma zamanı izni onaylandı."
    }

    Scaffold(
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = activeSection == 0,
                    onClick = { activeSection = 0 },
                    label = { Text("Kasa & Senkron") },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = activeSection == 1,
                    onClick = { activeSection = 1 },
                    label = { Text("Acil & Mesh Chat") },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    ) { padding ->
        if (activeSection == 1) {
            Box(modifier = Modifier.padding(padding).fillMaxSize()) {
                ChatScreen()
            }
        } else {
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Uluca Mobility — Kişisel Kasa Köprüsü", style = MaterialTheme.typography.headlineSmall)
            Text(statusText, style = MaterialTheme.typography.bodyMedium)

            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text("Sunucu Adresi (Yalnızca HTTPS)") },
                modifier = Modifier.fillMaxWidth()
            )

            HorizontalDivider()
            Text("1. Kullanıcı Hesabı ile Oturum Aç", style = MaterialTheme.typography.titleMedium)

            OutlinedTextField(
                value = loginId,
                onValueChange = { loginId = it },
                label = { Text("Kullanıcı Adı veya E-posta") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Hesap Parolası") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = deviceName,
                onValueChange = { deviceName = it },
                label = { Text("Cihaz Adı") },
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        val cleanUrl = serverUrl.trim().trimEnd('/')
                        val cleanLogin = loginId.trim()
                        if (!cleanUrl.startsWith("https://")) {
                            statusText = "Güvenlik hatası: Sunucu adresi https:// ile başlamalıdır."
                            return@Button
                        }
                        if (cleanLogin.isEmpty() || password.isEmpty()) {
                            statusText = "Lütfen kullanıcı adınızı ve parolanızı girin."
                            return@Button
                        }
                        statusText = "Sunucuda hesap doğrulanıyor..."
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) {
                                runCatching {
                                    val bodyJson = JSONObject().apply {
                                        put("loginId", cleanLogin)
                                        put("password", password)
                                        put("deviceName", deviceName.trim().ifEmpty { "Android Telefon" })
                                        put("androidVersion", "Android ${Build.VERSION.RELEASE}")
                                    }
                                    val req = Request.Builder()
                                        .url("$cleanUrl/index.php?route=/api/android/login")
                                        .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                                        .build()
                                    http.newCall(req).execute().use { resp ->
                                        val body = resp.body?.string() ?: "{}"
                                        val json = JSONObject(body)
                                        if (resp.isSuccessful && json.optBoolean("ok")) {
                                            val token = json.optString("token")
                                            val userObj = json.optJSONObject("user")
                                            val uName = userObj?.optString("username", cleanLogin) ?: cleanLogin
                                            val disp = userObj?.optString("display_name")?.ifBlank { userObj.optString("displayName", uName) } ?: uName
                                            val folder = userObj?.optString("storage_folder")?.ifBlank { userObj.optString("storageFolder", "") } ?: ""
                                            Quad(true, token, disp, folder)
                                        } else {
                                            Quad(false, json.optString("error", "Giriş reddedildi (${resp.code})"), "", "")
                                        }
                                    }
                                }.getOrElse { Quad(false, "Ağ/TLS hatası: ${it.message}", "", "") }
                            }
                            if (outcome.ok && outcome.second.length >= 32) {
                                apiToken = outcome.second
                                loggedDisplayName = outcome.third
                                storageFolder = outcome.fourth
                                password = ""
                                prefs.edit()
                                    .putString("server_url", cleanUrl)
                                    .putString("api_token", outcome.second)
                                    .putString("logged_in_user", cleanLogin)
                                    .putString("logged_display_name", outcome.third)
                                    .putString("storage_folder", outcome.fourth)
                                    .putString("device_name", deviceName.trim())
                                    .apply()
                                statusText = "Bağlantı hazır: ${outcome.third} (Klasör: ${outcome.fourth}). Token Keystore'a şifrelendi."
                            } else {
                                statusText = outcome.second
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Giriş Yap ve Cihazı Bağla")
                }
                if (apiToken.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            apiToken = ""
                            loggedDisplayName = ""
                            storageFolder = ""
                            prefs.edit()
                                .remove("api_token")
                                .remove("logged_display_name")
                                .remove("storage_folder")
                                .apply()
                            statusText = "Cihaz oturumu kapatıldı. Başka bir kullanıcı ile giriş yapabilirsiniz."
                        }
                    ) {
                        Text("Çıkış")
                    }
                }
            }

            if (loggedDisplayName.isNotBlank()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Aktif Kullanıcı: $loggedDisplayName", style = MaterialTheme.typography.titleSmall)
                        Text("İzole Sunucu Klasörü: $storageFolder", style = MaterialTheme.typography.bodySmall)
                        Text("Cihaz Durumu: Keystore Şifreli Token Kayıtlı", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            TextButton(onClick = { showTokenField = !showTokenField }) {
                Text(if (showTokenField) "Manuel Cihaz Anahtarını Gizle" else "Veya Web Panelinden Üretilen Cihaz Anahtarını Gir")
            }

            if (showTokenField) {
                OutlinedTextField(
                    value = apiToken,
                    onValueChange = { apiToken = it },
                    label = { Text("Cihaz Bearer Anahtarı (İsteğe Bağlı)") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            OutlinedButton(
                onClick = {
                    val cleanUrl = serverUrl.trim().trimEnd('/')
                    val cleanToken = apiToken.trim()
                    if (!cleanUrl.startsWith("https://")) {
                        statusText = "Güvenlik hatası: Sunucu adresi https:// ile başlamalıdır."
                        return@OutlinedButton
                    }
                    if (cleanToken.length < 32) {
                        statusText = "Önce hesabınızla giriş yapın veya geçerli cihaz anahtarı girin."
                        return@OutlinedButton
                    }
                    statusText = "Sunucu ve kullanıcı klasörü doğrulanıyor..."
                    scope.launch {
                        val resultText = withContext(Dispatchers.IO) {
                            runCatching {
                                val req = Request.Builder()
                                    .url("$cleanUrl/index.php?route=/api/android/ping")
                                    .header("Authorization", "Bearer $cleanToken")
                                    .header("X-Uluca-Device-Token", cleanToken)
                                    .get()
                                    .build()
                                http.newCall(req).execute().use { resp ->
                                    val body = resp.body?.string() ?: "{}"
                                    val json = JSONObject(body)
                                    if (resp.isSuccessful && json.optBoolean("ok")) {
                                        "Doğrulandı: ${json.optString("display_name")} · ${json.optString("device_name")} (${json.optString("storage_folder")})"
                                    } else {
                                        "Reddedildi (${resp.code}): " + json.optString("error", "Yetkisiz")
                                    }
                                }
                            }.getOrElse { "Ağ/TLS hatası: ${it.message}" }
                        }
                        statusText = resultText
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Bağlantıyı ve Hesap Klasörünü Test Et")
            }

            HorizontalDivider()
            Text("2. Telefon İzinleri & Otomatik Yedekleme", style = MaterialTheme.typography.titleMedium)

            Button(
                onClick = { permLauncher.launch(requiredPermissions) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Rehber, SMS, Takvim, Konum ve Medya İzinlerini Ver")
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                OutlinedButton(
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Tüm Dosyalar Erişimi (Downloads & Docs) İzni Ver")
                }
            }

            Button(
                onClick = {
                    val cleanUrl = serverUrl.trim().trimEnd('/')
                    val cleanToken = apiToken.trim()
                    if (!cleanUrl.startsWith("https://")) {
                        statusText = "Güvenlik hatası: Yalnızca https:// sunucuya izin verilir."
                        return@Button
                    }
                    if (cleanToken.length < 32) {
                        statusText = "Önce hesabınızla giriş yapıp cihazı bağlayın."
                        return@Button
                    }
                    prefs.edit()
                        .putString("server_url", cleanUrl)
                        .putString("api_token", cleanToken)
                        .putBoolean("auto_backup_enabled", true)
                        .putBoolean("live_location_enabled", true)
                        .apply()

                    PhoneSyncWorker.schedulePeriodic(context, 15L)
                    PhoneSyncWorker.enqueueImmediate(context)
                    val obsIntent = Intent(context, ContentObserverService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(obsIntent)
                    } else {
                        context.startService(obsIntent)
                    }
                    statusText = "Otomatik anlık ve periyodik yedekleme hesabınız için başlatıldı."
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Otomatik Yedeklemeyi Başlat")
            }

            HorizontalDivider()
            Text("3. Canlı Konum Gönderme Periyodu", style = MaterialTheme.typography.titleMedium)
            val intervals = listOf(
                1 to "1 dk", 5 to "5 dk", 10 to "10 dk", 30 to "30 dk",
                60 to "1 saat", 120 to "2 saat", 360 to "6 saat", 720 to "12 saat", 1440 to "24 saat"
            )
            var selectedInterval by remember { mutableIntStateOf(prefs.getInt("location_interval", 10)) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                intervals.forEach { (mins, label) ->
                    FilterChip(
                        selected = selectedInterval == mins,
                        onClick = { selectedInterval = mins },
                        label = { Text(label) }
                    )
                }
            }
            Button(
                onClick = {
                    val svcIntent = Intent(context, LiveLocationService::class.java)
                        .putExtra("interval_minutes", selectedInterval)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(svcIntent)
                    } else {
                        context.startService(svcIntent)
                    }
                    statusText = "Canlı konum gönderimi ${intervals.first { it.first == selectedInterval }.second} periyoduyla başlatıldı."
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Canlı Konum Gönderimini Başlat")
            }

            HorizontalDivider()
            Text("İzin Durumu", style = MaterialTheme.typography.titleMedium)
            requiredPermissions.forEach { perm ->
                val granted = ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
                Text("${perm.substringAfterLast('.')}: ${if (granted) "Onaylı" else "Bekleniyor"}")
            }
        }
        }
    }
}

private data class Quad(val ok: Boolean, val second: String, val third: String, val fourth: String)
