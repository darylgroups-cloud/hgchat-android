import pathlib, re, shutil, sys, time

ROOT = pathlib.Path.cwd()
API_PATH = ROOT / "app/src/main/java/com/darylgroups/hgchat/data/api/HgApiClient.kt"
CONTACTS_PATH = ROOT / "app/src/main/java/com/darylgroups/hgchat/ui/contacts/ContactsScreen.kt"
CHAT_PATH = ROOT / "app/src/main/java/com/darylgroups/hgchat/ui/chat/ChatRoomScreen.kt"
INBOX_PATH = ROOT / "app/src/main/java/com/darylgroups/hgchat/ui/inbox/ChatListScreen.kt"

for p in (API_PATH, CONTACTS_PATH, CHAT_PATH, INBOX_PATH):
    if not p.is_file():
        sys.exit(f"[ABORT] Thiếu tệp: {p}")

api_orig = API_PATH.read_text(encoding="utf-8")
chat_orig = CHAT_PATH.read_text(encoding="utf-8")
inbox_orig = INBOX_PATH.read_text(encoding="utf-8")

old_device_block = r"""    private fun asciiHeaderValue(raw: String, fallback: String): String {
        val cleaned = raw.replace("•", "-")
            .filter { ch -> ch.code in 32..126 }
            .trim()
        return cleaned.ifBlank { fallback }
    }

    private fun deviceNameHeader(): String {
        val brand = Build.MANUFACTURER.trim().replaceFirstChar { it.uppercaseChar() }
        val model = Build.MODEL.trim()
        val full = if (model.startsWith(brand, ignoreCase = true)) model else "$brand$model".trim()
        return asciiHeaderValue("${full.ifBlank { "Android" }} - Android App", "Android App")
    }"""

new_device_block = r"""    private fun asciiHeaderValue(raw: String, fallback: String): String {
        val cleaned = raw.replace("•", "-")
            .replace(Regex("[^\\x20-\\x7E]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned.ifBlank { fallback }
    }

    private fun normalizeStoredDeviceName(rawName: String, platform: String, isCurrent: Boolean): String {
        val trimmed = rawName.trim()
        val isOpaqueId = trimmed.isBlank() ||
            trimmed.startsWith("and_", ignoreCase = true) ||
            trimmed.matches(Regex("^[0-9a-fA-F-]{16,}$"))
        if (isOpaqueId) {
            return when {
                isCurrent -> deviceNameHeader()
                platform.contains("Android", ignoreCase = true) -> "Thiết bị Android (Phiên cũ)"
                else -> "Trình duyệt Web (Phiên cũ)"
            }
        }
        if (trimmed.startsWith("Mozilla/", ignoreCase = true)) {
            val m = Regex(";\\s*([^;)]+?)\\s+Build/").find(trimmed)?.groupValues?.getOrNull(1)?.trim()
            if (!m.isNullOrBlank()) return "$m (Android)"
            return when {
                trimmed.contains("iPhone", ignoreCase = true) -> "iPhone (iOS)"
                trimmed.contains("Macintosh", ignoreCase = true) -> "Mac (Desktop)"
                trimmed.contains("Windows", ignoreCase = true) -> "Windows PC"
                else -> "Web Browser"
            }
        }
        return asciiHeaderValue(trimmed, "Thiết bị HG CHAT")
    }

    private fun deviceNameHeader(): String {
        val brand = Build.MANUFACTURER.trim().replaceFirstChar { it.uppercaseChar() }
        val model = Build.MODEL.trim()
        val full = if (model.startsWith(brand, ignoreCase = true)) model else "$brand$model".trim()
        return asciiHeaderValue("${full.ifBlank { "Android" }} (Android)", "Android Device (Android)")
    }"""

old_bundle_req = r"""    suspend fun fetchAccountSecurityBundle(): AccountSecurityBundle? = withContext(Dispatchers.IO) {
        runCatching {
            val token = getFreshAuthToken(false)
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/me")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            rawMediaHttp.newCall(req).execute().use { res ->"""

new_bundle_req = r"""    suspend fun fetchAccountSecurityBundle(): AccountSecurityBundle? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/me")
                .get()
                .build()
            okHttp.newCall(req).execute().use { res ->"""

old_dev_item = r"""                        DeviceSessionItem(
                            deviceId = did,
                            deviceName = d.optString("device_name").ifBlank { d.optString("user_agent").ifBlank { "Thiết bị HG CHAT" } },
                            platform = d.optString("platform").ifBlank { if (did.startsWith("and_")) "Android" else "Web / PWA" },"""

new_dev_item = r"""                        val plat = d.optString("platform").ifBlank { if (did.startsWith("and_")) "Android" else "Web / PWA" }
                        val rawDevName = d.optString("device_name").ifBlank { d.optString("user_agent") }
                        val isCur = did == curDev || did == store.getOrCreateDeviceId()
                        DeviceSessionItem(
                            deviceId = did,
                            deviceName = normalizeStoredDeviceName(rawDevName, plat, isCur),
                            platform = plat,"""

