package net.uluca.mobility.chat

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object ChatConstants {
    const val BROADCAST_CHANNEL_ID = "ch-broadcast-acil"
    const val MESH_MULTICAST_GROUP = "239.255.77.88"
    const val MESH_UDP_PORT = 44646
    const val ULUCA_SPP_UUID = "8f4e22c0-7a9b-4a3e-9c12-554c55434131"
    const val STANDARD_TNC_SPP_UUID = "00001101-0000-1000-8000-00805F9B34FB"
    const val DEFAULT_TTL = 5

    val CAST_MODES = listOf("broadcast", "multicast", "unicast")
    val TRANSPORT_MODES = listOf("wifi", "cellular", "bluetooth", "wifi_direct", "pmr_bridge")
    val MESSAGE_TYPES = listOf(
        "text", "contact", "image", "file", "audio",
        "url", "yt_url", "location", "live_location"
    )

    fun normalizeNodeId(raw: String): String {
        val cleaned = raw.trim().uppercase()
            .replace(Regex("[^A-Z0-9_-]"), "-")
            .replace(Regex("-{2,}"), "-")
            .trim('-')
        return if (cleaned.length >= 3) cleaned.take(24) else generateDefaultNodeId()
    }

    fun generateDefaultNodeId(): String {
        val suffix = UUID.randomUUID().toString().replace("-", "").take(6).uppercase()
        return "ULC-$suffix"
    }

    fun sanitizeExternalUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) {
            trimmed
        } else {
            null
        }
    }

    fun extractYouTubeId(raw: String): String? {
        val trimmed = raw.trim()
        if (Regex("^[a-zA-Z0-9_-]{11}$").matches(trimmed)) return trimmed
        val patterns = listOf(
            Regex("(?:youtube\\.com/watch\\?v=|youtu\\.be/|youtube\\.com/shorts/|youtube\\.com/embed/)([a-zA-Z0-9_-]{11})")
        )
        for (p in patterns) {
            val match = p.find(trimmed)
            if (match != null && match.groupValues.size > 1) {
                return match.groupValues[1]
            }
        }
        return null
    }
}

data class ChatChannel(
    val id: String,
    val name: String,
    val castMode: String,
    val targetNodeId: String = "*",
    val memberIds: List<String> = emptyList(),
    val updatedAt: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("castMode", castMode)
        put("targetNodeId", targetNodeId)
        put("memberIds", JSONArray(memberIds))
        put("updatedAt", updatedAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): ChatChannel {
            val arr = obj.optJSONArray("memberIds")
            val members = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) add(arr.optString(i))
                }
            }
            return ChatChannel(
                id = obj.optString("id", ChatConstants.BROADCAST_CHANNEL_ID),
                name = obj.optString("name", "#ACIL-YAYIN (Broadcast SOS)"),
                castMode = obj.optString("castMode", "broadcast"),
                targetNodeId = obj.optString("targetNodeId", "*"),
                memberIds = members,
                updatedAt = obj.optString("updatedAt", "")
            )
        }
    }
}

