package net.uluca.mobility.chat

import android.content.Context
import net.uluca.mobility.crypto.SecurePrefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

/**
 * Encrypted local store + offline outbox queue for Uluca Emergency & Web Chat.
 * All incoming WebSocket, Bluetooth Mesh, Wi-Fi Direct, and PMR bridge messages
 * are stored locally first and synchronized to the server once internet connectivity returns.
 */
class LocalChatStore(private val context: Context) {

    private val prefs = SecurePrefs.get(context)
    private val vaultDir = File(context.filesDir, "uluca_chat_vault").apply { mkdirs() }
    private val archiveFile = File(vaultDir, "chat_archive.json")

    @Synchronized
    fun getOrCreateNodeId(): String {
        val saved = prefs.getString("mesh_node_id", null)
        if (!saved.isNullOrBlank()) return saved
        val generated = ChatConstants.generateDefaultNodeId()
        prefs.edit().putString("mesh_node_id", generated).apply()
        return generated
    }

    @Synchronized
    fun setNodeId(raw: String): String {
        val normalized = ChatConstants.normalizeNodeId(raw)
        prefs.edit().putString("mesh_node_id", normalized).apply()
        return normalized
    }

    @Synchronized
    fun loadChannels(): List<ChatChannel> {
        val raw = prefs.getString("chat_channels_json", null)
        val defaultChannel = ChatChannel(
            id = ChatConstants.BROADCAST_CHANNEL_ID,
            name = "#ACIL-YAYIN (Broadcast SOS)",
            castMode = "broadcast",
            targetNodeId = "*",
            updatedAt = Instant.now().toString()
        )
        if (raw.isNullOrBlank()) return listOf(defaultChannel)
        return runCatching {
            val arr = JSONArray(raw)
            val list = buildList {
                for (i in 0 until arr.length()) add(ChatChannel.fromJson(arr.getJSONObject(i)))
            }
            if (list.any { it.id == ChatConstants.BROADCAST_CHANNEL_ID }) list else listOf(defaultChannel) + list
        }.getOrDefault(listOf(defaultChannel))
    }

    @Synchronized
    fun saveChannels(channels: List<ChatChannel>) {
        val arr = JSONArray()
        channels.distinctBy { it.id }.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("chat_channels_json", arr.toString()).apply()
    }

    @Synchronized
    fun loadMessages(): List<ChatMessage> {
        val raw = if (archiveFile.exists()) {
            runCatching { archiveFile.readText() }.getOrNull()
        } else {
            prefs.getString("chat_messages_json", null)
        }
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) add(ChatMessage.fromStorageJson(arr.getJSONObject(i)))
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun upsertMessages(incoming: List<ChatMessage>): List<ChatMessage> {
        val existing = loadMessages().associateBy { it.clientPacketId }.toMutableMap()
        for (msg in incoming) {
            val prev = existing[msg.clientPacketId]
            if (prev == null || (!prev.syncedToServer && msg.syncedToServer)) {
                existing[msg.clientPacketId] = msg
            }
        }
        val merged = existing.values
            .sortedBy { it.createdAt }
            .takeLast(500)
        persistMessages(merged)
        return merged
    }

    @Synchronized
    fun markSynced(clientPacketIds: Set<String>): List<ChatMessage> {
        val updated = loadMessages().map { m ->
            if (m.clientPacketId in clientPacketIds) m.copy(syncedToServer = true, contentBase64 = "") else m
        }
        persistMessages(updated)
        return updated
    }

    @Synchronized
    fun getPendingOutbox(): List<ChatMessage> =
        loadMessages().filter { !it.syncedToServer }

    @Synchronized
    fun exportJsonBackupFile(): File {
        val outDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "backups").apply { mkdirs() }
        val file = File(outDir, "uluca-emergency-chat-backup.json")
        val bundle = JSONObject().apply {
            put("app", "Uluca Mobility Emergency & Web Chat")
            put("exportedAt", Instant.now().toString())
            put("nodeId", getOrCreateNodeId())
            put("channels", JSONArray().apply { loadChannels().forEach { put(it.toJson()) } })
            put("messages", JSONArray().apply { loadMessages().forEach { put(it.toStorageJson()) } })
        }
        file.writeText(bundle.toString(2))
        return file
    }

    private fun persistMessages(messages: List<ChatMessage>) {
        val arr = JSONArray()
        messages.forEach { arr.put(it.toStorageJson()) }
        val serialized = arr.toString()
        runCatching { archiveFile.writeText(serialized) }
        if (serialized.length < 250_000) {
            prefs.edit().putString("chat_messages_json", serialized).apply()
        }
    }
}
