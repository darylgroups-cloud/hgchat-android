package com.darylgroups.hgchat.ui.contacts

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.darylgroups.hgchat.BuildConfig
import com.darylgroups.hgchat.data.api.*
import com.darylgroups.hgchat.data.api.HgApiClient
import com.darylgroups.hgchat.data.model.UserMeProfile
import com.darylgroups.hgchat.data.model.UserSearchResult
import com.darylgroups.hgchat.ui.components.*
import com.darylgroups.hgchat.ui.profile.MyQrCodeDialog
import com.darylgroups.hgchat.ui.theme.*
import com.google.firebase.auth.FirebaseAuth
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrFriendScannerScreen(
    apiClient: HgApiClient,
    onBack: () -> Unit,
    onFriendRequestSent: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var modeTab by remember { mutableIntStateOf(1) }
    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var torchEnabled by remember { mutableStateOf(false) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }

    var manualInput by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<UserSearchResult>>(emptyList()) }
    var searchingUsers by remember { mutableStateOf(false) }
    var friendIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var outgoingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var incomingIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    var busyId by remember { mutableStateOf("") }
    var feedbackMsg by remember { mutableStateOf("") }
    var feedbackIsError by remember { mutableStateOf(false) }
    var lastScannedRaw by remember { mutableStateOf("") }

    var meProfile by remember { mutableStateOf<UserMeProfile?>(null) }
    var showMyQrDialog by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPerm = granted
    }

    fun reloadRelationships() {
        scope.launch {
            val b = apiClient.fetchContacts()
            friendIds = b.friends.map { it.userId }.toSet()
            outgoingIds = b.outgoing.map { it.userId }.toSet()
            incomingIds = b.incoming.map { it.userId }.toSet()
        }
    }

    LaunchedEffect(Unit) {
        reloadRelationships()
        meProfile = apiClient.fetchMe()
    }

    LaunchedEffect(modeTab) {
        if (modeTab == 0 && !hasCameraPerm) {
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(feedbackMsg) {
        if (feedbackMsg.isNotEmpty()) {
            delay(4000L)
            feedbackMsg = ""
        }
    }

    LaunchedEffect(manualInput) {
        val cleaned = extractHgFriendIdentifier(manualInput)
        if (cleaned.isEmpty()) {
            searchResults = emptyList()
            searchingUsers = false
            return@LaunchedEffect
        }
        searchingUsers = true
        delay(250L)
        searchResults = apiClient.searchUsers(cleaned)
        searchingUsers = false
    }

    fun sendRequestTo(targetIdOrHandle: String) {
        val cleaned = extractHgFriendIdentifier(targetIdOrHandle)
        if (cleaned.isBlank() || busyId.isNotEmpty()) return
        busyId = cleaned
        feedbackMsg = ""
        scope.launch {
            val res = apiClient.sendFriendRequest(cleaned)
            busyId = ""
            res.onSuccess { msg ->
                feedbackIsError = false
                feedbackMsg = msg.ifBlank { "Đã gửi lời mời kết bạn" }
                reloadRelationships()
                onFriendRequestSent()
            }.onFailure { err ->
                feedbackIsError = true
                feedbackMsg = err.message ?: "Không tìm thấy người dùng \"$cleaned\""
            }
        }
    }

    val galleryQrPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val image = InputImage.fromFilePath(context, uri)
            val opts = BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()
            val scanner = BarcodeScanning.getClient(opts)
            scanner.process(image)
                .addOnSuccessListener { barcodes ->
                    val raw = barcodes.firstOrNull()?.rawValue.orEmpty()
                    if (raw.isNotBlank()) {
                        sendRequestTo(raw)
                    } else {
                        feedbackIsError = true
                        feedbackMsg = "Không nhận diện được mã QR trong ảnh đã chọn"
                    }
                }
                .addOnFailureListener {
                    feedbackIsError = true
                    feedbackMsg = "Lỗi đọc ảnh mã QR"
                }
        }
    }

    HgLiquidSmokeBackground(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    HgCarbonHeaderSurface(
                        cornerRadius = 24.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = onBack) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Quay lại", tint = HgTextPrimary)
                                }
                                Text("Thêm bạn mới", color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.5.sp)
                            }
                            HgFrostedGlassSurface(
                                cornerRadius = 999.dp,
                                fillColor = Color(0x24FFFFFF),
                                onClick = { showMyQrDialog = true },
                                modifier = Modifier.padding(end = 6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = HgPearl, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Mã QR tôi", color = HgPearl, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                HgSegmentedControl(
                    options = listOf("Tìm @username / Tên", "Quét mã QR"),
                    selectedIndex = if (modeTab == 1) 0 else 1,
                    onSelect = { idx -> modeTab = if (idx == 0) 1 else 0 },
                    cornerRadius = 16.dp,
                    modifier = Modifier.fillMaxWidth()
                )

                if (feedbackMsg.isNotEmpty()) {
                    Surface(
                        color = if (feedbackIsError) HgDangerRose.copy(alpha = 0.16f) else HgAccentEmerald.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, if (feedbackIsError) HgDangerRose.copy(alpha = 0.35f) else HgAccentEmerald.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = feedbackMsg,
                            color = if (feedbackIsError) HgDangerRose else HgAccentEmerald,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }

                if (modeTab == 0) {
                    Surface(
                        color = Color.Black,
                        shape = RoundedCornerShape(24.dp),
                        border = BorderStroke(1.dp, HgCardBorderBrush),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        if (hasCameraPerm) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                CameraQrPreviewBox(
                                    lifecycleOwner = lifecycleOwner,
                                    onCameraReady = { cam -> cameraRef = cam },
                                    onQrDetected = { raw ->
                                        if (raw != lastScannedRaw && busyId.isEmpty()) {
                                            lastScannedRaw = raw
                                            sendRequestTo(raw)
                                        }
                                    }
                                )

                                AnimatedQrReticle(
                                    modifier = Modifier
                                        .size(230.dp)
                                        .align(Alignment.Center)
                                )

                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(Color.Black.copy(alpha = 0.72f))
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    HgFrostedGlassSurface(
                                        cornerRadius = 14.dp,
                                        fillColor = Color(0x28FFFFFF),
                                        onClick = {
                                            galleryQrPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                        }
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                                        ) {
                                            Icon(Icons.Rounded.Image, contentDescription = null, tint = HgPearl, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Chọn ảnh QR", color = HgTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }

                                    IconButton(
                                        onClick = {
                                            val nextTorch = !torchEnabled
                                            torchEnabled = nextTorch
                                            runCatching { cameraRef?.cameraControl?.enableTorch(nextTorch) }
                                        },
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(if (torchEnabled) HgPearl else Color(0x2EFFFFFF))
                                    ) {
                                        Icon(
                                            imageVector = if (torchEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                            contentDescription = "Đèn flash",
                                            tint = if (torchEnabled) Color(0xFF0A0C10) else Color.White
                                        )
                                    }
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = HgPearl, modifier = Modifier.size(42.dp))
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = "Cần quyền Camera để quét mã QR kết bạn trực tiếp",
                                    color = HgTextPrimary,
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(14.dp))
                                HgForgedPrimaryButton(
                                    text = "Cấp quyền Camera",
                                    onClick = { cameraPermLauncher.launch(Manifest.permission.CAMERA) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        galleryQrPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, HgBorderSubtle)
                                ) {
                                    Text("Hoặc chọn ảnh QR từ thư viện", color = HgTextPrimary)
                                }
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = manualInput,
                        onValueChange = { manualInput = it },
                        leadingIcon = {
                            Icon(Icons.Rounded.Search, contentDescription = null, tint = HgPlatinum, modifier = Modifier.size(20.dp))
                        },
                        placeholder = { Text("Nhập tên hiển thị, @username hoặc dán link QR...") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            if (searchResults.isEmpty() && manualInput.isNotBlank()) {
                                sendRequestTo(manualInput)
                            }
                        }),
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (manualInput.isNotEmpty()) {
                                    IconButton(onClick = { manualInput = "" }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Xóa", tint = HgTextMuted, modifier = Modifier.size(18.dp))
                                    }
                                }
                                IconButton(onClick = {
                                    val clipText = clipboard.getText()?.text.orEmpty()
                                    if (clipText.isNotBlank()) manualInput = clipText.trim()
                                }) {
                                    Icon(Icons.Rounded.ContentPaste, contentDescription = "Dán", tint = HgPearl, modifier = Modifier.size(19.dp))
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                        colors = hgFrostedFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (searchingUsers) {
                        Box(modifier = Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = HgPearl, modifier = Modifier.size(26.dp))
                        }
                    } else if (manualInput.trim().isEmpty()) {
                        HgFrostedGlassSurface(
                            cornerRadius = 22.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("Tìm người dùng HG CHAT", color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text(
                                    text = "Gõ tên hoặc @username (ví dụ: @minhanh) để tìm kiếm trên hệ thống và gửi lời mời kết bạn ngay.",
                                    color = HgTextMuted,
                                    fontSize = 12.5.sp
                                )
                            }
                        }
                    } else if (searchResults.isEmpty()) {
                        HgFrostedGlassSurface(
                            cornerRadius = 22.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "Không tìm thấy người dùng khớp với \"${manualInput.trim()}\"",
                                    color = HgTextMuted,
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center
                                )
                                HgForgedPrimaryButton(
                                    text = "Thử gửi kết bạn trực tiếp",
                                    leadingIcon = Icons.Rounded.PersonAdd,
                                    enabled = busyId.isEmpty(),
                                    onClick = { sendRequestTo(manualInput) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(searchResults, key = { it.userId }) { user ->
                                val uColor = hgAvatarColor(user.displayName)
                                val uInit = user.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
                                val isFriend = user.userId in friendIds
                                val isOutgoing = user.userId in outgoingIds
                                val isIncoming = user.userId in incomingIds

                                HgFrostedGlassSurface(
                                    cornerRadius = 20.dp,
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
                                                .size(46.dp)
                                                .clip(CircleShape)
                                                .background(Color.White.copy(alpha = 0.09f))
                                                .border(1.dp, uColor.copy(alpha = 0.45f), CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(uInit, color = HgPearl, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = user.displayName.ifBlank { user.username },
                                                color = HgTextPrimary,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 15.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (user.username.isNotBlank()) {
                                                Text(
                                                    text = if (user.username.startsWith("@")) user.username else "@${user.username}",
                                                    color = HgPlatinum,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                        when {
                                            isFriend -> {
                                                Surface(
                                                    color = HgAccentEmerald.copy(alpha = 0.16f),
                                                    shape = RoundedCornerShape(12.dp)
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                    ) {
                                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = HgAccentEmerald, modifier = Modifier.size(14.dp))
                                                        Spacer(Modifier.width(4.dp))
                                                        Text("Bạn bè", color = HgAccentEmerald, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                                    }
                                                }
                                            }
                                            isOutgoing -> {
                                                Surface(
                                                    color = Color.White.copy(alpha = 0.08f),
                                                    shape = RoundedCornerShape(12.dp)
                                                ) {
                                                    Text(
                                                        text = "Đã gửi",
                                                        color = HgTextMuted,
                                                        fontSize = 12.sp,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                    )
                                                }
                                            }
                                            isIncoming -> {
                                                HgForgedSurface(
                                                    cornerRadius = 12.dp,
                                                    enabled = busyId != user.userId,
                                                    onClick = {
                                                        busyId = user.userId
                                                        scope.launch {
                                                            apiClient.respondFriendRequest(user.userId, "accept").onSuccess { msg ->
                                                                feedbackIsError = false
                                                                feedbackMsg = msg
                                                                reloadRelationships()
                                                                onFriendRequestSent()
                                                            }
                                                            busyId = ""
                                                        }
                                                    }
                                                ) {
                                                    Text(
                                                        text = "Đồng ý",
                                                        color = Color.White,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                                    )
                                                }
                                            }
                                            else -> {
                                                HgForgedSurface(
                                                    cornerRadius = 12.dp,
                                                    enabled = busyId != user.userId,
                                                    onClick = { sendRequestTo(user.userId) }
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                                    ) {
                                                        Icon(Icons.Rounded.PersonAdd, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                                        Spacer(Modifier.width(5.dp))
                                                        Text("Kết bạn", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMyQrDialog) {
        val fbUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
        val rawHandle = meProfile?.username?.trim().orEmpty().removePrefix("@").ifBlank { fbUid.take(10) }
        val payload = "${BuildConfig.BASE_URL}/?add=@$rawHandle"
        MyQrCodeDialog(
            displayName = meProfile?.displayName.orEmpty().ifBlank { "HG CHAT" },
            cleanHandle = rawHandle,
            qrPayload = payload,
            onDismiss = { showMyQrDialog = false },
            onNotice = { msg -> feedbackIsError = false; feedbackMsg = msg }
        )
    }
}

@Composable
private fun AnimatedQrReticle(modifier: Modifier = Modifier) {
    val infinite = rememberInfiniteTransition(label = "qr_laser")
    val progress by infinite.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "laser_y"
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val corner = 30.dp.toPx()
        val stroke = 3.5.dp.toPx()
        val bracketColor = Color(0xFFF5F7FA)

        drawLine(bracketColor, Offset(0f, 0f), Offset(corner, 0f), stroke, StrokeCap.Round)
        drawLine(bracketColor, Offset(0f, 0f), Offset(0f, corner), stroke, StrokeCap.Round)

        drawLine(bracketColor, Offset(w - corner, 0f), Offset(w, 0f), stroke, StrokeCap.Round)
        drawLine(bracketColor, Offset(w, 0f), Offset(w, corner), stroke, StrokeCap.Round)

        drawLine(bracketColor, Offset(0f, h - corner), Offset(0f, h), stroke, StrokeCap.Round)
        drawLine(bracketColor, Offset(0f, h), Offset(corner, h), stroke, StrokeCap.Round)

        drawLine(bracketColor, Offset(w - corner, h), Offset(w, h), stroke, StrokeCap.Round)
        drawLine(bracketColor, Offset(w, h - corner), Offset(w, h), stroke, StrokeCap.Round)

        val y = h * progress
        drawLine(
            brush = Brush.horizontalGradient(
                listOf(Color.Transparent, Color(0xFFD8DEE8), Color.White, Color(0xFFD8DEE8), Color.Transparent)
            ),
            start = Offset(14.dp.toPx(), y),
            end = Offset(w - 14.dp.toPx(), y),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun CameraQrPreviewBox(
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    onCameraReady: (Camera) -> Unit,
    onQrDetected: (String) -> Unit
) {
    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember {
        val opts = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        BarcodeScanning.getClient(opts)
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { scanner.close() }
            runCatching { executor.shutdown() }
        }
    }

    AndroidView(
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
            cameraProviderFuture.addListener({
                runCatching {
                    val cameraProvider = cameraProviderFuture.get()
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setTargetResolution(Size(1280, 720))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysis.setAnalyzer(executor) { imageProxy ->
                        val mediaImage = imageProxy.image
                        if (mediaImage != null) {
                            val inputImg = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                            scanner.process(inputImg)
                                .addOnSuccessListener { barcodes ->
                                    val raw = barcodes.firstOrNull()?.rawValue.orEmpty()
                                    if (raw.isNotBlank()) onQrDetected(raw)
                                }
                                .addOnCompleteListener {
                                    imageProxy.close()
                                }
                        } else {
                            imageProxy.close()
                        }
                    }

                    cameraProvider.unbindAll()
                    val cam = cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis
                    )
                    onCameraReady(cam)
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
        modifier = Modifier.fillMaxSize()
    )
}

private fun extractHgFriendIdentifier(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.startsWith("hgchat://")) {
        runCatching {
            val uri = Uri.parse(trimmed)
            val addParam = (uri.getQueryParameter("add") ?: uri.getQueryParameter("u") ?: uri.getQueryParameter("username"))?.trim().orEmpty()
            if (addParam.isNotEmpty()) return addParam
            val lastSeg = uri.lastPathSegment?.trim().orEmpty()
            if (lastSeg.isNotEmpty() && lastSeg != "add") return lastSeg
        }
    }
    return trimmed
}