data class ChatMessage(
    val id: String,
    val clientPacketId: String,
    val channelId: String,
    val senderUserId: String,
    val senderName: String,
    val senderNodeId: String,
    val targetNodeId: String,
    val castMode: String,
    val transportMode: String,
    val messageType: String,
    val text: String = "",
    val url: String = "",
    val youtubeVideoId: String = "",
    val contactName: String = "",
    val contactPhone: String = "",
    val contactEmail: String = "",
    val fileName: String = "",
    val mimeType: String = "",
    val sizeBytes: Long = 0L,
    val fileId: String = "",
    val contentBase64: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val locationLabel: String = "",
    val liveActive: Boolean = false,
    val ttl: Int = ChatConstants.DEFAULT_TTL,
    val hopCount: Int = 0,
    val syncedToServer: Boolean = false,
    val createdAt: String = ""
) {
    fun toApiJson(): JSONObject = JSONObject().apply {
        put("clientPacketId", clientPacketId)
        put("channelId", channelId)
        put("castMode", castMode)
        put("transportMode", transportMode)
        put("messageType", messageType)
        put("senderNodeId", senderNodeId)
        put("targetNodeId", targetNodeId)
        put("ttl", ttl)
        put("hopCount", hopCount)
        put("payload", JSONObject().apply {
            if (text.isNotEmpty()) put("text", text)
            if (url.isNotEmpty()) put("url", url)
            if (youtubeVideoId.isNotEmpty()) put("youtubeVideoId", youtubeVideoId)
            if (contactName.isNotEmpty()) put("contactName", contactName)
            if (contactPhone.isNotEmpty()) put("contactPhone", contactPhone)
            if (contactEmail.isNotEmpty()) put("contactEmail", contactEmail)
            if (fileName.isNotEmpty()) put("fileName", fileName)
            if (mimeType.isNotEmpty()) put("mimeType", mimeType)
            if (sizeBytes > 0) put("sizeBytes", sizeBytes)
            if (fileId.isNotEmpty()) put("fileId", fileId)
            if (contentBase64.isNotEmpty()) put("contentBase64", contentBase64)
            if (latitude != null && longitude != null) {
                put("latitude", latitude)
                put("longitude", longitude)
                put("locationLabel", locationLabel)
                put("liveActive", liveActive)
            }
        })
    }

    fun toStorageJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("clientPacketId", clientPacketId)
        put("channelId", channelId)
        put("senderUserId", senderUserId)
        put("senderName", senderName)
        put("senderNodeId", senderNodeId)
        put("targetNodeId", targetNodeId)
        put("castMode", castMode)
        put("transportMode", transportMode)
        put("messageType", messageType)
        put("text", text)
        put("url", url)
        put("youtubeVideoId", youtubeVideoId)
        put("contactName", contactName)
        put("contactPhone", contactPhone)
        put("contactEmail", contactEmail)
        put("fileName", fileName)
        put("mimeType", mimeType)
        put("sizeBytes", sizeBytes)
        put("fileId", fileId)
        put("contentBase64", contentBase64)
        if (latitude != null) put("latitude", latitude)
        if (longitude != null) put("longitude", longitude)
        put("locationLabel", locationLabel)
        put("liveActive", liveActive)
        put("ttl", ttl)
        put("hopCount", hopCount)
        put("syncedToServer", syncedToServer)
        put("createdAt", createdAt)
    }

    fun toWireFrame(): String = JSONObject().apply {
        put("v", 1)
        put("id", clientPacketId)
        put("ch", channelId)
        put("src", senderNodeId)
        put("srcName", senderName)
        put("dst", targetNodeId)
        put("cast", castMode)
        put("tr", transportMode)
        put("type", messageType)
        put("ttl", ttl)
        put("hop", hopCount)
        put("ts", createdAt)
        if (text.isNotEmpty()) put("txt", text)
        if (url.isNotEmpty()) put("url", url)
        if (youtubeVideoId.isNotEmpty()) put("yt", youtubeVideoId)
        if (contactName.isNotEmpty()) put("cn", contactName)
        if (contactPhone.isNotEmpty()) put("cp", contactPhone)
        if (contactEmail.isNotEmpty()) put("ce", contactEmail)
        if (fileName.isNotEmpty()) put("fn", fileName)
        if (mimeType.isNotEmpty()) put("mt", mimeType)
        if (sizeBytes > 0) put("sz", sizeBytes)
        if (contentBase64.isNotEmpty() && contentBase64.length <= 45000) put("b64", contentBase64)
        if (latitude != null && longitude != null) {
            put("lat", latitude)
            put("lng", longitude)
            put("loc", locationLabel)
            put("live", liveActive)
        }
    }.toString()

    companion object {
        fun fromServerJson(obj: JSONObject): ChatMessage {
            val p = obj.optJSONObject("payload") ?: JSONObject()
            val lat = if (p.has("latitude") && !p.isNull("latitude")) p.optDouble("latitude") else null
            val lng = if (p.has("longitude") && !p.isNull("longitude")) p.optDouble("longitude") else null
            return ChatMessage(
                id = obj.optString("id", UUID.randomUUID().toString()),
                clientPacketId = obj.optString("clientPacketId", obj.optString("id")),
                channelId = obj.optString("channelId", ChatConstants.BROADCAST_CHANNEL_ID),
                senderUserId = obj.optString("senderUserId", ""),
                senderName = obj.optString("senderName", "Kullanıcı"),
                senderNodeId = obj.optString("senderNodeId", "ULC-NODE"),
                targetNodeId = obj.optString("targetNodeId", "*"),
                castMode = obj.optString("castMode", "broadcast"),
                transportMode = obj.optString("transportMode", "wifi"),
                messageType = obj.optString("messageType", "text"),
                text = p.optString("text", ""),
                url = p.optString("url", ""),
                youtubeVideoId = p.optString("youtubeVideoId", ""),
                contactName = p.optString("contactName", ""),
                contactPhone = p.optString("contactPhone", ""),
                contactEmail = p.optString("contactEmail", ""),
                fileName = p.optString("fileName", ""),
                mimeType = p.optString("mimeType", ""),
                sizeBytes = p.optLong("sizeBytes", 0L),
                fileId = p.optString("fileId", ""),
                latitude = lat,
                longitude = lng,
                locationLabel = p.optString("locationLabel", ""),
                liveActive = p.optBoolean("liveActive", false),
                ttl = obj.optInt("ttl", ChatConstants.DEFAULT_TTL),
                hopCount = obj.optInt("hopCount", 0),
                syncedToServer = true,
                createdAt = obj.optString("createdAt", "")
            )
        }

        fun fromStorageJson(obj: JSONObject): ChatMessage {
            val lat = if (obj.has("latitude") && !obj.isNull("latitude")) obj.optDouble("latitude") else null
            val lng = if (obj.has("longitude") && !obj.isNull("longitude")) obj.optDouble("longitude") else null
            return ChatMessage(
                id = obj.optString("id"),
                clientPacketId = obj.optString("clientPacketId"),
                channelId = obj.optString("channelId", ChatConstants.BROADCAST_CHANNEL_ID),
                senderUserId = obj.optString("senderUserId"),
                senderName = obj.optString("senderName"),
                senderNodeId = obj.optString("senderNodeId"),
                targetNodeId = obj.optString("targetNodeId", "*"),
                castMode = obj.optString("castMode", "broadcast"),
                transportMode = obj.optString("transportMode", "wifi"),
                messageType = obj.optString("messageType", "text"),
                text = obj.optString("text", ""),
                url = obj.optString("url", ""),
                youtubeVideoId = obj.optString("youtubeVideoId", ""),
                contactName = obj.optString("contactName", ""),
                contactPhone = obj.optString("contactPhone", ""),
                contactEmail = obj.optString("contactEmail", ""),
                fileName = obj.optString("fileName", ""),
                mimeType = obj.optString("mimeType", ""),
                sizeBytes = obj.optLong("sizeBytes", 0L),
                fileId = obj.optString("fileId", ""),
                contentBase64 = obj.optString("contentBase64", ""),
                latitude = lat,
                longitude = lng,
                locationLabel = obj.optString("locationLabel", ""),
                liveActive = obj.optBoolean("liveActive", false),
                ttl = obj.optInt("ttl", ChatConstants.DEFAULT_TTL),
                hopCount = obj.optInt("hopCount", 0),
                syncedToServer = obj.optBoolean("syncedToServer", false),
                createdAt = obj.optString("createdAt", "")
            )
        }

        fun fromWireFrame(raw: String): ChatMessage? = runCatching {
            val o = JSONObject(raw.trim())
            val pktId = o.optString("id")
            if (pktId.isBlank()) return@runCatching null
            val lat = if (o.has("lat") && !o.isNull("lat")) o.optDouble("lat") else null
            val lng = if (o.has("lng") && !o.isNull("lng")) o.optDouble("lng") else null
            ChatMessage(
                id = "mesh-$pktId",
                clientPacketId = pktId,
                channelId = o.optString("ch", ChatConstants.BROADCAST_CHANNEL_ID),
                senderUserId = "mesh-peer",
                senderName = o.optString("srcName", o.optString("src", "Mesh Düğümü")),
                senderNodeId = o.optString("src", "ULC-PEER"),
                targetNodeId = o.optString("dst", "*"),
                castMode = o.optString("cast", "broadcast"),
                transportMode = o.optString("tr", "bluetooth"),
                messageType = o.optString("type", "text"),
                text = o.optString("txt", ""),
                url = o.optString("url", ""),
                youtubeVideoId = o.optString("yt", ""),
                contactName = o.optString("cn", ""),
                contactPhone = o.optString("cp", ""),
                contactEmail = o.optString("ce", ""),
                fileName = o.optString("fn", ""),
                mimeType = o.optString("mt", ""),
                sizeBytes = o.optLong("sz", 0L),
                contentBase64 = o.optString("b64", ""),
                latitude = lat,
                longitude = lng,
                locationLabel = o.optString("loc", ""),
                liveActive = o.optBoolean("live", false),
                ttl = o.optInt("ttl", ChatConstants.DEFAULT_TTL),
                hopCount = o.optInt("hop", 0),
                syncedToServer = false,
                createdAt = o.optString("ts", "")
            )
        }.getOrNull()
    }
}
