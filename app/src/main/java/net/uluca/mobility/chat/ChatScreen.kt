package net.uluca.mobility.chat

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import net.uluca.mobility.crypto.SecurePrefs
import net.uluca.mobility.sync.ContactsBridge
import java.io.File
import java.time.Instant
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen() {
    val context = LocalContext.current
    val engine = remember { MeshNetworkEngine.get(context) }
    val prefs = remember { SecurePrefs.get(context) }

    val nodeId by engine.nodeId.collectAsState()
    val channels by engine.channels.collectAsState()
    val allMessages by engine.messages.collectAsState()
    val status by engine.status.collectAsState()

    var nodeIdDraft by remember(nodeId) { mutableStateOf(nodeId) }
    var activeChannelId by remember { mutableStateOf(ChatConstants.BROADCAST_CHANNEL_ID) }
    var selectedTransport by remember { mutableStateOf("wifi") }
    var selectedType by remember { mutableStateOf("text") }
    var messageInput by remember { mutableStateOf("") }
    var extraUrlOrPhone by remember { mutableStateOf("") }
    var contactNameDraft by remember { mutableStateOf("") }
    var feedbackText by remember { mutableStateOf("") }
    var showCreateChannel by remember { mutableStateOf(false) }
    var newChannelName by remember { mutableStateOf("") }
    var newChannelCast by remember { mutableStateOf("multicast") }
    var newChannelTargetNode by remember { mutableStateOf("") }

    var isRecording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordedAudioFile by remember { mutableStateOf<File?>(null) }

    val senderDisplayName = remember {
        prefs.getString("logged_display_name", "")?.ifBlank { Build.MODEL } ?: Build.MODEL
    }

    val activeChannel = channels.firstOrNull { it.id == activeChannelId } ?: channels.first()
    val visibleMessages = allMessages.filter { it.channelId == activeChannel.id }

    fun dispatchAttachmentFromUri(uri: Uri, typeOverride: String) {
        runCatching {
            val cr = context.contentResolver
            val mime = cr.getType(uri) ?: "application/octet-stream"
            var fileName = "dosya_${System.currentTimeMillis()}"
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    fileName = c.getString(0) ?: fileName
                }
            }
            val rawBytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
            if (rawBytes.size > 8 * 1024 * 1024) {
                feedbackText = "Dosya 8 MB sınırını aşıyor."
                return@runCatching
            }
            val b64 = Base64.encodeToString(rawBytes, Base64.NO_WRAP)
            val resolvedType = when {
                typeOverride == "image" || mime.startsWith("image/") -> "image"
                typeOverride == "audio" || mime.startsWith("audio/") -> "audio"
                else -> "file"
            }
            engine.sendMessage(
                ChatMessage(
                    id = "local-${UUID.randomUUID().toString().take(8)}",
                    clientPacketId = "pkt-${UUID.randomUUID().toString().take(12)}",
                    channelId = activeChannel.id,
                    senderUserId = "me",
                    senderName = senderDisplayName,
                    senderNodeId = nodeId,
                    targetNodeId = activeChannel.targetNodeId,
                    castMode = activeChannel.castMode,
                    transportMode = selectedTransport,
                    messageType = resolvedType,
                    text = messageInput.trim().ifBlank { fileName },
                    fileName = fileName,
                    mimeType = mime,
                    sizeBytes = rawBytes.size.toLong(),
                    contentBase64 = b64,
                    createdAt = Instant.now().toString()
                )
            )
            messageInput = ""
            feedbackText = "$fileName ($resolvedType) kuyruğa eklendi."
        }.onFailure {
            feedbackText = "Dosya okunamadı: ${it.message}"
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) dispatchAttachmentFromUri(uri, "image")
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) dispatchAttachmentFromUri(uri, "file")
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) dispatchAttachmentFromUri(uri, "audio")
    }

    @SuppressLint("MissingPermission")
    fun readGpsCoords(): Pair<Double, Double> {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        return if (loc != null) (loc.latitude to loc.longitude) else (41.0369 to 28.9850)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Acil Durum Mesh & Web Mesajlaşma", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Wi-Fi: ${if (status.wsConnected) "WebSocket Bağlı" else "Çevrimdışı"} · LAN/Wi-Fi Mesh: ${if (status.wifiMeshActive) "Aktif" else "Kapalı"} · BT Mesh: ${if (status.bluetoothActive) "Aktif" else "Kapalı"} · Kuyruk: ${status.pendingOutboxCount}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "PMR / Telsiz Köprüsü: ${status.pmrBridgeStatus} (GSM/446MHz RF harici BT-SPP/USB-OTG köprüsü gerektirir)",
                    style = MaterialTheme.typography.bodySmall
                )
                if (status.discoveredPeers.isNotEmpty()) {
                    Text(
                        "Yakındaki Mesh Düğümleri: ${status.discoveredPeers.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = nodeIdDraft,
                        onValueChange = { nodeIdDraft = it },
                        label = { Text("Çağrı / Mesh ID") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        engine.updateNodeId(nodeIdDraft)
                        feedbackText = "Çağrı ID güncellendi: ${ChatConstants.normalizeNodeId(nodeIdDraft)}"
                    }) {
                        Text("ID Kaydet")
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = {
                        val svcIntent = Intent(context, MeshRelayService::class.java)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            context.startForegroundService(svcIntent)
                        } else {
                            context.startService(svcIntent)
                        }
                        feedbackText = "Acil Mesh (Bluetooth + Wi-Fi Multicast + WebSocket) servisi başlatıldı."
                    }) {
                        Text("Mesh Servisini Başlat")
                    }
                    OutlinedButton(onClick = {
                        engine.triggerBackupAndSync()
                        feedbackText = "Yerel JSON yedek alındı ve sunucu senkronu tetiklendi."
                    }) {
                        Text("Yerel + Sunucu Yedek")
                    }
                    OutlinedButton(onClick = { showCreateChannel = !showCreateChannel }) {
                        Text(if (showCreateChannel) "İptal" else "+ Grup / DM Aç")
                    }
                }
            }
        }

        if (showCreateChannel) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Yeni Kanal (Multicast Grup veya Unicast ID)", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = newChannelName,
                        onValueChange = { newChannelName = it },
                        label = { Text("Grup / Kişi Adı") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("multicast" to "Multicast Grup", "unicast" to "Unicast (1-to-1)", "broadcast" to "Broadcast").forEach { (mode, lbl) ->
                            FilterChip(
                                selected = newChannelCast == mode,
                                onClick = { newChannelCast = mode },
                                label = { Text(lbl) }
                            )
                        }
                    }
                    if (newChannelCast == "unicast") {
                        OutlinedTextField(
                            value = newChannelTargetNode,
                            onValueChange = { newChannelTargetNode = it },
                            label = { Text("Hedef Mesh ID (Örn: ULC-A1B2C3)") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Button(onClick = {
                        engine.createChannel(newChannelName, newChannelCast, newChannelTargetNode)
                        newChannelName = ""
                        newChannelTargetNode = ""
                        showCreateChannel = false
                    }) {
                        Text("Kanalı Oluştur")
                    }
                }
            }
        }

        // Kanal Seçici
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            channels.forEach { ch ->
                FilterChip(
                    selected = ch.id == activeChannel.id,
                    onClick = { activeChannelId = ch.id },
                    label = { Text("${ch.name} [${ch.castMode.uppercase()}]") }
                )
            }
        }

        if (feedbackText.isNotBlank()) {
            Text(feedbackText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }

        // Mesaj Listesi
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(visibleMessages, key = { it.clientPacketId }) { msg ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${msg.senderName} (${msg.senderNodeId}) · ${msg.castMode.uppercase()} · ${msg.transportMode.uppercase()} · Hop ${msg.hopCount}/${msg.ttl} · ${if (msg.syncedToServer) "Sunucuda" else "Yerel Kuyruk"}",
                            style = MaterialTheme.typography.labelSmall
                        )
                        when (msg.messageType) {
                            "contact" -> Text("Kişi Kartı: ${msg.contactName} · ${msg.contactPhone} ${msg.contactEmail}")
                            "url" -> Text("Web URL: ${msg.url}")
                            "yt_url" -> Text("YouTube Video (${msg.youtubeVideoId}): https://youtu.be/${msg.youtubeVideoId}")
                            "location" -> Text("Konum (${msg.locationLabel}): ${msg.latitude}, ${msg.longitude}")
                            "live_location" -> Text("CANLI KONUM (${msg.locationLabel}): ${msg.latitude}, ${msg.longitude}")
                            "audio" -> {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Ses Kaydı: ${msg.fileName}")
                                    if (msg.contentBase64.isNotBlank()) {
                                        OutlinedButton(onClick = {
                                            runCatching {
                                                val tmp = File(context.cacheDir, "play_${msg.clientPacketId}.m4a")
                                                tmp.writeBytes(Base64.decode(msg.contentBase64, Base64.DEFAULT))
                                                MediaPlayer().apply {
                                                    setDataSource(tmp.absolutePath)
                                                    prepare()
                                                    start()
                                                }
                                            }
                                        }) { Text("Dinle") }
                                    }
                                }
                            }
                            "image", "file" -> Text("Ek (${msg.messageType}): ${msg.fileName} (${msg.sizeBytes} B)")
                            else -> Text(msg.text)
                        }
                        if (msg.text.isNotBlank() && msg.messageType != "text") {
                            Text(msg.text, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        // Taşıyıcı & Mesaj Türü Seçici + Gönderici
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "wifi" to "Wi-Fi/WS",
                        "cellular" to "Mobil Data",
                        "bluetooth" to "Bluetooth Mesh",
                        "wifi_direct" to "Wi-Fi Direct/LAN",
                        "pmr_bridge" to "PMR Köprüsü"
                    ).forEach { (tr, label) ->
                        FilterChip(
                            selected = selectedTransport == tr,
                            onClick = { selectedTransport = tr },
                            label = { Text(label) }
                        )
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "text" to "Metin",
                        "contact" to "Kişi",
                        "url" to "URL",
                        "yt_url" to "YouTube",
                        "location" to "Konum",
                        "live_location" to "Canlı Konum"
                    ).forEach { (t, lbl) ->
                        FilterChip(
                            selected = selectedType == t,
                            onClick = { selectedType = t },
                            label = { Text(lbl) }
                        )
                    }
                    OutlinedButton(onClick = { imagePicker.launch("image/*") }) { Text("Resim") }
                    OutlinedButton(onClick = { filePicker.launch("*/*") }) { Text("Dosya") }
                    OutlinedButton(onClick = { audioPicker.launch("audio/*") }) { Text("Ses Dosyası") }
                    OutlinedButton(onClick = {
                        if (!isRecording) {
                            runCatching {
                                val out = File(context.cacheDir, "ptt_${System.currentTimeMillis()}.m4a")
                                val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
                                mr.setAudioSource(MediaRecorder.AudioSource.MIC)
                                mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                                mr.setOutputFile(out.absolutePath)
                                mr.prepare()
                                mr.start()
                                recorder = mr
                                recordedAudioFile = out
                                isRecording = true
                                feedbackText = "Ses kaydı (PTT) başladı..."
                            }.onFailure { feedbackText = "Mikrofon izni veya kayıt hatası: ${it.message}" }
                        } else {
                            runCatching {
                                recorder?.stop()
                                recorder?.release()
                                recorder = null
                                isRecording = false
                                val f = recordedAudioFile
                                if (f != null && f.exists()) {
                                    val bytes = f.readBytes()
                                    engine.sendMessage(
                                        ChatMessage(
                                            id = "ptt-${UUID.randomUUID().toString().take(8)}",
                                            clientPacketId = "pkt-${UUID.randomUUID().toString().take(12)}",
                                            channelId = activeChannel.id,
                                            senderUserId = "me",
                                            senderName = senderDisplayName,
                                            senderNodeId = nodeId,
                                            targetNodeId = activeChannel.targetNodeId,
                                            castMode = activeChannel.castMode,
                                            transportMode = selectedTransport,
                                            messageType = "audio",
                                            text = "Bas-Konuş Ses Kaydı",
                                            fileName = f.name,
                                            mimeType = "audio/mp4",
                                            sizeBytes = bytes.size.toLong(),
                                            contentBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                                            createdAt = Instant.now().toString()
                                        )
                                    )
                                    feedbackText = "PTT ses mesajı gönderildi."
                                }
                            }
                        }
                    }) {
                        Text(if (isRecording) "PTT Kaydı Durdur & Gönder" else "PTT Ses Kaydet")
                    }
                }

                if (selectedType == "contact") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = contactNameDraft,
                            onValueChange = { contactNameDraft = it },
                            label = { Text("Kişi Adı") },
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = extraUrlOrPhone,
                            onValueChange = { extraUrlOrPhone = it },
                            label = { Text("Telefon") },
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            val first = ContactsBridge.readLocalContacts(context).firstOrNull()
                            if (first != null) {
                                contactNameDraft = first.fullName
                                extraUrlOrPhone = first.phone
                            } else {
                                feedbackText = "Telefon rehberinde kişi bulunamadı veya izin yok."
                            }
                        }) { Text("Rehberden Al") }
                    }
                } else if (selectedType == "url" || selectedType == "yt_url") {
                    OutlinedTextField(
                        value = extraUrlOrPhone,
                        onValueChange = { extraUrlOrPhone = it },
                        label = { Text(if (selectedType == "yt_url") "YouTube URL veya Video ID" else "https://... Web Bağlantısı") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = messageInput,
                        onValueChange = { messageInput = it },
                        label = { Text("Mesaj veya Açıklama") },
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        when (selectedType) {
                            "url" -> {
                                val cleanUrl = ChatConstants.sanitizeExternalUrl(extraUrlOrPhone)
                                if (cleanUrl == null) {
                                    feedbackText = "Yalnızca http:// veya https:// URL desteklenir."
                                    return@Button
                                }
                                engine.sendMessage(
                                    ChatMessage(
                                        id = "loc-${UUID.randomUUID().toString().take(8)}",
                                        clientPacketId = "pkt-${UUID.randomUUID().toString().take(12)}",
                                        channelId = activeChannel.id,
                                        senderUserId = "me",
                                        senderName = senderDisplayName,
                                        senderNodeId = nodeId,
                                        targetNodeId = activeChannel.targetNodeId,
                                        castMode = activeChannel.castMode,
                                        transportMode = selectedTransport,
                                        messageType = "url",
                                        text = messageInput.trim(),
                                        url = cleanUrl,
                                        createdAt = Instant.now().toString()
                                    )
                                )
                            }
                            "yt_url" -> {
                                val ytId = ChatConstants.extractYouTubeId(extraUrlOrPhone)
                                if (ytId == null) {
                                    feedbackText = "Geçerli bir YouTube bağlantısı veya 11 haneli video ID girin."
                                    return@Button
                                }
                                engine.sendMessage(
                                    ChatMessage(
                                        id = "yt-${UUID.randomUUID().toString().take(8)}",
                                        clientPacketId = "pkt-${UUID.randomUUID().toString().take(12)}",
                                        channelId = activeChannel.id,
                                        senderUserId = "me",
                                        senderName = senderDisplayName,
                                        senderNodeId = nodeId,
                                        targetNodeId = activeChannel.targetNodeId,
                                        castMode = activeChannel.castMode,
                                        transportMode = selectedTransport,
                                        messageType = "yt_url",
                                        text = messageInput.trim(),
                                        url = "https://youtu.be/$ytId",
                                        youtubeVideoId = ytId,
                                        createdAt = Instant.now().toString()
                                    )
                                )
                            }
                            "contact" -> {
                                if (contactNameDraft.isBlank() || extraUrlOrPhone.isBlank()) {
                                    feedbackText = "Kişi adı ve telefon zorunludur."
                                    return@Button
                                }
                                engine.sendMessage(
                                    ChatMessage(
                                        id = "cnt-${UUID.randomUUID().toString().take(8)}",
                                        clientPacketId = "pkt-${UUID.randomUUID().toString().take(12)}",
                                        channelId = activeChannel.id,
                                        senderUserId = "me",
                                        senderName = senderDisplayName,
                                        senderNodeId = nodeId,
                                        targetNodeId = activeChannel.targetNodeId,
                                        castMode = activeChannel.castMode,
                                        transportMode = selectedTransport,
                                        messageType = "contact",
                                        text = messageInput.trim(),
                                        contactName = contactNameDraft.trim(),
                                        contactPhone = extraUrlOrPhone.trim(),
                                        createdAt = Instant.now().toString()
                                    )
                                )
                            }
                            "location", "live_location" -> {
                                val (lat, lng) = readGpsCoords()
                                engine.sendMessage(
                                    ChatMessage(
                                        id = "gps-${UUID.randomUUID().toString().take(8)}",
                                        clientPacketId = "pkt-${UUID.randomUUID().toString().take(12)}",
                                        channelId = activeChannel.id,
                                        senderUserId = "me",
                                        senderName = senderDisplayName,
                                        senderNodeId = nodeId,
                                        targetNodeId = activeChannel.targetNodeId,
                                        castMode = activeChannel.castMode,
                                        transportMode = selectedTransport,
                                        messageType = selectedType,
                                        text = messageInput.trim(),
                                        latitude = lat,
                                        longitude = lng,
                                        locationLabel = messageInput.trim().ifBlank { if (selectedType == "live_location") "Canlı GPS" else "Konum" },
                                        liveActive = selectedType == "live_location",
                                        createdAt = Instant.now().toString()
                                    )
                                )
                            }
                            else -> {
                                if (messageInput.isBlank()) return@Button
                                engine.sendMessage(
                                    ChatMessage(
                                        id = "txt-${UUID.randomUUID().toString().take(8)}",
                                        clientPacketId = "pkt-${UUID.randomUUID().toString().take(12)}",
                                        channelId = activeChannel.id,
                                        senderUserId = "me",
                                        senderName = senderDisplayName,
                                        senderNodeId = nodeId,
                                        targetNodeId = activeChannel.targetNodeId,
                                        castMode = activeChannel.castMode,
                                        transportMode = selectedTransport,
                                        messageType = "text",
                                        text = messageInput.trim(),
                                        createdAt = Instant.now().toString()
                                    )
                                )
                            }
                        }
                        messageInput = ""
                        extraUrlOrPhone = ""
                        feedbackText = "Mesaj yerel kasaya yazıldı ve seçili taşıyıcıya gönderildi."
                    }) {
                        Text("Gönder")
                    }
                }
            }
        }
    }
}
