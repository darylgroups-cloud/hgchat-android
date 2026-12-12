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

    private fun decryptChatSummary(summary: ChatSummary): ChatSummary {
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

    @Volatile private var identityKeyChecked = false
    private val syncedRoomPeersSession = ConcurrentHashMap.newKeySet<String>()
    @Volatile var lastE2eeError: String = ""

    fun clearE2eeSessionState() {
        identityKeyChecked = false
        syncedRoomPeersSession.clear()
        lastE2eeError = ""
    }

    private fun syncPeerEnvelopesIfNeeded(
        ctx: Context,
        chatId: String,
        rawRoomKey: ByteArray,
        keyVersion: Int = 1,
        force: Boolean = false
    ) {
        val sessionTag = "$chatId:v$keyVersion"
        if (!force && !syncedRoomPeersSession.add(sessionTag)) return
        if (force) syncedRoomPeersSession.add(sessionTag)
        runCatching {
            val encId = URLEncoder.encode(chatId, "UTF-8")
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/chats/$encId/e2ee-key").get().build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    syncedRoomPeersSession.remove(sessionTag)
                    return
                }
                val root = JSONObject(res.body?.string().orEmpty())
                val serverVer = maxOf(1, root.optInt("current_key_version", keyVersion))
                if (serverVer > keyVersion) {
                    HgZeroKnowledgeE2ee.setCurrentRoomVersion(chatId, serverVer)
                    syncedRoomPeersSession.remove(sessionTag)
                    return
                }
                val targetsArr = root.optJSONArray("missing_devices")
                    ?: root.optJSONArray("members")
                    ?: return
                val peers = mutableListOf<HgZeroKnowledgeE2ee.PeerDeviceKey>()
                for (i in 0 until targetsArr.length()) {
                    val item = targetsArr.optJSONObject(i) ?: continue
                    val uid = item.optString("user_id")
                    val devId = item.optString("device_id")
                    val pub = item.optString("public_key")
                    if (uid.isNotBlank() && devId.isNotBlank() && pub.isNotBlank()) {
                        peers.add(HgZeroKnowledgeE2ee.PeerDeviceKey(uid, devId, pub))
                    }
                }
                val myDevId = store.getOrCreateDeviceId()
                val hasMyServerEnv = (root.optJSONObject("key") ?: root.optJSONObject("room_key"))
                    ?.optString("encrypted_room_key")
                    .orEmpty()
                    .isNotBlank()
                val envelopes = HgZeroKnowledgeE2ee.wrapExistingRoomKeyForPeers(
                    context = ctx,
                    chatId = chatId,
                    rawRoomKey = rawRoomKey,
                    peerDevices = peers,
                    keyVersion = keyVersion,
                    myDeviceId = myDevId,
                    hasMyServerEnvelope = hasMyServerEnv
                )
                if (envelopes.length() > 0) {
                    val postBody = JSONObject().apply {
                        put("envelopes", envelopes)
                        put("key_version", keyVersion)
                    }.toString().toRequestBody(jsonMedia)
                    val postReq = Request.Builder()
                        .url("${BuildConfig.BASE_URL}/api/chats/$encId/e2ee-key")
                        .post(postBody)
                        .build()
                    okHttp.newCall(postReq).execute().close()
                }
            }
        }.onFailure {
            syncedRoomPeersSession.remove(sessionTag)
        }
    }

    suspend fun rotateChatE2eeKey(chatId: String): Boolean = withContext(Dispatchers.IO) {
        syncedRoomPeersSession.removeAll { it.startsWith("$chatId:") }
        ensureChatE2eeReady(chatId, forceResync = true)
    }

    private fun appContext(): Context? {
        return runCatching { FirebaseAuth.getInstance().app.applicationContext }.getOrNull()
            ?: runCatching {
                val at = Class.forName("android.app.ActivityThread")
                (at.getMethod("currentApplication").invoke(null) as? android.app.Application)?.applicationContext
            }.getOrNull()
    }

    fun trustChangedKeysForChat(chatId: String) {
        val ctx = appContext() ?: return
        HgZeroKnowledgeE2ee.trustChangedKeysForChat(ctx, chatId)
        syncedRoomPeersSession.removeAll { it.startsWith("$chatId:") }
    }

    private fun bumpRoomEpochVersion(ctx: Context, chatId: String) {
        val encId = URLEncoder.encode(chatId, "UTF-8")
        val getReq = Request.Builder().url("${BuildConfig.BASE_URL}/api/chats/$encId/e2ee-key").get().build()
        okHttp.newCall(getReq).execute().use { res ->
            if (!res.isSuccessful) return
            val root = JSONObject(res.body?.string().orEmpty())
            val curVer = maxOf(1, root.optInt("current_key_version", 1))
            val nextVer = curVer + 1
            val membersArr = root.optJSONArray("members") ?: return
            val peers = mutableListOf<HgZeroKnowledgeE2ee.PeerDeviceKey>()
            for (i in 0 until membersArr.length()) {
                val m = membersArr.optJSONObject(i) ?: continue
                val uid = m.optString("user_id")
                val devId = m.optString("device_id")
                val pub = m.optString("public_key")
                if (uid.isNotBlank() && devId.isNotBlank() && pub.isNotBlank()) {
                    peers.add(HgZeroKnowledgeE2ee.PeerDeviceKey(uid, devId, pub))
                }
            }
            val myUid = getCachedMe()?.id.orEmpty()
            val myDevId = store.getOrCreateDeviceId()
            val envelopes = HgZeroKnowledgeE2ee.createAndWrapRoomKeyEnvelopes(
                context = ctx,
                chatId = chatId,
                peerDevices = peers,
                keyVersion = nextVer,
                myUserId = myUid,
                myDeviceId = myDevId
            )
            if (envelopes.length() > 0) {
                val postBody = JSONObject().apply {
                    put("envelopes", envelopes)
                    put("key_version", nextVer)
                    put("rotate", true)
                }.toString().toRequestBody(jsonMedia)
                val postReq = Request.Builder()
                    .url("${BuildConfig.BASE_URL}/api/chats/$encId/e2ee-key")
                    .post(postBody)
                    .build()
                okHttp.newCall(postReq).execute().close()
            }
        }
    }

    fun getRoomE2eeStatus(chatId: String): String = HgZeroKnowledgeE2ee.getRoomStatus(chatId)

    fun decryptMessageContent(chatId: String, content: String): String {
        if (!content.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V3) && !content.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V2) && !content.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX)) return content
        val ctx = appContext() ?: return content
        return HgZeroKnowledgeE2ee.decryptText(ctx, chatId, content)
    }

    suspend fun fetchE2eeKeyBackupInfo(): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/e2ee/keys/me").get().build()
            okHttp.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext JSONObject().apply {
                        put("_http_error", "HTTP ${res.code}: ${raw.take(120)}")
                    }
                }
                val root = JSONObject(raw)
                if (root.has("bundle")) {
                    if (root.isNull("bundle")) null else root.optJSONObject("bundle")
                } else {
                    root.optJSONObject("key") ?: root.optJSONObject("data") ?: root
                }
            }
        }.getOrNull()
    }

    suspend fun ensureIdentityPublicKeySynced(ctx: Context, force: Boolean = false) = withContext(Dispatchers.IO) {
        if (force) {
            identityKeyChecked = false
            syncedRoomPeersSession.clear()
        }
        if (identityKeyChecked) return@withContext
        val localPub = HgZeroKnowledgeE2ee.exportPublicKeySpkiB64(ctx)
        val deviceId = store.getOrCreateDeviceId()
        val serverKey = fetchE2eeKeyBackupInfo()
        val serverPub = serverKey?.optString("public_key").orEmpty()
        if (serverPub.isBlank() || serverPub != localPub) {
            val devName = "${android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${android.os.Build.MODEL}".trim()
            val body = JSONObject().apply {
                put("device_id", deviceId)
                put("device_name", devName.ifBlank { "Android APK" })
                put("public_key", localPub)
                put("key_version", 1)
            }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/e2ee/keys/me").put(body).build()
            runCatching {
                okHttp.newCall(req).execute().use { res ->
                    if (res.isSuccessful) {
                        identityKeyChecked = true
                        lastE2eeError = ""
                    }
                }
            }
        } else {
            identityKeyChecked = true
            lastE2eeError = ""
        }
    }

    suspend fun hydrateIncomingMessage(chatId: String, rawMsg: ChatMessage): ChatMessage = withContext(Dispatchers.IO) {
        val raw = rawMsg.content
        if ((raw.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX) || raw.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX_V2))) {
            val ctx = appContext() ?: return@withContext rawMsg.copy(encryptedMeta = raw, content = "Tệp đính kèm mã hóa")
            if (HgZeroKnowledgeE2ee.getCachedRoomKey(ctx, chatId) == null) {
                ensureChatE2eeReady(chatId)
            }
            var env = HgZeroKnowledgeE2ee.parseFileEnvelope(ctx, chatId, raw)
            if (env == null) {
                if (ensureChatE2eeReady(chatId, forceResync = true)) {
                    env = HgZeroKnowledgeE2ee.parseFileEnvelope(ctx, chatId, raw)
                }
            }
            return@withContext rawMsg.copy(
                encryptedMeta = raw,
                content = env?.name?.ifBlank { "Tệp đính kèm" } ?: "[Tệp mã hóa E2EE]"
            )
        }
        val dec = decryptMessageContentAsync(chatId, raw)
        rawMsg.copy(content = dec)
    }

    suspend fun decryptMessageContentAsync(chatId: String, content: String): String = withContext(Dispatchers.IO) {
        if (!content.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V3) && !content.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V2) && !content.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX)) return@withContext content
        val ctx = appContext() ?: return@withContext content
        HgZeroKnowledgeE2ee.decryptTextAsync(
            context = ctx,
            chatId = chatId,
            content = content,
            allowRetry = true
        ) { cid, ver ->
            syncedRoomPeersSession.removeAll { it.startsWith("$cid:") }
            ensureChatE2eeReady(cid, forceResync = false, requestedVersion = ver)
        }
    }

    suspend fun ensureChatE2eeReady(
        chatId: String,
        forceResync: Boolean = false,
        requestedVersion: Int? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val ctx = appContext() ?: run {
            lastE2eeError = "Không truy cập được bộ nhớ khóa E2EE"
            return@withContext false
        }
        if (forceResync) {
            HgZeroKnowledgeE2ee.evictRoomKey(ctx, chatId)
            syncedRoomPeersSession.removeAll { it.startsWith("$chatId:") }
        } else {
            val checkVer = requestedVersion?.takeIf { it >= 1 } ?: HgZeroKnowledgeE2ee.getCurrentRoomVersion(chatId)
            val cachedExisting = HgZeroKnowledgeE2ee.getCachedRoomKey(ctx, chatId, checkVer)
            if (cachedExisting != null) {
                lastE2eeError = ""
                syncPeerEnvelopesIfNeeded(ctx, chatId, cachedExisting, checkVer, false)
                return@withContext true
            }
        }
        runCatching {
            ensureIdentityPublicKeySynced(ctx)
            val encId = URLEncoder.encode(chatId, "UTF-8")
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/chats/$encId/e2ee-key").get().build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    lastE2eeError = "Lỗi tải khóa phòng (${res.code})"
                    return@withContext false
                }
                val root = JSONObject(res.body?.string().orEmpty())
                val currentVer = maxOf(1, root.optInt("current_key_version", 1))
                HgZeroKnowledgeE2ee.setCurrentRoomVersion(chatId, currentVer)

                val memberDevices = mutableListOf<HgZeroKnowledgeE2ee.PeerDeviceKey>()
                root.optJSONArray("members")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val m = arr.optJSONObject(i) ?: continue
                        val uid = m.optString("user_id").ifBlank { m.optString("id") }
                        val devId = m.optString("device_id")
                        val pub = m.optString("public_key")
                        if (uid.isNotBlank() && devId.isNotBlank() && pub.isNotBlank()) {
                            memberDevices.add(HgZeroKnowledgeE2ee.PeerDeviceKey(uid, devId, pub))
                        }
                    }
                }
                val trustedMembers = HgZeroKnowledgeE2ee.verifyAndPinDevices(ctx, chatId, memberDevices)
                val allowedSenderPubs = HashSet<String>().apply {
                    add(HgZeroKnowledgeE2ee.exportPublicKeySpkiB64(ctx))
                    trustedMembers.forEach { add(it.publicKey) }
                }

                val allEnvs = mutableListOf<JSONObject>()
                root.optJSONArray("keys")?.let { arr ->
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { allEnvs.add(it) }
                }
                (root.optJSONObject("key") ?: root.optJSONObject("room_key"))?.let { allEnvs.add(it) }

                for (envObj in allEnvs) {
                    val wrapped = envObj.optString("encrypted_room_key")
                    if (wrapped.isBlank()) continue
                    val envVer = maxOf(1, envObj.optInt("key_version", 1))
                    if (HgZeroKnowledgeE2ee.getCachedRoomKey(ctx, chatId, envVer) == null) {
                        HgZeroKnowledgeE2ee.unwrapAndStoreRoomKey(
                            ctx,
                            chatId,
                            wrapped,
                            envVer,
                            if (allowedSenderPubs.size > 1) allowedSenderPubs else emptySet()
                        )
                    }
                }

                val currentKey = HgZeroKnowledgeE2ee.getCachedRoomKey(ctx, chatId, currentVer)
                if (currentKey != null) {
                    lastE2eeError = ""
                    syncPeerEnvelopesIfNeeded(ctx, chatId, currentKey, currentVer, forceResync)
                    if (requestedVersion != null && requestedVersion >= 1) {
                        return@withContext HgZeroKnowledgeE2ee.getCachedRoomKey(ctx, chatId, requestedVersion) != null
                    }
                    return@withContext true
                }

                if (root.optBoolean("has_existing_room_key", false)) {
                    lastE2eeError = "Đang chờ đồng bộ khóa E2EE từ thiết bị khác"
                    return@withContext false
                }

                val memberKeysArr = root.optJSONArray("members")
                    ?: root.optJSONArray("missing_devices")
                    ?: root.optJSONArray("missing_members")
                if (memberKeysArr != null && memberKeysArr.length() > 0) {
                    val peers = mutableListOf<HgZeroKnowledgeE2ee.PeerDeviceKey>()
                    for (i in 0 until memberKeysArr.length()) {
                        val item = memberKeysArr.optJSONObject(i) ?: continue
                        val uid = item.optString("user_id").ifBlank { item.optString("id") }
                        val devId = item.optString("device_id")
                        val pub = item.optString("public_key")
                        if (uid.isNotBlank() && devId.isNotBlank() && pub.isNotBlank()) {
                            peers.add(HgZeroKnowledgeE2ee.PeerDeviceKey(uid, devId, pub))
                        }
                    }
                    if (peers.isNotEmpty()) {
                        val myUid = getCachedMe()?.id.orEmpty()
                        val myDevId = store.getOrCreateDeviceId()
                        val envelopes = HgZeroKnowledgeE2ee.createAndWrapRoomKeyEnvelopes(
                            context = ctx,
                            chatId = chatId,
                            peerDevices = peers,
                            keyVersion = currentVer,
                            myUserId = myUid,
                            myDeviceId = myDevId
                        )
                        if (envelopes.length() > 0) {
                            val postBody = JSONObject().apply {
                                put("envelopes", envelopes)
                                put("key_version", currentVer)
                            }.toString().toRequestBody(jsonMedia)
                            val postReq = Request.Builder()
                                .url("${BuildConfig.BASE_URL}/api/chats/$encId/e2ee-key")
                                .post(postBody)
                                .build()
                            okHttp.newCall(postReq).execute().use { postResp ->
                                val postRaw = postResp.body?.string().orEmpty()
                                val postJson = runCatching { JSONObject(postRaw) }.getOrNull()
                                val canonicalObj = postJson?.optJSONObject("key") ?: postJson?.optJSONObject("room_key")
                                val canonicalEnv = canonicalObj?.optString("encrypted_room_key").orEmpty()
                                if (canonicalEnv.isNotBlank()) {
                                    val canonicalVer = maxOf(1, canonicalObj?.optInt("key_version", currentVer) ?: currentVer)
                                    HgZeroKnowledgeE2ee.unwrapAndStoreRoomKey(
                                        ctx,
                                        chatId,
                                        canonicalEnv,
                                        canonicalVer,
                                        if (allowedSenderPubs.size > 1) allowedSenderPubs else emptySet()
                                    )
                                } else if (!postResp.isSuccessful || postJson?.optBoolean("ok", true) == false) {
                                    HgZeroKnowledgeE2ee.evictRoomKey(ctx, chatId)
                                    lastE2eeError = postJson?.optString("error").orEmpty()
                                        .ifBlank { "Đang chờ đồng bộ khóa E2EE từ thiết bị khác" }
                                    return@withContext false
                                }
                            }
                            val ready = HgZeroKnowledgeE2ee.getCachedRoomKey(ctx, chatId, currentVer) != null
                            if (ready) lastE2eeError = ""
                            return@withContext ready
                        }
                    }
                }
                false
            }
        }.getOrDefault(false)
    }

    suspend fun fetchMessages(chatId: String, before: String? = null): List<ChatMessage> = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(chatId, "UTF-8")
            val beforeClean = before?.trim().orEmpty()
            val url = if (beforeClean.isNotEmpty()) {
                "${BuildConfig.BASE_URL}/api/chats/$encId/messages?before=${URLEncoder.encode(beforeClean, "UTF-8")}"
            } else {
                "${BuildConfig.BASE_URL}/api/chats/$encId/messages"
            }
            val req = Request.Builder().url(url).get().build()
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
                ensureChatE2eeReady(chatId)
                val ctx = appContext()
                var retriedRoomKey = false
                List(arr.length()) { i ->
                    val parsed = ChatMessage.fromJson(arr.getJSONObject(i))
                    val hydrated = if ((parsed.content.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX) || parsed.content.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX_V2))) {
                        hydrateIncomingMessage(chatId, parsed)
                    } else {
                        val decryptedContent = if (ctx != null) {
                            HgZeroKnowledgeE2ee.decryptTextAsync(
                                context = ctx,
                                chatId = chatId,
                                content = parsed.content,
                                allowRetry = !retriedRoomKey
                            ) { cid, ver ->
                                retriedRoomKey = true
                                syncedRoomPeersSession.removeAll { it.startsWith("$cid:") }
                                ensureChatE2eeReady(cid, forceResync = false, requestedVersion = ver)
                            }
                        } else {
                            decryptMessageContent(chatId, parsed.content)
                        }
                        parsed.copy(content = decryptedContent)
                    }
                    val resolvedName = if (hydrated.senderName.isBlank() && nameMap.containsKey(hydrated.senderId)) {
                        nameMap[hydrated.senderId].orEmpty()
                    } else {
                        hydrated.senderName
                    }
                    hydrated.copy(senderName = resolvedName)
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
            val ctx = appContext()
            val myUid = getCachedMe()?.id.orEmpty()
            val myDevId = store.getOrCreateDeviceId()
            val wireContent = if (msgType == "text" || msgType == "location") {
                if (ctx == null || !ensureChatE2eeReady(chatId)) return@withContext null
                val enc = HgZeroKnowledgeE2ee.encryptTextStrict(ctx, chatId, content, myUid, myDevId) ?: return@withContext null
                if (!enc.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V3) && !enc.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V2) && !enc.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX)) return@withContext null
                enc
            } else {
                content
            }
            val encId = URLEncoder.encode(chatId, "UTF-8")
            val payload = JSONObject().apply {
                put("content", wireContent)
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
                val created = ChatMessage.fromJson(msgObj)
                if (ctx != null && HgZeroKnowledgeE2ee.shouldAutoRotateEpoch(ctx, chatId, myUid, myDevId)) {
                    runCatching { bumpRoomEpochVersion(ctx, chatId) }
                }
                created.copy(content = decryptMessageContent(chatId, created.content))
            }
        }.getOrNull()
    }

    suspend fun fetchChatSafetyFingerprint(chatId: String, currentUserId: String): String = withContext(Dispatchers.IO) {
        runCatching {
            val ctx = appContext()
            val encId = URLEncoder.encode(chatId, "UTF-8")
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/chats/$encId/e2ee-key").get().build()
            val keyPairs = sortedMapOf<String, String>()
            val myDevId = store.getOrCreateDeviceId()
            if (ctx != null && currentUserId.isNotBlank()) {
                keyPairs["$currentUserId:$myDevId"] = HgZeroKnowledgeE2ee.exportPublicKeySpkiB64(ctx)
            }
            okHttp.newCall(req).execute().use { res ->
                if (res.isSuccessful) {
                    val root = JSONObject(res.body?.string().orEmpty())
                    val lists = listOfNotNull(root.optJSONArray("missing_devices"), root.optJSONArray("members"))
                    for (arr in lists) {
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            val uid = item.optString("user_id")
                            val devId = item.optString("device_id")
                            val pub = item.optString("public_key")
                            if (uid.isNotBlank() && devId.isNotBlank() && pub.isNotBlank()) {
                                keyPairs["$uid:$devId"] = pub
                            }
                        }
                    }
                }
            }
            val canonical = if (keyPairs.isNotEmpty()) {
                keyPairs.entries.joinToString("|") { "${it.key}:${it.value}" }
            } else {
                "$chatId:$currentUserId:$myDevId"
            }
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest("HGCHAT_E2EE_V2:$chatId|$canonical".toByteArray(Charsets.UTF_8))
            val nums = (0 until 12).map { idx ->
                val v = ((digest[idx * 2].toInt() and 0xFF) shl 8) or (digest[idx * 2 + 1].toInt() and 0xFF)
                String.format(java.util.Locale.US, "%05d", v % 100000)
            }
            nums.chunked(4).joinToString("\n") { it.joinToString("  ") }
        }.getOrElse { err -> err.message?.takeIf { it.isNotBlank() } ?: "Lỗi đồng bộ khóa — không thể tính mã xác minh" }
    }

    suspend fun editMessage(msgId: String, content: String, chatId: String = ""): ChatMessage? = withContext(Dispatchers.IO) {
        runCatching {
            if (chatId.isBlank()) return@withContext null
            val ctx = appContext() ?: return@withContext null
            if (!ensureChatE2eeReady(chatId)) return@withContext null
            val myUid = getCachedMe()?.id.orEmpty()
            val myDevId = store.getOrCreateDeviceId()
            val wireContent = HgZeroKnowledgeE2ee.encryptTextStrict(ctx, chatId, content, myUid, myDevId)
                ?: return@withContext null
            val encId = URLEncoder.encode(msgId, "UTF-8")
            val body = JSONObject().apply { put("content", wireContent) }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/messages/$encId").put(body).build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                val root = JSONObject(res.body?.string().orEmpty())
                val msgObj = root.optJSONObject("message") ?: return@withContext null
                hydrateIncomingMessage(chatId, ChatMessage.fromJson(msgObj))
            }
        }.getOrNull()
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

    suspend fun joinGroupByInviteCode(rawInput: String): Result<ChatSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val cleaned = rawInput.trim()
                .substringAfter("join=", rawInput.trim())
                .substringAfterLast('/')
                .substringBefore('?')
                .trim()
            if (cleaned.isEmpty()) throw IllegalArgumentException("Vui lòng nhập mã mời hợp lệ")
            val body = JSONObject().apply {
                put("invite_code", cleaned)
            }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/chats/join")
                .post(body)
                .build()
            okHttp.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val root = runCatching { JSONObject(raw) }.getOrNull()
                if (!res.isSuccessful) {
                    val err = root?.optString("error").orEmpty().ifBlank { "Mã mời không hợp lệ (${res.code})" }
                    throw IllegalStateException(err)
                }
                val chatObj = root?.optJSONObject("chat")
                    ?: throw IllegalStateException("Phản hồi thiếu thông tin nhóm")
                val joined = ChatSummary.fromJson(chatObj)
                runCatching { ensureChatE2eeReady(joined.id) }
                joined
            }
        }
    }

    suspend fun flushOfflineOutboxMessages(chatId: String? = null): List<Pair<String, ChatMessage>> = withContext(Dispatchers.IO) {
        val ctx = appContext()
        if (ctx != null) com.darylgroups.hgchat.data.ws.HgOfflineOutboxStore.init(ctx)
        val pending = com.darylgroups.hgchat.data.ws.HgOfflineOutboxStore.getPendingMessages(chatId)
        val flushed = mutableListOf<Pair<String, ChatMessage>>()
        for (item in pending) {
            val sent = sendTextMessage(
                chatId = item.chatId,
                content = item.content,
                replyToId = item.replyToId,
                msgType = item.msgType
            )
            if (sent != null) {
                com.darylgroups.hgchat.data.ws.HgOfflineOutboxStore.removePendingMessage(item.clientMsgId)
                flushed.add(item.clientMsgId to sent)
            } else {
                break
            }
        }
        flushed
    }

    suspend fun createSfuSession(payload: JSONObject = JSONObject()): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/calls/sfu/session")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                JSONObject(res.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    suspend fun manageSfuTracks(payload: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/calls/sfu/tracks")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                JSONObject(res.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    suspend fun renegotiateSfu(payload: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/calls/sfu/renegotiate")
                .put(payload.toString().toRequestBody(jsonMedia))
                .build()
            okHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                JSONObject(res.body?.string().orEmpty())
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

    private suspend fun fetchRawMediaBytes(mediaKey: String): ByteArray? = withContext(Dispatchers.IO) {
        val viewUrl: String = when {
            mediaKey.startsWith("http://") || mediaKey.startsWith("https://") -> mediaKey
            else -> resolveMediaViewUrl(mediaKey) ?: return@withContext null
        }
        val direct = runCatching {
            val req = Request.Builder().url(viewUrl).get().build()
            rawMediaHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) null else res.body?.bytes()
            }
        }.getOrNull()
        if (direct != null && direct.isNotEmpty()) return@withContext direct

        val token = getFreshAuthToken(false)
        if (token.isNotBlank()) {
            return@withContext runCatching {
                val req = Request.Builder()
                    .url(viewUrl)
                    .header("Authorization", "Bearer $token")
                    .header("X-Device-Id", store.getOrCreateDeviceId())
                    .get()
                    .build()
                rawMediaHttp.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) null else res.body?.bytes()
                }
            }.getOrNull()
        }
        null
    }

    suspend fun downloadAndDecryptMediaToFile(
        context: android.content.Context,
        mediaKey: String,
        chatId: String = "",
        encryptedMeta: String = "",
        fallbackName: String = "attachment.bin"
    ): java.io.File? = withContext(Dispatchers.IO) {
        if (mediaKey.isBlank()) return@withContext null
        val rawBytes = fetchRawMediaBytes(mediaKey) ?: return@withContext null
        if ((encryptedMeta.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX) || encryptedMeta.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX_V2)) && chatId.isNotBlank()) {
            if (HgZeroKnowledgeE2ee.getCachedRoomKey(context, chatId) == null) {
                ensureChatE2eeReady(chatId)
            }
            val env = HgZeroKnowledgeE2ee.parseFileEnvelope(context, chatId, encryptedMeta) ?: return@withContext null
            val plainBytes = runCatching { HgZeroKnowledgeE2ee.decryptFileBytes(rawBytes, env) }.getOrNull() ?: return@withContext null
            val safeName = env.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { fallbackName }
            val outFile = java.io.File(context.cacheDir, "dec_${mediaKey.hashCode()}_$safeName")
            outFile.writeBytes(plainBytes)
            return@withContext outFile
        }
        val safeName = fallbackName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "media.bin" }
        val outFile = java.io.File(context.cacheDir, "raw_${mediaKey.hashCode()}_$safeName")
        outFile.writeBytes(rawBytes)
        outFile
    }

    suspend fun loadMediaBitmap(
        mediaKey: String,
        chatId: String = "",
        encryptedMeta: String = ""
    ): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        if (mediaKey.isBlank()) return@withContext null
        val cacheKey = "$mediaKey:$encryptedMeta"
        bitmapCache.get(cacheKey)?.let { return@withContext it }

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

        val rawKey = if (mediaKey.startsWith("/") && !java.io.File(mediaKey).exists()) {
            "${BuildConfig.BASE_URL}$mediaKey"
        } else {
            mediaKey
        }
        val fetchedBytes = fetchRawMediaBytes(rawKey) ?: return@withContext null
        val plainBytes = if ((encryptedMeta.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX) || encryptedMeta.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX_V2)) && chatId.isNotBlank()) {
            val ctx = appContext() ?: return@withContext null
            if (HgZeroKnowledgeE2ee.getCachedRoomKey(ctx, chatId) == null) {
                ensureChatE2eeReady(chatId)
            }
            var env = HgZeroKnowledgeE2ee.parseFileEnvelope(ctx, chatId, encryptedMeta)
            if (env == null) {
                if (ensureChatE2eeReady(chatId, forceResync = true)) {
                    env = HgZeroKnowledgeE2ee.parseFileEnvelope(ctx, chatId, encryptedMeta)
                }
            }
            if (env == null) return@withContext null
            runCatching { HgZeroKnowledgeE2ee.decryptFileBytes(fetchedBytes, env) }.getOrNull() ?: return@withContext null
        } else {
            fetchedBytes
        }
        val bmp = runCatching { decodeBoundedBitmap(plainBytes) }.getOrNull()
        if (bmp != null) {
            bitmapCache.put(cacheKey, bmp)
            return@withContext bmp
        }
        null
    }

    suspend fun fetchAccountSecurityBundle(): AccountSecurityBundle? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/me")
                .get()
                .build()
            okHttp.newCall(req).execute().use { res ->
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
                .put(payload.toString().toRequestBody(jsonMedia))
                .build()
            okHttp.newCall(req).execute().use { res ->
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