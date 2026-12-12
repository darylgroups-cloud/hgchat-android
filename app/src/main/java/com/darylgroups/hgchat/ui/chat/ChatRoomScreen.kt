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
fun ChatRoomScreen(
    chat: ChatSummary,
    currentUserId: String,
    apiClient: HgApiClient,
    onBack: () -> Unit,
    onStartCall: (chatId: String, video: Boolean) -> Unit
) {
    var messages by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var loadingHistory by remember { mutableStateOf(true) }
    var loadingOlder by remember(chat.id) { mutableStateOf(false) }
    var hasMoreHistory by remember(chat.id) { mutableStateOf(true) }
    var currentRetentionDays by remember(chat.id, chat.retentionDays) { mutableIntStateOf(chat.retentionDays) }
    var updatingRetention by remember(chat.id) { mutableStateOf(false) }
    var e2eeVerified by remember { mutableStateOf(false) }
    var e2eeKeyChanged by remember { mutableStateOf(false) }
    var inputText by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var peerTypingName by remember { mutableStateOf("") }
    var socketRef by remember { mutableStateOf<HgProtoSocket?>(null) }

    var replyTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var editingTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var actionTargetMsg by remember { mutableStateOf<ChatMessage?>(null) }
    var forwardTargetMsg by remember { mutableStateOf<ChatMessage?>(null) }
    var forwardChats by remember { mutableStateOf<List<ChatSummary>>(emptyList()) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var showSecuritySheet by remember { mutableStateOf(false) }

    var activeUploadId by remember { mutableStateOf<UUID?>(null) }
    var uploadPct by remember { mutableIntStateOf(0) }
    var uploadLabel by remember { mutableStateOf("") }
    var statusBanner by remember { mutableStateOf("") }
    var statusIsSuccess by remember { mutableStateOf(false) }
    var previewMediaKey by remember { mutableStateOf<String?>(null) }
    var previewEncryptedMeta by remember { mutableStateOf("") }
    var peerSeenLastMsgId by remember { mutableStateOf("") }

    // Single-stream voice playback state
    var playingAudioMsgId by remember { mutableStateOf("") }
    var audioProgress by remember { mutableFloatStateOf(0f) }
    var audioElapsedSec by remember { mutableIntStateOf(0) }
    var activeAudioPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    // Live voice recording + equalizer bars
    var isRecording by remember { mutableStateOf(false) }
    var recordSeconds by remember { mutableIntStateOf(0) }
    var recorderRef by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordedFileRef by remember { mutableStateOf<File?>(null) }
    var waveAmplitudes by remember { mutableStateOf(List(16) { 0.22f }) }

    val context = LocalContext.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val clipboard = LocalClipboardManager.current
    val avatarColor = remember(chat.title) { hgAvatarColor(chat.title) }
    val initial = chat.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"

    fun stopAudioPlayback() {
        runCatching { activeAudioPlayer?.stop() }
        runCatching { activeAudioPlayer?.release() }
        activeAudioPlayer = null
        playingAudioMsgId = ""
        audioProgress = 0f
        audioElapsedSec = 0
    }

    fun toggleAudioMessage(msg: ChatMessage) {
        if (playingAudioMsgId == msg.id) {
            stopAudioPlayback()
            return
        }
        stopAudioPlayback()
        if (msg.mediaKey.isBlank()) return
        scope.launch {
            val decFile = if ((msg.encryptedMeta.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX) || msg.encryptedMeta.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX_V2))) {
                apiClient.downloadAndDecryptMediaToFile(context, msg.mediaKey, chat.id, msg.encryptedMeta, "voice.m4a")
            } else null
            val url = if (decFile == null) apiClient.resolveMediaViewUrl(msg.mediaKey) else null
            if (decFile == null && url.isNullOrBlank()) return@launch
            runCatching {
                val mp = MediaPlayer().apply {
                    if (decFile != null) setDataSource(decFile.absolutePath) else setDataSource(url!!)
                    setOnCompletionListener {
                        stopAudioPlayback()
                    }
                    prepare()
                    start()
                }
                activeAudioPlayer = mp
                playingAudioMsgId = msg.id
                audioProgress = 0f
                audioElapsedSec = 0
            }.onFailure {
                statusIsSuccess = false
                statusBanner = "Không phát được tin nhắn thoại"
            }
        }
    }

    fun enqueueAttachment(uri: Uri) {
        val repId = replyTarget?.id.orEmpty()
        replyTarget = null
        statusBanner = ""
        uploadPct = 0
        uploadLabel = "Đang chuẩn bị tải tệp lên..."
        var resolvedMime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        var resolvedName = uri.lastPathSegment?.substringAfterLast('/') ?: "tep_dinh_kem"
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) resolvedName = c.getString(idx) ?: resolvedName
                }
            }
        }
        if (resolvedMime == "application/octet-stream" || resolvedMime.isBlank()) {
            val ext = resolvedName.substringAfterLast('.', "").lowercase(Locale.US)
            resolvedMime = when (ext) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "mp4", "mov", "webm" -> "video/mp4"
                "m4a", "aac", "mp3", "ogg" -> "audio/mp4"
                else -> "application/octet-stream"
            }
        }
        val safeName = resolvedName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "tep.bin" }
        var dest = File(context.cacheDir, "up_${System.currentTimeMillis()}_$safeName")
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            dest.exists() && dest.length() > 0L
        }.getOrDefault(false)
        if (!copied) {
            statusIsSuccess = false
            statusBanner = "Không đọc được tệp từ thiết bị (quyền URI hoặc file trống)"
            uploadLabel = ""
            return
        }
        // Nhận diện chuẩn ảnh qua magic bytes nếu Photo Picker không trả về đuôi file/MIME
        runCatching {
            val head = ByteArray(12)
            val n = dest.inputStream().use { it.read(head) }
            if (n >= 4) {
                val detected: Pair<String, String>? = when {
                    head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte() ->
                        "image/jpeg" to ".jpg"
                    head[0] == 0x89.toByte() && head[1] == 0x50.toByte() && head[2] == 0x4E.toByte() && head[3] == 0x47.toByte() ->
                        "image/png" to ".png"
                    head[0] == 0x47.toByte() && head[1] == 0x49.toByte() && head[2] == 0x46.toByte() ->
                        "image/gif" to ".gif"
                    n >= 12 && head[0] == 0x52.toByte() && head[1] == 0x49.toByte() && head[2] == 0x46.toByte() && head[3] == 0x46.toByte() &&
                        head[8] == 0x57.toByte() && head[9] == 0x45.toByte() && head[10] == 0x42.toByte() && head[11] == 0x50.toByte() ->
                        "image/webp" to ".webp"
                    else -> null
                }
                if (detected != null) {
                    resolvedMime = detected.first
                    if (!resolvedName.contains('.')) {
                        resolvedName += detected.second
                    }
                    if (!dest.name.contains('.')) {
                        val renamed = File(dest.parentFile, dest.name + detected.second)
                        if (dest.renameTo(renamed)) dest = renamed
                    }
                }
            }
        }
        val fileUri = Uri.fromFile(dest)
        activeUploadId = MediaUploadWorker.enqueue(
            context = context,
            chatId = chat.id,
            uri = fileUri,
            fileName = resolvedName,
            mimeType = resolvedMime,
            replyToId = repId
        )
    }

    fun startVoiceRecording() {
        stopAudioPlayback()
        runCatching {
            val outFile = File(context.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioEncodingBitRate(96000)
            rec.setAudioSamplingRate(44100)
            rec.setOutputFile(outFile.absolutePath)
            rec.prepare()
            rec.start()
            recorderRef = rec
            recordedFileRef = outFile
            recordSeconds = 0
            waveAmplitudes = List(16) { 0.22f }
            isRecording = true
        }.onFailure {
            statusIsSuccess = false
            statusBanner = "Không thể khởi động micro ghi âm"
        }
    }

    fun stopVoiceRecording(send: Boolean) {
        val rec = recorderRef
        val file = recordedFileRef
        recorderRef = null
        recordedFileRef = null
        isRecording = false
        runCatching { rec?.stop() }
        runCatching { rec?.release() }
        if (send && file != null && file.exists() && file.length() > 512L) {
            enqueueAttachment(Uri.fromFile(file))
        } else {
            file?.delete()
        }
    }

    fun shareCurrentDeviceGps() {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null) {
            statusIsSuccess = false
            statusBanner = "Thiết bị không hỗ trợ dịch vụ định vị."
            return
        }
        statusIsSuccess = true
        statusBanner = "Đang xác định vị trí chính xác..."
        scope.launch {
            val freshLoc: android.location.Location? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val providers = listOf(
                    LocationManager.GPS_PROVIDER,
                    LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER
                ).filter { p -> runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) }

                var best: android.location.Location? = null
                for (p in providers) {
                    val cand = runCatching { lm.getLastKnownLocation(p) }.getOrNull()
                    if (cand != null && (best == null || cand.time > best.time)) {
                        best = cand
                    }
                }
                val isFresh = best != null && (System.currentTimeMillis() - best.time) < 45_000L
                if (!isFresh && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val activeProvider = providers.firstOrNull()
                    if (activeProvider != null) {
                        val queried = kotlinx.coroutines.withTimeoutOrNull(6500L) {
                            kotlinx.coroutines.suspendCancellableCoroutine<android.location.Location?> { cont ->
                                val cancelSig = android.os.CancellationSignal()
                                cont.invokeOnCancellation { cancelSig.cancel() }
                                runCatching {
                                    lm.getCurrentLocation(
                                        activeProvider,
                                        cancelSig,
                                        context.mainExecutor
                                    ) { result ->
                                        if (cont.isActive) cont.resumeWith(Result.success(result))
                                    }
                                }.onFailure {
                                    if (cont.isActive) cont.resumeWith(Result.success(null))
                                }
                            }
                        }
                        if (queried != null) best = queried
                    }
                }
                best
            }

            if (freshLoc == null) {
                statusIsSuccess = false
                statusBanner = "Chưa lấy được tọa độ GPS. Hãy bật Vị trí (Location) trên máy."
                return@launch
            }

            val addressLabel = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    @Suppress("DEPRECATION")
                    val list = android.location.Geocoder(context, Locale("vi", "VN"))
                        .getFromLocation(freshLoc.latitude, freshLoc.longitude, 1)
                    val addr = list?.firstOrNull()
                    if (addr != null) {
                        listOfNotNull(
                            addr.thoroughfare ?: addr.featureName,
                            addr.subAdminArea,
                            addr.adminArea
                        ).map { it.trim() }
                            .filter { it.isNotEmpty() && !it.equals("Unnamed Road", ignoreCase = true) }
                            .distinct()
                            .joinToString(", ")
                    } else ""
                }.getOrDefault("")
            }

            val payload = JSONObject().apply {
                put("lat", String.format(Locale.US, "%.6f", freshLoc.latitude).toDouble())
                put("lng", String.format(Locale.US, "%.6f", freshLoc.longitude).toDouble())
                put("label", addressLabel.ifBlank { "Vị trí hiện tại" })
            }.toString()

            statusBanner = ""
            val sent = apiClient.sendTextMessage(chat.id, payload, msgType = "location")
            if (sent != null && messages.none { it.id == sent.id }) {
                messages = messages + sent
            }
        }
    }

    val cameraCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bmp ->
        if (bmp != null) {
            val dest = File(context.cacheDir, "cam_${System.currentTimeMillis()}.jpg")
            val ok = runCatching {
                dest.outputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
                }
                dest.exists() && dest.length() > 0L
            }.getOrDefault(false)
            if (ok) enqueueAttachment(Uri.fromFile(dest))
            else {
                statusIsSuccess = false
                statusBanner = "Không lưu được ảnh vừa chụp"
            }
        }
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) cameraCaptureLauncher.launch(null)
        else {
            statusIsSuccess = false
            statusBanner = "Cần cấp quyền Camera để chụp ảnh trực tiếp"
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVoiceRecording()
        else {
            statusIsSuccess = false
            statusBanner = "Cần cấp quyền Micro để ghi âm tin nhắn thoại"
        }
    }

    val gpsPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) shareCurrentDeviceGps()
        else {
            statusIsSuccess = false
            statusBanner = "Cần cấp quyền Vị trí để chia sẻ tọa độ GPS"
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) enqueueAttachment(uri)
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            enqueueAttachment(uri)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { recorderRef?.release() }
            stopAudioPlayback()
        }
    }

    LaunchedEffect(playingAudioMsgId) {
        while (playingAudioMsgId.isNotEmpty()) {
            val mp = activeAudioPlayer
            if (mp != null) {
                runCatching {
                    if (mp.isPlaying && mp.duration > 0) {
                        audioProgress = (mp.currentPosition.toFloat() / mp.duration.toFloat()).coerceIn(0f, 1f)
                        audioElapsedSec = mp.currentPosition / 1000
                    }
                }
            }
            delay(150L)
        }
    }

    LaunchedEffect(isRecording) {
        var tick = 0
        while (isRecording) {
            delay(90L)
            tick += 1
            if (tick % 11 == 0) {
                recordSeconds += 1
            }
            val amp = runCatching { recorderRef?.maxAmplitude ?: 0 }.getOrDefault(0)
            val normalized = (amp / 16000f).coerceIn(0.18f, 1.0f)
            waveAmplitudes = waveAmplitudes.drop(1) + normalized
        }
        waveAmplitudes = List(16) { 0.22f }
    }

    LaunchedEffect(activeUploadId) {
        val workId = activeUploadId ?: return@LaunchedEffect
        val wm = WorkManager.getInstance(context)
        while (true) {
            val info = withContext(Dispatchers.IO) {
                runCatching { wm.getWorkInfoById(workId).get() }.getOrNull()
            }
            if (info == null) {
                activeUploadId = null
                break
            }
            when (info.state) {
                WorkInfo.State.ENQUEUED -> {
                    uploadPct = 0
                    uploadLabel = "Đang khởi tạo tải lên..."
                }
                WorkInfo.State.RUNNING -> {
                    uploadPct = info.progress.getInt(MediaUploadWorker.KEY_PROGRESS, uploadPct)
                    val st = info.progress.getString(MediaUploadWorker.KEY_STATUS_TEXT).orEmpty()
                    if (st.isNotBlank()) uploadLabel = st
                }
                WorkInfo.State.SUCCEEDED -> {
                    activeUploadId = null
                    messages = apiClient.fetchMessages(chat.id)
                    messages.lastOrNull()?.let { last ->
                        apiClient.markRead(chat.id, last.id)
                        socketRef?.sendJson(
                            HgCryptoEngine.OP_EPHEMERAL,
                            JSONObject().apply {
                                put("type", "read_receipt")
                                put("user_id", currentUserId)
                                put("last_read_msg_id", last.id)
                            }
                        )
                    }
                    runCatching { listState.animateScrollToItem(0) }
                    break
                }
                WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> {
                    statusIsSuccess = false
                    statusBanner = info.outputData.getString(MediaUploadWorker.KEY_ERROR)
                        ?.ifBlank { "Tải tệp lên thất bại" }
                        ?: "Tải tệp lên thất bại"
                    activeUploadId = null
                    break
                }
                else -> {}
            }
            delay(250L)
        }
    }

    LaunchedEffect(statusBanner) {
        if (statusBanner.isNotEmpty()) {
            delay(3600L)
            statusBanner = ""
        }
    }

    BackHandler(onBack = onBack)

    LaunchedEffect(peerTypingName) {
        if (peerTypingName.isNotEmpty()) {
            delay(2500L)
            peerTypingName = ""
        }
    }

    DisposableEffect(chat.id) {
        HgRealtimeBus.activeChatId = chat.id
        onDispose {
            if (HgRealtimeBus.activeChatId == chat.id) {
                HgRealtimeBus.activeChatId = ""
            }
        }
    }

    LaunchedEffect(chat.id, listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVis = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            Triple(total, lastVis, messages.firstOrNull { !it.id.startsWith("local_") }?.createdAt ?: 0L)
        }.collect { (total, lastVis, oldestTs) ->
            if (!loadingHistory && !loadingOlder && hasMoreHistory && total > 0 && oldestTs > 0L && lastVis >= total - 3) {
                loadingOlder = true
                val older = apiClient.fetchMessages(chat.id, before = oldestTs.toString())
                if (older.isEmpty()) {
                    hasMoreHistory = false
                } else {
                    val existingIds = messages.mapTo(HashSet()) { it.id }
                    val freshOlder = older.filter { it.id !in existingIds }
                    if (freshOlder.isEmpty()) {
                        hasMoreHistory = false
                    } else {
                        messages = (freshOlder + messages).sortedBy { it.createdAt }
                    }
                }
                loadingOlder = false
            }
        }
    }

    LaunchedEffect(chat.id) {
        com.darylgroups.hgchat.data.ws.HgOfflineOutboxStore.init(context)
        apiClient.getFreshAuthToken(false)
        loadingHistory = true
        val loaded = apiClient.fetchMessages(chat.id)
        val pendingLocal = com.darylgroups.hgchat.data.ws.HgOfflineOutboxStore.getPendingMessages(chat.id).map { q ->
            ChatMessage.fromJson(JSONObject().apply {
                put("id", q.clientMsgId)
                put("chat_id", q.chatId)
                put("sender_id", q.senderId.ifBlank { currentUserId })
                put("content", "⏳ ${q.content}")
                put("msg_type", q.msgType)
                put("reply_to_id", q.replyToId)
                put("created_at", q.createdAt)
            })
        }
        e2eeVerified = apiClient.getRoomE2eeStatus(chat.id) == "verified"
        e2eeKeyChanged = apiClient.getRoomE2eeStatus(chat.id) == "key_changed"
        messages = (loaded + pendingLocal).sortedBy { it.createdAt }
        loadingHistory = false
        if (pendingLocal.isNotEmpty()) {
            scope.launch {
                val flushed = apiClient.flushOfflineOutboxMessages(chat.id)
                if (flushed.isNotEmpty()) {
                    val removeIds = flushed.map { it.first }.toSet()
                    val added = flushed.map { it.second }
                    messages = (messages.filterNot { it.id in removeIds } + added)
                        .distinctBy { it.id }
                        .sortedBy { it.createdAt }
                }
            }
        }
        loaded.lastOrNull()?.let { last ->
                    apiClient.markRead(chat.id, last.id)
                    socketRef?.sendJson(
                        HgCryptoEngine.OP_EPHEMERAL,
                        JSONObject().apply {
                            put("type", "read_receipt")
                            put("user_id", currentUserId)
                            put("last_read_msg_id", last.id)
                        }
                    )
                }

        suspend fun syncLatestMessages() {
            val synced = apiClient.fetchMessages(chat.id)
            if (synced.isEmpty()) return
            e2eeVerified = apiClient.getRoomE2eeStatus(chat.id) == "verified"
        e2eeKeyChanged = apiClient.getRoomE2eeStatus(chat.id) == "key_changed"
            val existingMap = messages.associateBy { it.id }
            val hasNew = synced.any { !existingMap.containsKey(it.id) }
            val merged = LinkedHashMap<String, ChatMessage>()
            for (m in messages) merged[m.id] = m
            for (m in synced) {
                val prev = existingMap[m.id]
                merged[m.id] = if (prev != null && m.content.startsWith("[")) prev else m
            }
            messages = merged.values.toList()
            synced.lastOrNull()?.let {
                if (it.senderId != currentUserId) apiClient.markRead(chat.id, it.id)
                        socketRef?.sendJson(
                            HgCryptoEngine.OP_EPHEMERAL,
                            JSONObject().apply {
                                put("type", "read_receipt")
                                put("user_id", currentUserId)
                                put("last_read_msg_id", it.id)
                            }
                        )
            }
            if (hasNew && listState.firstVisibleItemIndex <= 2) {
                runCatching { listState.animateScrollToItem(0) }
            }
        }

        val fcmSyncJob = scope.launch {
            HgRealtimeBus.chatRefreshFlow.collect { targetChatId ->
                if (targetChatId == chat.id) {
                    syncLatestMessages()
                }
            }
        }

        var roomWsConnected = false
        val fallbackPollJob = scope.launch {
            while (true) {
                kotlinx.coroutines.delay(if (roomWsConnected) 10_000L else 2_500L)
                syncLatestMessages()
            }
        }

        fun handleIncomingChatMessage(msgObj: JSONObject) {
            val rawIncoming = ChatMessage.fromJson(msgObj)
            if (rawIncoming.id.isBlank()) return
            scope.launch {
                val incoming = apiClient.hydrateIncomingMessage(chat.id, rawIncoming)
                e2eeVerified = apiClient.getRoomE2eeStatus(chat.id) == "verified"
        e2eeKeyChanged = apiClient.getRoomE2eeStatus(chat.id) == "key_changed"
                val isNew = messages.none { it.id == incoming.id }
                if (isNew) {
                    messages = messages + incoming
                    if (listState.firstVisibleItemIndex <= 2) {
                        runCatching { listState.animateScrollToItem(0) }
                    }
                } else {
                    messages = messages.map { if (it.id == incoming.id) incoming else it }
                }
                if (incoming.senderId != currentUserId) {
                    apiClient.markRead(chat.id, incoming.id)
                        socketRef?.sendJson(
                            HgCryptoEngine.OP_EPHEMERAL,
                            JSONObject().apply {
                                put("type", "read_receipt")
                                put("user_id", currentUserId)
                                put("last_read_msg_id", incoming.id)
                            }
                        )
                }
            }
        }

        val sock = apiClient.openChatRoomSocket(
            chatId = chat.id,
            onState = { connected -> roomWsConnected = connected },
            onPacket = { pkt ->
                val pktType = pkt.optString("type").ifBlank { pkt.optString("event") }
                when (pktType) {
                    "chat_message", "new_message" -> {
                        val msgObj = pkt.optJSONObject("message")
                        if (msgObj != null) handleIncomingChatMessage(msgObj)
                    }
                    "message_edited" -> {
                        val msgObj = pkt.optJSONObject("message")
                        if (msgObj != null) {
                            scope.launch {
                                val hydrated = apiClient.hydrateIncomingMessage(chat.id, ChatMessage.fromJson(msgObj))
                                messages = messages.map { if (it.id == hydrated.id) hydrated else it }
                            }
                        } else {
                            val mid = pkt.optString("msg_id")
                            val txt = pkt.optString("content")
                            if (mid.isNotEmpty() && txt.isNotEmpty()) {
                                val decTxt = apiClient.decryptMessageContent(chat.id, txt)
                                messages = messages.map { if (it.id == mid) it.copy(content = decTxt) else it }
                            }
                        }
                    }
                    "message_reacted" -> {
                        val mid = pkt.optString("msg_id")
                        val rJson = pkt.optString("reactions_json", "{}")
                        if (mid.isNotEmpty()) {
                            messages = messages.map { if (it.id == mid) it.copy(reactionsJson = rJson) else it }
                        }
                    }
                    "message_pinned" -> {
                        val mid = pkt.optString("msg_id")
                        val pinned = pkt.optInt("is_pinned", 0)
                        if (mid.isNotEmpty()) {
                            messages = messages.map { if (it.id == mid) it.copy(isPinned = pinned) else it }
                        }
                    }
                    "message_deleted" -> {
                        val delId = pkt.optString("msg_id")
                        if (delId.isNotEmpty()) {
                            messages = messages.map {
                                if (it.id == delId) it.copy(msgType = "revoked", content = "Tin nhắn đã được thu hồi", mediaKey = "", isPinned = 0)
                                else it
                            }
                        }
                    }
                    "mark_read", "read_receipt" -> {
                        if (pkt.optString("user_id") != currentUserId) {
                            val seenId = pkt.optString("last_read_msg_id")
                            if (seenId.isNotEmpty()) peerSeenLastMsgId = seenId
                        }
                    }
                    "typing" -> {
                        if (pkt.optString("user_id") != currentUserId) {
                            peerTypingName = pkt.optString("display_name", "Đang nhập...")
                        }
                    }
                    "e2ee_key_request" -> {
                        if (pkt.optString("sender_id") != currentUserId) {
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val synced = apiClient.ensureChatE2eeReady(chat.id, forceResync = true)
                                if (synced) {
                                    socketRef?.sendJson(HgCryptoEngine.OP_EPHEMERAL, org.json.JSONObject().put("type", "e2ee_key_updated").put("chat_id", chat.id))
                                }
                            }
                        }
                    }
                    "e2ee_key_updated" -> {
                        if (pkt.optString("sender_id") != currentUserId) {
                            scope.launch {
                                apiClient.ensureChatE2eeReady(chat.id, forceResync = false)
                                e2eeVerified = apiClient.getRoomE2eeStatus(chat.id) == "verified"
        e2eeKeyChanged = apiClient.getRoomE2eeStatus(chat.id) == "key_changed"
                                val synced = apiClient.fetchMessages(chat.id)
                                if (synced.isNotEmpty()) {
                                    val existingMap = messages.associateBy { it.id }
                                    val merged = LinkedHashMap<String, ChatMessage>()
                                    for (m in messages) merged[m.id] = m
                                    for (m in synced) {
                                        val prev = existingMap[m.id]
                                        merged[m.id] = if (prev != null && m.content.startsWith("[")) prev else m
                                    }
                                    messages = merged.values.toList()
                                }
                            }
                        }
                    }
                    "e2ee_key_rotation" -> {
                        val rotChatId = pkt.optString("chat_id")
                        if (rotChatId.isBlank() || rotChatId == chat.id) {
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val rotated = apiClient.rotateChatE2eeKey(chat.id)
                                if (rotated) {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        e2eeVerified = apiClient.getRoomE2eeStatus(chat.id) == "verified"
        e2eeKeyChanged = apiClient.getRoomE2eeStatus(chat.id) == "key_changed"
                                    }
                                    socketRef?.sendJson(
                                        HgCryptoEngine.OP_EPHEMERAL,
                                        org.json.JSONObject()
                                            .put("type", "e2ee_key_updated")
                                            .put("chat_id", chat.id)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        )
        sock.setOnReconnectedListener {
            scope.launch {
                val flushed = apiClient.flushOfflineOutboxMessages(chat.id)
                if (flushed.isNotEmpty()) {
                    val removeIds = flushed.map { it.first }.toSet()
                    val added = flushed.map { it.second }
                    messages = (messages.filterNot { it.id in removeIds } + added)
                        .distinctBy { it.id }
                        .sortedBy { it.createdAt }
                }
                val synced = apiClient.fetchMessages(chat.id)
                if (synced.isNotEmpty()) {
                    val existingMap = messages.associateBy { it.id }
                    val merged = LinkedHashMap<String, ChatMessage>()
                    for (m in messages) merged[m.id] = m
                    for (m in synced) {
                        val prev = existingMap[m.id]
                        merged[m.id] = if (prev != null && !m.content.startsWith("[")) m else (prev ?: m)
                    }
                    messages = merged.values.toList()
                    synced.lastOrNull()?.let {
                        if (it.senderId != currentUserId) apiClient.markRead(chat.id, it.id)
                        socketRef?.sendJson(
                            HgCryptoEngine.OP_EPHEMERAL,
                            JSONObject().apply {
                                put("type", "read_receipt")
                                put("user_id", currentUserId)
                                put("last_read_msg_id", it.id)
                            }
                        )
                    }
                }
            }
        }
        val inboxBusJob = scope.launch {
            HgRealtimeBus.inboxPacketsFlow.collect { raw ->
                val pkt = runCatching { JSONObject(raw) }.getOrNull() ?: return@collect
                val ev = pkt.optString("event").ifBlank { pkt.optString("type") }
                val targetChatId = pkt.optString("chat_id")
                if (ev == "new_message" || ev == "chat_message") {
                    val msgObj = pkt.optJSONObject("message")
                    val msgChatId = msgObj?.optString("chat_id").orEmpty()
                    if (msgObj != null && (targetChatId == chat.id || msgChatId == chat.id)) {
                        handleIncomingChatMessage(msgObj)
                    }
                } else if (ev == "e2ee_key_rotation" && (targetChatId.isBlank() || targetChatId == chat.id)) {
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        apiClient.rotateChatE2eeKey(chat.id)
                    }
                } else if (ev == "e2ee_key_request" && targetChatId == chat.id && pkt.optString("sender_id") != currentUserId) {
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        apiClient.ensureChatE2eeReady(chat.id, forceResync = true)
                    }
                }
            }
        }
        sock.connect()
        socketRef = sock
        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            fcmSyncJob.cancel()
            fallbackPollJob.cancel()
            inboxBusJob.cancel()
            sock.close()
            socketRef = null
        }
    }

    val pinnedMessage = remember(messages) { messages.lastOrNull { it.isPinned == 1 } }
    val msgMap = remember(messages) { messages.associateBy { it.id } }
    val reversedMessages = remember(messages) { messages.asReversed() }
    val lastMyMsgId = remember(messages, currentUserId) {
        messages.lastOrNull { it.senderId == currentUserId }?.id.orEmpty()
    }

    Scaffold(
        containerColor = HgBgDark,
        topBar = {
            Column(modifier = Modifier.background(HgSurfaceDark)) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Quay lại", tint = HgTextPrimary)
                        }
                    },
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { showSecuritySheet = true }
                        ) {
                            Box(modifier = Modifier.size(40.dp)) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(avatarColor.copy(alpha = 0.24f))
                                        .border(1.dp, avatarColor.copy(alpha = 0.45f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(initial, color = avatarColor, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                }
                                if (chat.peerOnline) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .align(Alignment.BottomEnd)
                                            .clip(CircleShape)
                                            .background(HgSurfaceDark)
                                            .padding(1.5.dp)
                                            .clip(CircleShape)
                                            .background(HgAccentEmerald)
                                    )
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = chat.title,
                                    color = HgTextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                        if (e2eeKeyChanged) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                onClick = { showSecuritySheet = true },
                                color = HgDangerRose.copy(alpha = 0.22f),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, HgDangerRose.copy(alpha = 0.55f))
                            ) {
                                Text(
                                    text = "⚠️ ĐỔI KHÓA",
                                    color = HgDangerRose,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        } else if (e2eeVerified) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                color = HgAccentEmerald.copy(alpha = 0.18f),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, HgAccentEmerald.copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = "E2EE",
                                    color = HgAccentEmerald,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                                val sub = when {
                                    peerTypingName.isNotEmpty() -> "$peerTypingName đang nhập..."
                                    chat.peerOnline -> "Đang hoạt động"
                                    else -> "Tự hủy ${if (currentRetentionDays == 1) "24 giờ" else "$currentRetentionDays ngày"}"
                                }
                                Text(
                                    text = sub,
                                    color = if (peerTypingName.isNotEmpty() || chat.peerOnline) HgAccentEmerald else HgTextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(end = 10.dp)
                        ) {
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onStartCall(chat.id, false)
                                },
                                shape = CircleShape,
                                color = HgAccentEmerald.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, HgAccentEmerald.copy(alpha = 0.35f)),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Call, contentDescription = "Gọi thoại", tint = HgAccentEmerald, modifier = Modifier.size(19.dp))
                                }
                            }
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onStartCall(chat.id, true)
                                },
                                shape = CircleShape,
                                color = HgPrimarySky.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, HgPrimarySky.copy(alpha = 0.35f)),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Videocam, contentDescription = "Gọi video", tint = HgPrimarySky, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                )

                HorizontalDivider(color = HgBorderSubtle, thickness = 0.8.dp)

                if (pinnedMessage != null) {
                    Surface(
                        color = Color(0x1EF5D061),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.PushPin, contentDescription = null, tint = HgGoldAccent, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Ghim: ${pinnedMessage.content}",
                                color = Color(0xFFFEF08A),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            Surface(
                color = HgSurfaceDark,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Column {
                    HorizontalDivider(color = HgBorderSubtle, thickness = 0.8.dp)
                    if (activeUploadId != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(HgSurfaceElevated)
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = uploadLabel.ifBlank { "Đang tải tệp lên..." },
                                    color = HgPrimarySky,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "$uploadPct%",
                                    color = HgTextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.width(8.dp))
                                TextButton(
                                    onClick = {
                                        activeUploadId?.let { id ->
                                            WorkManager.getInstance(context).cancelWorkById(id)
                                        }
                                        activeUploadId = null
                                        uploadPct = 0
                                        uploadLabel = ""
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Text("Hủy", color = HgDangerRose, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Spacer(Modifier.height(5.dp))
                            LinearProgressIndicator(
                                progress = { (uploadPct / 100f).coerceIn(0f, 1f) },
                                color = HgPrimarySky,
                                trackColor = HgBubblePeer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(CircleShape)
                            )
                        }
                    } else if (statusBanner.isNotEmpty()) {
                        Surface(
                            color = if (statusIsSuccess) HgAccentEmerald.copy(alpha = 0.16f) else HgDangerRose.copy(alpha = 0.16f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = statusBanner,
                                color = if (statusIsSuccess) HgAccentEmerald else HgDangerRose,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                    }

                    AnimatedVisibility(visible = replyTarget != null || editingTarget != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(HgSurfaceElevated)
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (editingTarget != null) Icons.Rounded.Edit else Icons.AutoMirrored.Rounded.Reply,
                                contentDescription = null,
                                tint = HgPrimarySky,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (editingTarget != null) "Đang sửa: ${editingTarget?.content.orEmpty()}" else "Trả lời: ${replyTarget?.content.orEmpty()}",
                                color = HgTextPrimary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    replyTarget = null
                                    editingTarget = null
                                    inputText = ""
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Hủy", tint = HgTextMuted, modifier = Modifier.size(17.dp))
                            }
                        }
                    }

                    if (isRecording) {
                        val pulseTransition = rememberInfiniteTransition(label = "rec_dot")
                        val dotAlpha by pulseTransition.animateFloat(
                            initialValue = 1f,
                            targetValue = 0.25f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(600),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "rec_alpha"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            IconButton(
                                onClick = { stopVoiceRecording(send = false) },
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(HgDangerRose.copy(alpha = 0.18f))
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Hủy ghi âm", tint = HgDangerRose)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .alpha(dotAlpha)
                                        .clip(CircleShape)
                                        .background(HgDangerRose)
                                )
                                val mm = String.format(Locale.US, "%02d", recordSeconds / 60)
                                val ss = String.format(Locale.US, "%02d", recordSeconds % 60)
                                Text(
                                    text = "$mm:$ss",
                                    color = HgDangerRose,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    waveAmplitudes.forEach { barH ->
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .height((24f * barH).dp)
                                                .clip(CircleShape)
                                                .background(HgPrimarySky)
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = { stopVoiceRecording(send = true) },
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(HgOutgoingBubbleBrush)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Gửi ghi âm", tint = Color.White)
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Surface(
                                onClick = { showAttachMenu = true },
                                shape = CircleShape,
                                color = HgSurfaceElevated,
                                border = BorderStroke(1.dp, HgBorderSubtle),
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Add, contentDescription = "Đính kèm", tint = HgPrimarySky, modifier = Modifier.size(22.dp))
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(
                                value = inputText,
                                onValueChange = { next ->
                                    inputText = next
                                    if (next.isNotEmpty() && editingTarget == null) {
                                        socketRef?.sendJson(
                                            HgCryptoEngine.OP_EPHEMERAL,
                                            JSONObject().apply {
                                                put("type", "typing")
                                                put("user_id", currentUserId)
                                            }
                                        )
                                    }
                                },
                                placeholder = { Text("Nhắn tin bảo mật...", color = HgTextMuted, fontSize = 14.sp) },
                                maxLines = 4,
                                shape = RoundedCornerShape(24.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = HgBgDark,
                                    unfocusedContainerColor = HgBgDark,
                                    focusedBorderColor = HgPrimarySky,
                                    unfocusedBorderColor = HgBorderSubtle
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            if (inputText.isBlank() && editingTarget == null) {
                                Surface(
                                    onClick = {
                                        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                        if (hasMic) startVoiceRecording()
                                        else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    },
                                    shape = CircleShape,
                                    color = HgSurfaceElevated,
                                    border = BorderStroke(1.dp, HgPrimarySky.copy(alpha = 0.35f)),
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.Mic, contentDescription = "Ghi âm", tint = HgPrimarySky, modifier = Modifier.size(20.dp))
                                    }
                                }
                            } else {
                                Surface(
                                    onClick = {
                                        val text = inputText.trim()
                                        if (text.isEmpty() || sending) return@Surface
                                        val editObj = editingTarget
                                        val repId = replyTarget?.id.orEmpty()
                                        sending = true
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        scope.launch {
                                            if (editObj != null) {
                                                val edited = apiClient.editMessage(editObj.id, text, chatId = chat.id)
                                                if (edited != null) {
                                                    inputText = ""
                                                    editingTarget = null
                                                    messages = messages.map { if (it.id == editObj.id) edited else it }
                                                    socketRef?.sendJson(
                                                        HgCryptoEngine.OP_EPHEMERAL,
                                                        JSONObject().apply {
                                                            put("type", "message_edited")
                                                            put("message", JSONObject().apply {
                                                                put("id", edited.id)
                                                                put("chat_id", edited.chatId.ifBlank { chat.id })
                                                                put("sender_id", edited.senderId)
                                                                put("content", edited.content)
                                                                put("msg_type", edited.msgType)
                                                                put("media_key", edited.mediaKey)
                                                                put("encrypted_meta", edited.encryptedMeta)
                                                                put("reactions_json", edited.reactionsJson)
                                                                put("is_pinned", edited.isPinned)
                                                                put("created_at", edited.createdAt)
                                                                put("edited_at", System.currentTimeMillis())
                                                            })
                                                        }
                                                    )
                                                } else {
                                                    statusIsSuccess = false
                                                    statusBanner = apiClient.lastE2eeError.ifBlank { "Không sửa được tin nhắn do chưa đồng bộ khóa E2EE" }
                                                }
                                            } else {
                                                val sent = apiClient.sendTextMessage(chat.id, text, replyToId = repId)
                                                if (sent != null) {
                                                    inputText = ""
                                                    replyTarget = null
                                                    e2eeVerified = apiClient.getRoomE2eeStatus(chat.id) == "verified"
        e2eeKeyChanged = apiClient.getRoomE2eeStatus(chat.id) == "key_changed"
                                                    if (messages.none { it.id == sent.id }) {
                                                        messages = messages + sent
                                                    }
                                                } else if (apiClient.lastE2eeError.isBlank()) {
                                                    com.darylgroups.hgchat.data.ws.HgOfflineOutboxStore.init(context)
                                                    val queued = com.darylgroups.hgchat.data.ws.HgOfflineOutboxStore.enqueueMessage(
                                                        chatId = chat.id,
                                                        senderId = currentUserId,
                                                        content = text,
                                                        msgType = "text",
                                                        replyToId = repId
                                                    )
                                                    val optimistic = ChatMessage.fromJson(JSONObject().apply {
                                                        put("id", queued.clientMsgId)
                                                        put("chat_id", chat.id)
                                                        put("sender_id", currentUserId)
                                                        put("content", "⏳ $text")
                                                        put("msg_type", "text")
                                                        put("reply_to_id", repId)
                                                        put("created_at", queued.createdAt)
                                                    })
                                                    inputText = ""
                                                    replyTarget = null
                                                    messages = messages + optimistic
                                                    statusIsSuccess = true
                                                    statusBanner = "Mất kết nối — đã lưu vào hàng đợi gửi bù khi có mạng"
                                                } else {
                                                    statusIsSuccess = false
                                                    statusBanner = apiClient.lastE2eeError
                                                }
                                            }
                                            sending = false
                                        }
                                    },
                                    shape = CircleShape,
                                    color = HgPrimaryDeep,
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(HgOutgoingBubbleBrush),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Rounded.Send,
                                            contentDescription = "Gửi",
                                            tint = Color.White,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(HgAmbientBgBrush)
                .padding(padding)
        ) {
            if (loadingHistory && messages.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = HgPrimarySky, modifier = Modifier.size(28.dp))
                }
            } else {
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(reversedMessages, key = { it.id }) { msg ->
                        val repliedMsg = if (msg.replyToId.isNotEmpty()) msgMap[msg.replyToId] else null
                        val isSeen = msg.senderId == currentUserId &&
                            msg.id == lastMyMsgId &&
                            peerSeenLastMsgId == msg.id
                        val isAudioPlaying = playingAudioMsgId == msg.id
                        Box(modifier = Modifier.animateItem()) {
                            MessageBubbleItem(
                                message = msg,
                                repliedMessage = repliedMsg,
                                isMine = msg.senderId == currentUserId,
                                isSeen = isSeen,
                                showSenderName = chat.isGroup && msg.senderId != currentUserId,
                                isAudioPlaying = isAudioPlaying,
                                audioProgress = if (isAudioPlaying) audioProgress else 0f,
                                audioElapsedSec = if (isAudioPlaying) audioElapsedSec else 0,
                                apiClient = apiClient,
                                onToggleAudio = { toggleAudioMessage(msg) },
                                onLongPress = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    actionTargetMsg = msg
                                },
                                onOpenMedia = { mKey, mType ->
                                    if (mType == "image") {
                                        previewEncryptedMeta = msg.encryptedMeta
                                        previewMediaKey = mKey
                                    } else {
                                        scope.launch {
                                            if ((msg.encryptedMeta.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX) || msg.encryptedMeta.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX_V2))) {
                                                statusIsSuccess = true
                                                statusBanner = "Đang tải và giải mã tệp E2EE..."
                                                val decFile = apiClient.downloadAndDecryptMediaToFile(
                                                    context = context,
                                                    mediaKey = mKey,
                                                    chatId = chat.id,
                                                    encryptedMeta = msg.encryptedMeta,
                                                    fallbackName = msg.content.ifBlank { "tep_giai_ma.bin" }
                                                )
                                                if (decFile != null) {
                                                    val saved = saveDecryptedFileToDownloads(context, decFile)
                                                    statusIsSuccess = saved
                                                    statusBanner = if (saved) "Đã giải mã và lưu vào thư mục Tải xuống: ${decFile.name}" else "Không thể lưu tệp đã giải mã"
                                                } else {
                                                    statusIsSuccess = false
                                                    statusBanner = "Không giải mã được tệp trên thiết bị này"
                                                }
                                            } else {
                                                val viewUrl = apiClient.resolveMediaViewUrl(mKey)
                                                if (!viewUrl.isNullOrBlank()) {
                                                    runCatching {
                                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(viewUrl)))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                                onOpenLocation = { rawLoc ->
                                    val parsed = parseHgLocationPayload(rawLoc)
                                    val queryTarget = if (parsed != null) {
                                        "${parsed.lat},${parsed.lng}(${parsed.label})"
                                    } else {
                                        rawLoc
                                    }
                                    val opened = runCatching {
                                        val geo = if (parsed != null) {
                                            Uri.parse("geo:${parsed.lat},${parsed.lng}?q=${Uri.encode(queryTarget)}")
                                        } else {
                                            Uri.parse("geo:0,0?q=${Uri.encode(rawLoc)}")
                                        }
                                        context.startActivity(Intent(Intent.ACTION_VIEW, geo))
                                        true
                                    }.getOrDefault(false)
                                    if (!opened) {
                                        runCatching {
                                            val webQuery = if (parsed != null) "${parsed.lat},${parsed.lng}" else rawLoc
                                            val webUri = Uri.parse("https://www.google.com/maps/search/?api=1&query=${Uri.encode(webQuery)}")
                                            context.startActivity(Intent(Intent.ACTION_VIEW, webUri))
                                        }
                                    }
                                },
                                onCallbackClick = { isVideo ->
                                    onStartCall(chat.id, isVideo)
                                }
                            )
                        }
                    }

                    if (loadingOlder) {
                        item(key = "loading_older_spinner") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = HgPrimarySky, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            }
                        }
                    }

                    item(key = "e2ee_banner") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                onClick = { showSecuritySheet = true },
                                color = HgSurfaceDark.copy(alpha = 0.88f),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, HgAccentEmerald.copy(alpha = 0.3f))
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = HgAccentEmerald, modifier = Modifier.size(13.dp))
                                    Text(
                                        text = "Mã hóa đầu cuối E2EE • Tự hủy sau ${if (currentRetentionDays == 1) "24 giờ" else "$currentRetentionDays ngày"}",
                                        color = HgTextMuted,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAttachMenu) {
        ModalBottomSheet(
            onDismissRequest = { showAttachMenu = false },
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
                    onClick = {
                        showAttachMenu = false
                        val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                        if (hasCam) cameraCaptureLauncher.launch(null)
                        else cameraPermLauncher.launch(Manifest.permission.CAMERA)
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = HgGoldAccent)
                    Spacer(Modifier.width(8.dp))
                    Text("Chụp ảnh trực tiếp từ Camera")
                }
                FilledTonalButton(
                    onClick = {
                        showAttachMenu = false
                        mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Image, contentDescription = null, tint = HgPrimarySky)
                    Spacer(Modifier.width(8.dp))
                    Text("Chọn ảnh hoặc video (tối đa 500MB)")
                }
                FilledTonalButton(
                    onClick = {
                        showAttachMenu = false
                        filePicker.launch(arrayOf("*/*"))
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.AttachFile, contentDescription = null, tint = HgAccentEmerald)
                    Spacer(Modifier.width(8.dp))
                    Text("Gửi tệp tài liệu (PDF, ZIP, Office...)")
                }
                FilledTonalButton(
                    onClick = {
                        showAttachMenu = false
                        if (!apiClient.isGpsShareAllowed()) {
                            statusIsSuccess = false
                            statusBanner = "Tính năng chia sẻ vị trí GPS đang tắt trong Cài đặt bảo mật"
                            return@FilledTonalButton
                        }
                        val fineOk = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        val coarseOk = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        if (fineOk || coarseOk) {
                            shareCurrentDeviceGps()
                        } else {
                            gpsPermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        }
                    },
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

    var peerProfile by remember(chat.id) {
        mutableStateOf<HgApiClient.PeerProfileInfo?>(null)
    }
    LaunchedEffect(chat.id, showSecuritySheet) {
        peerProfile = apiClient.fetchPeerProfileForChat(chat.id, chat.title, chat.isGroup)
    }

    if (showSecuritySheet) {
        var safetyCode by remember(chat.id, currentUserId) {
            mutableStateOf("Đang tính mã xác minh khóa...")
        }
        LaunchedEffect(chat.id, currentUserId, showSecuritySheet) {
            safetyCode = apiClient.fetchChatSafetyFingerprint(chat.id, currentUserId)
        }
        val profile = peerProfile
        val effectiveOnline = profile?.online ?: chat.peerOnline
        val effectiveAvatar = profile?.avatarUrl.orEmpty()
        val effectiveUsername = profile?.username.orEmpty()
        val effectiveBio = profile?.bio.orEmpty()
        var heroAvatarBmp by remember(effectiveAvatar) { mutableStateOf<Bitmap?>(null) }

        LaunchedEffect(effectiveAvatar) {
            if (effectiveAvatar.isNotBlank()) {
                heroAvatarBmp = apiClient.loadMediaBitmap(effectiveAvatar)
            }
        }

        ModalBottomSheet(
            onDismissRequest = { showSecuritySheet = false },
            containerColor = HgSurfaceDark
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // NỬA TRÊN: Avatar lớn trên nền mờ (blur) + bấm mở trình xem ảnh toàn màn hình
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
                                    showSecuritySheet = false
                                    previewMediaKey = effectiveAvatar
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

                // NỬA DƯỚI: Tên, @username, Bio, Trạng thái, Tự hủy & Safety Fingerprint X25519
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
                                                    currentRetentionDays = days
                                                    statusIsSuccess = true
                                                    statusBanner = "Đã đặt tự hủy sau $label"
                                                } else {
                                                    statusIsSuccess = false
                                                    statusBanner = "Không thể cập nhật thời gian tự hủy"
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
                                        statusIsSuccess = true
                                        statusBanner = "Đã sao chép mã xác minh phiên"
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
                                        apiClient.trustChangedKeysForChat(chat.id)
                                        e2eeKeyChanged = false
                                        e2eeVerified = true
                                        scope.launch {
                                            apiClient.ensureChatE2eeReady(chat.id, forceResync = true)
                                            safetyCode = apiClient.fetchChatSafetyFingerprint(chat.id, currentUserId)
                                        }
                                        statusIsSuccess = true
                                        statusBanner = "Đã xác minh và tin cậy khóa thiết bị mới"
                                    }
                                ) {
                                    Text("Xác minh & Tin cậy khóa mới", color = HgAccentEmerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
            }
        }
    }

    previewMediaKey?.let { key ->
        Dialog(
            onDismissRequest = { previewMediaKey = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            var fullBmp by remember(key) { mutableStateOf<Bitmap?>(null) }
            var scale by remember(key) { mutableFloatStateOf(1f) }
            var offset by remember(key) { mutableStateOf(Offset.Zero) }

            LaunchedEffect(key, previewEncryptedMeta) {
                fullBmp = apiClient.loadMediaBitmap(key, chat.id, previewEncryptedMeta)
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
                            onClick = {
                                val ok = savePreviewBitmapToGallery(context, bmp)
                                statusIsSuccess = ok
                                statusBanner = if (ok) "Đã lưu ảnh vào thư viện" else "Không thể lưu ảnh"
                            },
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(HgSurfaceElevated.copy(alpha = 0.85f))
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = "Lưu ảnh", tint = HgPrimarySky)
                        }
                    }
                    IconButton(
                        onClick = { previewMediaKey = null },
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

    actionTargetMsg?.let { target ->
        ModalBottomSheet(
            onDismissRequest = { actionTargetMsg = null },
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
                        TextButton(
                            onClick = {
                                actionTargetMsg = null
                                scope.launch {
                                    val updated = apiClient.reactMessage(target.id, emo)
                                    if (updated != null) {
                                        messages = messages.map { if (it.id == target.id) it.copy(reactionsJson = updated) else it }
                                        socketRef?.sendJson(
                                            HgCryptoEngine.OP_EPHEMERAL,
                                            JSONObject().apply {
                                                put("type", "message_reacted")
                                                put("msg_id", target.id)
                                                put("reactions_json", updated)
                                            }
                                        )
                                    }
                                }
                            }
                        ) {
                            Text(emo, fontSize = 24.sp)
                        }
                    }
                }

                HorizontalDivider(color = HgBorderSubtle)

                TextButton(
                    onClick = {
                        replyTarget = target
                        editingTarget = null
                        actionTargetMsg = null
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null, tint = HgPrimarySky)
                        Spacer(Modifier.width(12.dp))
                        Text("Trả lời tin nhắn", color = HgTextPrimary, fontSize = 15.sp)
                    }
                }

                if (target.content.isNotBlank()) {
                    TextButton(
                        onClick = {
                            forwardTargetMsg = target
                            actionTargetMsg = null
                            scope.launch {
                                forwardChats = apiClient.fetchChats().filter { it.id != chat.id }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Rounded.Forward, contentDescription = null, tint = HgAccentEmerald)
                            Spacer(Modifier.width(12.dp))
                            Text("Chuyển tiếp tin nhắn", color = HgTextPrimary, fontSize = 15.sp)
                        }
                    }
                }

                if (target.senderId == currentUserId && target.msgType == "text") {
                    TextButton(
                        onClick = {
                            editingTarget = target
                            replyTarget = null
                            inputText = target.content
                            actionTargetMsg = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Edit, contentDescription = null, tint = HgPrimarySky)
                            Spacer(Modifier.width(12.dp))
                            Text("Chỉnh sửa tin nhắn", color = HgTextPrimary, fontSize = 15.sp)
                        }
                    }
                }

                TextButton(
                    onClick = {
                        actionTargetMsg = null
                        scope.launch {
                            val pinnedState = apiClient.pinMessage(target.id)
                            if (pinnedState != null) {
                                messages = messages.map { if (it.id == target.id) it.copy(isPinned = pinnedState) else it }
                                socketRef?.sendJson(
                                    HgCryptoEngine.OP_EPHEMERAL,
                                    JSONObject().apply {
                                        put("type", "message_pinned")
                                        put("msg_id", target.id)
                                        put("is_pinned", pinnedState)
                                    }
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.PushPin, contentDescription = null, tint = HgGoldAccent)
                        Spacer(Modifier.width(12.dp))
                        Text(if (target.isPinned == 1) "Bỏ ghim tin nhắn" else "Ghim tin nhắn", color = HgTextPrimary, fontSize = 15.sp)
                    }
                }

                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(target.content))
                        actionTargetMsg = null
                        statusIsSuccess = true
                        statusBanner = "Đã sao chép nội dung"
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = HgTextMuted)
                        Spacer(Modifier.width(12.dp))
                        Text("Sao chép nội dung", color = HgTextPrimary, fontSize = 15.sp)
                    }
                }

                if (target.senderId == currentUserId && target.msgType != "revoked") {
                    TextButton(
                        onClick = {
                            actionTargetMsg = null
                            scope.launch {
                                if (apiClient.deleteMessage(target.id)) {
                                    messages = messages.map {
                                        if (it.id == target.id) it.copy(msgType = "revoked", content = "Tin nhắn đã được thu hồi", mediaKey = "")
                                        else it
                                    }
                                    socketRef?.sendJson(
                                        HgCryptoEngine.OP_EPHEMERAL,
                                        JSONObject().apply {
                                            put("type", "message_deleted")
                                            put("msg_id", target.id)
                                        }
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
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

    forwardTargetMsg?.let { fwdMsg ->
        ModalBottomSheet(
            onDismissRequest = { forwardTargetMsg = null },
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
                                onClick = {
                                    forwardTargetMsg = null
                                    scope.launch {
                                        val sent = apiClient.sendTextMessage(
                                            chatId = targetChat.id,
                                            content = fwdMsg.content,
                                            msgType = if (fwdMsg.msgType == "location") "location" else "text"
                                        )
                                        statusIsSuccess = sent != null
                                        statusBanner = if (sent != null) "Đã chuyển tiếp tới ${targetChat.title}" else "Chuyển tiếp thất bại"
                                    }
                                },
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
}



private fun savePreviewBitmapToGallery(context: Context, bitmap: Bitmap): Boolean {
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

private fun parseCallMessage(raw: String): Triple<String, String, Boolean> {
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
private fun MessageBubbleItem(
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


private data class HgParsedLocation(
    val lat: Double,
    val lng: Double,
    val label: String,
    val coordsText: String
)

private fun parseHgLocationPayload(raw: String): HgParsedLocation? {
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


private fun saveDecryptedFileToDownloads(context: android.content.Context, srcFile: File): Boolean {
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