peer_helper_code = r"""
    data class PeerProfileInfo(
        val userId: String,
        val displayName: String,
        val username: String,
        val bio: String,
        val avatarUrl: String,
        val online: Boolean,
        val publicKey: String = "",
        val isGroup: Boolean = false,
        val memberCount: Int = 0
    )

    fun isGpsShareAllowed(): Boolean = runCatching { store.isGpsShareEnabled() }.getOrDefault(false)

    suspend fun removeContact(contactUserId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(contactUserId, "UTF-8")
            val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/contacts/$encId").delete().build()
            okHttp.newCall(req).execute().use { res ->
                if (res.isSuccessful) Result.success("Đã xóa khỏi danh sách bạn bè")
                else Result.failure(IllegalStateException("Không thể xóa bạn bè (${res.code})"))
            }
        }.getOrElse { Result.failure(it) }
    }

    suspend fun fetchChatProfileInfo(
        chatId: String,
        currentUserId: String,
        isGroup: Boolean,
        titleHint: String,
        knownPeerUserId: String = "",
        knownUsername: String = "",
        knownOnline: Boolean = false
    ): PeerProfileInfo = withContext(Dispatchers.IO) {
        val myId = currentUserId.ifBlank { getCachedMe()?.id.orEmpty() }
        var uid = knownPeerUserId
        var name = titleHint
        var uname = knownUsername
        var bio = ""
        var avatar = ""
        var online = knownOnline
        var pubKey = ""
        var membersCount = 0

        if (chatId.isNotBlank()) {
            runCatching {
                val encId = URLEncoder.encode(chatId, "UTF-8")
                val req = Request.Builder().url("${BuildConfig.BASE_URL}/api/chats/$encId").get().build()
                okHttp.newCall(req).execute().use { res ->
                    if (res.isSuccessful) {
                        val root = JSONObject(res.body?.string().orEmpty())
                        root.optJSONObject("chat")?.let { c ->
                            name = c.optString("title", name).ifBlank { name }
                            avatar = c.optString("avatar_url", avatar)
                        }
                        val members = root.optJSONArray("members")
                        if (members != null) membersCount = members.length()
                        if (!isGroup) {
                            val peer = root.optJSONObject("peer")
                            if (peer != null) {
                                val pid = peer.optString("id", peer.optString("user_id", ""))
                                if (pid.isNotBlank()) uid = pid
                                name = peer.optString("display_name", name).ifBlank { name }
                                uname = peer.optString("username", uname).ifBlank { uname }
                                bio = peer.optString("bio", bio)
                                avatar = peer.optString("avatar_url", avatar).ifBlank { avatar }
                                pubKey = peer.optString("public_key", peer.optString("identity_key", pubKey))
                                online = peer.optInt("online", 0) == 1 || peer.optBoolean("online", false) || online
                            } else if (members != null) {
                                for (i in 0 until members.length()) {
                                    val m = members.optJSONObject(i) ?: continue
                                    val mid = m.optString("user_id", m.optString("id", ""))
                                    if (mid.isNotBlank() && mid != myId && (uid.isBlank() || mid == uid)) {
                                        uid = mid
                                        name = m.optString("display_name", name).ifBlank { name }
                                        uname = m.optString("username", uname).ifBlank { uname }
                                        bio = m.optString("bio", bio)
                                        avatar = m.optString("avatar_url", avatar).ifBlank { avatar }
                                        pubKey = m.optString("public_key", m.optString("identity_key", pubKey))
                                        online = m.optInt("online", 0) == 1 || m.optBoolean("online", false) || online
                                        break
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!isGroup && uid.isNotBlank() && uname.isBlank()) {
            runCatching {
                fetchContacts().friends.find { it.userId == uid }?.let { f ->
                    if (name.isBlank()) name = f.displayName
                    uname = f.username
                    online = f.online || online
                }
            }
        }
        PeerProfileInfo(
            userId = uid,
            displayName = name.ifBlank { if (isGroup) "Nhóm trò chuyện" else "Người dùng HG CHAT" },
            username = if (isGroup) "" else uname,
            bio = if (isGroup) "" else bio,
            avatarUrl = avatar,
            online = online,
            publicKey = if (isGroup) "" else pubKey,
            isGroup = isGroup,
            memberCount = membersCount
        )
    }
}"""

old_ws_del = r"""                    "message_deleted" -> {
                        val delId = pkt.optString("msg_id")
                        if (delId.isNotEmpty()) {
                            messages = messages.map {
                                if (it.id == delId) it.copy(msgType = "revoked", content = "Tin nhắn đã được thu hồi", mediaKey = "")
                                else it
                            }
                        }
                    }"""

new_ws_del = r"""                    "message_deleted" -> {
                        val delId = pkt.optString("msg_id")
                        if (delId.isNotEmpty()) {
                            messages = messages.map {
                                if (it.id == delId) it.copy(msgType = "revoked", content = "Tin nhắn đã được thu hồi", mediaKey = "", isPinned = 0)
                                else it
                            }
                        }
                    }"""

