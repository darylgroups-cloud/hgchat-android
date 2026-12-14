package com.darylgroups.hgchat.ui.chat

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Forward
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.darylgroups.hgchat.data.api.*
import com.darylgroups.hgchat.data.api.HgApiClient
import com.darylgroups.hgchat.data.model.ChatMessage
import com.darylgroups.hgchat.data.model.ChatSummary
import com.darylgroups.hgchat.ui.components.HgFrostedGlassSurface
import com.darylgroups.hgchat.ui.components.HgSegmentedControl
import com.darylgroups.hgchat.ui.components.HgTitaniumModalSheet
import com.darylgroups.hgchat.ui.theme.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatAttachMenuSheet(
    onDismiss: () -> Unit,
    onPickCamera: () -> Unit,
    onPickMedia: () -> Unit,
    onPickFile: () -> Unit,
    onShareGps: () -> Unit
) {
    HgTitaniumModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Đính kèm & Tiện ích", color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            AttachFrostedRow(
                icon = Icons.Rounded.CameraAlt,
                title = "Chụp ảnh trực tiếp từ Camera",
                onClick = onPickCamera
            )
            AttachFrostedRow(
                icon = Icons.Rounded.Image,
                title = "Chọn ảnh hoặc video (tối đa 500MB)",
                onClick = onPickMedia
            )
            AttachFrostedRow(
                icon = Icons.Rounded.AttachFile,
                title = "Gửi tệp tài liệu (PDF, ZIP, Office...)",
                onClick = onPickFile
            )
            AttachFrostedRow(
                icon = Icons.Rounded.LocationOn,
                title = "Chia sẻ tọa độ vị trí GPS hiện tại",
                onClick = onShareGps
            )
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun AttachFrostedRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit
) {
    HgFrostedGlassSurface(
        cornerRadius = 16.dp,
        fillColor = Color(0x20FFFFFF),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = HgPearl, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(title, color = HgTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatSecurityInfoSheet(
    chat: ChatSummary,
    currentUserId: String,
    apiClient: HgApiClient,
    avatarColor: Color,
    initial: String,
    peerProfile: HgApiClient.PeerProfileInfo?,
    currentRetentionDays: Int,
    e2eeKeyChanged: Boolean,
    onDismiss: () -> Unit,
    onPreviewAvatar: (String) -> Unit,
    onRetentionUpdated: (Int) -> Unit,
    onTrustChangedKeys: () -> Unit,
    onStatusMessage: (Boolean, String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var updatingRetention by remember(chat.id) { mutableStateOf(false) }
    var showBlockConfirm by remember(chat.id) { mutableStateOf(false) }
    var blockingPeer by remember(chat.id) { mutableStateOf(false) }
    val targetPeerId = (peerProfile?.userId?.ifBlank { chat.peerId } ?: chat.peerId).trim()
    var safetyCode by remember(chat.id, currentUserId) {
        mutableStateOf("Đang tính mã xác minh khóa...")
    }
    LaunchedEffect(chat.id, currentUserId) {
        safetyCode = apiClient.fetchChatSafetyFingerprint(chat.id, currentUserId)
    }

    val effectiveOnline = peerProfile?.online ?: chat.peerOnline
    val effectiveAvatar = peerProfile?.avatarUrl.orEmpty()
    val effectiveUsername = peerProfile?.username.orEmpty()
    val effectiveBio = peerProfile?.bio.orEmpty()
    var heroAvatarBmp by remember(effectiveAvatar) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(effectiveAvatar) {
        if (effectiveAvatar.isNotBlank()) {
            heroAvatarBmp = apiClient.loadMediaBitmap(effectiveAvatar)
        }
    }

    HgTitaniumModalSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(215.dp),
                contentAlignment = Alignment.Center
            ) {
                val bgBmp = heroAvatarBmp
                if (bgBmp != null) {
                    Image(
                        bitmap = bgBmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(0.32f)
                            .graphicsLayer { scaleX = 1.15f; scaleY = 1.15f }
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.08f),
                                    Color(0x99121419),
                                    Color(0xF0121419)
                                )
                            )
                        )
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(112.dp)
                            .clip(RoundedCornerShape(32.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(1.8.dp, avatarColor.copy(alpha = 0.65f), RoundedCornerShape(32.dp))
                            .clickable(enabled = effectiveAvatar.isNotBlank()) {
                                onDismiss()
                                onPreviewAvatar(effectiveAvatar)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (bgBmp != null) {
                            Image(
                                bitmap = bgBmp.asImageBitmap(),
                                contentDescription = "Ảnh đại diện ${chat.title}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text(initial, color = HgPearl, fontWeight = FontWeight.Bold, fontSize = 40.sp)
                        }
                    }
                    if (effectiveAvatar.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Chạm vào ảnh để phóng to",
                            color = HgTextMuted,
                            fontSize = 10.sp
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = CircleShape,
                        color = if (effectiveOnline) HgAccentEmerald.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, if (effectiveOnline) HgAccentEmerald.copy(alpha = 0.45f) else HgBorderSubtle)
                    ) {
                        Text(
                            text = if (effectiveOnline) "● Đang hoạt động" else "Ngoại tuyến",
                            color = if (effectiveOnline) HgAccentEmerald else HgTextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(chat.title, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    if (effectiveUsername.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (effectiveUsername.startsWith("@")) effectiveUsername else "@$effectiveUsername",
                            color = HgPlatinum,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (effectiveBio.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = effectiveBio,
                            color = HgTextMuted,
                            fontSize = 13.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HgFrostedGlassSurface(
                        cornerRadius = 14.dp,
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(11.dp)) {
                            Text("Trạng thái", color = HgTextMuted, fontSize = 10.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (effectiveOnline) "Trực tuyến" else "Ngoại tuyến",
                                color = if (effectiveOnline) HgAccentEmerald else HgTextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                    HgFrostedGlassSurface(
                        cornerRadius = 14.dp,
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(11.dp)) {
                            Text("Tự hủy tin nhắn", color = HgTextMuted, fontSize = 10.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (currentRetentionDays == 1) "24 giờ" else "$currentRetentionDays ngày",
                                color = HgPearl,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                }

                HgFrostedGlassSurface(
                    cornerRadius = 16.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Đổi thời gian tự hủy phòng này", color = HgTextMuted, fontSize = 11.sp)
                        val retentionOptions = listOf(1 to "24 giờ", 7 to "7 ngày", 29 to "29 ngày")
                        val currentIdx = retentionOptions.indexOfFirst { it.first == currentRetentionDays }.coerceAtLeast(0)
                        HgSegmentedControl(
                            options = retentionOptions.map { it.second },
                            selectedIndex = currentIdx,
                            onSelect = { idx ->
                                if (updatingRetention) return@HgSegmentedControl
                                val (days, label) = retentionOptions[idx]
                                if (days == currentRetentionDays) return@HgSegmentedControl
                                updatingRetention = true
                                scope.launch {
                                    val ok = apiClient.updateChatRetention(chat.id, days)
                                    updatingRetention = false
                                    if (ok) {
                                        onRetentionUpdated(days)
                                        onStatusMessage(true, "Đã đặt tự hủy sau $label")
                                    } else {
                                        onStatusMessage(false, "Không thể cập nhật thời gian tự hủy")
                                    }
                                }
                            },
                            cornerRadius = 13.dp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                HgFrostedGlassSurface(
                    cornerRadius = 16.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = HgAccentEmerald, modifier = Modifier.size(15.dp))
                                Text("Mã xác minh E2EE (Safety Number)", color = HgPearl, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(safetyCode))
                                    onStatusMessage(true, "Đã sao chép mã xác minh phiên")
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(24.dp)
                            ) {
                                Text("Sao chép", color = HgPlatinum, fontSize = 11.sp)
                            }
                        }
                        Text(
                            text = safetyCode,
                            color = HgTextPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 20.sp
                        )
                        if (e2eeKeyChanged) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "⚠️ Cảnh báo: Khóa công khai của một thiết bị trong phòng vừa thay đổi. Đã chặn gửi khóa mới cho thiết bị đó.",
                                color = HgDangerRose,
                                fontSize = 11.sp
                            )
                            TextButton(
                                onClick = {
                                    onTrustChangedKeys()
                                    scope.launch {
                                        safetyCode = apiClient.fetchChatSafetyFingerprint(chat.id, currentUserId)
                                    }
                                }
                            ) {
                                Text("Xác minh & Tin cậy khóa mới", color = HgAccentEmerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                if (!chat.isGroup && targetPeerId.isNotEmpty() && targetPeerId != currentUserId) {
                    OutlinedButton(
                        onClick = { showBlockConfirm = true },
                        enabled = !blockingPeer,
                        border = BorderStroke(1.dp, HgDangerRose.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Block, contentDescription = null, tint = HgDangerRose, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (blockingPeer) "Đang chặn người dùng..." else "Chặn người dùng này",
                            color = HgDangerRose,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    if (showBlockConfirm && !chat.isGroup && targetPeerId.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { if (!blockingPeer) showBlockConfirm = false },
            containerColor = HgSurfaceSolid,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Chặn ${chat.title}?", color = HgTextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Hai bên sẽ không thể nhắn tin hoặc gọi nhau cho đến khi bạn bỏ chặn trong Cài đặt → Bảo mật.",
                    color = HgTextMuted,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !blockingPeer,
                    onClick = {
                        blockingPeer = true
                        scope.launch {
                            val res = apiClient.blockUser(targetPeerId)
                            blockingPeer = false
                            showBlockConfirm = false
                            res.onSuccess {
                                onStatusMessage(true, "Đã chặn ${chat.title} (có thể bỏ chặn trong Cài đặt)")
                                onDismiss()
                            }.onFailure { err ->
                                onStatusMessage(false, err.message ?: "Không thể chặn người dùng này")
                            }
                        }
                    }
                ) {
                    Text("Chặn", color = HgDangerRose, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBlockConfirm = false }) {
                    Text("Hủy", color = HgTextPrimary)
                }
            }
        )
    }
}

@Composable
internal fun ChatImagePreviewDialog(
    mediaKey: String,
    chatId: String,
    encryptedMeta: String,
    apiClient: HgApiClient,
    onDismiss: () -> Unit,
    onSaveResult: (Boolean) -> Unit
) {
    val context = LocalContext.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        var fullBmp by remember(mediaKey) { mutableStateOf<Bitmap?>(null) }
        var scale by remember(mediaKey) { mutableFloatStateOf(1f) }
        var offset by remember(mediaKey) { mutableStateOf(Offset.Zero) }

        LaunchedEffect(mediaKey, encryptedMeta) {
            fullBmp = apiClient.loadMediaBitmap(mediaKey, chatId, encryptedMeta)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
        ) {
            val bmp = fullBmp
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Xem ảnh",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 4f)
                                scale = nextScale
                                offset = if (nextScale > 1f) {
                                    Offset(offset.x + pan.x, offset.y + pan.y)
                                } else {
                                    Offset.Zero
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.1f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.4f
                                    }
                                }
                            )
                        }
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y
                        )
                )
            } else {
                CircularProgressIndicator(
                    color = HgPearl,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (bmp != null) {
                    IconButton(
                        onClick = { onSaveResult(savePreviewBitmapToGallery(context, bmp)) },
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(Color(0x33FFFFFF))
                            .border(1.dp, Color(0x45FFFFFF), CircleShape)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = "Lưu ảnh", tint = HgPearl)
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(Color(0x33FFFFFF))
                        .border(1.dp, Color(0x45FFFFFF), CircleShape)
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Đóng", tint = Color.White)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatMessageActionSheet(
    target: ChatMessage,
    currentUserId: String,
    onDismiss: () -> Unit,
    onReact: (String) -> Unit,
    onReply: () -> Unit,
    onForward: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit
) {
    HgTitaniumModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            HgFrostedGlassSurface(
                cornerRadius = 999.dp,
                fillColor = Color(0x1EFFFFFF),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    listOf("👍", "❤️", "😂", "😮", "😢").forEach { emo ->
                        TextButton(onClick = { onReact(emo) }) {
                            Text(emo, fontSize = 24.sp)
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            TextButton(onClick = onReply, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null, tint = HgPearl)
                    Spacer(Modifier.width(12.dp))
                    Text("Trả lời tin nhắn", color = HgTextPrimary, fontSize = 15.sp)
                }
            }

            if (target.content.isNotBlank()) {
                TextButton(onClick = onForward, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Rounded.Forward, contentDescription = null, tint = HgPlatinum)
                        Spacer(Modifier.width(12.dp))
                        Text("Chuyển tiếp tin nhắn", color = HgTextPrimary, fontSize = 15.sp)
                    }
                }
            }

            if (target.senderId == currentUserId && target.msgType == "text") {
                TextButton(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, tint = HgPearl)
                        Spacer(Modifier.width(12.dp))
                        Text("Chỉnh sửa tin nhắn", color = HgTextPrimary, fontSize = 15.sp)
                    }
                }
            }

            TextButton(onClick = onTogglePin, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PushPin, contentDescription = null, tint = HgPlatinum)
                    Spacer(Modifier.width(12.dp))
                    Text(if (target.isPinned == 1) "Bỏ ghim tin nhắn" else "Ghim tin nhắn", color = HgTextPrimary, fontSize = 15.sp)
                }
            }

            TextButton(onClick = onCopy, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = HgTextMuted)
                    Spacer(Modifier.width(12.dp))
                    Text("Sao chép nội dung", color = HgTextPrimary, fontSize = 15.sp)
                }
            }

            if (target.senderId == currentUserId && target.msgType != "revoked") {
                TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = HgDangerRose)
                        Spacer(Modifier.width(12.dp))
                        Text("Thu hồi tin nhắn", color = HgDangerRose, fontSize = 15.sp)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatForwardMessageSheet(
    forwardChats: List<ChatSummary>,
    onDismiss: () -> Unit,
    onSelectChat: (ChatSummary) -> Unit
) {
    HgTitaniumModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Chuyển tiếp tới...", color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            if (forwardChats.isEmpty()) {
                Text("Không có cuộc trò chuyện khác để chuyển tiếp", color = HgTextMuted, fontSize = 13.sp)
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    items(forwardChats, key = { it.id }) { targetChat ->
                        val cColor = hgAvatarColor(targetChat.title)
                        val cInit = targetChat.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
                        HgFrostedGlassSurface(
                            cornerRadius = 16.dp,
                            onClick = { onSelectChat(targetChat) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.10f))
                                        .border(1.dp, cColor.copy(alpha = 0.45f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(cInit, color = HgPearl, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(12.dp))
                                Text(targetChat.title, color = HgTextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}
