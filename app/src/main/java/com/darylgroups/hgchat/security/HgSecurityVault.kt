package com.darylgroups.hgchat.security

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.darylgroups.hgchat.security.EncryptedTokenStore
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

object HgSecurityVault {
    private const val PREFS_NAME = "hgchat_security_vault_2026"
    private const val KEY_SCREENSHOT_BLOCK = "screenshot_block"
    private const val KEY_STEALTH_MODE = "stealth_mode"
    private const val KEY_NORMAL_PIN_HASH = "normal_pin_hash"
    private const val KEY_DURESS_PIN_HASH = "duress_pin_hash"
    private const val API_BASE = "https://hgchat.darylgroups.workers.dev"

    private val netExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    var isSessionUnlocked: Boolean = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun sha256(raw: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(raw.trim().toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun isScreenshotBlocked(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SCREENSHOT_BLOCK, true)

    fun setScreenshotBlocked(activity: Activity, blocked: Boolean) {
        prefs(activity).edit().putBoolean(KEY_SCREENSHOT_BLOCK, blocked).apply()
        applyWindowSecurity(activity)
    }

    fun isStealthMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_STEALTH_MODE, false)

    fun setStealthMode(activity: Activity, enabled: Boolean) {
        prefs(activity).edit().putBoolean(KEY_STEALTH_MODE, enabled).apply()
        applyWindowSecurity(activity)
    }

    fun hasPinLock(context: Context): Boolean =
        !prefs(context).getString(KEY_NORMAL_PIN_HASH, null).isNullOrBlank()

    fun hasDuressPin(context: Context): Boolean =
        !prefs(context).getString(KEY_DURESS_PIN_HASH, null).isNullOrBlank()

    fun savePins(context: Context, normalPin: String, duressPin: String) {
        val ed = prefs(context).edit()
        if (normalPin.length >= 4) {
            ed.putString(KEY_NORMAL_PIN_HASH, sha256(normalPin))
            isSessionUnlocked = true
        } else {
            ed.remove(KEY_NORMAL_PIN_HASH)
            isSessionUnlocked = true
        }
        if (duressPin.length >= 4 && duressPin != normalPin) {
            ed.putString(KEY_DURESS_PIN_HASH, sha256(duressPin))
        } else {
            ed.remove(KEY_DURESS_PIN_HASH)
        }
        ed.apply()
    }

    enum class PinVerifyResult { NORMAL_OK, DURESS_TRIGGERED, INVALID }

    fun verifyPin(context: Context, inputPin: String): PinVerifyResult {
        val h = sha256(inputPin)
        val duressHash = prefs(context).getString(KEY_DURESS_PIN_HASH, null)
        if (!duressHash.isNullOrBlank() && h == duressHash) {
            return PinVerifyResult.DURESS_TRIGGERED
        }
        val normalHash = prefs(context).getString(KEY_NORMAL_PIN_HASH, null)
        if (!normalHash.isNullOrBlank() && h == normalHash) {
            isSessionUnlocked = true
            return PinVerifyResult.NORMAL_OK
        }
        return PinVerifyResult.INVALID
    }

    fun applyWindowSecurity(activity: Activity) {
        val block = isScreenshotBlocked(activity) || isStealthMode(activity)
        activity.runOnUiThread {
            try {
                if (block) {
                    activity.window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE
                    )
                } else {
                    activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    activity.setRecentsScreenshotEnabled(!block)
                }
            } catch (_: Exception) {}
        }
    }

    fun declineCallDirectHttp(context: Context, chatId: String, callId: String) {
        if (chatId.isBlank() && callId.isBlank()) return
        val appCtx = context.applicationContext
        netExecutor.execute {
            try {
                val store = EncryptedTokenStore(appCtx)
                val token = store.getAuthToken().orEmpty().ifBlank {
                    appCtx.getSharedPreferences("hgchat_prefs", Context.MODE_PRIVATE)
                        .getString("auth_token", "").orEmpty()
                }
                if (token.isBlank()) return@execute

                val url = URL("$API_BASE/api/calls/ring")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 4500
                    readTimeout = 4500
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("Authorization", "Bearer $token")
                }
                val payload = JSONObject()
                    .put("chat_id", chatId)
                    .put("call_id", callId)
                    .put("declined", true)
                    .put("event", "call_declined")
                    .toString()
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {}
        }
    }

