package com.darylgroups.hgchat.ui.settings

import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.darylgroups.hgchat.crypto.HgZeroKnowledgeE2ee
import com.darylgroups.hgchat.data.api.*
import com.darylgroups.hgchat.data.api.AccountSecurityBundle
import com.darylgroups.hgchat.data.api.HgApiClient
import com.darylgroups.hgchat.data.api.fetchCloudKeyVault
import com.darylgroups.hgchat.data.api.uploadCloudKeyVault
import com.darylgroups.hgchat.data.model.BlockedUserItem
import com.darylgroups.hgchat.data.ws.HgRealtimeBus
import com.darylgroups.hgchat.security.EncryptedTokenStore
import com.darylgroups.hgchat.ui.components.*
import com.darylgroups.hgchat.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSecurityScreen(
    apiClient: HgApiClient,
    onBack: () -> Unit,
    onRequestPermissions: () -> Unit,
    onLogout: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val store = remember { EncryptedTokenStore(context) }

    var bundle by remember { mutableStateOf<AccountSecurityBundle?>(null) }
    var loading by remember { mutableStateOf(true) }
    var notice by remember { mutableStateOf("") }
    var showLogoutConfirm by remember { mutableStateOf(false) }

    var biometricEnabled by remember { mutableStateOf(store.isBiometricLockEnabled()) }
    var vaultPinEnabled by remember {
        com.darylgroups.hgchat.security.HgSecurityVault.migrateLegacyPinIfNeeded(context)
        mutableStateOf(com.darylgroups.hgchat.security.HgSecurityVault.hasPinLock(context))
    }
    var pinCode by remember { mutableStateOf("") }
    var gpsEnabled by remember { mutableStateOf(store.isGpsShareEnabled()) }

    var retentionDays by remember { mutableIntStateOf(29) }
    var whoCanMessage by remember { mutableStateOf("everyone") }
    var whoCanCall by remember { mutableStateOf("everyone") }
    var hideOnline by remember { mutableStateOf(false) }

    var totpSecret by remember { mutableStateOf("") }
    var totpVerifyInput by remember { mutableStateOf("") }
    var showDisable2fa by remember { mutableStateOf(false) }
    var disable2faInput by remember { mutableStateOf("") }
    var twoFaBusy by remember { mutableStateOf(false) }
    var revokingKey by remember { mutableStateOf<String?>(null) }
    var pendingRevokeTarget by remember { mutableStateOf<Pair<String?, String>?>(null) }
    var blockedUsers by remember { mutableStateOf<List<BlockedUserItem>>(emptyList()) }
    var loadingBlocks by remember { mutableStateOf(false) }
    var unblockingUserId by remember { mutableStateOf<String?>(null) }
    var e2eeBackupExists by remember { mutableStateOf<Boolean?>(null) }
    var resyncingE2ee by remember { mutableStateOf(false) }
    var vaultHasBackup by remember { mutableStateOf(false) }
    var vaultRoomCount by remember { mutableStateOf(0) }
    var vaultPassphrase by remember { mutableStateOf("") }
    var needsVaultRestoreHint by remember { mutableStateOf("") }
    var vaultBusy by remember { mutableStateOf(false) }
    val vaultClipboard = LocalClipboardManager.current

    BackHandler(onBack = onBack)

    fun reloadBundle() {
        scope.launch {
            val loaded = apiClient.fetchAccountSecurityBundle()
            if (loaded != null) {
                bundle = loaded
                retentionDays = loaded.retentionDays
                whoCanMessage = loaded.whoCanMessage
                whoCanCall = loaded.whoCanCall
                hideOnline = loaded.hideOnlineStatus
            }
            val keyInfo = apiClient.fetchE2eeKeyBackupInfo()
            e2eeBackupExists = !keyInfo?.optString("public_key").isNullOrBlank()
            val cloudVault = apiClient.fetchCloudKeyVault()
            vaultHasBackup = cloudVault != null && !cloudVault.optString("encrypted_vault").isNullOrBlank()
            vaultRoomCount = cloudVault?.optInt("room_count", 0) ?: 0
            loadingBlocks = true
            blockedUsers = apiClient.fetchBlockedUsers()
            loadingBlocks = false
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        reloadBundle()
    }

    LaunchedEffect(notice) {
        if (notice.isNotEmpty()) {
            delay(4000L)
            notice = ""
        }
    }

    fun authenticateBiometricToToggle(targetState: Boolean) {
        if (!targetState) {
            biometricEnabled = false
            store.setBiometricLockEnabled(false)
            notice = "Đã tắt khóa vân tay / sinh trắc học"
            return
        }
        val bm = BiometricManager.from(context)
        val canAuth = bm.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK
        )
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            notice = "Thiết bị chưa đăng ký vân tay hoặc khuôn mặt trong Cài đặt Android"
            return
        }
        val activity = context as? FragmentActivity
        if (activity == null) {
            notice = "Không thể mở hộp thoại xác thực vân tay trên màn hình này"
            return
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(context),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    biometricEnabled = true
                    store.setBiometricLockEnabled(true)
                    notice = "Đã bật khóa vân tay bảo vệ HG CHAT"
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    notice = "Chưa bật khóa vân tay: $errString"
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Xác nhận vân tay")
            .setSubtitle("Chạm cảm biến vân tay để bật khóa ứng dụng HG CHAT")
            .setNegativeButtonText("Hủy")
            .build()
        prompt.authenticate(info)
    }

    val fieldColors = hgFrostedFieldColors()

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
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Quay lại", tint = HgTextPrimary)
                            }
                            Text("Cài đặt & Bảo mật", color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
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
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                if (notice.isNotEmpty()) {
                    HgFrostedGlassSurface(
                        cornerRadius = 14.dp,
                        fillColor = Color(0xCC1E222B),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = notice,
                            color = HgPearl,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                        )
                    }
                }

                // 1. Khóa ứng dụng & Sinh trắc học — Kính khói trắng thuần
                HgFrostedGlassSurface(
                    cornerRadius = 22.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        HgSectionHeader(
                            icon = Icons.Rounded.Fingerprint,
                            title = "Khóa ứng dụng & Sinh trắc học"
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Khóa vân tay / Khuôn mặt", color = HgTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("Yêu cầu vân tay mỗi khi mở lại HG CHAT", color = HgTextMuted, fontSize = 11.sp)
                            }
                            HgPearlSwitch(
                                checked = biometricEnabled,
                                onCheckedChange = { authenticateBiometricToToggle(it) }
                            )
                        }
                        HorizontalDivider(color = HgBorderSubtle)
                        Text(
                            text = if (vaultPinEnabled) "Mã PIN bảo vệ đang bật (4–6 số • Két bảo mật 2026)" else "Thiết lập mã PIN bảo vệ 4–6 chữ số (dự phòng vân tay)",
                            color = if (vaultPinEnabled) HgPearl else HgTextMuted,
                            fontSize = 12.sp
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = pinCode,
                                onValueChange = { pinCode = it.filter { c -> c.isDigit() }.take(6) },
                                placeholder = { Text(if (vaultPinEnabled) "PIN mới (4–6 số) hoặc trống để tắt" else "Nhập 4–6 số", color = HgTextMuted) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                shape = RoundedCornerShape(14.dp),
                                colors = fieldColors,
                                modifier = Modifier.weight(1f)
                            )
                            HgForgedPrimaryButton(
                                text = "Lưu PIN",
                                onClick = {
                                    if (pinCode.isEmpty()) {
                                        com.darylgroups.hgchat.security.HgSecurityVault.saveNormalPinPreservingDuress(context, "")
                                        vaultPinEnabled = false
                                        notice = "Đã tắt mã PIN khóa ứng dụng"
                                    } else if (pinCode.length in 4..6) {
                                        com.darylgroups.hgchat.security.HgSecurityVault.saveNormalPinPreservingDuress(context, pinCode)
                                        vaultPinEnabled = true
                                        pinCode = ""
                                        notice = "Đã lưu mã PIN bảo vệ (đồng bộ Két bảo mật 2026)"
                                    } else {
                                        notice = "Mã PIN cần từ 4 đến 6 chữ số (hoặc để trống để tắt)"
                                    }
                                },
                                height = 50.dp,
                                cornerRadius = 14.dp
                            )
                        }
                    }
                }

                // 2. Xác thực 2 lớp (2FA)
                HgFrostedGlassSurface(
                    cornerRadius = 22.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HgSectionHeader(
                            icon = Icons.Rounded.Key,
                            title = "Xác thực 2 lớp (2FA)",
                            trailing = {
                                Surface(
                                    color = if (bundle?.twoFaEnabled == true) HgAccentEmerald.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.08f),
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, if (bundle?.twoFaEnabled == true) HgAccentEmerald.copy(alpha = 0.4f) else HgBorderSubtle)
                                ) {
                                    Text(
                                        text = if (bundle?.twoFaEnabled == true) "Đang bật" else "Chưa bật",
                                        color = if (bundle?.twoFaEnabled == true) HgAccentEmerald else HgTextMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        )
                        Text(
                            text = "Bảo vệ tài khoản bằng mã OTP 6 số từ Google Authenticator khi đăng nhập thiết bị mới.",
                            color = HgTextMuted,
                            fontSize = 12.sp
                        )
                        if (totpSecret.isBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                HgFrostedGlassSurface(
                                    cornerRadius = 14.dp,
                                    fillColor = Color(0x22FFFFFF),
                                    onClick = if (!twoFaBusy) {
                                        {
                                            scope.launch {
                                                twoFaBusy = true
                                                apiClient.setup2FA().onSuccess { secret ->
                                                    showDisable2fa = false
                                                    disable2faInput = ""
                                                    totpSecret = secret
                                                }.onFailure { err ->
                                                    notice = err.message ?: "Lỗi khởi tạo 2FA"
                                                }
                                                twoFaBusy = false
                                            }
                                        }
                                    } else null,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                ) {
                                    Box(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                        Text(
                                            text = if (bundle?.twoFaEnabled == true) "Tạo lại khóa 2FA" else "Kích hoạt bảo mật 2FA",
                                            color = HgTextPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (bundle?.twoFaEnabled == true) {
                                    OutlinedButton(
                                        onClick = {
                                            showDisable2fa = !showDisable2fa
                                            disable2faInput = ""
                                        },
                                        enabled = !twoFaBusy,
                                        border = BorderStroke(1.dp, HgDangerRose.copy(alpha = 0.45f)),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.height(44.dp)
                                    ) {
                                        Text(if (showDisable2fa) "Hủy" else "Tắt 2FA", color = HgDangerRose, fontSize = 12.sp)
                                    }
                                }
                            }
                            if (showDisable2fa && bundle?.twoFaEnabled == true) {
                                Text(
                                    text = "Nhập mã OTP 6 số hiện tại từ Google Authenticator / Authy để tắt 2FA:",
                                    color = HgTextMuted,
                                    fontSize = 12.sp
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = disable2faInput,
                                        onValueChange = { disable2faInput = it.filter { c -> c.isDigit() }.take(6) },
                                        placeholder = { Text("Mã 6 số") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        shape = RoundedCornerShape(14.dp),
                                        colors = fieldColors,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                twoFaBusy = true
                                                apiClient.disable2FA(disable2faInput).onSuccess {
                                                    showDisable2fa = false
                                                    disable2faInput = ""
                                                    notice = "Đã tắt bảo mật 2 lớp (2FA)"
                                                    reloadBundle()
                                                }.onFailure { err ->
                                                    notice = err.message ?: "Không thể tắt 2FA"
                                                }
                                                twoFaBusy = false
                                            }
                                        },
                                        enabled = !twoFaBusy && disable2faInput.length == 6,
                                        colors = ButtonDefaults.buttonColors(containerColor = HgDangerRose),
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Text(if (twoFaBusy) "Đang tắt..." else "Xác nhận tắt")
                                    }
                                }
                            }
                        } else {
                            Surface(
                                color = HgGlassInputFill,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, HgBorderSubtle),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(totpSecret, color = HgPearl, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    IconButton(onClick = {
                                        clipboard.setText(AnnotatedString(totpSecret))
                                        notice = "Đã sao chép khóa 2FA"
                                    }) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Sao chép", tint = HgTextMuted, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = totpVerifyInput,
                                    onValueChange = { totpVerifyInput = it.filter { c -> c.isDigit() }.take(6) },
                                    placeholder = { Text("Mã 6 số") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = fieldColors,
                                    modifier = Modifier.weight(1f)
                                )
                                HgForgedPrimaryButton(
                                    text = "Xác nhận",
                                    enabled = !twoFaBusy && totpVerifyInput.length == 6,
                                    busy = twoFaBusy,
                                    onClick = {
                                        scope.launch {
                                            twoFaBusy = true
                                            apiClient.verify2FA(totpVerifyInput).onSuccess {
                                                totpSecret = ""
                                                totpVerifyInput = ""
                                                notice = "Đã kích hoạt xác thực 2 lớp (2FA)"
                                                reloadBundle()
                                            }.onFailure { err ->
                                                notice = err.message ?: "Mã xác thực không đúng"
                                            }
                                            twoFaBusy = false
                                        }
                                    },
                                    height = 48.dp,
                                    cornerRadius = 14.dp
                                )
                                TextButton(
                                    onClick = {
                                        totpSecret = ""
                                        totpVerifyInput = ""
                                    },
                                    enabled = !twoFaBusy
                                ) {
                                    Text("Hủy", color = HgTextMuted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                // 3. Mã hóa đầu cuối đa thiết bị & Cloud Key Vault
                HgFrostedGlassSurface(
                    cornerRadius = 22.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HgSectionHeader(
                            icon = Icons.Rounded.Lock,
                            title = "Mã hóa đầu cuối đa thiết bị",
                            trailing = {
                                Surface(
                                    color = if (e2eeBackupExists == true) HgAccentEmerald.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.08f),
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, if (e2eeBackupExists == true) HgAccentEmerald.copy(alpha = 0.4f) else HgBorderSubtle)
                                ) {
                                    Text(
                                        text = when (e2eeBackupExists) {
                                            true -> "Đã xác thực"
                                            false -> "Đang đồng bộ"
                                            null -> "Đang kiểm tra"
                                        },
                                        color = if (e2eeBackupExists == true) HgAccentEmerald else HgTextMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        )
                        Text(
                            text = "Khóa riêng tư ECDH P-256 được bảo vệ trong Android Keystore của thiết bị này (không thể trích xuất) và tự động đồng bộ khóa phòng sang trình duyệt Web.",
                            color = HgTextMuted,
                            fontSize = 12.sp
                        )
                        Surface(
                            color = HgGlassInputFill,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, HgBorderSubtle),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Mã thiết bị:", color = HgTextMuted, fontSize = 12.sp)
                                Text(
                                    text = store.getOrCreateDeviceId(),
                                    color = HgPearl,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Text(
                            text = "Gặp lỗi giải mã tin nhắn? Làm mới cache khóa phiên:",
                            color = HgTextMuted,
                            fontSize = 12.sp
                        )
                        OutlinedButton(
                            onClick = {
                                if (resyncingE2ee) return@OutlinedButton
                                scope.launch {
                                    resyncingE2ee = true
                                    notice = "Đang kiểm tra và đồng bộ khóa phòng E2EE..."
                                    val report = runCatching {
                                        apiClient.resyncAllChatsE2eeKeys(context)
                                    }.getOrNull()
                                    resyncingE2ee = false
                                    if (report == null || !report.identityRegistered) {
                                        notice = "Chưa kết nối được máy chủ E2EE. Vui lòng kiểm tra mạng và thử lại."
                                    } else {
                                        e2eeBackupExists = report.identityRegistered
                                        vaultHasBackup = report.hasCloudVault
                                        if (report.vaultRoomCount > 0) vaultRoomCount = report.vaultRoomCount
                                        HgRealtimeBus.notifyChatUpdated(HgRealtimeBus.activeChatId)
                                        when {
                                            report.pendingRooms == 0 -> {
                                                needsVaultRestoreHint = ""
                                                notice = if (report.totalRooms > 0) {
                                                    "Đã đồng bộ khóa E2EE cho ${report.syncedRooms}/${report.totalRooms} phòng chat!"
                                                } else {
                                                    "Khóa định danh thiết bị đã đồng bộ sẵn sàng."
                                                }
                                            }
                                            report.hasCloudVault -> {
                                                needsVaultRestoreHint = "Còn ${report.pendingRooms}/${report.totalRooms} phòng chưa có khóa trên thiết bị này. Đã gửi yêu cầu sang thiết bị khác; nếu thiết bị cũ không online, hãy nhập mã HGK1- bên dưới để khôi phục ngay tin cũ."
                                                notice = "Cần nhập mã HGK1- bên dưới để khôi phục ${report.pendingRooms} phòng chat cũ."
                                            }
                                            else -> {
                                                needsVaultRestoreHint = "Còn ${report.pendingRooms}/${report.totalRooms} phòng chưa có khóa (tài khoản chưa có bản sao lưu HGK1-). Hãy mở HG CHAT trên thiết bị cũ đang đăng nhập để tự động chuyển khóa sang."
                                                notice = "Đã gửi yêu cầu khóa sang thiết bị cũ (${report.pendingRooms} phòng đang chờ)."
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = !resyncingE2ee,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, HgBorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = Color.White.copy(alpha = 0.08f),
                                contentColor = HgPearl
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (resyncingE2ee) {
                                CircularProgressIndicator(
                                    color = HgPearl,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = HgPearl,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (resyncingE2ee) "Đang đồng bộ lại khóa E2EE..." else "Đồng bộ lại khóa E2EE",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        HorizontalDivider(color = HgBorderSubtle)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Key, contentDescription = null, tint = HgPearl, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "Sao lưu & Khôi phục tin cũ (HGK1-)",
                                    color = HgTextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                            Text(
                                text = if (vaultHasBackup) "Đã sao lưu ($vaultRoomCount phòng)" else "Chưa sao lưu",
                                color = if (vaultHasBackup) HgAccentEmerald else HgTextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "Mã hóa bộ khóa phòng bằng mã HGK1- (Zero-Knowledge). Đổi máy, đăng xuất hoặc cài lại chỉ cần nhập mã này để đọc ngay tin cũ.",
                            color = HgTextMuted,
                            fontSize = 12.sp
                        )
                        if (needsVaultRestoreHint.isNotBlank()) {
                            Surface(
                                color = HgGlassInputFill,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, HgBorderSpecular),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = needsVaultRestoreHint,
                                    color = HgPearl,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                        OutlinedTextField(
                            value = vaultPassphrase,
                            onValueChange = { vaultPassphrase = it },
                            singleLine = true,
                            label = { Text("Mã HGK1-... hoặc mật khẩu (≥12 ký tự)", fontSize = 12.sp) },
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(13.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { vaultPassphrase = HgZeroKnowledgeE2ee.generateRecoveryKey() },
                                enabled = !vaultBusy,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, HgBorderSubtle),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Tạo mã HGK1-", color = HgTextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = {
                                    val clean = vaultPassphrase.trim()
                                    if (clean.isNotEmpty()) {
                                        vaultClipboard.setText(AnnotatedString(clean))
                                        notice = "Đã sao chép mã khôi phục HGK1-. Hãy cất giữ nơi an toàn!"
                                    }
                                },
                                enabled = vaultPassphrase.isNotBlank() && !vaultBusy,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, HgBorderSubtle)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = HgPearl, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Chép", color = HgTextPrimary, fontSize = 12.sp)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HgForgedPrimaryButton(
                                text = "Sao lưu đám mây",
                                enabled = !vaultBusy,
                                busy = vaultBusy,
                                onClick = {
                                    val pass = vaultPassphrase.trim()
                                    if (pass.length < 12) {
                                        notice = "Vui lòng nhập hoặc tạo mã HGK1- dài tối thiểu 12 ký tự."
                                        return@HgForgedPrimaryButton
                                    }
                                    scope.launch {
                                        vaultBusy = true
                                        notice = "Đang mã hóa và sao lưu khóa phòng lên Cloud Key Vault..."
                                        val result = runCatching {
                                            val existing = apiClient.fetchCloudKeyVault()
                                            val payload = HgZeroKnowledgeE2ee.buildRoomKeysVaultPayload(context, pass, existing)
                                            val resp = apiClient.uploadCloudKeyVault(payload)
                                                ?: error("Máy chủ từ chối lưu Cloud Key Vault.")
                                            resp.optInt("room_count", payload.optInt("room_count", 0))
                                        }
                                        vaultBusy = false
                                        result.onSuccess { count ->
                                            vaultHasBackup = true
                                            vaultRoomCount = count
                                            notice = "Đã sao lưu an toàn $count khóa phòng lên đám mây! Hãy lưu kỹ mã HGK1-."
                                        }.onFailure { err ->
                                            notice = err.message ?: "Không thể sao lưu khóa E2EE."
                                        }
                                    }
                                },
                                height = 42.dp,
                                cornerRadius = 12.dp,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = {
                                    val pass = vaultPassphrase.trim()
                                    if (pass.length < 12) {
                                        notice = "Vui lòng nhập đúng mã HGK1- đã sao lưu."
                                        return@OutlinedButton
                                    }
                                    scope.launch {
                                        vaultBusy = true
                                        notice = "Đang giải mã Cloud Key Vault và khôi phục lịch sử tin cũ..."
                                        val result = runCatching {
                                            val cloud = apiClient.fetchCloudKeyVault()
                                                ?: error("Tài khoản này chưa có bản sao lưu trên đám mây.")
                                            val restored = HgZeroKnowledgeE2ee.restoreRoomKeysFromVaultPayload(
                                                context = context,
                                                encryptedVault = cloud.optString("encrypted_vault"),
                                                keySaltB64 = cloud.optString("key_salt"),
                                                passphrase = pass
                                            )
                                            HgRealtimeBus.notifyChatUpdated(HgRealtimeBus.activeChatId)
                                            restored
                                        }
                                        vaultBusy = false
                                        result.onSuccess { count ->
                                            needsVaultRestoreHint = ""
                                            notice = "Đã khôi phục thành công $count khóa phòng! Tin cũ sẽ tự giải mã ngay."
                                        }.onFailure { err ->
                                            notice = err.message ?: "Không thể khôi phục khóa E2EE."
                                        }
                                    }
                                },
                                enabled = !vaultBusy,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, HgBorderSubtle),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                            ) {
                                Text("Khôi phục tin cũ", color = HgTextPrimary, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }

                // 4. Quyền riêng tư & Tự hủy tin nhắn
                HgFrostedGlassSurface(
                    cornerRadius = 22.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        HgSectionHeader(
                            icon = Icons.Rounded.Lock,
                            title = "Quyền riêng tư & Tự hủy tin nhắn"
                        )

                        Text("Thời gian tự hủy tin nhắn mặc định", color = HgTextMuted, fontSize = 12.sp)
                        val retentionOpts = listOf(1 to "1 ngày", 7 to "7 ngày", 29 to "29 ngày")
                        HgSegmentedControl(
                            options = retentionOpts.map { it.second },
                            selectedIndex = retentionOpts.indexOfFirst { it.first == retentionDays }.coerceAtLeast(0),
                            onSelect = { retentionDays = retentionOpts[it].first },
                            cornerRadius = 14.dp,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Text("Ai có thể nhắn tin cho bạn", color = HgTextMuted, fontSize = 12.sp)
                        val privacyOpts = listOf("everyone" to "Mọi người", "contacts" to "Bạn bè", "nobody" to "Không ai")
                        HgSegmentedControl(
                            options = privacyOpts.map { it.second },
                            selectedIndex = privacyOpts.indexOfFirst { it.first == whoCanMessage }.coerceAtLeast(0),
                            onSelect = { whoCanMessage = privacyOpts[it].first },
                            cornerRadius = 14.dp,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Text("Ai có thể gọi điện cho bạn", color = HgTextMuted, fontSize = 12.sp)
                        HgSegmentedControl(
                            options = privacyOpts.map { it.second },
                            selectedIndex = privacyOpts.indexOfFirst { it.first == whoCanCall }.coerceAtLeast(0),
                            onSelect = { whoCanCall = privacyOpts[it].first },
                            cornerRadius = 14.dp,
                            modifier = Modifier.fillMaxWidth()
                        )

                        HorizontalDivider(color = HgBorderSubtle)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Ẩn trạng thái trực tuyến", color = HgTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("Không hiển thị chấm xanh khi bạn đang mở HG CHAT", color = HgTextMuted, fontSize = 11.sp)
                            }
                            HgPearlSwitch(checked = hideOnline, onCheckedChange = { hideOnline = it })
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = HgPlatinum, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text("Cho phép chia sẻ vị trí GPS", color = HgTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text("Bật nút gửi vị trí nhanh trong khung chat", color = HgTextMuted, fontSize = 11.sp)
                                }
                            }
                            HgPearlSwitch(
                                checked = gpsEnabled,
                                onCheckedChange = {
                                    gpsEnabled = it
                                    store.setGpsShareEnabled(it)
                                }
                            )
                        }

                        HgForgedPrimaryButton(
                            text = "Lưu quyền riêng tư",
                            onClick = {
                                scope.launch {
                                    val res = apiClient.updateProfileAndSettings(
                                        retentionDays = retentionDays,
                                        whoCanMessage = whoCanMessage,
                                        whoCanCall = whoCanCall,
                                        hideOnlineStatus = hideOnline
                                    )
                                    if (res.isSuccess) {
                                        reloadBundle()
                                        notice = "Đã lưu cài đặt quyền riêng tư"
                                    } else {
                                        val reason = res.exceptionOrNull()?.message.orEmpty()
                                        notice = if (reason.isNotBlank()) "Lỗi lưu cài đặt: $reason" else "Không thể lưu cài đặt lên máy chủ"
                                    }
                                }
                            },
                            height = 46.dp,
                            cornerRadius = 14.dp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Nút Secondary kiểm tra quyền thông báo: Kính khói trắng thuần
                HgFrostedGlassSurface(
                    cornerRadius = 16.dp,
                    fillColor = Color(0x22FFFFFF),
                    onClick = onRequestPermissions,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = HgPearl, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Kiểm tra 5 lớp quyền thông báo & cuộc gọi", color = HgTextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }

                // 5. Thiết bị đang đăng nhập
                HgFrostedGlassSurface(
                    cornerRadius = 22.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HgSectionHeader(
                            icon = Icons.Rounded.Devices,
                            title = "Thiết bị đang đăng nhập",
                            trailing = {
                                if ((bundle?.devices?.count { !it.isCurrent } ?: 0) > 0) {
                                    TextButton(
                                        enabled = revokingKey == null,
                                        onClick = { pendingRevokeTarget = Pair(null, "tất cả các thiết bị khác") }
                                    ) {
                                        Text(
                                            if (revokingKey == "__all__") "Đang thu hồi..." else "Đăng xuất thiết bị khác",
                                            color = HgDangerRose,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        )

                        if (loading) {
                            CircularProgressIndicator(color = HgPearl, modifier = Modifier.size(22.dp))
                        } else {
                            val list = bundle?.devices.orEmpty()
                            if (list.isEmpty()) {
                                Text(
                                    text = "Thiết bị hiện tại: ${store.getOrCreateDeviceId()}",
                                    color = HgTextMuted,
                                    fontSize = 12.sp
                                )
                            } else {
                                list.forEach { dev ->
                                    Surface(
                                        color = HgGlassInputFill,
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, HgBorderSubtle),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.10f))
                                                    .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Rounded.Smartphone, contentDescription = null, tint = HgPearl, modifier = Modifier.size(18.dp))
                                            }
                                            Spacer(Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(
                                                        text = dev.deviceName,
                                                        color = HgTextPrimary,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false)
                                                    )
                                                    if (dev.isCurrent) {
                                                        Surface(color = HgAccentEmerald.copy(alpha = 0.18f), shape = CircleShape) {
                                                            Text("Máy này", color = HgAccentEmerald, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp))
                                                        }
                                                    }
                                                }
                                                val timeStr = if (dev.lastSeen > 0L) {
                                                    SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(dev.lastSeen))
                                                } else ""
                                                val meta = listOf(dev.platform, dev.ipAddress, timeStr).filter { it.isNotBlank() }.joinToString(" • ")
                                                if (meta.isNotEmpty()) {
                                                    Text(meta, color = HgTextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                            if (!dev.isCurrent) {
                                                TextButton(
                                                    enabled = revokingKey == null,
                                                    onClick = { pendingRevokeTarget = Pair(dev.deviceId, dev.deviceName) }
                                                ) {
                                                    Text(
                                                        if (revokingKey == dev.deviceId || revokingKey == "__all__") "Đang..." else "Thu hồi",
                                                        color = HgDangerRose,
                                                        fontSize = 12.sp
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

                // 6. Người dùng đã chặn
                HgFrostedGlassSurface(
                    cornerRadius = 22.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HgSectionHeader(
                            icon = Icons.Rounded.Block,
                            title = "Người dùng đã chặn (${blockedUsers.size})",
                            iconTint = HgDangerRose,
                            trailing = {
                                TextButton(
                                    enabled = !loadingBlocks,
                                    onClick = {
                                        scope.launch {
                                            loadingBlocks = true
                                            blockedUsers = apiClient.fetchBlockedUsers()
                                            loadingBlocks = false
                                        }
                                    }
                                ) {
                                    Text(if (loadingBlocks) "Đang tải..." else "Làm mới", color = HgPlatinum, fontSize = 12.sp)
                                }
                            }
                        )

                        if (loadingBlocks && blockedUsers.isEmpty()) {
                            CircularProgressIndicator(color = HgPearl, modifier = Modifier.size(20.dp))
                        } else if (blockedUsers.isEmpty()) {
                            Text(
                                text = "Bạn chưa chặn người dùng nào.",
                                color = HgTextMuted,
                                fontSize = 12.sp
                            )
                        } else {
                            blockedUsers.forEach { b ->
                                Surface(
                                    color = HgGlassInputFill,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, HgBorderSubtle),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = b.displayName.ifBlank { "Người dùng" },
                                                color = HgTextPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val timeStr = if (b.createdAt > 0L) {
                                                SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(b.createdAt))
                                            } else ""
                                            val sub = listOf(b.username.ifBlank { b.userId }, timeStr).filter { it.isNotBlank() }.joinToString(" • ")
                                            Text(sub, color = HgTextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        TextButton(
                                            enabled = unblockingUserId == null,
                                            onClick = {
                                                scope.launch {
                                                    unblockingUserId = b.userId
                                                    apiClient.unblockUser(b.userId).onSuccess {
                                                        blockedUsers = blockedUsers.filterNot { it.userId == b.userId }
                                                        notice = "Đã bỏ chặn ${b.displayName.ifBlank { b.username }}"
                                                    }.onFailure { err ->
                                                        notice = err.message ?: "Không thể bỏ chặn người dùng này"
                                                    }
                                                    unblockingUserId = null
                                                }
                                            }
                                        ) {
                                            Text(
                                                if (unblockingUserId == b.userId) "Đang..." else "Bỏ chặn",
                                                color = HgPearl,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = { showLogoutConfirm = true },
                    colors = ButtonDefaults.buttonColors(containerColor = HgDangerRose.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, HgDangerRose.copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, tint = HgDangerRose)
                    Spacer(Modifier.width(8.dp))
                    Text("Đăng xuất khỏi thiết bị này", color = HgDangerRose, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    pendingRevokeTarget?.let { (targetDevId, targetLabel) ->
        AlertDialog(
            onDismissRequest = { if (revokingKey == null) pendingRevokeTarget = null },
            containerColor = HgSurfaceSolid,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Thu hồi phiên thiết bị?", color = HgTextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = if (targetDevId == null) {
                        "Đăng xuất ngay toàn bộ các thiết bị khác khỏi tài khoản của bạn?"
                    } else {
                        "Thu hồi phiên của \"$targetLabel\"? Thiết bị đó sẽ bị đăng xuất ngay lập tức."
                    },
                    color = HgTextMuted,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(
                    enabled = revokingKey == null,
                    onClick = {
                        pendingRevokeTarget = null
                        scope.launch {
                            val key = targetDevId ?: "__all__"
                            revokingKey = key
                            val ok = if (targetDevId == null) {
                                apiClient.revokeDeviceSession(allOthers = true)
                            } else {
                                apiClient.revokeDeviceSession(deviceId = targetDevId)
                            }
                            revokingKey = null
                            if (ok) {
                                notice = if (targetDevId == null) "Đã đăng xuất tất cả thiết bị khác" else "Đã thu hồi phiên thiết bị"
                                reloadBundle()
                            } else {
                                notice = "Không thể thu hồi phiên thiết bị, vui lòng thử lại"
                            }
                        }
                    }
                ) {
                    Text("Thu hồi", color = HgDangerRose, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRevokeTarget = null }) {
                    Text("Hủy", color = HgTextPrimary)
                }
            }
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
