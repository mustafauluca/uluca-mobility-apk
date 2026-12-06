package net.uluca.mobility.chat

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.net.wifi.WifiManager
import android.os.ParcelUuid
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.uluca.mobility.crypto.SecurePrefs
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class MeshStatusSnapshot(
    val wsConnected: Boolean = false,
    val wifiMeshActive: Boolean = false,
    val bluetoothActive: Boolean = false,
    val pmrBridgeStatus: String = "Hazır (Harici BT-SPP / USB-OTG PMR Köprüsü bekleniyor)",
    val discoveredPeers: List<String> = emptyList(),
    val pendingOutboxCount: Int = 0,
    val lastSyncInfo: String = "Henüz senkronize edilmedi"
)

/**
 * Multi-transport emergency & online messaging engine:
 *  1. Online: Wi-Fi / Mobile Data + WebSocket + HTTPS Server Vault Sync (/api/chat/ endpoints)
 *  2. Base-Station-Free LAN / Wi-Fi Direct: UDP Multicast 239.255.77.88:44646 with TTL hop relay
 *  3. Base-Station-Free Bluetooth: Bluetooth Classic SPP/RFCOMM + BLE Discovery Beacon
 *  4. External PMR446 / LoRa TNC Bridge over Bluetooth Serial Port Profile (00001101-...)
 *     (Android locks GSM/LTE cellular RF inside modem firmware; raw UHF/GSM requires external bridge)
 */
class MeshNetworkEngine private constructor(private val appContext: Context) {

    private val store = LocalChatStore(appContext)
    private val prefs = SecurePrefs.get(appContext)
    private val http = OkHttpClient()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val seenPacketIds = ConcurrentHashMap.newKeySet<String>()

    private val _nodeId = MutableStateFlow(store.getOrCreateNodeId())
    val nodeId: StateFlow<String> = _nodeId.asStateFlow()

    private val _channels = MutableStateFlow(store.loadChannels())
    val channels: StateFlow<List<ChatChannel>> = _channels.asStateFlow()

    private val _messages = MutableStateFlow(store.loadMessages())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _status = MutableStateFlow(
        MeshStatusSnapshot(pendingOutboxCount = store.getPendingOutbox().size)
    )
    val status: StateFlow<MeshStatusSnapshot> = _status.asStateFlow()

    private var webSocket: WebSocket? = null
    private var udpJob: Job? = null
    private var btServerJob: Job? = null
    private var syncLoopJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var btServerSocket: BluetoothServerSocket? = null

    init {
        _messages.value.forEach { seenPacketIds.add(it.clientPacketId) }
    }

    fun startAllTransports() {
        startUdpMulticastMesh()
        startBluetoothMesh()
        connectWebSocket()
        if (syncLoopJob == null || syncLoopJob?.isActive != true) {
            syncLoopJob = scope.launch {
                while (isActive) {
                    syncWithServer()
                    delay(20_000L)
                }
            }
        }
    }

    fun stopOfflineTransports() {
        udpJob?.cancel()
        btServerJob?.cancel()
        runCatching { btServerSocket?.close() }
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        webSocket?.close(1000, "Kapatıldı")
        webSocket = null
        _status.value = _status.value.copy(
            wsConnected = false,
            wifiMeshActive = false,
            bluetoothActive = false
        )
    }

    fun updateNodeId(newId: String) {
        val clean = store.setNodeId(newId)
        _nodeId.value = clean
        scope.launch {
            val payload = JSONObject().put("nodeId", clean).toString()
            callApiWithFallback("/api/chat/node-id", "PATCH", payload)
        }
    }

    fun createChannel(name: String, castMode: String, targetNodeId: String) {
        val cleanName = name.trim().ifBlank { if (castMode == "unicast") "DM $targetNodeId" else "Grup" }
        val ch = ChatChannel(
            id = "ch-${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            castMode = castMode,
            targetNodeId = if (castMode == "unicast") ChatConstants.normalizeNodeId(targetNodeId) else "*",
            updatedAt = Instant.now().toString()
        )
        val next = (_channels.value + ch).distinctBy { it.id }
        store.saveChannels(next)
        _channels.value = next

        scope.launch {
            val body = JSONObject().apply {
                put("name", cleanName)
                put("castMode", castMode)
                put("targetNodeId", ch.targetNodeId)
            }.toString()
            callApiWithFallback("/api/chat/channels", "POST", body)
            syncWithServer()
        }
    }

