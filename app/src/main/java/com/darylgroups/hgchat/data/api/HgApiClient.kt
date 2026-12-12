package com.darylgroups.hgchat.data.api

import com.darylgroups.hgchat.HgUiCache
import android.content.Context
import android.os.Build
import com.darylgroups.hgchat.crypto.HgZeroKnowledgeE2ee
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
import java.security.GeneralSecurityException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.AEADBadTagException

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

class HgApiClient(internal val store: EncryptedTokenStore) {

    internal val jsonMedia = "application/json; charset=utf-8".toMediaType()
    internal val mediaUrlCache = ConcurrentHashMap<String, Pair<String, Long>>()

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

    internal fun normalizeStoredDeviceName(rawName: String, platform: String, isCurrentDevice: Boolean): String {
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

    internal fun deviceNameHeader(): String = getCleanDeviceName()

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

    private val wsOkHttp: OkHttpClient by lazy {
        okHttp.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    fun openInboxSocket(onPacket: (JSONObject) -> Unit, onState: (Boolean) -> Unit = {}): HgProtoSocket {
        return HgProtoSocket(
            wsOkHttp,
            {
                val uid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
                    .ifBlank { getCachedMe()?.id.orEmpty() }
                val encUid = URLEncoder.encode(uid, "UTF-8")
                val encDevice = URLEncoder.encode(store.getOrCreateDeviceId(), "UTF-8")
                "${wsBaseUrl()}/ws/inbox?uid=$encUid&device_id=$encDevice"
            },
            onPacket,
            onState,
            {
                val tok = resolveTokenBlocking(false)
                if (tok.isBlank()) null else JSONObject().apply {
                    put("type", "auth")
                    put("token", tok)
                    put("device_id", store.getOrCreateDeviceId())
                }
            }
        )
    }

    fun openChatRoomSocket(chatId: String, onPacket: (JSONObject) -> Unit, onState: (Boolean) -> Unit = {}): HgProtoSocket {
        val encChat = URLEncoder.encode(chatId, "UTF-8")
        val ctx = appContext()
        if (ctx != null) com.darylgroups.hgchat.data.ws.HgOfflineOutboxStore.init(ctx)
        return HgProtoSocket(
            wsOkHttp,
            {
                "${wsBaseUrl()}/ws/chat/$encChat"
            },
            onPacket,
            onState,
            {
                val tok = resolveTokenBlocking(false)
                if (tok.isBlank()) null else JSONObject().apply {
                    put("type", "auth")
                    put("token", tok)
                    put("device_id", store.getOrCreateDeviceId())
                }
            },
            ctx,
            "chat:$chatId"
        )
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

    suspend fun logoutSession(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("device_id", store.getOrCreateDeviceId())
            }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/session/logout")
                .post(body)
                .build()
            okHttp.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    internal fun parseMeRoot(raw: String): UserMeProfile? = runCatching {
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

    suspend fun updateChatRetention(chatId: String, retentionDays: Int): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(chatId, "UTF-8")
            val body = JSONObject().apply { put("retention_days", retentionDays) }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/chats/$encId/retention")
                .put(body)
                .build()
            okHttp.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    internal fun decryptChatSummary(summary: ChatSummary): ChatSummary {
        val lm = summary.lastMessage
        val mt = ""
        if ((lm.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX) || lm.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX_V2)) || mt == "image" || mt == "video" || mt == "audio" || mt == "file" || mt == "location") {
            val label = when (mt) {
                "image" -> "🖼️ Hình ảnh"
                "video" -> "🎬 Video"
                "audio" -> "🎤 Tin nhắn thoại"
                "location" -> "📍 Vị trí GPS"
                "file" -> "📎 Tệp đính kèm"
                else -> "🔒 Tệp mã hóa đầu cuối"
            }
            return summary.copy(lastMessage = label)
        }
        if (!lm.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V3) &&
            !lm.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V2) &&
            !lm.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX)
        ) return summary
        val dec = decryptMessageContent(summary.id, lm)
        val cleanPreview = when {
            dec.startsWith("[Tin nhắn mã hóa E2EE") || dec.startsWith("[Không giải mã") || dec.startsWith("[Bản mã") || dec.startsWith("[Khóa phiên") ->
                "🔒 Tin nhắn mã hóa đầu cuối"
            else -> dec
        }
        return summary.copy(lastMessage = cleanPreview)
    }

    fun getCachedChats(): List<ChatSummary> = runCatching {
        val raw = store.getEncryptedCache("cached_chats_arr")
        if (raw.isBlank()) return emptyList()
        val arr = JSONArray(raw)
        List(arr.length()) { i -> decryptChatSummary(ChatSummary.fromJson(arr.getJSONObject(i))) }
    }.getOrDefault(emptyList())

    suspend fun fetchChats(): List<ChatSummary> = withContext(Dispatchers.IO) {
        runCatching {
            appContext()?.let { ensureIdentityPublicKeySynced(it) }
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/chats").get().build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext getCachedChats()
                val root = JSONObject(res.body?.string().orEmpty())
                val arr = root.optJSONArray("chats") ?: JSONArray()
                store.saveEncryptedCache("cached_chats_arr", arr.toString())
                List(arr.length()) { i -> decryptChatSummary(ChatSummary.fromJson(arr.getJSONObject(i))) }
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

    @Volatile internal var identityKeyChecked = false
    internal val syncedRoomPeersSession = ConcurrentHashMap.newKeySet<String>()
    @Volatile var lastE2eeError: String = ""

    fun clearE2eeSessionState() {
        identityKeyChecked = false
        syncedRoomPeersSession.clear()
        lastE2eeError = ""
    }

    internal fun appContext(): Context? {
        return runCatching { FirebaseAuth.getInstance().app.applicationContext }.getOrNull()
            ?: runCatching {
                val at = Class.forName("android.app.ActivityThread")
                (at.getMethod("currentApplication").invoke(null) as? android.app.Application)?.applicationContext
            }.getOrNull()
    }

    internal val rawMediaHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    internal val bitmapCache = android.util.LruCache<String, android.graphics.Bitmap>(24)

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

}