    fun executePanicWipe(activity: Activity, webView: WebView? = null) {
        val appCtx = activity.applicationContext
        try {
            val store = EncryptedTokenStore(appCtx)
            store.clearSessionCache()
            store.saveFcmToken("")
            store.saveLockPin("")
        } catch (_: Exception) {}
        try {
            appCtx.getSharedPreferences("hgchat_prefs", Context.MODE_PRIVATE).edit().clear().apply()
            prefs(appCtx).edit().clear().apply()
        } catch (_: Exception) {}
        try {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancelAll()
        } catch (_: Exception) {}
        activity.runOnUiThread {
            try {
                webView?.stopLoading()
                webView?.clearHistory()
                webView?.clearCache(true)
                webView?.evaluateJavascript("try{localStorage.clear();sessionStorage.clear();}catch(e){}", null)
                WebStorage.getInstance().deleteAllData()
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            } catch (_: Exception) {}
            try {
                activity.finishAndRemoveTask()
            } catch (_: Exception) {
                activity.finish()
            }
        }
    }
}

private val BgObsidian = Color(0xFF060A13)
private val CardSurface = Color(0xFF0F172A)
private val CardElevated = Color(0xFF162038)
private val GoldAccent = Color(0xFFF5D061)
private val EmeraldOk = Color(0xFF10B981)
private val DangerRed = Color(0xFFEF4444)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextMuted = Color(0xFF94A3B8)

@Composable
fun HgSecurity2026Overlay(
    activity: Activity,
    webViewProvider: () -> WebView?
) {
    val context = LocalContext.current
    var showVaultSheet by remember { mutableStateOf(false) }
    var needsUnlock by remember {
        mutableStateOf(HgSecurityVault.hasPinLock(context) && !HgSecurityVault.isSessionUnlocked)
    }
    var stealthActive by remember { mutableStateOf(HgSecurityVault.isStealthMode(context)) }

    if (needsUnlock) {
        HgPinLockGate2026(
            onUnlocked = { needsUnlock = false },
            onDuressTriggered = {
                HgSecurityVault.executePanicWipe(activity, webViewProvider())
            }
        )
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .clip(RoundedCornerShape(20.dp))
                .background(CardSurface.copy(alpha = 0.92f))
                .border(1.dp, GoldAccent.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                .clickable { showVaultSheet = true }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (stealthActive) GoldAccent else EmeraldOk)
            )
            Text(
                text = if (stealthActive) "STEALTH 2026" else "VAULT",
                color = TextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
        }
    }

    if (showVaultSheet) {
        HgSecurityControlDialog2026(
            activity = activity,
            webViewProvider = webViewProvider,
            onDismiss = {
                stealthActive = HgSecurityVault.isStealthMode(context)
                showVaultSheet = false
            },
            onLockNow = {
                HgSecurityVault.isSessionUnlocked = false
                showVaultSheet = false
                needsUnlock = true
            }
        )
    }
}

