package com.darylgroups.hgchat.data.api

import com.darylgroups.hgchat.HgUiCache
import android.content.Context
import android.os.Build
import com.darylgroups.hgchat.crypto.HgZeroKnowledgeE2ee
import com.darylgroups.hgchat.BuildConfig
import com.darylgroups.hgchat.data.model.BlockedUserItem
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

import com.darylgroups.hgchat.data.api.HgApiClient.PeerProfileInfo

suspend fun HgApiClient.fetchContacts(): ContactsBundle = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.searchUsers(query: String): List<UserSearchResult> = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.sendFriendRequest(targetUserId: String, nickname: String = ""): Result<String> = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.respondFriendRequest(requesterUserId: String, action: String): Result<String> = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.openDirectChat(peerUserId: String): String = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.createGroupChat(title: String, memberIds: List<String>, retentionDays: Int = 29): ChatSummary? =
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

suspend fun HgApiClient.joinGroupByInviteCode(rawInput: String): Result<ChatSummary> = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.fetchAccountSecurityBundle(): AccountSecurityBundle? = withContext(Dispatchers.IO) {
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
            val curRawDev = root.optString("current_raw_device_id").ifBlank { store.getOrCreateDeviceId() }
            val userPrefix = if (prof.id.isNotBlank()) "${prof.id}_" else ""
            val devArr = root.optJSONArray("devices") ?: JSONArray()
            val devList = mutableListOf<DeviceSessionItem>()
            for (i in 0 until devArr.length()) {
                val d = devArr.optJSONObject(i) ?: continue
                val did = d.optString("device_id").ifBlank { d.optString("id") }
                if (did.isBlank()) continue
                val rawDid = d.optString("raw_device_id").ifBlank {
                    if (userPrefix.isNotEmpty() && did.startsWith(userPrefix)) did.removePrefix(userPrefix) else did
                }
                val isCur = did == curDev || rawDid == curRawDev || rawDid == store.getOrCreateDeviceId()
                val rawDevName = d.optString("device_name").ifBlank { d.optString("user_agent") }
                val plat = d.optString("platform").ifBlank {
                    if (rawDid.startsWith("and_", ignoreCase = true) || rawDevName.contains("Android", ignoreCase = true)) {
                        "Android"
                    } else {
                        "Web / PWA"
                    }
                }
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

suspend fun HgApiClient.updateProfileAndSettings(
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

suspend fun HgApiClient.setup2FA(): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        val req = Request.Builder()
            .url("${BuildConfig.BASE_URL}/api/2fa/setup")
            .post("{}".toRequestBody(jsonMedia))
            .build()
        okHttp.newCall(req).execute().use { res ->
            val obj = JSONObject(res.body?.string().orEmpty())
            if (!res.isSuccessful) throw IllegalStateException(obj.optString("error", "Không thể tạo mã 2FA"))
            obj.optString("secret").ifBlank { throw IllegalStateException("Thiếu khóa bí mật 2FA") }
        }
    }
}

suspend fun HgApiClient.verify2FA(code: String): Result<Boolean> = withContext(Dispatchers.IO) {
    runCatching {
        val body = JSONObject().apply { put("code", code.trim()) }
            .toString()
            .toRequestBody(jsonMedia)
        val req = Request.Builder()
            .url("${BuildConfig.BASE_URL}/api/2fa/verify")
            .post(body)
            .build()
        okHttp.newCall(req).execute().use { res ->
            if (res.isSuccessful) true
            else {
                val err = runCatching { JSONObject(res.body?.string().orEmpty()).optString("error") }.getOrNull().orEmpty()
                throw IllegalStateException(err.ifBlank { "Mã xác thực 6 số không đúng" })
            }
        }
    }
}

suspend fun HgApiClient.disable2FA(code: String): Result<Boolean> = withContext(Dispatchers.IO) {
    runCatching {
        val body = JSONObject().apply { put("code", code.trim()) }
            .toString()
            .toRequestBody(jsonMedia)
        val req = Request.Builder()
            .url("${BuildConfig.BASE_URL}/api/2fa/disable")
            .post(body)
            .build()
        okHttp.newCall(req).execute().use { res ->
            if (res.isSuccessful) true
            else {
                val err = runCatching { JSONObject(res.body?.string().orEmpty()).optString("error") }.getOrNull().orEmpty()
                throw IllegalStateException(err.ifBlank { "Không thể tắt 2FA (kiểm tra mã 6 số)" })
            }
        }
    }
}

suspend fun HgApiClient.revokeDeviceSession(deviceId: String? = null, allOthers: Boolean = false): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val payload = JSONObject().apply {
            if (!deviceId.isNullOrBlank()) put("device_id", deviceId)
            if (allOthers) put("all_others", true)
        }
        val req = Request.Builder()
            .url("${BuildConfig.BASE_URL}/api/devices/revoke")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        okHttp.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)
}