old_gps_fn = r"""    fun shareCurrentDeviceGps() {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager"""

new_gps_fn = r"""    fun shareCurrentDeviceGps() {
        if (!apiClient.isGpsShareAllowed()) {
            statusIsSuccess = false
            statusBanner = "Chia sẻ vị trí GPS đang tắt trong Cài đặt bảo mật"
            return
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager"""

old_seen = r"""                        val isSeen = msg.senderId == currentUserId &&
                            msg.id == lastMyMsgId &&
                            (peerSeenLastMsgId == msg.id || chat.peerOnline)"""

new_seen = r"""                        val isSeen = msg.senderId == currentUserId &&
                            msg.id == lastMyMsgId &&
                            peerSeenLastMsgId == msg.id"""

old_gps_btn = r"""                FilledTonalButton(
                    onClick = {
                        showAttachMenu = false
                        val fineOk = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED"""

new_gps_btn = r"""                FilledTonalButton(
                    onClick = {
                        showAttachMenu = false
                        if (!apiClient.isGpsShareAllowed()) {
                            statusIsSuccess = false
                            statusBanner = "Chia sẻ vị trí GPS đang tắt trong Cài đặt bảo mật"
                            return@FilledTonalButton
                        }
                        val fineOk = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED"""

old_sec_sheet = r"""    if (showSecuritySheet) {
        val safetyCode = remember(chat.id, currentUserId) {
            buildSafetyFingerprint(chat.id, currentUserId)
        }
        ModalBottomSheet(
            onDismissRequest = { showSecuritySheet = false },
            containerColor = HgSurfaceDark
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = HgAccentEmerald, modifier = Modifier.size(22.dp))
                    Text("Bảo mật mã hóa đầu cuối", color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
                Text(
                    text = "Tin nhắn và cuộc gọi với ${chat.title} được bảo vệ bằng khóa X25519 + AES-GCM và tự động xóa khỏi máy chủ sau ${chat.retentionDays} ngày.",
                    color = HgTextMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Surface(
                    color = HgBgDark,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, HgCardBorderBrush),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Mã xác minh phiên (Safety Fingerprint)", color = HgPrimarySky, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = safetyCode,
                            color = HgTextPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 22.sp
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }"""

