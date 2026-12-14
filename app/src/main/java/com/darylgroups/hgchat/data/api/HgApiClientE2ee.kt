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

internal fun HgApiClient.syncPeerEnvelopesIfNeeded(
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

suspend fun HgApiClient.rotateChatE2eeKey(chatId: String): Boolean = withContext(Dispatchers.IO) {
    syncedRoomPeersSession.removeAll { it.startsWith("$chatId:") }
    ensureChatE2eeReady(chatId, forceResync = true)
}

fun HgApiClient.trustChangedKeysForChat(chatId: String) {
    val ctx = appContext() ?: return
    HgZeroKnowledgeE2ee.trustChangedKeysForChat(ctx, chatId)
    syncedRoomPeersSession.removeAll { it.startsWith("$chatId:") }
}

internal fun HgApiClient.bumpRoomEpochVersion(ctx: Context, chatId: String) {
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

fun HgApiClient.getRoomE2eeStatus(chatId: String): String = HgZeroKnowledgeE2ee.getRoomStatus(chatId)

fun HgApiClient.decryptMessageContent(chatId: String, content: String): String {
    if (!content.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V3) && !content.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V2) && !content.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX)) return content
    val ctx = appContext() ?: return content
    return HgZeroKnowledgeE2ee.decryptText(ctx, chatId, content)
}

suspend fun HgApiClient.fetchE2eeKeyBackupInfo(): JSONObject? = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.ensureIdentityPublicKeySynced(ctx: Context, force: Boolean = false) = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.hydrateIncomingMessage(chatId: String, rawMsg: ChatMessage): ChatMessage = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.decryptMessageContentAsync(chatId: String, content: String): String = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.ensureChatE2eeReady(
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
                lastE2eeError = "Thiết bị này chưa có khóa phòng — đang chờ thiết bị khác đồng bộ hoặc khôi phục bằng mã HGK1-"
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

suspend fun HgApiClient.fetchCloudKeyVault(): JSONObject? = withContext(Dispatchers.IO) {
    runCatching {
        val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/e2ee/backup").get().build()
        okHttp.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@withContext null
            val root = JSONObject(res.body?.string().orEmpty())
            if (root.optBoolean("has_backup", false) && !root.isNull("backup")) {
                root.optJSONObject("backup")
            } else {
                null
            }
        }
    }.getOrNull()
}

suspend fun HgApiClient.uploadCloudKeyVault(payload: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
    runCatching {
        val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/e2ee/backup").put(body).build()
        okHttp.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@withContext null
            JSONObject(res.body?.string().orEmpty())
        }
    }.getOrNull()
}

fun HgApiClient.currentDeviceId(): String = store.getOrCreateDeviceId()

suspend fun HgApiClient.respondToPeerKeyRequest(chatId: String): Boolean = withContext(Dispatchers.IO) {
    val ctx = appContext() ?: return@withContext false
    syncedRoomPeersSession.removeAll { it.startsWith("$chatId:") }
    val curVer = HgZeroKnowledgeE2ee.getCurrentRoomVersion(chatId)
    val cached = HgZeroKnowledgeE2ee.getCachedRoomKey(ctx, chatId, curVer)
    if (cached != null) {
        syncPeerEnvelopesIfNeeded(ctx, chatId, cached, curVer, force = true)
        return@withContext true
    }
    ensureChatE2eeReady(chatId, forceResync = false)
}

data class ResyncE2eeReport(
    val identityRegistered: Boolean,
    val totalRooms: Int,
    val syncedRooms: Int,
    val pendingRooms: Int,
    val hasCloudVault: Boolean,
    val vaultRoomCount: Int
)

suspend fun HgApiClient.resyncAllChatsE2eeKeys(ctx: Context): ResyncE2eeReport = withContext(Dispatchers.IO) {
    syncedRoomPeersSession.clear()
    ensureIdentityPublicKeySynced(ctx, force = true)
    val keyInfo = fetchE2eeKeyBackupInfo()
    val identityOk = !keyInfo?.optString("public_key").isNullOrBlank()

    val cloudVault = fetchCloudKeyVault()
    val hasVault = cloudVault != null && !cloudVault.optString("encrypted_vault").isNullOrBlank()
    val vaultCount = cloudVault?.optInt("room_count", 0) ?: 0

    val chats = runCatching { fetchChats() }.getOrDefault(emptyList())
    var synced = 0
    var pending = 0
    for (chat in chats) {
        val ok = ensureChatE2eeReady(chat.id, forceResync = false)
        if (ok) synced += 1 else pending += 1
    }

    ResyncE2eeReport(
        identityRegistered = identityOk,
        totalRooms = chats.size,
        syncedRooms = synced,
        pendingRooms = pending,
        hasCloudVault = hasVault,
        vaultRoomCount = vaultCount
    )
}
