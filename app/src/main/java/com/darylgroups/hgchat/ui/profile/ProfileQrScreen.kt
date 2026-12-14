package com.darylgroups.hgchat.ui.profile

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.darylgroups.hgchat.BuildConfig
import com.darylgroups.hgchat.R
import com.darylgroups.hgchat.data.api.*
import com.darylgroups.hgchat.data.api.AccountSecurityBundle
import com.darylgroups.hgchat.data.api.HgApiClient
import com.darylgroups.hgchat.data.model.UserMeProfile
import com.darylgroups.hgchat.security.EncryptedTokenStore
import com.darylgroups.hgchat.ui.components.*
import com.darylgroups.hgchat.ui.theme.*
import com.google.firebase.auth.FirebaseAuth
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Composable
fun ProfileQrScreen(
    initialProfile: UserMeProfile?,
    apiClient: HgApiClient,
    onOpenSettings: () -> Unit,
    onProfileUpdated: (UserMeProfile) -> Unit,
    onLogout: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { EncryptedTokenStore(context) }
    val fbUser = remember { FirebaseAuth.getInstance().currentUser }

    var bundle by remember { mutableStateOf<AccountSecurityBundle?>(null) }
    var displayName by remember { mutableStateOf(initialProfile?.displayName ?: fbUser?.displayName.orEmpty()) }
    var username by remember { mutableStateOf(initialProfile?.username.orEmpty().removePrefix("@")) }
    var bio by remember { mutableStateOf(initialProfile?.bio.orEmpty()) }
    var avatarUrl by remember { mutableStateOf(initialProfile?.avatarUrl.orEmpty()) }
    var avatarBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var uploadingAvatar by remember { mutableStateOf(false) }

    var editingProfile by remember { mutableStateOf(false) }
    var showQrDialog by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }

    var retentionDays by remember { mutableIntStateOf(initialProfile?.retentionDays ?: 29) }
    var gpsEnabled by remember { mutableStateOf(store.isGpsShareEnabled()) }

    LaunchedEffect(Unit) {
        val loaded = apiClient.fetchAccountSecurityBundle()
        if (loaded != null) {
            bundle = loaded
            displayName = loaded.profile.displayName.ifBlank { fbUser?.displayName.orEmpty() }
            username = loaded.profile.username.removePrefix("@")
            bio = loaded.profile.bio
            avatarUrl = loaded.profile.avatarUrl
            retentionDays = loaded.retentionDays
            onProfileUpdated(loaded.profile)
        }
    }

    LaunchedEffect(avatarUrl) {
        if (avatarUrl.isNotBlank()) {
            avatarBitmap = apiClient.loadAvatarBitmap(avatarUrl)
        }
    }

    LaunchedEffect(notice) {
        if (notice.isNotEmpty()) {
            delay(3200L)
            notice = ""
        }
    }

    val avatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null || uploadingAvatar) return@rememberLauncherForActivityResult
        uploadingAvatar = true
        scope.launch {
            val jpegBytes = prepareAvatarJpegBytes(context, uri)
            if (jpegBytes == null) {
                uploadingAvatar = false
                notice = "Không đọc được ảnh đã chọn"
                return@launch
            }
            val localPreview = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
            if (localPreview != null) avatarBitmap = localPreview

            val res = apiClient.uploadAvatar(jpegBytes)
            uploadingAvatar = false
            res.onSuccess { newUrl ->
                avatarUrl = newUrl
                notice = "Đã cập nhật ảnh đại diện"
                onProfileUpdated(
                    UserMeProfile(
                        id = bundle?.profile?.id ?: fbUser?.uid.orEmpty(),
                        username = username.trim(),
                        displayName = displayName.trim(),
                        email = bundle?.profile?.email ?: fbUser?.email.orEmpty(),
                        bio = bio.trim(),
                        retentionDays = retentionDays,
                        avatarUrl = newUrl
                    )
                )
            }.onFailure { err ->
                notice = err.message ?: "Lỗi tải ảnh đại diện"
            }
        }
    }

    val effectiveEmail = bundle?.profile?.email?.ifBlank { fbUser?.email.orEmpty() }
        ?: initialProfile?.email?.ifBlank { fbUser?.email.orEmpty() }
        ?: fbUser?.email.orEmpty()
    val effectiveId = bundle?.profile?.id?.ifBlank { fbUser?.uid.orEmpty() }
        ?: initialProfile?.id?.ifBlank { fbUser?.uid.orEmpty() }
        ?: fbUser?.uid.orEmpty()
    val cleanHandle = username.trim().removePrefix("@").ifBlank { effectiveId.take(10) }
    val qrPayload = remember(cleanHandle) {
        "${BuildConfig.BASE_URL}/?add=@$cleanHandle"
    }
    val initialChar = displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
    val fieldColors = hgFrostedFieldColors()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Card Hồ sơ: Kính khói trắng thuần (không dính vân carbon dưới chữ nhỏ)
        HgFrostedGlassSurface(
            cornerRadius = 24.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(74.dp)
                            .clickable(enabled = !uploadingAvatar) {
                                avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.10f))
                                .border(1.5.dp, HgGoldBorderBrush, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            val bmp = avatarBitmap
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Ảnh đại diện",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Text(initialChar, color = HgPearl, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp)
                            }
                            if (uploadingAvatar) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.5f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(color = HgPearl, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .align(Alignment.BottomEnd)
                                .clip(CircleShape)
                                .background(HgPearl)
                                .border(1.5.dp, HgBgDark, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.CameraAlt, contentDescription = "Đổi ảnh", tint = Color(0xFF0A0C10), modifier = Modifier.size(13.dp))
                        }
                    }

                    Spacer(Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                text = displayName.ifBlank { "Thành viên HG CHAT" },
                                color = HgTextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = HgAccentEmerald, modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = "@$cleanHandle",
                            color = HgPlatinum,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = bio.trim().ifBlank { "Chưa có lời giới thiệu" },
                            color = if (bio.isNotBlank()) HgTextPrimary.copy(alpha = 0.88f) else HgTextMuted,
                            fontStyle = if (bio.isBlank()) FontStyle.Italic else FontStyle.Normal,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (effectiveEmail.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = effectiveEmail,
                                color = HgTextMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Nút Primary: carbon1 Forged Carbon
                    HgForgedPrimaryButton(
                        text = "Mã QR của tôi",
                        leadingIcon = Icons.Rounded.QrCode2,
                        onClick = { showQrDialog = true },
                        height = 44.dp,
                        cornerRadius = 14.dp,
                        modifier = Modifier.weight(1f)
                    )

                    // Nút Secondary: Kính khói trắng thuần
                    HgFrostedGlassSurface(
                        cornerRadius = 14.dp,
                        fillColor = if (editingProfile) Color(0x33FFFFFF) else Color(0x1EFFFFFF),
                        onClick = { editingProfile = !editingProfile },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = null, tint = HgPearl, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (editingProfile) "Đóng sửa" else "Sửa hồ sơ",
                                color = HgTextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = editingProfile) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HorizontalDivider(color = HgBorderSubtle)
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            label = { Text("Tên hiển thị") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it.lowercase().filter { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '.' } },
                            label = { Text("Tên định danh (username)") },
                            prefix = { Text("@", color = HgPlatinum) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = bio,
                            onValueChange = { bio = it.take(140) },
                            label = { Text("Giới thiệu ngắn (Bio)") },
                            maxLines = 3,
                            shape = RoundedCornerShape(14.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        HgForgedPrimaryButton(
                            text = if (saving) "Đang lưu..." else "Lưu thay đổi hồ sơ",
                            leadingIcon = Icons.Rounded.Check,
                            enabled = !saving,
                            busy = saving,
                            onClick = {
                                if (saving) return@HgForgedPrimaryButton
                                saving = true
                                scope.launch {
                                    val cleanUser = username.trim().removePrefix("@")
                                    val res = apiClient.updateProfileAndSettings(
                                        displayName = displayName,
                                        username = cleanUser,
                                        bio = bio
                                    )
                                    saving = false
                                    res.onSuccess { msg ->
                                        notice = msg
                                        editingProfile = false
                                        onProfileUpdated(
                                            UserMeProfile(
                                                id = effectiveId,
                                                username = cleanUser,
                                                displayName = displayName.trim(),
                                                email = effectiveEmail,
                                                bio = bio.trim(),
                                                retentionDays = retentionDays,
                                                avatarUrl = avatarUrl
                                            )
                                        )
                                    }.onFailure { err ->
                                        notice = err.message ?: "Lỗi cập nhật hồ sơ"
                                    }
                                }
                            },
                            height = 46.dp,
                            cornerRadius = 14.dp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        if (notice.isNotEmpty()) {
            Surface(
                color = HgAccentEmerald.copy(alpha = 0.16f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, HgAccentEmerald.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = notice,
                    color = HgAccentEmerald,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }

        HgFrostedGlassSurface(
            cornerRadius = 22.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.10f))
                                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = HgPearl, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Chia sẻ vị trí GPS nhanh", color = HgTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("Bật gửi tọa độ trong phòng chat", color = HgTextMuted, fontSize = 11.sp)
                        }
                    }
                    // Công tắc Ngọc trai phát sáng dịu + hạt đen carbon
                    HgPearlSwitch(
                        checked = gpsEnabled,
                        onCheckedChange = { next ->
                            gpsEnabled = next
                            store.setGpsShareEnabled(next)
                            notice = if (next) "Đã bật chia sẻ vị trí GPS" else "Đã tắt chia sẻ vị trí GPS"
                        }
                    )
                }

                HorizontalDivider(color = HgBorderSubtle)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        color = HgGlassInputFill,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, HgBorderSubtle),
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, tint = HgPearl, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("Tự hủy tin", color = HgTextMuted, fontSize = 11.sp)
                                Text("$retentionDays ngày", color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }

                    Surface(
                        color = HgGlassInputFill,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, HgBorderSubtle),
                        modifier = Modifier.weight(1f)
                    ) {
                        val twoFaOn = bundle?.twoFaEnabled == true
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.Fingerprint,
                                contentDescription = null,
                                tint = if (twoFaOn) HgAccentEmerald else HgTextMuted,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("Bảo mật 2FA", color = HgTextMuted, fontSize = 11.sp)
                                Text(
                                    text = if (twoFaOn) "Đang bật" else "Chưa bật",
                                    color = if (twoFaOn) HgAccentEmerald else HgTextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        HgFrostedGlassSurface(
            cornerRadius = 22.dp,
            fillColor = Color(0xCC191C24),
            onClick = onOpenSettings,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = HgPearl, modifier = Modifier.size(21.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cài đặt, Quyền riêng tư & Bảo mật",
                        color = HgTextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = "Khóa vân tay, PIN 6 số, 2FA, tự hủy tin nhắn & thiết bị",
                        color = HgTextMuted,
                        fontSize = 11.sp
                    )
                }
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = HgPlatinum)
            }
        }

        Button(
            onClick = { showLogoutConfirm = true },
            colors = ButtonDefaults.buttonColors(containerColor = HgDangerRose.copy(alpha = 0.14f)),
            border = BorderStroke(1.dp, HgDangerRose.copy(alpha = 0.35f)),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, tint = HgDangerRose, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text("Đăng xuất khỏi thiết bị này", color = HgDangerRose, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        Spacer(Modifier.height(12.dp))
    }

    if (showQrDialog) {
        MyQrCodeDialog(
            displayName = displayName.ifBlank { "HG CHAT" },
            cleanHandle = cleanHandle,
            qrPayload = qrPayload,
            onDismiss = { showQrDialog = false },
            onNotice = { msg -> notice = msg }
        )
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            containerColor = HgSurfaceSolid,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Đăng xuất HG CHAT?", color = HgTextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Bạn sẽ ngừng nhận cuộc gọi và thông báo tin nhắn trên thiết bị này cho đến khi đăng nhập lại.",
                    color = HgTextMuted,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showLogoutConfirm = false
                    onLogout()
                }) {
                    Text("Đăng xuất", color = HgDangerRose, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
                    Text("Hủy", color = HgTextPrimary)
                }
            }
        )
    }
}