new_sec_sheet = r"""    if (showSecuritySheet) {
        var profileInfo by remember(chat.id) { mutableStateOf<HgApiClient.PeerProfileInfo?>(null) }
        var heroAvatarBmp by remember(chat.id) { mutableStateOf<Bitmap?>(null) }
        var showFullAvatarDialog by remember(chat.id) { mutableStateOf(false) }

        val verifiedX25519Fingerprint = remember(profileInfo?.publicKey) {
            val pk = profileInfo?.publicKey?.trim().orEmpty()
            if (pk.isBlank()) null
            else runCatching {
                val digest = MessageDigest.getInstance("SHA-256").digest(pk.toByteArray(Charsets.UTF_8))
                (0 until 12).map { idx ->
                    val v = ((digest[idx * 2].toInt() and 0xFF) shl 8) or (digest[idx * 2 + 1].toInt() and 0xFF)
                    String.format(Locale.US, "%05d", v % 100000)
                }.chunked(4).joinToString("\n") { it.joinToString("  ") }
            }.getOrNull()
        }

        LaunchedEffect(chat.id) {
            val info = apiClient.fetchChatProfileInfo(
                chatId = chat.id,
                currentUserId = currentUserId,
                isGroup = chat.isGroup,
                titleHint = chat.title,
                knownOnline = chat.peerOnline
            )
            profileInfo = info
            if (info.avatarUrl.isNotBlank()) heroAvatarBmp = apiClient.loadAvatarBitmap(info.avatarUrl)
        }

        ModalBottomSheet(onDismissRequest = { showSecuritySheet = false }, containerColor = HgSurfaceDark) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(200.dp).background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(avatarColor.copy(alpha = 0.34f), HgSurfaceElevated.copy(alpha = 0.55f), HgSurfaceDark)
                        )
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier.size(104.dp).clip(RoundedCornerShape(28.dp))
                                .background(avatarColor.copy(alpha = 0.25f))
                                .border(2.dp, avatarColor.copy(alpha = 0.65f), RoundedCornerShape(28.dp))
                                .clickable { showFullAvatarDialog = true },
                            contentAlignment = Alignment.Center
                        ) {
                            val bmp = heroAvatarBmp
                            if (bmp != null) {
                                Image(bitmap = bmp.asImageBitmap(), contentDescription = chat.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Text(initial, color = avatarColor, fontWeight = FontWeight.Bold, fontSize = 38.sp)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        val badgeText = when {
                            chat.isGroup -> {
                                val mc = profileInfo?.memberCount ?: 0
                                if (mc > 0) "Nhóm trò chuyện • $mc thành viên" else "Nhóm trò chuyện bảo mật"
                            }
                            chat.peerOnline -> "● Đang hoạt động"
                            else -> "Ngoại tuyến • Bấm ảnh để phóng to"
                        }
                        Surface(
                            shape = CircleShape,
                            color = if (!chat.isGroup && chat.peerOnline) HgAccentEmerald.copy(alpha = 0.18f) else HgSurfaceElevated,
                            border = BorderStroke(1.dp, if (!chat.isGroup && chat.peerOnline) HgAccentEmerald.copy(alpha = 0.45f) else HgBorderSubtle)
                        ) {
                            Text(badgeText, color = if (!chat.isGroup && chat.peerOnline) HgAccentEmerald else HgTextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                        }
                    }
                }
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Text(profileInfo?.displayName?.ifBlank { chat.title } ?: chat.title, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        val uname = if (chat.isGroup) "" else profileInfo?.username.orEmpty()
                        if (uname.isNotBlank()) Text(if (uname.startsWith("@")) uname else "@$uname", color = HgPrimarySky, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    val bioText = if (chat.isGroup) "" else profileInfo?.bio.orEmpty()
                    if (bioText.isNotBlank()) {
                        Surface(color = HgBgDark, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, HgBorderSubtle), modifier = Modifier.fillMaxWidth()) {
                            Text(bioText, color = HgTextPrimary, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(color = HgBgDark, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, HgBorderSubtle), modifier = Modifier.weight(1f)) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(if (chat.isGroup) "Loại phòng" else "Trạng thái", color = HgTextMuted, fontSize = 10.sp)
                                Spacer(Modifier.height(2.dp))
                                Text(when { chat.isGroup -> "Nhóm kín"; chat.peerOnline -> "Trực tuyến"; else -> "Ngoại tuyến" }, color = if (!chat.isGroup && chat.peerOnline) HgAccentEmerald else HgTextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            }
                        }
                        Surface(color = HgBgDark, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, HgBorderSubtle), modifier = Modifier.weight(1f)) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("Tự hủy tin nhắn", color = HgTextMuted, fontSize = 10.sp)
                                Spacer(Modifier.height(2.dp))
                                Text("${chat.retentionDays} ngày", color = HgPrimarySky, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            }
                        }
                    }
                    Surface(color = HgBgDark, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, HgCardBorderBrush), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = HgAccentEmerald, modifier = Modifier.size(15.dp))
                                Text(if (verifiedX25519Fingerprint != null) "Safety Fingerprint (X25519)" else "Bảo mật phiên truyền tải", color = HgPrimarySky, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            if (verifiedX25519Fingerprint != null) {
                                Text(verifiedX25519Fingerprint, color = HgTextPrimary, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp)
                            } else {
                                Text("Kênh truyền được mã hóa TLS + X25519/ChaCha20-Poly1305 và tự động xóa dữ liệu sau ${chat.retentionDays} ngày.", color = HgTextMuted, fontSize = 12.sp, lineHeight = 17.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
            }
        }
        if (showFullAvatarDialog) {
            Dialog(onDismissRequest = { showFullAvatarDialog = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.96f)).clickable { showFullAvatarDialog = false }, contentAlignment = Alignment.Center) {
                    val bmp = heroAvatarBmp
                    if (bmp != null) Image(bitmap = bmp.asImageBitmap(), contentDescription = chat.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().padding(20.dp))
                    else Box(modifier = Modifier.size(200.dp).clip(RoundedCornerShape(48.dp)).background(avatarColor.copy(alpha = 0.25f)).border(2.dp, avatarColor, RoundedCornerShape(48.dp)), contentAlignment = Alignment.Center) {
                        Text(initial, color = avatarColor, fontWeight = FontWeight.Bold, fontSize = 72.sp)
                    }
                    IconButton(onClick = { showFullAvatarDialog = false }, modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(16.dp).size(42.dp).clip(CircleShape).background(HgSurfaceElevated.copy(alpha = 0.85f))) {
                        Icon(Icons.Rounded.Close, contentDescription = "Đóng", tint = Color.White)
                    }
                }
            }
        }
    }"""

old_local_revoke = r"""                                    messages = messages.map {
                                        if (it.id == target.id) it.copy(msgType = "revoked", content = "Tin nhắn đã được thu hồi", mediaKey = "")
                                        else it
                                    }"""

new_local_revoke = r"""                                    messages = messages.map {
                                        if (it.id == target.id) it.copy(msgType = "revoked", content = "Tin nhắn đã được thu hồi", mediaKey = "", isPinned = 0)
                                        else it
                                    }"""

old_safety_fn = r"""private fun buildSafetyFingerprint(chatId: String, uid: String): String {
    return runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("HGCHAT_E2EE:$chatId:$uid".toByteArray(Charsets.UTF_8))
        val nums = (0 until 12).map { idx ->
            val v = ((digest[idx * 2].toInt() and 0xFF) shl 8) or (digest[idx * 2 + 1].toInt() and 0xFF)
            String.format(Locale.US, "%05d", v % 100000)
        }
        nums.chunked(4).joinToString("\n") { it.joinToString("  ") }
    }.getOrDefault("28491  73019  44820  91042\n55109  38274  60912  14830")
}"""