    fun sendMessage(msg: ChatMessage) {
        val prepared = msg.copy(
            clientPacketId = msg.clientPacketId.ifBlank { "pkt-${UUID.randomUUID().toString().take(12)}" },
            senderNodeId = _nodeId.value,
            createdAt = msg.createdAt.ifBlank { Instant.now().toString() }
        )
        seenPacketIds.add(prepared.clientPacketId)
        val merged = store.upsertMessages(listOf(prepared))
        _messages.value = merged
        updatePendingCount()

        scope.launch {
            when (prepared.transportMode) {
                "wifi_direct" -> broadcastUdpMeshFrame(prepared)
                "bluetooth" -> sendViaBluetoothClassic(prepared)
                "pmr_bridge" -> sendViaPmrTncBridge(prepared)
                else -> {
                    broadcastUdpMeshFrame(prepared)
                    val wsSent = trySendViaWebSocket(prepared)
                    if (!wsSent) {
                        flushOutboxToServer()
                    }
                }
            }
            flushOutboxToServer()
        }
    }

    fun triggerBackupAndSync() {
        scope.launch {
            store.exportJsonBackupFile()
            syncWithServer()
        }
    }

    fun connectWebSocket() {
        val serverUrl = prefs.getString("server_url", "")?.trim()?.trimEnd('/') ?: ""
        val apiToken = prefs.getString("api_token", "")?.trim() ?: ""
        if (!serverUrl.startsWith("https://") || apiToken.length < 32) return

        val baseWs = serverUrl.replaceFirst("https://", "wss://")
            .replace(Regex("/mobility$"), "")
        val wsPath = if (serverUrl.endsWith("/mobility")) "/mobility/ws/chat" else "/ws/chat"
        val req = Request.Builder()
            .url("$baseWs$wsPath?token=$apiToken")
            .build()

        webSocket?.close(1000, "Yenileniyor")
        webSocket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _status.value = _status.value.copy(wsConnected = true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val json = JSONObject(text)
                    when (json.optString("type")) {
                        "chat:message" -> {
                            val msgObj = json.optJSONObject("message") ?: return@runCatching
                            val msg = ChatMessage.fromServerJson(msgObj)
                            seenPacketIds.add(msg.clientPacketId)
                            _messages.value = store.upsertMessages(listOf(msg))
                        }
                        "chat:ack" -> {
                            val pktId = json.optString("clientPacketId")
                            if (pktId.isNotBlank()) {
                                _messages.value = store.markSynced(setOf(pktId))
                                updatePendingCount()
                            }
                        }
                        "chat:channel" -> {
                            val chObj = json.optJSONObject("channel") ?: return@runCatching
                            val ch = ChatChannel.fromJson(chObj)
                            val merged = (_channels.value + ch).distinctBy { it.id }
                            store.saveChannels(merged)
                            _channels.value = merged
                        }
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _status.value = _status.value.copy(wsConnected = false)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _status.value = _status.value.copy(wsConnected = false)
            }
        })
    }

    private fun trySendViaWebSocket(msg: ChatMessage): Boolean {
        val ws = webSocket ?: return false
        val envelope = JSONObject().apply {
            put("type", "chat:send")
            put("data", msg.toApiJson())
        }
        return ws.send(envelope.toString())
    }

    suspend fun syncWithServer() {
        flushOutboxToServer()
        val resp = callApiWithFallback("/api/chat/bootstrap", "GET", null) ?: return
        runCatching {
            val json = JSONObject(resp)
            val chArr = json.optJSONArray("channels")
            if (chArr != null) {
                val serverChannels = buildList {
                    for (i in 0 until chArr.length()) add(ChatChannel.fromJson(chArr.getJSONObject(i)))
                }
                val mergedChannels = (serverChannels + _channels.value).distinctBy { it.id }
                store.saveChannels(mergedChannels)
                _channels.value = mergedChannels
            }
            val msgArr = json.optJSONArray("messages")
            if (msgArr != null) {
                val serverMsgs = buildList {
                    for (i in 0 until msgArr.length()) add(ChatMessage.fromServerJson(msgArr.getJSONObject(i)))
                }
                serverMsgs.forEach { seenPacketIds.add(it.clientPacketId) }
                _messages.value = store.upsertMessages(serverMsgs)
            }
            _status.value = _status.value.copy(
                lastSyncInfo = "Sunucu senkron tamam (${Instant.now().toString().substring(11, 19)})",
                pendingOutboxCount = store.getPendingOutbox().size
            )
        }
    }

    private suspend fun flushOutboxToServer() {
        val pending = store.getPendingOutbox()
        if (pending.isEmpty()) return
        val packetsArr = JSONArray()
        pending.forEach { packetsArr.put(it.toApiJson()) }
        val payload = JSONObject().put("packets", packetsArr).toString()
        val resp = callApiWithFallback("/api/chat/mesh-sync", "POST", payload) ?: return
        runCatching {
            val json = JSONObject(resp)
            if (json.optBoolean("ok")) {
                val ackIds = pending.map { it.clientPacketId }.toSet()
                _messages.value = store.markSynced(ackIds)
                updatePendingCount()
            }
        }
    }

    private fun startUdpMulticastMesh() {
        if (udpJob?.isActive == true) return
        udpJob = scope.launch {
            runCatching {
                val wifi = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                multicastLock = wifi.createMulticastLock("uluca_mesh_lock").apply {
                    setReferenceCounted(true)
                    acquire()
                }
                val group = InetAddress.getByName(ChatConstants.MESH_MULTICAST_GROUP)
                val socket = MulticastSocket(ChatConstants.MESH_UDP_PORT).apply {
                    reuseAddress = true
                    joinGroup(group)
                }
                _status.value = _status.value.copy(wifiMeshActive = true)
                val buf = ByteArray(65507)
                while (isActive) {
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val frame = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                    handleIncomingMeshFrame(frame, via = "wifi_direct")
                }
            }.onFailure {
                _status.value = _status.value.copy(wifiMeshActive = false)
            }
        }
    }

    private fun broadcastUdpMeshFrame(msg: ChatMessage) {
        runCatching {
            val bytes = msg.toWireFrame().toByteArray(StandardCharsets.UTF_8)
            val group = InetAddress.getByName(ChatConstants.MESH_MULTICAST_GROUP)
            MulticastSocket().use { sock ->
                sock.timeToLive = 4
                val pkt = DatagramPacket(bytes, bytes.size, group, ChatConstants.MESH_UDP_PORT)
                sock.send(pkt)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBluetoothMesh() {
        if (btServerJob?.isActive == true) return
        val btMgr = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter = btMgr?.adapter ?: return
        if (!adapter.isEnabled) return

        btServerJob = scope.launch {
            runCatching {
                val uuid = UUID.fromString(ChatConstants.ULUCA_SPP_UUID)
                btServerSocket = adapter.listenUsingRfcommWithServiceRecord("UlucaEmergencyMesh", uuid)
                _status.value = _status.value.copy(bluetoothActive = true)
                startBleBeacon(adapter)

                while (isActive) {
                    val sock = btServerSocket?.accept() ?: break
                    launch {
                        runCatching {
                            val reader = BufferedReader(InputStreamReader(sock.inputStream, StandardCharsets.UTF_8))
                            var line: String?
                            while (reader.readLine().also { line = it } != null) {
                                handleIncomingMeshFrame(line!!, via = "bluetooth")
                            }
                            sock.close()
                        }
                    }
                }
            }.onFailure {
                _status.value = _status.value.copy(bluetoothActive = false)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBleBeacon(adapter: BluetoothAdapter) {
        runCatching {
            val advertiser = adapter.bluetoothLeAdvertiser
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
                .setConnectable(false)
                .build()
            val beaconData = "ULC|${_nodeId.value}".toByteArray(StandardCharsets.UTF_8)
            val data = AdvertiseData.Builder()
                .addServiceUuid(ParcelUuid(UUID.fromString(ChatConstants.ULUCA_SPP_UUID)))
                .addServiceData(ParcelUuid(UUID.fromString(ChatConstants.ULUCA_SPP_UUID)), beaconData)
                .build()
            advertiser?.startAdvertising(settings, data, object : AdvertiseCallback() {})

            val scanner = adapter.bluetoothLeScanner
            scanner?.startScan(object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val svc = result.scanRecord?.getServiceData(ParcelUuid(UUID.fromString(ChatConstants.ULUCA_SPP_UUID)))
                    if (svc != null) {
                        val label = String(svc, StandardCharsets.UTF_8)
                        val peers = (_status.value.discoveredPeers + label).distinct().takeLast(20)
                        _status.value = _status.value.copy(discoveredPeers = peers)
                    }
                }
            })
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendViaBluetoothClassic(msg: ChatMessage) {
        val btMgr = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val adapter = btMgr.adapter ?: return
        if (!adapter.isEnabled) return
        val frame = (msg.toWireFrame() + "\n").toByteArray(StandardCharsets.UTF_8)
        val uuid = UUID.fromString(ChatConstants.ULUCA_SPP_UUID)

        for (device: BluetoothDevice in adapter.bondedDevices.orEmpty()) {
            runCatching {
                val sock: BluetoothSocket = device.createRfcommSocketToServiceRecord(uuid)
                sock.connect()
                sock.outputStream.write(frame)
                sock.outputStream.flush()
                sock.close()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendViaPmrTncBridge(msg: ChatMessage) {
        val btMgr = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val adapter = btMgr.adapter ?: return
        if (!adapter.isEnabled) {
            _status.value = _status.value.copy(pmrBridgeStatus = "Bluetooth kapalı; harici PMR/LoRa TNC köprüsüne bağlanılamadı")
            return
        }
        val sppUuid = UUID.fromString(ChatConstants.STANDARD_TNC_SPP_UUID)
        val atPacket = ("AT+ULCM=${msg.toWireFrame()}\n").toByteArray(StandardCharsets.UTF_8)
        var sentCount = 0
        for (device in adapter.bondedDevices.orEmpty()) {
            val name = (device.name ?: "").uppercase()
            if (name.contains("PMR") || name.contains("TNC") || name.contains("APRS") || name.contains("LORA") || name.contains("RADIO")) {
                runCatching {
                    val sock = device.createRfcommSocketToServiceRecord(sppUuid)
                    sock.connect()
                    sock.outputStream.write(atPacket)
                    sock.outputStream.flush()
                    sock.close()
                    sentCount++
                }
            }
        }
        _status.value = _status.value.copy(
            pmrBridgeStatus = if (sentCount > 0) "PMR/LoRa TNC köprüsüne iletildi ($sentCount cihaz)"
            else "Eşleşmiş PMR/LoRa TNC cihazı bulunamadı; paket yerel kuyruğa kaydedildi"
        )
    }

    private fun handleIncomingMeshFrame(raw: String, via: String) {
        val msg = ChatMessage.fromWireFrame(raw) ?: return
        if (msg.senderNodeId == _nodeId.value) return
        if (!seenPacketIds.add(msg.clientPacketId)) return

        val shouldAcceptForUser = msg.castMode != "unicast" || msg.targetNodeId == _nodeId.value
        if (shouldAcceptForUser) {
            _messages.value = store.upsertMessages(listOf(msg.copy(transportMode = via, syncedToServer = false)))
            updatePendingCount()
        }

        // TTL multi-hop mesh relay if packet still has remaining hops
        if (msg.hopCount + 1 < msg.ttl) {
            val relayCopy = msg.copy(hopCount = msg.hopCount + 1)
            broadcastUdpMeshFrame(relayCopy)
            if (via != "bluetooth") sendViaBluetoothClassic(relayCopy)
        }
    }

    private fun updatePendingCount() {
        _status.value = _status.value.copy(pendingOutboxCount = store.getPendingOutbox().size)
    }

    private fun callApiWithFallback(route: String, method: String, jsonBody: String?): String? {
        val serverUrl = prefs.getString("server_url", "")?.trim()?.trimEnd('/') ?: ""
        val apiToken = prefs.getString("api_token", "")?.trim() ?: ""
        if (!serverUrl.startsWith("https://") || apiToken.length < 32) return null

        val endpoints = listOf(
            "$serverUrl/index.php?route=$route",
            "$serverUrl$route"
        )
        for (target in endpoints) {
            val result = runCatching {
                val builder = Request.Builder()
                    .url(target)
                    .header("Authorization", "Bearer $apiToken")
                    .header("X-Uluca-Device-Token", apiToken)
                val reqBody = jsonBody?.toRequestBody("application/json; charset=utf-8".toMediaType())
                when (method) {
                    "POST" -> builder.post(reqBody ?: "".toRequestBody("application/json".toMediaType()))
                    "PATCH" -> builder.patch(reqBody ?: "".toRequestBody("application/json".toMediaType()))
                    else -> builder.get()
                }
                http.newCall(builder.build()).execute().use { resp ->
                    val text = resp.body?.string() ?: ""
                    if (resp.isSuccessful && text.trimStart().startsWith("{")) text else null
                }
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    companion object {
        @Volatile
        private var instance: MeshNetworkEngine? = null

        fun get(context: Context): MeshNetworkEngine =
            instance ?: synchronized(this) {
                instance ?: MeshNetworkEngine(context.applicationContext).also { instance = it }
            }
    }
}