@Composable
fun MyQrCodeDialog(
    displayName: String,
    cleanHandle: String,
    qrPayload: String,
    onDismiss: () -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val qrBitmap = remember(qrPayload) { generateBrandedQrBitmap(context, qrPayload, 560) }

    Dialog(onDismissRequest = onDismiss) {
        // Vỏ Modal: carbon4 Brushed Titanium dưới kính khói trắng (.hg-modal-surface)
        HgTitaniumSurface(
            cornerRadius = 28.dp,
            titaniumAlpha = 0.18f,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = displayName,
                    color = HgTextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "@$cleanHandle",
                    color = HgPlatinum,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(14.dp))
                if (qrBitmap != null) {
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(2.dp, HgGoldBorderBrush),
                        shadowElevation = 10.dp,
                        modifier = Modifier.size(216.dp)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Mã QR cá nhân",
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Đưa mã này cho bạn bè quét để kết bạn ngay",
                    color = HgTextMuted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(qrPayload))
                            onNotice("Đã sao chép liên kết kết bạn")
                            onDismiss()
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, HgBorderSubtle),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = HgPearl, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sao chép", color = HgTextPrimary, fontSize = 11.sp, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = {
                            if (qrBitmap != null && saveQrToGallery(context, qrBitmap, cleanHandle)) {
                                onNotice("Đã lưu ảnh mã QR vào thư viện")
                            } else {
                                onNotice("Không thể lưu ảnh mã QR")
                            }
                            onDismiss()
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, HgBorderSubtle),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, tint = HgPearl, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Lưu QR", color = HgTextPrimary, fontSize = 11.sp, maxLines = 1, softWrap = false)
                    }
                    HgForgedSurface(
                        cornerRadius = 12.dp,
                        onClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "Kết bạn với tôi trên HG CHAT (@$cleanHandle): $qrPayload")
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Chia sẻ mã kết bạn HG CHAT"))
                            onDismiss()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Chia sẻ", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

