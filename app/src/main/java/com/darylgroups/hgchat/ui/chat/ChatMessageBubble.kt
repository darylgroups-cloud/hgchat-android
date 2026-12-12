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

internal fun savePreviewBitmapToGallery(context: Context, bitmap: Bitmap): Boolean {
    return runCatching {
        val filename = "HGCHAT_IMG_${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/HG CHAT")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        context.contentResolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
        } ?: return false
        true
    }.getOrDefault(false)
}

internal fun parseCallMessage(raw: String): Triple<String, String, Boolean> {
    return runCatching {
        val obj = JSONObject(raw)
        val isVideo = obj.optBoolean("video", false)
        val status = obj.optString("status", "ended")
        val sec = obj.optInt("duration_sec", 0)
        val title = if (isVideo) "Cuộc gọi video" else "Cuộc gọi thoại"
        val subtitle = when (status) {
            "missed" -> "Cuộc gọi nhỡ"
            "declined" -> "Đã từ chối"
            "busy" -> "Người nhận đang bận"
            else -> when {
                sec >= 60 -> "Thời lượng ${sec / 60}p ${sec % 60}s"
                sec > 0 -> "Thời lượng ${sec}s"
                else -> "Đã kết thúc"
            }
        }
        Triple(title, subtitle, isVideo)
    }.getOrElse {
        val isVideo = raw.contains("video", ignoreCase = true)
        Triple(if (isVideo) "Cuộc gọi video" else "Cuộc gọi thoại", "", isVideo)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MessageBubbleItem(
    message: ChatMessage,
    repliedMessage: ChatMessage?,
    isMine: Boolean,
    isSeen: Boolean,
    showSenderName: Boolean,
    isAudioPlaying: Boolean,
    audioProgress: Float,
    audioElapsedSec: Int,
    apiClient: HgApiClient,
    onToggleAudio: () -> Unit,
    onLongPress: () -> Unit,
    onOpenMedia: (mediaKey: String, msgType: String) -> Unit,
    onOpenLocation: (coords: String) -> Unit,
    onCallbackClick: (video: Boolean) -> Unit
) {
    val timeText = remember(message.createdAt) {
        if (message.createdAt <= 0L) "" else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.createdAt))
    }

    val reactionsList = remember(message.reactionsJson) {
        runCatching {
            val obj = JSONObject(message.reactionsJson.ifBlank { "{}" })
            val out = mutableListOf<Pair<String, Int>>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optInt(k, 0)
                if (v > 0) out.add(k to v)
            }
            out
        }.getOrDefault(emptyList())
    }

    val bubbleShape = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 22.dp,
        bottomStart = if (isMine) 22.dp else 6.dp,
        bottomEnd = if (isMine) 6.dp else 22.dp
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start
    ) {
        if (showSenderName && message.senderName.isNotBlank()) {
            Text(
                text = message.senderName,
                color = HgPrimarySky,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 6.dp, bottom = 3.dp)
            )
        }

        val isCallPayload = message.msgType == "call" ||
            (message.content.trim().startsWith("{") && message.content.contains("duration_sec"))

        if (isCallPayload) {
            val (callTitle, callSub, isVideoCall) = remember(message.content) { parseCallMessage(message.content) }
            val metaLine = listOf(callSub, timeText).filter { it.isNotBlank() }.joinToString(" • ")
            Surface(
                color = HgSurfaceElevated,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, HgPrimarySky.copy(alpha = 0.22f)),
                modifier = Modifier
                    .widthIn(min = 240.dp, max = 312.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .combinedClickable(
                        onClick = { onCallbackClick(isVideoCall) },
                        onLongClick = onLongPress
                    )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(HgPrimarySky.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isVideoCall) Icons.Rounded.Videocam else Icons.AutoMirrored.Rounded.PhoneCallback,
                            contentDescription = null,
                            tint = HgPrimarySky,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = callTitle,
                            color = HgTextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                        if (metaLine.isNotEmpty()) {
                            Text(
                                text = metaLine,
                                color = HgTextMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Surface(
                        onClick = { onCallbackClick(isVideoCall) },
                        shape = CircleShape,
                        color = HgPrimarySky.copy(alpha = 0.18f)
                    ) {
                        Text(
                            text = "Gọi lại",
                            color = HgPrimarySky,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            return@Column
        }

        if (message.msgType == "revoked") {
            Box(
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .clip(bubbleShape)
                    .border(1.dp, HgBorderSubtle, bubbleShape)
                    .background(HgSurfaceDark.copy(alpha = 0.72f))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "Tin nhắn đã được thu hồi",
                    color = HgTextMuted,
                    fontSize = 13.5.sp,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                )
            }
            return@Column
        }

        val isImagePayload = message.mediaKey.isNotBlank() && (
            message.msgType.equals("image", ignoreCase = true) ||
                (message.msgType.equals("file", ignoreCase = true) &&
                    Regex("\\.(jpg|jpeg|png|webp|gif|bmp|heic)$", RegexOption.IGNORE_CASE)
                        .containsMatchIn(message.content.trim()))
        )

        if (isImagePayload) {
            var thumbBmp by remember(message.mediaKey) { mutableStateOf<Bitmap?>(null) }
            var loadFailed by remember(message.mediaKey) { mutableStateOf(false) }
            var reloadNonce by remember(message.mediaKey) { mutableIntStateOf(0) }

            LaunchedEffect(message.mediaKey, message.encryptedMeta, reloadNonce) {
                loadFailed = false
                var loaded = apiClient.loadMediaBitmap(message.mediaKey, message.chatId, message.encryptedMeta)
                if (loaded == null) {
                    delay(600L)
                    loaded = apiClient.loadMediaBitmap(message.mediaKey, message.chatId, message.encryptedMeta)
                }
                if (loaded == null) {
                    delay(1200L)
                    loaded = apiClient.loadMediaBitmap(message.mediaKey, message.chatId, message.encryptedMeta)
                }
                if (loaded != null) thumbBmp = loaded else loadFailed = true
            }

            Box(
                modifier = Modifier
                    .widthIn(min = 175.dp, max = 265.dp)
                    .clip(bubbleShape)
                    .border(1.dp, HgBorderSubtle, bubbleShape)
                    .background(if (isMine) HgPrimaryDeep.copy(alpha = 0.35f) else HgSurfaceElevated)
                    .combinedClickable(
                        onClick = {
                            if (thumbBmp == null && loadFailed) {
                                reloadNonce++
                            } else {
                                onOpenMedia(message.mediaKey, "image")
                            }
                        },
                        onLongClick = onLongPress
                    )
            ) {
                val bmp = thumbBmp
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = message.content.ifBlank { "Hình ảnh" },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp, max = 280.dp)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                            .padding(12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (loadFailed) {
                            Text(
                                text = message.content.ifBlank { "Không tải được ảnh" },
                                color = HgTextMuted,
                                fontSize = 12.sp
                            )
                        } else {
                            CircularProgressIndicator(color = HgPrimarySky, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                }
                if (timeText.isNotEmpty()) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.62f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(7.dp)
                    ) {
                        Text(
                            text = timeText,
                            color = Color.White,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            if (isSeen) {
                Text("Đã xem", color = HgPrimarySky, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp, end = 4.dp))
            }
            return@Column
        }

        if (message.msgType == "location") {
            val locInfo = remember(message.content) { parseHgLocationPayload(message.content) }
            Surface(
                onClick = { onOpenLocation(message.content) },
                shape = bubbleShape,
                color = if (isMine) Color(0xFF0C2744) else HgSurfaceElevated,
                border = BorderStroke(
                    1.dp,
                    if (isMine) HgPrimarySky.copy(alpha = 0.45f) else HgBorderSubtle
                ),
                modifier = Modifier.width(268.dp)
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(112.dp)
                            .background(Color(0xFF081224)),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                            val step = 22.dp.toPx()
                            val gridColor = Color(0xFF38BDF8).copy(alpha = 0.14f)
                            var x = step
                            while (x < size.width) {
                                drawLine(gridColor, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 1f)
                                x += step
                            }
                            var y = step
                            while (y < size.height) {
                                drawLine(gridColor, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f)
                                y += step
                            }
                            drawCircle(
                                color = Color(0xFF38BDF8).copy(alpha = 0.16f),
                                radius = 34.dp.toPx(),
                                center = center
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Surface(
                                shape = CircleShape,
                                color = Color(0xFFE11D48),
                                border = BorderStroke(2.dp, Color.White),
                                shadowElevation = 4.dp,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.LocationOn,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        if (locInfo != null) {
                            Surface(
                                shape = CircleShape,
                                color = Color(0xCC050B16),
                                border = BorderStroke(1.dp, HgBorderSubtle),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = locInfo.coordsText,
                                    color = HgPrimarySky,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = locInfo?.label ?: "Vị trí được chia sẻ",
                            color = HgTextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Mở bản đồ & Chỉ đường",
                                color = HgPrimarySky,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            if (timeText.isNotEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(timeText, color = HgTextMuted, fontSize = 10.sp)
                                    if (isMine) {
                                        Icon(
                                            imageVector = Icons.Rounded.DoneAll,
                                            contentDescription = null,
                                            tint = if (isSeen) HgPrimarySky else HgTextMuted,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (isSeen) {
                Text("Đã xem", color = HgPrimarySky, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp, end = 4.dp))
            }
            return@Column
        }

        val displayBody = when (message.msgType) {
            "video" -> message.content.ifBlank { "Video đính kèm" }
            "audio" -> if (isAudioPlaying) String.format(Locale.US, "Đang phát • %02d:%02d", audioElapsedSec / 60, audioElapsedSec % 60) else "Tin nhắn thoại"
            "file" -> message.content.ifBlank { "Tệp đính kèm" }
            "location" -> "Vị trí GPS: ${message.content}"
            else -> message.content
        }

        Box(
            modifier = Modifier
                .widthIn(max = 298.dp)
                .clip(bubbleShape)
                .border(
                    width = if (isMine) 0.dp else 1.dp,
                    color = if (isMine) Color.Transparent else HgBorderSubtle,
                    shape = bubbleShape
                )
                .combinedClickable(
                    onClick = {
                        when {
                            message.msgType == "location" -> onOpenLocation(message.content)
                            message.msgType == "audio" && message.mediaKey.isNotBlank() -> onToggleAudio()
                            message.mediaKey.isNotBlank() -> onOpenMedia(message.mediaKey, message.msgType)
                        }
                    },
                    onLongClick = onLongPress
                )
                .background(if (isMine) HgOutgoingBubbleBrush else HgIncomingBubbleBrush)
                .padding(horizontal = 15.dp, vertical = 11.dp)
        ) {
            Column {
                if (repliedMessage != null) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.24f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        Text(
                            text = repliedMessage.content,
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                if (message.msgType in listOf("video", "file", "audio") && message.mediaKey.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = when {
                                    message.msgType == "audio" && isAudioPlaying -> Icons.Rounded.Pause
                                    message.msgType == "audio" -> Icons.Rounded.PlayArrow
                                    message.msgType == "video" -> Icons.Rounded.PlayCircleOutline
                                    else -> Icons.Rounded.AttachFile
                                },
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f, fill = false)) {
                            Text(
                                text = displayBody,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (message.msgType == "audio") {
                                Spacer(Modifier.height(5.dp))
                                LinearProgressIndicator(
                                    progress = { if (isAudioPlaying) audioProgress else 0f },
                                    color = if (isMine) Color.White else HgPrimarySky,
                                    trackColor = Color.White.copy(alpha = 0.22f),
                                    modifier = Modifier
                                        .width(136.dp)
                                        .height(3.dp)
                                        .clip(CircleShape)
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = displayBody,
                        color = if (isMine) Color.White else HgTextPrimary,
                        fontSize = 15.sp,
                        lineHeight = 21.sp
                    )
                }

                if (timeText.isNotEmpty() || isMine) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.align(Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (timeText.isNotEmpty()) {
                            Text(
                                text = timeText,
                                color = if (isMine) Color.White.copy(alpha = 0.85f) else HgTextMuted,
                                fontSize = 10.sp
                            )
                        }
                        if (isMine) {
                            Icon(
                                imageVector = Icons.Rounded.DoneAll,
                                contentDescription = null,
                                tint = if (isSeen) Color(0xFFBAE6FD) else Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }

        if (isSeen) {
            Text(
                text = "Đã xem",
                color = HgPrimarySky,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 3.dp, end = 4.dp)
            )
        }

        if (reactionsList.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp)
            ) {
                reactionsList.forEach { (emo, count) ->
                    Surface(
                        color = HgSurfaceDark,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, HgBorderSubtle)
                    ) {
                        Text(
                            text = "$emo $count",
                            color = HgTextPrimary,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}


internal data class HgParsedLocation(
    val lat: Double,
    val lng: Double,
    val label: String,
    val coordsText: String
)

internal fun parseHgLocationPayload(raw: String): HgParsedLocation? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("{")) {
        val parsed = runCatching {
            val obj = JSONObject(trimmed)
            val lat = obj.getDouble("lat")
            val lng = obj.getDouble("lng")
            val label = obj.optString("label", "").trim().ifEmpty { "Vị trí được chia sẻ" }
            val coordsText = String.format(Locale.US, "%.5f, %.5f", lat, lng)
            HgParsedLocation(lat, lng, label, coordsText)
        }.getOrNull()
        if (parsed != null) return parsed
    }
    val parts = trimmed.split(",").mapNotNull { it.trim().toDoubleOrNull() }
    if (parts.size >= 2) {
        val coordsText = String.format(Locale.US, "%.5f, %.5f", parts[0], parts[1])
        return HgParsedLocation(parts[0], parts[1], "Vị trí được chia sẻ", coordsText)
    }
    return null
}


internal fun saveDecryptedFileToDownloads(context: android.content.Context, srcFile: File): Boolean {
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, srcFile.name)
                put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/HG-CHAT")
                put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { out ->
                srcFile.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } else {
            @Suppress("DEPRECATION")
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "HG-CHAT")
            if (!dir.exists()) dir.mkdirs()
            val dst = File(dir, srcFile.name)
            srcFile.copyTo(dst, overwrite = true)
            true
        }
    }.getOrDefault(false)
}
