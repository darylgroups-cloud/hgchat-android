package com.darylgroups.hgchat.ui.chat
import com.darylgroups.hgchat.crypto.HgZeroKnowledgeE2ee
import com.darylgroups.hgchat.data.local.HgLocalSearchStore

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
import androidx.compose.material.icons.rounded.Search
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
import com.darylgroups.hgchat.ui.components.*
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
    var showLocalSearch by remember { mutableStateOf(false) }
    var localSearchQuery by remember { mutableStateOf("") }
    var searchAllRooms by remember { mutableStateOf(false) }
    var localSearchHits by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var searchingLocal by remember { mutableStateOf(false) }

    val searchContext = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(chat.id, messages) {
        if (messages.isNotEmpty()) {
            HgLocalSearchStore.indexMessages(searchContext, messages)
        }
    }

    LaunchedEffect(showLocalSearch, localSearchQuery, searchAllRooms, chat.id, messages.size) {
        if (!showLocalSearch) return@LaunchedEffect
        val q = localSearchQuery.trim()
        if (q.isEmpty()) {
            localSearchHits = emptyList()
            searchingLocal = false
            return@LaunchedEffect
        }
        searchingLocal = true
        val merged = LinkedHashMap<String, ChatMessage>()
        if (!searchAllRooms) {
            messages.filter {
                (it.msgType == "text" || it.msgType == "file") &&
                    HgLocalSearchStore.matchesNormalizedQuery(it.content, q)
            }.sortedByDescending { it.createdAt }.forEach { merged[it.id] = it }
        }
        val dbHits = HgLocalSearchStore.searchMessages(
            context = searchContext,
            query = q,
            chatId = if (searchAllRooms) null else chat.id,
            limit = 60
        )
        for (item in dbHits) {
            if (!merged.containsKey(item.id)) merged[item.id] = item
        }
        localSearchHits = merged.values.sortedByDescending { it.createdAt }
        searchingLocal = false
    }
    var loadingHistory by remember { mutableStateOf(true) }
    var loadingOlder by remember(chat.id) { mutableStateOf(false) }
    var hasMoreHistory by remember(chat.id) { mutableStateOf(true) }
    var currentRetentionDays by remember(chat.id, chat.retentionDays) { mutableIntStateOf(chat.retentionDays) }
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
                        val sDev = pkt.optString("sender_device_id")
                        val isOther = if (sDev.isNotBlank()) sDev != apiClient.currentDeviceId() else pkt.optString("sender_id") != currentUserId
                        if (isOther) {
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val synced = apiClient.respondToPeerKeyRequest(chat.id)
                                if (synced) {
                                    socketRef?.sendJson(
                                        HgCryptoEngine.OP_EPHEMERAL,
                                        org.json.JSONObject()
                                            .put("type", "e2ee_key_updated")
                                            .put("chat_id", chat.id)
                                            .put("sender_device_id", apiClient.currentDeviceId())
                                    )
                                }
                            }
                        }
                    }
                    "e2ee_key_updated" -> {
                        val sDev = pkt.optString("sender_device_id")
                        val isOther = if (sDev.isNotBlank()) sDev != apiClient.currentDeviceId() else pkt.optString("sender_id") != currentUserId
                        if (isOther) {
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
                } else if (ev == "e2ee_key_request" && targetChatId == chat.id) {
                    val sDev = pkt.optString("sender_device_id")
                    val isOther = if (sDev.isNotBlank()) sDev != apiClient.currentDeviceId() else pkt.optString("sender_id") != currentUserId
                    if (isOther) {
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            apiClient.respondToPeerKeyRequest(chat.id)
                        }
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

    HgLiquidSmokeBackground(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Header phòng chat: Kính khói trắng thuần (không dính vân carbon dưới chữ nhỏ)
                HgFrostedGlassSurface(
                    cornerRadius = 24.dp,
                    fillColor = Color(0xD915181F),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Quay lại", tint = HgTextPrimary)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { showSecuritySheet = true }
                        ) {
                            Box(modifier = Modifier.size(40.dp)) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.10f))
                                        .border(1.dp, avatarColor.copy(alpha = 0.5f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(initial, color = HgPearl, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                }
                                if (chat.peerOnline) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .align(Alignment.BottomEnd)
                                            .clip(CircleShape)
                                            .background(HgBgDark)
                                            .padding(1.5.dp)
                                            .clip(CircleShape)
                                            .background(HgAccentEmerald)
                                    )
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = chat.title,
                                        color = HgTextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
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
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                            )
                                        }
                                    } else if (e2eeVerified) {
                                        Spacer(Modifier.width(6.dp))
                                        Surface(
                                            color = HgAccentEmerald.copy(alpha = 0.16f),
                                            shape = CircleShape,
                                            border = BorderStroke(1.dp, HgAccentEmerald.copy(alpha = 0.42f))
                                        ) {
                                            Text(
                                                text = "E2EE",
                                                color = HgAccentEmerald,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                            )
                                        }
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

                        Spacer(Modifier.width(6.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showLocalSearch = !showLocalSearch
                                    if (!showLocalSearch) localSearchQuery = ""
                                },
                                shape = CircleShape,
                                color = if (showLocalSearch) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.10f),
                                border = BorderStroke(1.dp, if (showLocalSearch) Color.White.copy(alpha = 0.65f) else HgBorderSubtle),
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        if (showLocalSearch) Icons.Rounded.Close else Icons.Rounded.Search,
                                        contentDescription = "Tìm tin nhắn cục bộ",
                                        tint = HgPearl,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onStartCall(chat.id, false)
                                },
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.10f),
                                border = BorderStroke(1.dp, HgBorderSubtle),
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Call, contentDescription = "Gọi thoại", tint = HgAccentEmerald, modifier = Modifier.size(18.dp))
                                }
                            }
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onStartCall(chat.id, true)
                                },
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.10f),
                                border = BorderStroke(1.dp, HgBorderSubtle),
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Videocam, contentDescription = "Gọi video", tint = HgPearl, modifier = Modifier.size(19.dp))
                                }
                            }
                        }
                    }
                }

                if (showLocalSearch) {
                    HgFrostedGlassSurface(
                        cornerRadius = 22.dp,
                        fillColor = Color(0xE014171E),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = localSearchQuery,
                                onValueChange = { localSearchQuery = it },
                                singleLine = true,
                                placeholder = { Text("Tìm tin nhắn (có dấu hoặc không dấu)...", fontSize = 13.sp) },
                                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = HgPlatinum, modifier = Modifier.size(18.dp)) },
                                trailingIcon = {
                                    if (localSearchQuery.isNotEmpty()) {
                                        IconButton(onClick = { localSearchQuery = "" }) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Xóa", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = hgFrostedFieldColors(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            HgSegmentedControl(
                                options = listOf("Phòng này", "Tất cả phòng (SQLCipher)"),
                                selectedIndex = if (searchAllRooms) 1 else 0,
                                onSelect = { searchAllRooms = (it == 1) },
                                cornerRadius = 13.dp,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (localSearchQuery.isNotBlank()) {
                                if (searchingLocal && localSearchHits.isEmpty()) {
                                    Text("Đang tìm trong kho tin nhắn cục bộ...", color = HgTextMuted, fontSize = 12.sp)
                                } else if (localSearchHits.isEmpty()) {
                                    Text("Không tìm thấy tin nhắn nào khớp từ khóa.", color = HgTextMuted, fontSize = 12.sp)
                                } else {
                                    Text(
                                        "Tìm thấy ${localSearchHits.size} kết quả",
                                        color = HgAccentEmerald,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    LazyColumn(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 210.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        items(localSearchHits, key = { "srch_${it.id}" }) { hit ->
                                            Surface(
                                                onClick = {
                                                    if (hit.chatId == chat.id) {
                                                        val idx = messages.indexOfFirst { it.id == hit.id }
                                                        if (idx >= 0) {
                                                            scope.launch {
                                                                runCatching { listState.animateScrollToItem((messages.size - 1 - idx).coerceAtLeast(0)) }
                                                            }
                                                            showLocalSearch = false
                                                        }
                                                    }
                                                },
                                                color = HgGlassInputFill,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, HgBorderSubtle),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                                    Text(
                                                        text = if (hit.senderId == currentUserId) "Bạn" else hit.senderName.ifBlank { "Thành viên" },
                                                        color = HgPearl,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                    Text(
                                                        text = hit.content,
                                                        color = HgTextPrimary,
                                                        fontSize = 13.sp,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (pinnedMessage != null) {
                    HgFrostedGlassSurface(
                        cornerRadius = 16.dp,
                        fillColor = Color(0xCC1B1F27),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.PushPin, contentDescription = null, tint = HgPearl, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Ghim: ${pinnedMessage.content}",
                                color = HgTextPrimary,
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
            // Thanh nhập tin nhắn (Composer): Đảo kính khói trắng thuần nổi bo góc 26dp
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                HgFrostedGlassSurface(
                    cornerRadius = 26.dp,
                    fillColor = Color(0xDF14171E),
                    modifier = Modifier.fillMaxWidth()
                ) {
                Column {
                    if (activeUploadId != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color.White.copy(alpha = 0.06f))
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = uploadLabel.ifBlank { "Đang tải tệp lên..." },
                                    color = HgPearl,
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
                                color = HgPearl,
                                trackColor = Color.White.copy(alpha = 0.16f),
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
                                .background(Color.White.copy(alpha = 0.06f))
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (editingTarget != null) Icons.Rounded.Edit else Icons.AutoMirrored.Rounded.Reply,
                                contentDescription = null,
                                tint = HgPearl,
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
                                                .background(HgPearl)
                                        )
                                    }
                                }
                            }
                            HgForgedSurface(
                                cornerRadius = 999.dp,
                                onClick = { stopVoiceRecording(send = true) },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Gửi ghi âm", tint = Color.White, modifier = Modifier.size(19.dp))
                                }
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
                                color = Color.White.copy(alpha = 0.10f),
                                border = BorderStroke(1.dp, HgBorderSubtle),
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Add, contentDescription = "Đính kèm", tint = HgPearl, modifier = Modifier.size(22.dp))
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
                                shape = RoundedCornerShape(22.dp),
                                colors = hgFrostedFieldColors(),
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
                                    color = Color.White.copy(alpha = 0.10f),
                                    border = BorderStroke(1.dp, HgBorderSubtle),
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.Mic, contentDescription = "Ghi âm", tint = HgPearl, modifier = Modifier.size(20.dp))
                                    }
                                }
                            } else {
                                // Nút Gửi chính: carbon1 Forged Carbon (.hg-btn-primary)
                                HgForgedSurface(
                                    cornerRadius = 999.dp,
                                    onClick = {
                                        val text = inputText.trim()
                                        if (text.isEmpty() || sending) return@HgForgedSurface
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
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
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
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (loadingHistory && messages.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = HgPearl, modifier = Modifier.size(28.dp))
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
                            HgFrostedGlassSurface(
                                cornerRadius = 999.dp,
                                fillColor = Color(0xC214171D),
                                onClick = { showSecuritySheet = true }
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
    }

    if (showAttachMenu) {
        ChatAttachMenuSheet(
            onDismiss = { showAttachMenu = false },
            onPickCamera = {
                showAttachMenu = false
                val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                if (hasCam) cameraCaptureLauncher.launch(null)
                else cameraPermLauncher.launch(Manifest.permission.CAMERA)
            },
            onPickMedia = {
                showAttachMenu = false
                mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
            },
            onPickFile = {
                showAttachMenu = false
                filePicker.launch(arrayOf("*/*"))
            },
            onShareGps = {
                showAttachMenu = false
                if (!apiClient.isGpsShareAllowed()) {
                    statusIsSuccess = false
                    statusBanner = "Tính năng chia sẻ vị trí GPS đang tắt trong Cài đặt bảo mật"
                } else {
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
                }
            }
        )
    }

    var peerProfile by remember(chat.id) {
        mutableStateOf<HgApiClient.PeerProfileInfo?>(null)
    }
    LaunchedEffect(chat.id, showSecuritySheet) {
        peerProfile = apiClient.fetchPeerProfileForChat(chat.id, chat.title, chat.isGroup)
    }

    if (showSecuritySheet) {
        ChatSecurityInfoSheet(
            chat = chat,
            currentUserId = currentUserId,
            apiClient = apiClient,
            avatarColor = avatarColor,
            initial = initial,
            peerProfile = peerProfile,
            currentRetentionDays = currentRetentionDays,
            e2eeKeyChanged = e2eeKeyChanged,
            onDismiss = { showSecuritySheet = false },
            onPreviewAvatar = { avatarKey -> previewMediaKey = avatarKey },
            onRetentionUpdated = { days -> currentRetentionDays = days },
            onTrustChangedKeys = {
                apiClient.trustChangedKeysForChat(chat.id)
                e2eeKeyChanged = false
                e2eeVerified = true
                scope.launch {
                    apiClient.ensureChatE2eeReady(chat.id, forceResync = true)
                }
                statusIsSuccess = true
                statusBanner = "Đã xác minh và tin cậy khóa thiết bị mới"
            },
            onStatusMessage = { ok, msg ->
                statusIsSuccess = ok
                statusBanner = msg
            }
        )
    }

    previewMediaKey?.let { key ->
        ChatImagePreviewDialog(
            mediaKey = key,
            chatId = chat.id,
            encryptedMeta = previewEncryptedMeta,
            apiClient = apiClient,
            onDismiss = { previewMediaKey = null },
            onSaveResult = { ok ->
                statusIsSuccess = ok
                statusBanner = if (ok) "Đã lưu ảnh vào thư viện" else "Không thể lưu ảnh"
            }
        )
    }

    actionTargetMsg?.let { target ->
        ChatMessageActionSheet(
            target = target,
            currentUserId = currentUserId,
            onDismiss = { actionTargetMsg = null },
            onReact = { emo ->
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
            },
            onReply = {
                replyTarget = target
                editingTarget = null
                actionTargetMsg = null
            },
            onForward = {
                forwardTargetMsg = target
                actionTargetMsg = null
                scope.launch {
                    forwardChats = apiClient.fetchChats().filter { it.id != chat.id }
                }
            },
            onEdit = {
                editingTarget = target
                replyTarget = null
                inputText = target.content
                actionTargetMsg = null
            },
            onTogglePin = {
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
            onCopy = {
                clipboard.setText(AnnotatedString(target.content))
                actionTargetMsg = null
                statusIsSuccess = true
                statusBanner = "Đã sao chép nội dung"
            },
            onDelete = {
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
            }
        )
    }

    forwardTargetMsg?.let { fwdMsg ->
        ChatForwardMessageSheet(
            forwardChats = forwardChats,
            onDismiss = { forwardTargetMsg = null },
            onSelectChat = { targetChat ->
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
            }
        )
    }
}