old_img_block = r"""        if (message.msgType == "image" && message.mediaKey.isNotBlank()) {"""
revoked_guard = r"""        if (message.msgType == "revoked") {
            Box(
                modifier = Modifier.widthIn(max = 280.dp).clip(bubbleShape)
                    .border(1.dp, HgBorderSubtle, bubbleShape)
                    .background(HgSurfaceDark.copy(alpha = 0.72f))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text("Tin nhắn đã được thu hồi", color = HgTextMuted, fontSize = 13.5.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
            }
            return@Column
        }

        if (message.msgType == "image" && message.mediaKey.isNotBlank()) {"""

contacts_new = r"""package com.darylgroups.hgchat.ui.contacts

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.darylgroups.hgchat.data.api.ContactsBundle
import com.darylgroups.hgchat.data.api.HgApiClient
import com.darylgroups.hgchat.data.model.ContactItem
import com.darylgroups.hgchat.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ContactsScreen(
    apiClient: HgApiClient,
    onOpenChatById: (String) -> Unit,
    onStartCallByChatId: (chatId: String, video: Boolean) -> Unit = { _, _ -> }
) {
    var bundle by remember { mutableStateOf(ContactsBundle(emptyList(), emptyList(), emptyList())) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var filterTab by remember { mutableIntStateOf(0) }
    var showScannerScreen by remember { mutableStateOf(false) }
    var bannerText by remember { mutableStateOf("") }
    var bannerIsError by remember { mutableStateOf(false) }
    var busyId by remember { mutableStateOf("") }
    var friendToRemove by remember { mutableStateOf<ContactItem?>(null) }
    var contextMenuFriend by remember { mutableStateOf<ContactItem?>(null) }
    var profilePreviewFriend by remember { mutableStateOf<ContactItem?>(null) }

    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    fun refreshContacts(isPull: Boolean = false) {
        scope.launch {
            if (isPull) refreshing = true
            bundle = apiClient.fetchContacts()
            loading = false
            refreshing = false
        }
    }

    LaunchedEffect(Unit) { refreshContacts(false) }
    LaunchedEffect(bannerText) { if (bannerText.isNotEmpty()) { delay(3200L); bannerText = "" } }

    if (showScannerScreen) {
        QrFriendScannerScreen(
            apiClient = apiClient,
            onBack = { showScannerScreen = false; refreshContacts(false) },
            onFriendRequestSent = { refreshContacts(false) }
        )
        return
    }

    val friends = bundle.friends
    val incomingReqs = bundle.incoming
    val outgoingReqs = bundle.outgoing
    val filteredFriends = remember(friends, searchQuery, filterTab) {
        val byOnline = if (filterTab == 1) friends.filter { it.online } else friends
        val q = searchQuery.trim()
        val byQ = if (q.isEmpty()) byOnline else byOnline.filter {
            it.displayName.contains(q, true) || it.username.contains(q, true)
        }
        byQ.sortedBy { it.displayName.lowercase() }
    }
    val groupedFriends = remember(filteredFriends) {
        filteredFriends.groupBy { item ->
            val c = item.displayName.trim().firstOrNull()?.uppercaseChar()
            if (c != null && c.isLetter()) c.toString() else "#"
        }
    }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refreshContacts(true) }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item(key = "hdr") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = HgPrimarySky, modifier = Modifier.size(19.dp)) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Rounded.Close, "Xóa", tint = HgTextMuted, modifier = Modifier.size(17.dp))
                                }
                            },
                            placeholder = { Text("Lọc bạn bè...", color = HgTextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            shape = CircleShape,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = HgSurfaceDark, unfocusedContainerColor = HgSurfaceDark,
                                focusedBorderColor = HgPrimarySky, unfocusedBorderColor = HgBorderSubtle,
                                focusedTextColor = HgTextPrimary, unfocusedTextColor = HgTextPrimary
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Surface(onClick = { showScannerScreen = true }, shape = CircleShape, color = HgPrimaryDeep, border = BorderStroke(1.dp, HgSkyBorderBrush), modifier = Modifier.height(50.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp)) {
                                Icon(Icons.Rounded.PersonAdd, "Thêm bạn", tint = Color.White, modifier = Modifier.size(19.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Thêm", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = filterTab == 0, onClick = { filterTab = 0 }, colors = FilterChipDefaults.filterChipColors(selectedContainerColor = HgPrimaryDeep, selectedLabelColor = Color.White), label = { Text("Tất cả (${friends.size})", fontSize = 12.sp) })
                        FilterChip(selected = filterTab == 1, onClick = { filterTab = 1 }, colors = FilterChipDefaults.filterChipColors(selectedContainerColor = HgPrimaryDeep, selectedLabelColor = Color.White), label = { Text("Trực tuyến (${friends.count { it.online }})", fontSize = 12.sp) })
                    }
                    if (bannerText.isNotEmpty()) {
                        Surface(color = if (bannerIsError) HgDangerRose.copy(alpha = 0.16f) else HgAccentEmerald.copy(alpha = 0.16f), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(bannerText, color = if (bannerIsError) HgDangerRose else HgAccentEmerald, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                        }
                    }
                }
            }
            if (incomingReqs.isNotEmpty()) {
                item(key = "in_hdr") { Text("Lời mời kết bạn (${incomingReqs.size})", color = HgPrimarySky, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                items(incomingReqs, key = { "in_${it.userId}" }) { req ->
                    val color = hgAvatarColor(req.displayName)
                    Surface(color = HgRowUnread, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, HgPrimarySky.copy(alpha = 0.32f)), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(46.dp).clip(CircleShape).background(color.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                                Text(req.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H", color = color, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(req.displayName, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                if (req.username.isNotBlank()) Text(if (req.username.startsWith("@")) req.username else "@${req.username}", color = HgTextMuted, fontSize = 12.sp)
                            }
                            IconButton(onClick = { busyId = req.userId; scope.launch { apiClient.respondFriendRequest(req.userId, "accept").onSuccess { bannerIsError = false; bannerText = it }; busyId = ""; refreshContacts(false) } }, enabled = busyId != req.userId, modifier = Modifier.size(38.dp).clip(CircleShape).background(HgAccentEmerald.copy(alpha = 0.2f))) {
                                Icon(Icons.Rounded.Check, "Chấp nhận", tint = HgAccentEmerald, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                            IconButton(onClick = { busyId = req.userId; scope.launch { apiClient.respondFriendRequest(req.userId, "decline"); busyId = ""; refreshContacts(false) } }, enabled = busyId != req.userId, modifier = Modifier.size(38.dp).clip(CircleShape).background(HgDangerRose.copy(alpha = 0.16f))) {
                                Icon(Icons.Rounded.Close, "Từ chối", tint = HgDangerRose, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            if (outgoingReqs.isNotEmpty()) {
                item(key = "out_hdr") { Text("ĐÃ GỬI LỜI MỜI (${outgoingReqs.size})", color = HgTextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                items(outgoingReqs, key = { "out_${it.userId}" }) { out ->
                    Surface(color = HgSurfaceDark, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, HgBorderSubtle), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(out.displayName, color = HgTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                if (out.username.isNotBlank()) Text(if (out.username.startsWith("@")) out.username else "@${out.username}", color = HgTextMuted, fontSize = 11.sp)
                            }
                            TextButton(onClick = { busyId = out.userId; scope.launch { apiClient.respondFriendRequest(out.userId, "decline"); busyId = ""; refreshContacts(false) } }, enabled = busyId != out.userId) {
                                Text("Thu hồi", color = HgTextMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            if (loading && friends.isEmpty()) {
                item(key = "load") { Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = HgPrimarySky, modifier = Modifier.size(28.dp)) } }
            } else if (filteredFriends.isEmpty()) {
                item(key = "empty") {
                    Surface(color = HgRowIdle, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.PersonAdd, null, tint = HgPrimarySky, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(if (friends.isEmpty()) "Danh bạ còn trống" else "Không tìm thấy bạn bè", color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.height(6.dp))
                            Text("Thêm bạn bằng mã QR hoặc tìm @username để bắt đầu trò chuyện.", color = HgTextMuted, fontSize = 13.sp)
                            if (friends.isEmpty()) {
                                Spacer(Modifier.height(14.dp))
                                Button(onClick = { showScannerScreen = true }, shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = HgPrimaryDeep), modifier = Modifier.fillMaxWidth()) {
                                    Text("Thêm bạn / Quét QR", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            } else {
                groupedFriends.forEach { (letter, groupItems) ->
                    item(key = "alpha_$letter") { Text(letter, color = HgPrimarySky, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp, top = 4.dp)) }
                    items(groupItems, key = { it.userId }) { friend ->
                        val avatarColor = remember(friend.displayName) { hgAvatarColor(friend.displayName) }
                        val initial = friend.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { value ->
                                when (value) {
                                    SwipeToDismissBoxValue.StartToEnd -> {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        scope.launch {
                                            val cid = friend.chatId.ifBlank { apiClient.openDirectChat(friend.userId) }
                                            if (cid.isNotBlank()) onStartCallByChatId(cid, false)
                                            else { bannerIsError = true; bannerText = "Không thể kết nối cuộc gọi" }
                                        }
                                        false
                                    }
                                    SwipeToDismissBoxValue.EndToStart -> {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        friendToRemove = friend
                                        false
                                    }
                                    else -> false
                                }
                            }
                        )
                        SwipeToDismissBox(
                            state = dismissState,
                            backgroundContent = {
                                val dir = dismissState.dismissDirection
                                val bg = when (dir) {
                                    SwipeToDismissBoxValue.StartToEnd -> HgAccentEmerald.copy(alpha = 0.25f)
                                    SwipeToDismissBoxValue.EndToStart -> HgDangerRose.copy(alpha = 0.25f)
                                    else -> Color.Transparent
                                }
                                Box(
                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)).background(bg).padding(horizontal = 20.dp),
                                    contentAlignment = if (dir == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd
                                ) {
                                    if (dir == SwipeToDismissBoxValue.StartToEnd) Text("Gọi nhanh", color = HgAccentEmerald, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    else if (dir == SwipeToDismissBoxValue.EndToStart) Text("Xóa bạn", color = HgDangerRose, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                            }
                        ) {
                            Surface(
                                color = HgSurfaceDark, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, HgBorderSubtle),
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).combinedClickable(
                                    onClick = { scope.launch { val cid = friend.chatId.ifBlank { apiClient.openDirectChat(friend.userId) }; if (cid.isNotBlank()) onOpenChatById(cid) } },
                                    onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); contextMenuFriend = friend }
                                )
                            ) {
                                Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(modifier = Modifier.size(48.dp)) {
                                        Box(modifier = Modifier.fillMaxSize().clip(CircleShape).background(avatarColor.copy(alpha = 0.24f)).border(1.dp, avatarColor.copy(alpha = 0.4f), CircleShape), contentAlignment = Alignment.Center) {
                                            Text(initial, color = avatarColor, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                        }
                                        if (friend.online) {
                                            Box(modifier = Modifier.size(13.dp).align(Alignment.BottomEnd).clip(CircleShape).background(HgSurfaceDark).padding(1.5.dp).clip(CircleShape).background(HgAccentEmerald))
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(friend.displayName, color = HgTextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val sub = when {
                                            friend.online && friend.username.isNotBlank() -> "Đang hoạt động • ${if (friend.username.startsWith("@")) friend.username else "@${friend.username}"}"
                                            friend.online -> "Đang hoạt động"
                                            friend.username.isNotBlank() -> if (friend.username.startsWith("@")) friend.username else "@${friend.username}"
                                            else -> "Nhấn mở chat • Giữ tùy chọn"
                                        }
                                        Text(sub, color = if (friend.online) HgAccentEmerald else HgTextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = HgTextMuted.copy(alpha = 0.65f), modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
            }
            item(key = "bot_space") { Spacer(Modifier.height(16.dp)) }
        }
    }

    val menuFriend = contextMenuFriend
    if (menuFriend != null) {
        ModalBottomSheet(onDismissRequest = { contextMenuFriend = null }, containerColor = HgSurfaceDark) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(menuFriend.displayName, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                HorizontalDivider(color = HgBorderSubtle)
                TextButton(onClick = { contextMenuFriend = null; scope.launch { val cid = menuFriend.chatId.ifBlank { apiClient.openDirectChat(menuFriend.userId) }; if (cid.isNotBlank()) onOpenChatById(cid) } }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.AutoMirrored.Rounded.Chat, null, tint = HgPrimarySky); Spacer(Modifier.width(12.dp)); Text("Nhắn tin riêng", color = HgTextPrimary, fontSize = 15.sp) }
                }
                TextButton(onClick = { contextMenuFriend = null; scope.launch { val cid = menuFriend.chatId.ifBlank { apiClient.openDirectChat(menuFriend.userId) }; if (cid.isNotBlank()) onStartCallByChatId(cid, false) } }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Call, null, tint = HgAccentEmerald); Spacer(Modifier.width(12.dp)); Text("Gọi thoại", color = HgTextPrimary, fontSize = 15.sp) }
                }
                TextButton(onClick = { contextMenuFriend = null; scope.launch { val cid = menuFriend.chatId.ifBlank { apiClient.openDirectChat(menuFriend.userId) }; if (cid.isNotBlank()) onStartCallByChatId(cid, true) } }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Videocam, null, tint = HgPrimarySky); Spacer(Modifier.width(12.dp)); Text("Gọi Video", color = HgTextPrimary, fontSize = 15.sp) }
                }
                TextButton(onClick = { contextMenuFriend = null; profilePreviewFriend = menuFriend }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Person, null, tint = HgGoldAccent); Spacer(Modifier.width(12.dp)); Text("Xem thông tin cá nhân", color = HgTextPrimary, fontSize = 15.sp) }
                }
                HorizontalDivider(color = HgBorderSubtle)
                TextButton(onClick = { contextMenuFriend = null; friendToRemove = menuFriend }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.DeleteOutline, null, tint = HgDangerRose); Spacer(Modifier.width(12.dp)); Text("Xóa bạn bè", color = HgDangerRose, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    val infoFriend = profilePreviewFriend
    if (infoFriend != null) {
        var peerDetail by remember(infoFriend.userId) { mutableStateOf<HgApiClient.PeerProfileInfo?>(null) }
        var avatarBmp by remember(infoFriend.userId) { mutableStateOf<Bitmap?>(null) }
        var showFullAvatar by remember(infoFriend.userId) { mutableStateOf(false) }
        val heroColor = remember(infoFriend.displayName) { hgAvatarColor(infoFriend.displayName) }
        val heroInit = infoFriend.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
        val verifiedFp = remember(peerDetail?.publicKey) {
            val pk = peerDetail?.publicKey?.trim().orEmpty()
            if (pk.isBlank()) null
            else runCatching {
                val digest = MessageDigest.getInstance("SHA-256").digest(pk.toByteArray(Charsets.UTF_8))
                (0 until 12).map { i -> String.format(Locale.US, "%05d", (((digest[i * 2].toInt() and 0xFF) shl 8) or (digest[i * 2 + 1].toInt() and 0xFF)) % 100000) }
                    .chunked(4).joinToString("\n") { it.joinToString("  ") }
            }.getOrNull()
        }

        LaunchedEffect(infoFriend.userId) {
            val cid = infoFriend.chatId.ifBlank { apiClient.openDirectChat(infoFriend.userId) }
            val loaded = apiClient.fetchChatProfileInfo(cid, "", false, infoFriend.displayName, infoFriend.userId, infoFriend.username, infoFriend.online)
            peerDetail = loaded
            if (loaded.avatarUrl.isNotBlank()) avatarBmp = apiClient.loadAvatarBitmap(loaded.avatarUrl)
        }

        ModalBottomSheet(onDismissRequest = { profilePreviewFriend = null }, containerColor = HgSurfaceDark) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.fillMaxWidth().height(190.dp).background(Brush.verticalGradient(listOf(heroColor.copy(alpha = 0.32f), HgSurfaceDark))), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(modifier = Modifier.size(98.dp).clip(RoundedCornerShape(28.dp)).background(heroColor.copy(alpha = 0.25f)).border(2.dp, heroColor.copy(alpha = 0.65f), RoundedCornerShape(28.dp)).clickable { showFullAvatar = true }, contentAlignment = Alignment.Center) {
                            val bmp = avatarBmp
                            if (bmp != null) Image(bitmap = bmp.asImageBitmap(), contentDescription = infoFriend.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            else Text(heroInit, color = heroColor, fontWeight = FontWeight.Bold, fontSize = 36.sp)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(if (infoFriend.online) "● Đang hoạt động" else "Ngoại tuyến • Bấm ảnh để phóng to", color = if (infoFriend.online) HgAccentEmerald else HgTextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Text(infoFriend.displayName, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        val uname = peerDetail?.username?.ifBlank { infoFriend.username } ?: infoFriend.username
                        if (uname.isNotBlank()) Text(if (uname.startsWith("@")) uname else "@$uname", color = HgPrimarySky, fontSize = 13.sp)
                    }
                    val bioText = peerDetail?.bio.orEmpty()
                    if (bioText.isNotBlank()) {
                        Surface(color = HgBgDark, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, HgBorderSubtle), modifier = Modifier.fillMaxWidth()) {
                            Text(bioText, color = HgTextPrimary, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                        }
                    }
                    Surface(color = HgBgDark, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, HgCardBorderBrush), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.VerifiedUser, null, tint = HgAccentEmerald, modifier = Modifier.size(15.dp))
                                Text(if (verifiedFp != null) "Safety Fingerprint (X25519)" else "Bảo mật truyền tải", color = HgPrimarySky, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            if (verifiedFp != null) Text(verifiedFp, color = HgTextPrimary, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp)
                            else Text("Kết nối được bảo vệ bằng mã hóa đường truyền TLS + X25519/ChaCha20-Poly1305.", color = HgTextMuted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
            }
        }
        if (showFullAvatar) {
            Dialog(onDismissRequest = { showFullAvatar = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.96f)).clickable { showFullAvatar = false }, contentAlignment = Alignment.Center) {
                    val bmp = avatarBmp
                    if (bmp != null) Image(bitmap = bmp.asImageBitmap(), contentDescription = infoFriend.displayName, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().padding(20.dp))
                    else Text(heroInit, color = heroColor, fontWeight = FontWeight.Bold, fontSize = 72.sp)
                }
            }
        }
    }

    val targetFriend = friendToRemove
    if (targetFriend != null) {
        AlertDialog(
            onDismissRequest = { friendToRemove = null },
            containerColor = HgSurfaceDark,
            title = { Text("Xóa bạn bè?", color = HgTextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("Xóa ${targetFriend.displayName} khỏi danh sách bạn bè? Lịch sử trò chuyện vẫn được giữ nguyên.", color = HgTextMuted, fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = {
                    friendToRemove = null
                    busyId = targetFriend.userId
                    scope.launch {
                        val res = apiClient.removeContact(targetFriend.userId)
                        busyId = ""
                        res.onSuccess { bannerIsError = false; bannerText = "Đã xóa ${targetFriend.displayName}"; refreshContacts(false) }
                            .onFailure { bannerIsError = true; bannerText = it.message ?: "Không thể xóa bạn bè" }
                    }
                }) { Text("Xóa bạn", color = HgDangerRose, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { friendToRemove = null }) { Text("Hủy", color = HgTextMuted) } }
        )
    }
}
"""
