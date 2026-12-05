package com.darylgroups.hgchat.data.api

import com.darylgroups.hgchat.HgUiCache
import android.os.Build
import com.darylgroups.hgchat.BuildConfig
import com.darylgroups.hgchat.data.model.ChatMessage
import com.darylgroups.hgchat.data.model.ChatSummary
import com.darylgroups.hgchat.data.model.ContactItem
import com.darylgroups.hgchat.data.model.UserMeProfile
import com.darylgroups.hgchat.data.model.UserSearchResult
import com.darylgroups.hgchat.data.ws.HgProtoSocket
import com.darylgroups.hgchat.security.EncryptedTokenStore
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ContactsBundle(
    val friends: List<ContactItem>,
    val incoming: List<ContactItem>,
    val outgoing: List<ContactItem>
)


data class DeviceSessionItem(
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val ipAddress: String,
    val lastSeen: Long,
    val isCurrent: Boolean
)

data class AccountSecurityBundle(
    val profile: UserMeProfile,
    val retentionDays: Int = 29,
    val whoCanMessage: String = "everyone",
    val whoCanCall: String = "everyone",
    val hideOnlineStatus: Boolean = false,
    val twoFaEnabled: Boolean = false,
    val currentDeviceId: String = "",
    val devices: List<DeviceSessionItem> = emptyList()
)

class HgApiClient(private val store: EncryptedTokenStore) {

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val mediaUrlCache = ConcurrentHashMap<String, Pair<String, Long>>()