@Composable
private fun HgPinLockGate2026(
    onUnlocked: () -> Unit,
    onDuressTriggered: () -> Unit
) {
    val context = LocalContext.current
    var pinInput by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0B162E), BgObsidian)))
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(CardSurface)
                .border(1.dp, GoldAccent.copy(alpha = 0.35f), RoundedCornerShape(24.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "HG CHAT • KÉT BẢO MẬT 2026",
                color = GoldAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
            Text(
                text = "Nhập mã PIN để mở khóa",
                color = TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(6) { idx ->
                    val filled = idx < pinInput.length
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(if (filled) GoldAccent else CardElevated)
                            .border(1.dp, GoldAccent.copy(alpha = 0.5f), CircleShape)
                    )
                }
            }

            if (errorMsg.isNotEmpty()) {
                Text(text = errorMsg, color = DangerRed, fontSize = 12.sp)
            }

            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("XÓA", "0", "MỞ")
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { key ->
                            val isAction = key == "XÓA" || key == "MỞ"
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (key == "MỞ") GoldAccent else CardElevated)
                                    .clickable {
                                        errorMsg = ""
                                        when (key) {
                                            "XÓA" -> if (pinInput.isNotEmpty()) pinInput = pinInput.dropLast(1)
                                            "MỞ" -> {
                                                when (HgSecurityVault.verifyPin(context, pinInput)) {
                                                    HgSecurityVault.PinVerifyResult.NORMAL_OK -> onUnlocked()
                                                    HgSecurityVault.PinVerifyResult.DURESS_TRIGGERED -> onDuressTriggered()
                                                    HgSecurityVault.PinVerifyResult.INVALID -> {
                                                        errorMsg = "Mã PIN không đúng"
                                                        pinInput = ""
                                                    }
                                                }
                                            }
                                            else -> {
                                                if (pinInput.length < 6) {
                                                    pinInput += key
                                                    if (pinInput.length >= 4) {
                                                        when (HgSecurityVault.verifyPin(context, pinInput)) {
                                                            HgSecurityVault.PinVerifyResult.NORMAL_OK -> onUnlocked()
                                                            HgSecurityVault.PinVerifyResult.DURESS_TRIGGERED -> onDuressTriggered()
                                                            HgSecurityVault.PinVerifyResult.INVALID -> {}
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = key,
                                    color = if (key == "MỞ") BgObsidian else if (isAction) GoldAccent else TextPrimary,
                                    fontSize = if (isAction) 13.sp else 18.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HgSecurityControlDialog2026(
    activity: Activity,
    webViewProvider: () -> WebView?,
    onDismiss: () -> Unit,
    onLockNow: () -> Unit
) {
    val context = LocalContext.current
    var blockShot by remember { mutableStateOf(HgSecurityVault.isScreenshotBlocked(context)) }
    var stealth by remember { mutableStateOf(HgSecurityVault.isStealthMode(context)) }
    var hasPin by remember { mutableStateOf(HgSecurityVault.hasPinLock(context)) }
    var normalPin by remember { mutableStateOf("") }
    var duressPin by remember { mutableStateOf("") }
    var statusBanner by remember { mutableStateOf("") }
    var confirmPanic by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(CardSurface)
                .border(1.dp, GoldAccent.copy(alpha = 0.4f), RoundedCornerShape(24.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "BẢO MẬT & UI 2026",
                    color = GoldAccent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "ĐÓNG",
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onDismiss() }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            SecuritySwitchRow2026(
                title = "Chặn chụp & quay màn hình",
                subtitle = "Kích hoạt FLAG_SECURE chống rò rỉ nội dung",
                checked = blockShot,
                onCheckedChange = {
                    blockShot = it
                    HgSecurityVault.setScreenshotBlocked(activity, it)
                }
            )

            SecuritySwitchRow2026(
                title = "Stealth Mode (Ẩn danh)",
                subtitle = "Che tên người gọi trên thông báo & đa nhiệm",
                checked = stealth,
                onCheckedChange = {
                    stealth = it
                    HgSecurityVault.setStealthMode(activity, it)
                }
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CardElevated)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (hasPin) "Đổi mã PIN & Duress PIN (Đang bật)" else "Thiết lập PIN khóa & Duress PIN",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = normalPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) normalPin = it },
                    placeholder = { Text("PIN mở app (4-6 số)", fontSize = 12.sp, color = TextMuted) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                )
                OutlinedTextField(
                    value = duressPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) duressPin = it },
                    placeholder = { Text("Duress PIN xóa dữ liệu khẩn cấp (tùy chọn)", fontSize = 12.sp, color = TextMuted) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (normalPin.length >= 4) {
                                HgSecurityVault.savePins(context, normalPin, duressPin)
                                hasPin = true
                                normalPin = ""
                                duressPin = ""
                                statusBanner = "Đã lưu mã PIN & Duress PIN"
                            } else {
                                statusBanner = "Nhập tối thiểu 4 chữ số cho PIN chính"
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = BgObsidian),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Lưu PIN", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    if (hasPin) {
                        OutlinedButton(
                            onClick = { onLockNow() },
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text("Khóa ngay", color = GoldAccent, fontSize = 12.sp)
                        }
                    }
                }
            }

            if (statusBanner.isNotEmpty()) {
                Text(
                    text = statusBanner,
                    color = EmeraldOk,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Button(
                onClick = {
                    if (!confirmPanic) {
                        confirmPanic = true
                    } else {
                        HgSecurityVault.executePanicWipe(activity, webViewProvider())
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = Color.White),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(
                    text = if (confirmPanic) "BẤM LẦN NỮA ĐỂ XÓA SẠCH & THOÁT NGAY" else "PANIC BUTTON • XÓA DỮ LIỆU KHẨN CẤP",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun SecuritySwitchRow2026(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardElevated)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(text = subtitle, color = TextMuted, fontSize = 11.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = BgObsidian,
                checkedTrackColor = GoldAccent
            )
        )
    }

    fun isDeviceCompromised(): Boolean {
        val tags = android.os.Build.TAGS
        if (tags != null && tags.contains("test-keys")) return true
        val paths = arrayOf(
            "/system/app/Superuser.apk", "/sbin/su", "/system/bin/su",
            "/system/xbin/su", "/data/local/xbin/su", "/data/local/bin/su",
            "/sbin/.magisk", "/data/adb/magisk"
        )
        return paths.any { java.io.File(it).exists() }
    }
}
