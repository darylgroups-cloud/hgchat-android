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

suspend fun HgApiClient.fetchMessages(chatId: String, before: String? = null): List<ChatMessage> = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.sendTextMessage(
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

suspend fun HgApiClient.fetchChatSafetyFingerprint(chatId: String, currentUserId: String): String = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.editMessage(msgId: String, content: String, chatId: String = ""): ChatMessage? = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.reactMessage(msgId: String, emoji: String): String? = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.pinMessage(msgId: String): Int? = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.deleteMessage(msgId: String): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val encId = URLEncoder.encode(msgId, "UTF-8")
        val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/messages/$encId").delete().build()
        okHttp.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)
}

suspend fun HgApiClient.resolveMediaViewUrl(mediaKey: String): String? = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.markRead(chatId: String, lastReadMsgId: String) = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.flushOfflineOutboxMessages(chatId: String? = null): List<Pair<String, ChatMessage>> = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.createSfuSession(payload: JSONObject = JSONObject()): JSONObject? = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.manageSfuTracks(payload: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.renegotiateSfu(payload: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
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

internal fun HgApiClient.decodeBoundedBitmap(bytes: ByteArray, maxDim: Int = 1800): android.graphics.Bitmap? {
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

internal suspend fun HgApiClient.fetchRawMediaBytes(mediaKey: String): ByteArray? = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.downloadAndDecryptMediaToFile(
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

suspend fun HgApiClient.loadMediaBitmap(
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