    private fun asciiHeaderValue(raw: String, fallback: String): String {
        val cleaned = raw.replace("•", "-")
            .replace(Regex("[^\\x20-\\x7E]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned.ifBlank { fallback }
    }

    private fun mapKnownAndroidModel(brandRaw: String, modelRaw: String): String {
        val brand = brandRaw.trim()
        val model = modelRaw.trim()
        val upper = model.uppercase()
        val mapped = when {
            upper.startsWith("SM-S938") -> "Galaxy S25 Ultra"
            upper.startsWith("SM-S936") -> "Galaxy S25+"
            upper.startsWith("SM-S931") -> "Galaxy S25"
            upper.startsWith("SM-S928") -> "Galaxy S24 Ultra"
            upper.startsWith("SM-S926") -> "Galaxy S24+"
            upper.startsWith("SM-S921") -> "Galaxy S24"
            upper.startsWith("SM-S918") -> "Galaxy S23 Ultra"
            upper.startsWith("SM-S916") -> "Galaxy S23+"
            upper.startsWith("SM-S911") -> "Galaxy S23"
            upper.startsWith("SM-S908") -> "Galaxy S22 Ultra"
            upper.startsWith("SM-S906") -> "Galaxy S22+"
            upper.startsWith("SM-S901") -> "Galaxy S22"
            upper.startsWith("SM-G998") -> "Galaxy S21 Ultra"
            upper.startsWith("SM-G996") -> "Galaxy S21+"
            upper.startsWith("SM-G991") -> "Galaxy S21"
            upper.startsWith("SM-A556") -> "Galaxy A55 5G"
            upper.startsWith("SM-A546") -> "Galaxy A54 5G"
            upper.startsWith("SM-A356") -> "Galaxy A35 5G"
            upper.startsWith("SM-A346") -> "Galaxy A34 5G"
            upper.startsWith("SM-F956") -> "Galaxy Z Fold6"
            upper.startsWith("SM-F946") -> "Galaxy Z Fold5"
            upper.startsWith("SM-F741") -> "Galaxy Z Flip6"
            upper.startsWith("SM-F731") -> "Galaxy Z Flip5"
            else -> model
        }
        val cleanBrand = when (brand.lowercase()) {
            "samsung" -> "Samsung"
            "google" -> "Google"
            "xiaomi" -> "Xiaomi"
            "redmi" -> "Redmi"
            "poco" -> "POCO"
            "oppo" -> "OPPO"
            "vivo" -> "vivo"
            "realme" -> "realme"
            "oneplus" -> "OnePlus"
            "asus" -> "ASUS"
            "sony" -> "Sony"
            "motorola" -> "Motorola"
            "nothing" -> "Nothing"
            else -> brand.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
        if (mapped.isBlank() || mapped.equals("unknown", ignoreCase = true)) {
            return if (cleanBrand.isNotBlank()) "$cleanBrand Phone" else "Android Device"
        }
        return if (cleanBrand.isNotBlank() && !mapped.startsWith(cleanBrand, ignoreCase = true)) {
            "$cleanBrand $mapped"
        } else {
            mapped
        }
    }

    private fun normalizeStoredDeviceName(rawName: String, platform: String, isCurrentDevice: Boolean): String {
        val trimmed = rawName.trim()
        val isRawIdOrBlank = trimmed.isBlank() ||
            trimmed.startsWith("and_", ignoreCase = true) ||
            trimmed.matches(Regex("^[0-9a-fA-F-]{16,}$"))
        if (isRawIdOrBlank) {
            if (isCurrentDevice) {
                return "${mapKnownAndroidModel(Build.MANUFACTURER, Build.MODEL)} (Android)"
            }
            return if (platform.contains("Android", ignoreCase = true)) {
                "Thiết bị Android"
            } else {
                "Trình duyệt Web / PWA"
            }
        }
        if (trimmed.startsWith("Mozilla/", ignoreCase = true)) {
            val androidModel = Regex(";\\s*([^;)]+?)\\s+Build/").find(trimmed)?.groupValues?.getOrNull(1)?.trim()
            if (!androidModel.isNullOrBlank()) {
                return "${mapKnownAndroidModel("", androidModel)} (Android)"
            }
            return when {
                trimmed.contains("iPhone", ignoreCase = true) -> "iPhone (iOS Safari)"
                trimmed.contains("iPad", ignoreCase = true) -> "iPad (iPadOS)"
                trimmed.contains("Macintosh", ignoreCase = true) -> "Mac (Desktop Browser)"
                trimmed.contains("Windows", ignoreCase = true) -> "Windows PC (Browser)"
                else -> "Trình duyệt Web"
            }
        }
        val cleaned = asciiHeaderValue(trimmed, "")
        return cleaned.ifBlank { "Thiết bị HG CHAT" }
    }

    fun getCleanDeviceName(): String {
        val friendly = mapKnownAndroidModel(Build.MANUFACTURER, Build.MODEL)
        return asciiHeaderValue("$friendly (Android)", "Android Device (Android)")
    }

    private fun deviceNameHeader(): String = getCleanDeviceName()



    private fun resolveTokenBlocking(forceRefresh: Boolean = false): String {
        val user = FirebaseAuth.getInstance().currentUser
        if (user != null) {
            val fresh = runCatching {
                Tasks.await(user.getIdToken(forceRefresh), 8, TimeUnit.SECONDS).token
            }.getOrNull()
            if (!fresh.isNullOrBlank()) {
                store.saveAuthToken(fresh)
                return fresh
            }
        }
        return store.getAuthToken()
    }

    suspend fun getFreshAuthToken(forceRefresh: Boolean = false): String = withContext(Dispatchers.IO) {
        resolveTokenBlocking(forceRefresh)
    }

    val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val jwt = resolveTokenBlocking(false)
            val deviceId = store.getOrCreateDeviceId()
            val deviceName = deviceNameHeader()
            val reqBuilder = chain.request().newBuilder()
                .header("Accept", "application/json")
                .header("X-Device-Id", deviceId)
                .header("X-Device-Name", deviceName)
            if (jwt.isNotEmpty()) {
                reqBuilder.header("Authorization", "Bearer $jwt")
            }
            val response = chain.proceed(reqBuilder.build())
            if (response.code == 401 && FirebaseAuth.getInstance().currentUser != null) {
                val errBody = runCatching { response.peekBody(512).string() }.getOrDefault("")
                response.close()
                val renewed = resolveTokenBlocking(true)
                if (errBody.contains("SESSION_KICKED") && !chain.request().url.encodedPath.endsWith("/api/session/claim")) {
                    val claimBody = JSONObject().apply {
                        put("device_id", deviceId)
                        put("device_name", deviceName)
                    }.toString().toRequestBody(jsonMedia)
                    val claimReq = Request.Builder()
                        .url("${BuildConfig.BASE_URL}/api/session/claim")
                        .header("Accept", "application/json")
                        .header("X-Device-Id", deviceId)
                        .header("X-Device-Name", deviceName)
                        .apply { if (renewed.isNotEmpty()) header("Authorization", "Bearer $renewed") }
                        .post(claimBody)
                        .build()
                    runCatching { chain.proceed(claimReq).close() }
                }
                val retryBuilder = chain.request().newBuilder()
                    .header("Accept", "application/json")
                    .header("X-Device-Id", deviceId)
                    .header("X-Device-Name", deviceName)
                if (renewed.isNotEmpty()) {
                    retryBuilder.header("Authorization", "Bearer $renewed")
                }
                return@addInterceptor chain.proceed(retryBuilder.build())
            }
            response
        }
        .build()

    private fun wsBaseUrl(): String {
        return BuildConfig.BASE_URL
            .replace("https://", "wss://")
            .replace("http://", "ws://")
    }

    fun openInboxSocket(onPacket: (JSONObject) -> Unit, onState: (Boolean) -> Unit = {}): HgProtoSocket {
        val encToken = URLEncoder.encode(store.getAuthToken(), "UTF-8")
        val encDevice = URLEncoder.encode(store.getOrCreateDeviceId(), "UTF-8")
        val url = "${wsBaseUrl()}/ws/inbox?token=$encToken&device_id=$encDevice"
        return HgProtoSocket(okHttp, url, onPacket, onState)
    }

    fun openChatRoomSocket(chatId: String, onPacket: (JSONObject) -> Unit, onState: (Boolean) -> Unit = {}): HgProtoSocket {
        val encChat = URLEncoder.encode(chatId, "UTF-8")
        val encToken = URLEncoder.encode(store.getAuthToken(), "UTF-8")
        val url = "${wsBaseUrl()}/ws/chat/$encChat?token=$encToken"
        return HgProtoSocket(okHttp, url, onPacket, onState)
    }

    suspend fun claimSession(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("device_id", store.getOrCreateDeviceId())
                put("device_name", deviceNameHeader())
            }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/session/claim")
                .post(body)
                .build()
            okHttp.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    private fun parseMeRoot(raw: String): UserMeProfile? = runCatching {
        if (raw.isBlank()) return null
        val root = JSONObject(raw)
        val u = root.optJSONObject("user") ?: root
        val s = root.optJSONObject("settings")
        UserMeProfile(
            id = u.optString("id", ""),
            username = u.optString("username", ""),
            displayName = u.optString("display_name", u.optString("name", "")),
            email = u.optString("email", ""),
            bio = u.optString("bio", ""),
            retentionDays = s?.optInt("default_retention_days", 29) ?: 29,
            avatarUrl = u.optString("avatar_url", "")
        )
    }.getOrNull()

    fun getCachedMe(): UserMeProfile? = parseMeRoot(store.getEncryptedCache("cached_me_root"))

    suspend fun fetchMe(): UserMeProfile? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/me").get().build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext getCachedMe()
                val raw = res.body?.string().orEmpty()
                parseMeRoot(raw)?.also { store.saveEncryptedCache("cached_me_root", raw) }
            }
        }.getOrElse { getCachedMe() }
    }

    suspend fun updateDefaultRetention(days: Int) = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply { put("default_retention_days", days) }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/settings").put(body).build()
            okHttp.newCall(req).execute().close()
        }
    }

    fun getCachedChats(): List<ChatSummary> = runCatching {
        val raw = store.getEncryptedCache("cached_chats_arr")
        if (raw.isBlank()) return emptyList()
        val arr = JSONArray(raw)
        List(arr.length()) { i -> ChatSummary.fromJson(arr.getJSONObject(i)) }
    }.getOrDefault(emptyList())

    suspend fun fetchChats(): List<ChatSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/chats").get().build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext getCachedChats()
                val root = JSONObject(res.body?.string().orEmpty())
                val arr = root.optJSONArray("chats") ?: JSONArray()
                store.saveEncryptedCache("cached_chats_arr", arr.toString())
                List(arr.length()) { i -> ChatSummary.fromJson(arr.getJSONObject(i)) }
            }
        }.getOrElse { getCachedChats() }
    }

    suspend fun deleteChat(chatId: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(chatId, "UTF-8")
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/chats/$encId").delete().build()
            okHttp.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun fetchMessages(chatId: String): List<ChatMessage> = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(chatId, "UTF-8")
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/chats/$encId/messages").get().build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext emptyList()
                val root = JSONObject(res.body?.string().orEmpty())
                val arr = root.optJSONArray("messages") ?: JSONArray()
                val membersArr = root.optJSONArray("members") ?: JSONArray()
                val nameMap = HashMap<String, String>()
                for (i in 0 until membersArr.length()) {
                    val m = membersArr.getJSONObject(i)
                    val uid = m.optString("user_id", "")
                    val dname = m.optString("display_name", m.optString("username", ""))
                    if (uid.isNotEmpty() && dname.isNotEmpty()) nameMap[uid] = dname
                }
                List(arr.length()) { i ->
                    val parsed = ChatMessage.fromJson(arr.getJSONObject(i))
                    if (parsed.senderName.isBlank() && nameMap.containsKey(parsed.senderId)) {
                        parsed.copy(senderName = nameMap[parsed.senderId].orEmpty())
                    } else {
                        parsed
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun sendTextMessage(
        chatId: String,
        content: String,
        replyToId: String = "",
        msgType: String = "text"
    ): ChatMessage? = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(chatId, "UTF-8")
            val payload = JSONObject().apply {
                put("content", content)
                put("msg_type", msgType)
                if (replyToId.isNotEmpty()) put("reply_to_id", replyToId)
            }
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/chats/$encId/messages")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                val root = JSONObject(res.body?.string().orEmpty())
                val msgObj = root.optJSONObject("message") ?: return@withContext null
                ChatMessage.fromJson(msgObj)
            }
        }.getOrNull()
    }

    suspend fun editMessage(msgId: String, content: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(msgId, "UTF-8")
            val body = JSONObject().apply { put("content", content) }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/messages/$encId").put(body).build()
            okHttp.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun reactMessage(msgId: String, emoji: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(msgId, "UTF-8")
            val body = JSONObject().apply { put("emoji", emoji) }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/messages/$encId/react").post(body).build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                JSONObject(res.body?.string().orEmpty()).optString("reactions_json", "{}")
            }
        }.getOrNull()
    }

    suspend fun pinMessage(msgId: String): Int? = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(msgId, "UTF-8")
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/messages/$encId/pin")
                .post("{}".toRequestBody(jsonMedia))
                .build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                JSONObject(res.body?.string().orEmpty()).optInt("is_pinned", 0)
            }
        }.getOrNull()
    }

    suspend fun deleteMessage(msgId: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(msgId, "UTF-8")
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/messages/$encId").delete().build()
            okHttp.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun resolveMediaViewUrl(mediaKey: String): String? = withContext(Dispatchers.IO) {
        if (mediaKey.isBlank()) return@withContext null
        val now = System.currentTimeMillis()
        mediaUrlCache[mediaKey]?.let { (cachedUrl, exp) ->
            if (exp > now) return@withContext cachedUrl
        }
        runCatching {
            val encKey = URLEncoder.encode(mediaKey, "UTF-8")
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/media/presign-view?key=$encKey")
                .get()
                .build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                val url = JSONObject(res.body?.string().orEmpty()).optString("view_url", "")
                if (url.isNotBlank()) {
                    mediaUrlCache[mediaKey] = url to (now + 10 * 60 * 1000L)
                    url
                } else null
            }
        }.getOrNull()
    }

    suspend fun markRead(chatId: String, lastReadMsgId: String) = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(chatId, "UTF-8")
            val payload = JSONObject().apply { put("last_read_msg_id", lastReadMsgId) }
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/chats/$encId/read")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            okHttp.newCall(req).execute().close()
        }
    }

    suspend fun fetchContacts(): ContactsBundle = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/contacts").get().build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext ContactsBundle(emptyList(), emptyList(), emptyList())
                val root = JSONObject(res.body?.string().orEmpty())
                fun parseArr(name: String): List<ContactItem> {
                    val arr = root.optJSONArray(name) ?: JSONArray()
                    return List(arr.length()) { i -> ContactItem.fromJson(arr.getJSONObject(i)) }
                }
                val friends = parseArr("contacts").ifEmpty { parseArr("friends") }
                val incoming = parseArr("incoming_requests").ifEmpty { parseArr("incoming") }
                val outgoing = parseArr("outgoing_requests").ifEmpty { parseArr("outgoing") }
                ContactsBundle(friends = friends, incoming = incoming, outgoing = outgoing)
            }
        }.getOrDefault(ContactsBundle(emptyList(), emptyList(), emptyList()))
    }

    suspend fun searchUsers(query: String): List<UserSearchResult> = withContext(Dispatchers.IO) {
        runCatching {
            val q = URLEncoder.encode(query.trim(), "UTF-8")
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/users/search?q=$q").get().build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext emptyList()
                val root = JSONObject(res.body?.string().orEmpty())
                val arr = root.optJSONArray("users") ?: JSONArray()
                List(arr.length()) { i -> UserSearchResult.fromJson(arr.getJSONObject(i)) }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun sendFriendRequest(targetUserId: String, nickname: String = ""): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("contact_user_id", targetUserId)
                if (nickname.isNotEmpty()) put("nickname", nickname)
            }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/contacts")
                .post(body)
                .build()
            okHttp.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val root = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                if (res.isSuccessful) {
                    val status = root.optString("status")
                    val msg = if (status == "accepted") "Đã trở thành bạn bè!" else "Đã gửi lời mời kết bạn"
                    Result.success(msg)
                } else {
                    val err = root.optString("error", "Không thể gửi lời mời")
                    Result.failure(IllegalStateException(err))
                }
            }
        }.getOrElse { Result.failure(it) }
    }

    suspend fun respondFriendRequest(requesterUserId: String, action: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val req = if (action == "accept") {
                val body = JSONObject().apply {
                    put("requester_id", requesterUserId)
                }.toString().toRequestBody(jsonMedia)
                Request.Builder()
                    .url("${BuildConfig.BASE_URL}/api/contacts/accept")
                    .post(body)
                    .build()
            } else {
                val encId = URLEncoder.encode(requesterUserId, "UTF-8")
                Request.Builder()
                    .url("${BuildConfig.BASE_URL}/api/contacts/$encId")
                    .delete()
                    .build()
            }
            okHttp.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (res.isSuccessful) {
                    Result.success(if (action == "accept") "Đã đồng ý kết bạn" else "Đã từ chối lời mời")
                } else {
                    val err = runCatching { JSONObject(raw).optString("error", "Thao tác thất bại") }.getOrDefault("Thao tác thất bại")
                    Result.failure(IllegalStateException(err))
                }
            }
        }.getOrElse { Result.failure(it) }
    }

    suspend fun openDirectChat(peerUserId: String): String = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("chat_type", "direct")
                put("target_user_id", peerUserId)
            }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/chats")
                .post(body)
                .build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext ""
                val root = JSONObject(res.body?.string().orEmpty())
                root.optJSONObject("chat")?.optString("id").orEmpty()
            }
        }.getOrDefault("")
    }

    suspend fun createGroupChat(title: String, memberIds: List<String>, retentionDays: Int = 29): ChatSummary? =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject().apply {
                    put("chat_type", "group")
                    put("title", title.trim())
                    put("member_ids", JSONArray(memberIds))
                    put("retention_days", retentionDays)
                }.toString().toRequestBody(jsonMedia)
                val req = Request.Builder()
                    .url("${BuildConfig.BASE_URL}/api/chats")
                    .post(body)
                    .build()
                okHttp.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@withContext null
                    val root = JSONObject(res.body?.string().orEmpty())
                    val chatObj = root.optJSONObject("chat") ?: return@withContext null
                    ChatSummary.fromJson(chatObj)
                }
            }.getOrNull()
        }

    
    private val rawMediaHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val bitmapCache = android.util.LruCache<String, android.graphics.Bitmap>(24)

    private fun decodeBoundedBitmap(bytes: ByteArray, maxDim: Int = 1800): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    suspend fun loadMediaBitmap(mediaKey: String): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        if (mediaKey.isBlank()) return@withContext null
        bitmapCache.get(mediaKey)?.let { return@withContext it }

        // Hỗ trợ đường dẫn file cục bộ (preview ngay khi gửi)
        if (mediaKey.startsWith("file://") || mediaKey.startsWith("/")) {
            val localPath = mediaKey.removePrefix("file://")
            val f = java.io.File(localPath)
            if (f.exists() && f.length() > 0L) {
                val bmp = runCatching { decodeBoundedBitmap(f.readBytes()) }.getOrNull()
                if (bmp != null) {
                    bitmapCache.put(mediaKey, bmp)
                    return@withContext bmp
                }
            }
        }

        val viewUrl: String = when {
            mediaKey.startsWith("http://") || mediaKey.startsWith("https://") -> mediaKey
            mediaKey.startsWith("/") -> "${BuildConfig.BASE_URL}$mediaKey"
            else -> resolveMediaViewUrl(mediaKey) ?: return@withContext null
        }

        // Thử tải trực tiếp (presigned R2 / public URL)
        val directBmp = runCatching {
            val req = Request.Builder().url(viewUrl).get().build()
            rawMediaHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val bytes = res.body?.bytes() ?: return@use null
                decodeBoundedBitmap(bytes)
            }
        }.getOrNull()
        if (directBmp != null) {
            bitmapCache.put(mediaKey, directBmp)
            return@withContext directBmp
        }

        // Thử lại kèm Authorization Bearer nếu endpoint media yêu cầu xác thực
        val token = getFreshAuthToken(false)
        if (token.isNotBlank()) {
            val authBmp = runCatching {
                val req = Request.Builder()
                    .url(viewUrl)
                    .header("Authorization", "Bearer $token")
                    .header("X-Device-Id", store.getOrCreateDeviceId())
                    .get()
                    .build()
                rawMediaHttp.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use null
                    val bytes = res.body?.bytes() ?: return@use null
                    decodeBoundedBitmap(bytes)
                }
            }.getOrNull()
            if (authBmp != null) {
                bitmapCache.put(mediaKey, authBmp)
                return@withContext authBmp
            }
        }
        null
    }

    suspend fun fetchAccountSecurityBundle(): AccountSecurityBundle? = withContext(Dispatchers.IO) {
        runCatching {
            val token = getFreshAuthToken(false)
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/me")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            rawMediaHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                val root = JSONObject(res.body?.string().orEmpty())
                val u = root.optJSONObject("user") ?: JSONObject()
                val s = root.optJSONObject("settings") ?: JSONObject()
                val curDev = root.optString("current_device_id").ifBlank { store.getOrCreateDeviceId() }
                val retDays = s.optInt("default_retention_days", u.optInt("retention_days", 29))
                val prof = UserMeProfile(
                    id = u.optString("id"),
                    username = u.optString("username"),
                    displayName = u.optString("display_name"),
                    email = u.optString("email"),
                    bio = u.optString("bio"),
                    retentionDays = retDays,
                    avatarUrl = u.optString("avatar_url", "")
                )
                val devArr = root.optJSONArray("devices") ?: JSONArray()
                val devList = mutableListOf<DeviceSessionItem>()
                for (i in 0 until devArr.length()) {
                    val d = devArr.optJSONObject(i) ?: continue
                    val did = d.optString("device_id").ifBlank { d.optString("id") }
                    if (did.isBlank()) continue
                    val isCur = did == curDev || did == store.getOrCreateDeviceId()
                    val plat = d.optString("platform").ifBlank { if (did.startsWith("and_")) "Android" else "Web / PWA" }
                    val rawDevName = d.optString("device_name").ifBlank { d.optString("user_agent") }
                    devList.add(
                        DeviceSessionItem(
                            deviceId = did,
                            deviceName = normalizeStoredDeviceName(rawDevName, plat, isCur),
                            platform = plat,
                            ipAddress = d.optString("ip_info").ifBlank { d.optString("ip_address").ifBlank { d.optString("ip") } },
                            lastSeen = d.optLong("last_active", d.optLong("last_seen", d.optLong("created_at", 0L))),
                            isCurrent = isCur
                        )
                    )
                }
                AccountSecurityBundle(
                    profile = prof,
                    retentionDays = retDays,
                    whoCanMessage = s.optString("who_can_message", "everyone").ifBlank { "everyone" },
                    whoCanCall = s.optString("who_can_call", "everyone").ifBlank { "everyone" },
                    hideOnlineStatus = s.optInt("hide_online_status", 0) == 1,
                    twoFaEnabled = u.optInt("two_fa_enabled", 0) == 1,
                    currentDeviceId = curDev,
                    devices = devList
                )
            }
        }.getOrNull()
    }

    suspend fun updateProfileAndSettings(
        displayName: String? = null,
        username: String? = null,
        bio: String? = null,
        retentionDays: Int? = null,
        whoCanMessage: String? = null,
        whoCanCall: String? = null,
        hideOnlineStatus: Boolean? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val token = getFreshAuthToken(false)
            val payload = JSONObject().apply {
                if (displayName != null) put("display_name", displayName.trim())
                if (username != null) put("username", username.trim())
                if (bio != null) put("bio", bio.trim())
                if (retentionDays != null) put("default_retention_days", retentionDays)
                if (whoCanMessage != null) put("who_can_message", whoCanMessage)
                if (whoCanCall != null) put("who_can_call", whoCanCall)
                if (hideOnlineStatus != null) put("hide_online_status", if (hideOnlineStatus) 1 else 0)
            }
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/settings")
                .header("Authorization", "Bearer $token")
                .put(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            rawMediaHttp.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (res.isSuccessful) {
                    "Đã lưu cập nhật"
                } else {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                    throw IllegalStateException(err.ifBlank { "Không thể cập nhật (${res.code})" })
                }
            }
        }
    }

    suspend fun setup2FA(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val token = getFreshAuthToken(false)
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/2fa/setup")
                .header("Authorization", "Bearer $token")
                .post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            rawMediaHttp.newCall(req).execute().use { res ->
                val obj = JSONObject(res.body?.string().orEmpty())
                if (!res.isSuccessful) throw IllegalStateException(obj.optString("error", "Không thể tạo mã 2FA"))
                obj.optString("secret").ifBlank { throw IllegalStateException("Thiếu khóa bí mật 2FA") }
            }
        }
    }

    suspend fun verify2FA(code: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val token = getFreshAuthToken(false)
            val body = JSONObject().apply { put("code", code.trim()) }
                .toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/2fa/verify")
                .header("Authorization", "Bearer $token")
                .post(body)
                .build()
            rawMediaHttp.newCall(req).execute().use { res ->
                if (res.isSuccessful) true
                else {
                    val err = runCatching { JSONObject(res.body?.string().orEmpty()).optString("error") }.getOrNull().orEmpty()
                    throw IllegalStateException(err.ifBlank { "Mã xác thực 6 số không đúng" })
                }
            }
        }
    }

    suspend fun revokeDeviceSession(deviceId: String? = null, allOthers: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val token = getFreshAuthToken(false)
            val payload = JSONObject().apply {
                if (!deviceId.isNullOrBlank()) put("device_id", deviceId)
                if (allOthers) put("all_others", true)
            }
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/devices/revoke")
                .header("Authorization", "Bearer $token")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            rawMediaHttp.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }


    suspend fun uploadAvatar(jpegBytes: ByteArray): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val body = jpegBytes.toRequestBody("image/jpeg".toMediaType())
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/profile/avatar")
                .post(body)
                .build()
            okHttp.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val root = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                if (!res.isSuccessful) {
                    throw IllegalStateException(root.optString("error", "Không thể tải ảnh đại diện"))
                }
                val url = root.optString("avatar_url", "")
                if (url.isNotBlank()) bitmapCache.remove("avatar:$url")
                url
            }
        }
    }

    data class PeerProfileInfo(
        val userId: String,
        val displayName: String,
        val username: String,
        val bio: String,
        val avatarUrl: String,
        val online: Boolean,
        val isGroup: Boolean = false,
        val memberCount: Int = 0
    )

    fun isGpsShareAllowed(): Boolean = runCatching { store.isGpsShareEnabled() }.getOrDefault(false)

    suspend fun removeContact(targetUserId: String): Result<String> = withContext(Dispatchers.IO) {
        if (targetUserId.isBlank()) return@withContext Result.failure(IllegalArgumentException("Thiếu ID bạn bè"))
        runCatching {
            val encId = URLEncoder.encode(targetUserId, "UTF-8")
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/contacts/$encId")
                .delete()
                .build()
            okHttp.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (res.isSuccessful) {
                    Result.success("Đã xóa khỏi danh bạ")
                } else {
                    val err = runCatching { JSONObject(raw).optString("error", "Không thể xóa bạn bè") }
                        .getOrDefault("Không thể xóa bạn bè")
                    Result.failure(IllegalStateException(err))
                }
            }
        }.getOrElse { Result.failure(it) }
    }

    suspend fun fetchPeerProfileForChat(
        chatId: String,
        titleHint: String,
        isGroup: Boolean
    ): PeerProfileInfo? = withContext(Dispatchers.IO) {
        val myId = getCachedMe()?.id.orEmpty()
        var foundUserId = ""
        var foundName = titleHint
        var foundUsername = ""
        var foundBio = ""
        var foundAvatar = ""
        var foundOnline = false
        var memberCount = 0

        runCatching {
            val encId = URLEncoder.encode(chatId, "UTF-8")
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/chats/$encId").get().build()
            okHttp.newCall(req).execute().use { res ->
                if (res.isSuccessful) {
                    val root = JSONObject(res.body?.string().orEmpty())
                    val members = root.optJSONArray("members")
                    memberCount = members?.length() ?: 0
                    if (isGroup) {
                        val chatObj = root.optJSONObject("chat")
                        foundName = chatObj?.optString("title", titleHint)?.ifBlank { titleHint } ?: titleHint
                        foundAvatar = chatObj?.optString("avatar_url", "") ?: ""
                    } else {
                        val peerObj = root.optJSONObject("peer")
                        if (peerObj != null) {
                            foundUserId = peerObj.optString("id", peerObj.optString("user_id", ""))
                            foundName = peerObj.optString("display_name", foundName).ifBlank { foundName }
                            foundUsername = peerObj.optString("username", "")
                            foundBio = peerObj.optString("bio", "")
                            foundAvatar = peerObj.optString("avatar_url", "")
                            foundOnline = peerObj.optInt("online", 0) == 1 || peerObj.optBoolean("online", false)
                        } else if (members != null) {
                            for (i in 0 until members.length()) {
                                val m = members.optJSONObject(i) ?: continue
                                val uid = m.optString("user_id", m.optString("id", ""))
                                if (uid.isNotBlank() && uid != myId) {
                                    foundUserId = uid
                                    foundName = m.optString("display_name", foundName).ifBlank { foundName }
                                    foundUsername = m.optString("username", "")
                                    foundBio = m.optString("bio", "")
                                    foundAvatar = m.optString("avatar_url", "")
                                    foundOnline = m.optInt("online", 0) == 1 || m.optBoolean("online", false)
                                    break
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!isGroup && foundUserId.isNotBlank() && (foundUsername.isBlank() || foundAvatar.isBlank() || foundBio.isBlank())) {
            runCatching {
                val encUid = URLEncoder.encode(foundUserId, "UTF-8")
                val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/users/$encUid").get().build()
                okHttp.newCall(req).execute().use { res ->
                    if (res.isSuccessful) {
                        val root = JSONObject(res.body?.string().orEmpty())
                        val u = root.optJSONObject("user") ?: root
                        if (u.optString("id") == foundUserId) {
                            if (foundUsername.isBlank()) foundUsername = u.optString("username", "")
                            if (foundBio.isBlank()) foundBio = u.optString("bio", "")
                            if (foundAvatar.isBlank()) foundAvatar = u.optString("avatar_url", "")
                        }
                    }
                }
            }
        }

        PeerProfileInfo(
            userId = foundUserId,
            displayName = foundName.ifBlank { if (isGroup) "Nhóm HG CHAT" else "Người dùng HG CHAT" },
            username = foundUsername,
            bio = foundBio,
            avatarUrl = foundAvatar,
            online = foundOnline,
            isGroup = isGroup,
            memberCount = memberCount
        )
    }

    suspend fun loadAvatarBitmap(avatarUrl: String): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        if (avatarUrl.isBlank()) return@withContext null
        val cacheKey = "avatar:$avatarUrl"
        bitmapCache.get(cacheKey)?.let { return@withContext it }
        runCatching {
            val fullUrl = if (avatarUrl.startsWith("http://") || avatarUrl.startsWith("https://")) {
                avatarUrl
            } else {
                "${BuildConfig.BASE_URL}$avatarUrl"
            }
            val req = Request.Builder().url(fullUrl).get().build()
            val clientToUse = if (avatarUrl.startsWith("http")) rawMediaHttp else okHttp
            clientToUse.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                val bytes = res.body?.bytes() ?: return@withContext null
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp != null) bitmapCache.put(cacheKey, bmp)
                bmp
            }
        }.getOrNull()
    }

}
