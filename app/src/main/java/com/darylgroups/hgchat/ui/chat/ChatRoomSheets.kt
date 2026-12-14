package com.darylgroups.hgchat.ui.chat
import com.darylgroups.hgchat.crypto.HgZeroKnowledgeE2ee

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.location.LocationManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Forward
import androidx.compose.material.icons.automirrored.rounded.PhoneCallback
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.darylgroups.hgchat.data.api.HgApiClient
import com.darylgroups.hgchat.data.api.*
import com.darylgroups.hgchat.data.crypto.HgCryptoEngine
import com.darylgroups.hgchat.data.model.ChatMessage
import com.darylgroups.hgchat.data.model.ChatSummary
import com.darylgroups.hgchat.data.ws.HgProtoSocket
import com.darylgroups.hgchat.data.ws.HgRealtimeBus
import com.darylgroups.hgchat.media.MediaUploadWorker
import com.darylgroups.hgchat.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatAttachMenuSheet(
    onDismiss: () -> Unit,
    onPickCamera: () -> Unit,
    onPickMedia: () -> Unit,
    onPickFile: () -> Unit,
    onShareGps: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = HgSurfaceDark
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Đính kèm & Tiện ích", color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            FilledTonalButton(
                onClick = onPickCamera,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = HgGoldAccent)
                Spacer(Modifier.width(8.dp))
                Text("Chụp ảnh trực tiếp từ Camera")
            }
            FilledTonalButton(
                onClick = onPickMedia,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Image, contentDescription = null, tint = HgPrimarySky)
                Spacer(Modifier.width(8.dp))
                Text("Chọn ảnh hoặc video (tối đa 500MB)")
            }
            FilledTonalButton(
                onClick = onPickFile,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.AttachFile, contentDescription = null, tint = HgAccentEmerald)
                Spacer(Modifier.width(8.dp))
                Text("Gửi tệp tài liệu (PDF, ZIP, Office...)")
            }
            FilledTonalButton(
                onClick = onShareGps,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = Color(0xFFF59E0B))
                Spacer(Modifier.width(8.dp))
                Text("Chia sẻ tọa độ vị trí GPS hiện tại")
            }
            Spacer(Modifier.height(14.dp))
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = HgSurfaceDark
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(225.dp),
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
                            .alpha(0.38f)
                            .graphicsLayer { scaleX = 1.15f; scaleY = 1.15f }
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(
                                    avatarColor.copy(alpha = if (bgBmp != null) 0.25f else 0.36f),
                                    HgSurfaceDark.copy(alpha = 0.72f),
                                    HgSurfaceDark
                                )
                            )
                        )
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(116.dp)
                            .clip(RoundedCornerShape(32.dp))
                            .background(avatarColor.copy(alpha = 0.25f))
                            .border(2.5.dp, avatarColor.copy(alpha = 0.65f), RoundedCornerShape(32.dp))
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
                            Text(initial, color = avatarColor, fontWeight = FontWeight.Bold, fontSize = 42.sp)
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
                        color = if (effectiveOnline) HgAccentEmerald.copy(alpha = 0.18f) else HgSurfaceElevated,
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
                    .padding(horizontal = 22.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(chat.title, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    if (effectiveUsername.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (effectiveUsername.startsWith("@")) effectiveUsername else "@$effectiveUsername",
                            color = HgPrimarySky,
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
                    Surface(
                        color = HgBgDark,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, HgBorderSubtle),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text("Trạng thái", color = HgTextMuted, fontSize = 10.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (effectiveOnline) "Trực tuyến" else "Ngoại tuyến",
                                color = if (effectiveOnline) HgAccentEmerald else HgTextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                    }
                    Surface(
                        color = HgBgDark,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, HgBorderSubtle),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text("Tự hủy tin nhắn", color = HgTextMuted, fontSize = 10.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (currentRetentionDays == 1) "24 giờ" else "$currentRetentionDays ngày",
                                color = HgPrimarySky,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                Surface(
                    color = HgBgDark,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, HgBorderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Đổi thời gian tự hủy phòng này", color = HgTextMuted, fontSize = 11.sp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(1 to "24 giờ", 7 to "7 ngày", 29 to "29 ngày").forEach { (days, label) ->
                                FilterChip(
                                    selected = currentRetentionDays == days,
                                    enabled = !updatingRetention,
                                    onClick = {
                                        if (days == currentRetentionDays) return@FilterChip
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
                                    label = { Text(label, fontSize = 11.5.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = HgPrimaryDeep,
                                        selectedLabelColor = Color.White
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                Surface(
                    color = HgBgDark,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, HgCardBorderBrush),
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
                                Text("Mã xác minh E2EE (Safety Number)", color = HgPrimarySky, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(safetyCode))
                                    onStatusMessage(true, "Đã sao chép mã xác minh phiên")
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(24.dp)
                            ) {
                                Text("Sao chép", color = HgPrimarySky, fontSize = 11.sp)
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
            containerColor = HgSurfaceDark,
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
                    color = HgPrimarySky,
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
                            .background(HgSurfaceElevated.copy(alpha = 0.85f))
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = "Lưu ảnh", tint = HgPrimarySky)
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(HgSurfaceElevated.copy(alpha = 0.85f))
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
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = HgSurfaceDark
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                listOf("👍", "❤️", "😂", "😮", "😢").forEach { emo ->
                    TextButton(onClick = { onReact(emo) }) {
                        Text(emo, fontSize = 24.sp)
                    }
                }
            }

            HorizontalDivider(color = HgBorderSubtle)

            TextButton(onClick = onReply, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null, tint = HgPrimarySky)
                    Spacer(Modifier.width(12.dp))
                    Text("Trả lời tin nhắn", color = HgTextPrimary, fontSize = 15.sp)
                }
            }

            if (target.content.isNotBlank()) {
                TextButton(onClick = onForward, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Rounded.Forward, contentDescription = null, tint = HgAccentEmerald)
                        Spacer(Modifier.width(12.dp))
                        Text("Chuyển tiếp tin nhắn", color = HgTextPrimary, fontSize = 15.sp)
                    }
                }
            }

            if (target.senderId == currentUserId && target.msgType == "text") {
                TextButton(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, tint = HgPrimarySky)
                        Spacer(Modifier.width(12.dp))
                        Text("Chỉnh sửa tin nhắn", color = HgTextPrimary, fontSize = 15.sp)
                    }
                }
            }

            TextButton(onClick = onTogglePin, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PushPin, contentDescription = null, tint = HgGoldAccent)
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
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = HgSurfaceDark
    ) {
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
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(forwardChats, key = { it.id }) { targetChat ->
                        val cColor = hgAvatarColor(targetChat.title)
                        val cInit = targetChat.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
                        Surface(
                            onClick = { onSelectChat(targetChat) },
                            color = HgBgDark,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(cColor.copy(alpha = 0.24f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(cInit, color = cColor, fontWeight = FontWeight.Bold)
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