private suspend fun prepareAvatarJpegBytes(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
    runCatching {
        val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return@withContext null
        val maxDim = 512
        val scale = minOf(maxDim.toFloat() / raw.width, maxDim.toFloat() / raw.height, 1f)
        val w = (raw.width * scale).toInt().coerceAtLeast(1)
        val h = (raw.height * scale).toInt().coerceAtLeast(1)
        val resized = if (scale < 1f) Bitmap.createScaledBitmap(raw, w, h, true) else raw
        val out = ByteArrayOutputStream()
        resized.compress(Bitmap.CompressFormat.JPEG, 86, out)
        out.toByteArray()
    }.getOrNull()
}

private fun generateBrandedQrBitmap(context: Context, content: String, sizePx: Int): Bitmap? {
    return runCatching {
        val hints = mapOf(
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                bmp.setPixel(x, y, if (matrix[x, y]) AndroidColor.parseColor("#0B0D11") else AndroidColor.WHITE)
            }
        }
        val logoRaw = BitmapFactory.decodeResource(context.resources, R.drawable.logo)
        if (logoRaw != null) {
            val canvas = Canvas(bmp)
            val badgeSize = sizePx * 0.21f
            val left = (sizePx - badgeSize) / 2f
            val top = (sizePx - badgeSize) / 2f
            val pad = badgeSize * 0.14f
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = AndroidColor.WHITE
                style = Paint.Style.FILL
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = AndroidColor.parseColor("#334155")
                style = Paint.Style.STROKE
                strokeWidth = 4f
            }
            val outerRect = RectF(left - pad, top - pad, left + badgeSize + pad, top + badgeSize + pad)
            canvas.drawRoundRect(outerRect, 24f, 24f, bgPaint)
            canvas.drawRoundRect(outerRect, 24f, 24f, borderPaint)

            val srcRect = Rect(0, 0, logoRaw.width, logoRaw.height)
            val dstRect = RectF(left, top, left + badgeSize, top + badgeSize)
            canvas.drawBitmap(logoRaw, srcRect, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        bmp
    }.getOrNull()
}

private fun saveQrToGallery(context: Context, bitmap: Bitmap, handle: String): Boolean {
    return runCatching {
        val filename = "HGCHAT_QR_${handle}_${System.currentTimeMillis()}.png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/HG CHAT")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        context.contentResolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        } ?: return false
        true
    }.getOrDefault(false)
}