suspend fun HgApiClient.fetchBlockedUsers(): List<BlockedUserItem> = withContext(Dispatchers.IO) {
    runCatching {
        val req = Request.Builder()
            .url("${BuildConfig.BASE_URL}/api/safety/blocks")
            .get()
            .build()
        okHttp.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@withContext emptyList()
            val root = JSONObject(res.body?.string().orEmpty())
            val arr = root.optJSONArray("blocks") ?: JSONArray()
            val list = mutableListOf<BlockedUserItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val uid = o.optString("user_id")
                if (uid.isBlank()) continue
                list.add(
                    BlockedUserItem(
                        userId = uid,
                        username = o.optString("username", ""),
                        displayName = o.optString("display_name", "Người dùng"),
                        avatarUrl = o.optString("avatar_url", ""),
                        reason = o.optString("reason", ""),
                        createdAt = o.optLong("created_at", 0L)
                    )
                )
            }
            list
        }
    }.getOrDefault(emptyList())
}

suspend fun HgApiClient.blockUser(targetUserId: String, reason: String = ""): Result<Boolean> = withContext(Dispatchers.IO) {
    runCatching {
        if (targetUserId.isBlank()) throw IllegalArgumentException("Thiếu ID người dùng")
        val payload = JSONObject().apply {
            put("target_user_id", targetUserId.trim())
            put("kind", "block")
            if (reason.isNotBlank()) put("reason", reason.trim())
        }
        val req = Request.Builder()
            .url("${BuildConfig.BASE_URL}/api/safety/block")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        okHttp.newCall(req).execute().use { res ->
            if (res.isSuccessful) true
            else {
                val err = runCatching { JSONObject(res.body?.string().orEmpty()).optString("error") }.getOrNull().orEmpty()
                throw IllegalStateException(err.ifBlank { "Không thể chặn người dùng này" })
            }
        }
    }
}

suspend fun HgApiClient.unblockUser(targetUserId: String): Result<Boolean> = withContext(Dispatchers.IO) {
    runCatching {
        if (targetUserId.isBlank()) throw IllegalArgumentException("Thiếu ID người dùng")
        val payload = JSONObject().apply {
            put("target_user_id", targetUserId.trim())
        }
        val req = Request.Builder()
            .url("${BuildConfig.BASE_URL}/api/safety/unblock")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        okHttp.newCall(req).execute().use { res ->
            if (res.isSuccessful) true
            else {
                val err = runCatching { JSONObject(res.body?.string().orEmpty()).optString("error") }.getOrNull().orEmpty()
                throw IllegalStateException(err.ifBlank { "Không thể bỏ chặn người dùng này" })
            }
        }
    }
}

suspend fun HgApiClient.uploadAvatar(jpegBytes: ByteArray): Result<String> = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.removeContact(targetUserId: String): Result<String> = withContext(Dispatchers.IO) {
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

suspend fun HgApiClient.fetchPeerProfileForChat(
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

suspend fun HgApiClient.loadAvatarBitmap(avatarUrl: String): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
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

