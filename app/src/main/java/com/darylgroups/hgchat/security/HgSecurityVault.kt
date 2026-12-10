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
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object HgSecurityVault {
    private const val LEGACY_PREFS_NAME = "hgchat_security_vault_2026"
    private const val PREFS_NAME = "hgchat_security_vault_enc_2026"
    private const val KEY_SCREENSHOT_BLOCK = "screenshot_block"
    private const val KEY_STEALTH_MODE = "stealth_mode"
    private const val KEY_NORMAL_PIN_HASH = "normal_pin_hash"
    private const val KEY_DURESS_PIN_HASH = "duress_pin_hash"
    private const val API_BASE = "https://hgchat.darylgroups.workers.dev"

    private val netExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    var isSessionUnlocked: Boolean = false

    @Volatile
    private var cachedVaultPrefs: android.content.SharedPreferences? = null

    private fun prefs(context: Context): android.content.SharedPreferences {
        cachedVaultPrefs?.let { return it }
        synchronized(this) {
            cachedVaultPrefs?.let { return it }
            val appCtx = context.applicationContext
            fun buildEnc(): android.content.SharedPreferences {
                val mk = androidx.security.crypto.MasterKey.Builder(appCtx)
                    .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                    .build()
                return androidx.security.crypto.EncryptedSharedPreferences.create(
                    appCtx,
                    PREFS_NAME,
                    mk,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            }
            val resolved = runCatching { buildEnc() }.getOrElse {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        appCtx.deleteSharedPreferences(PREFS_NAME)
                    }
                }
                buildEnc()
            }
            runCatching {
                val legacy = appCtx.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
                val all = legacy.all
                if (!all.isNullOrEmpty()) {
                    val ed = resolved.edit()
                    for ((k, v) in all) {
                        when (v) {
                            is Boolean -> if (!resolved.contains(k)) ed.putBoolean(k, v)
                            is String -> if (resolved.getString(k, null).isNullOrBlank()) ed.putString(k, v)
                        }
                    }
                    ed.commit()
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    appCtx.deleteSharedPreferences(LEGACY_PREFS_NAME)
                } else {
                    legacy.edit().clear().commit()
                }
            }
            cachedVaultPrefs = resolved
            return resolved
        }
    }

    private val secureRandom = SecureRandom()

    private fun legacySha256(raw: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(raw.trim().toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun pbkdf2Pin(pin: String, salt: ByteArray, iterations: Int = 210_000): ByteArray {
        val spec = PBEKeySpec(pin.trim().toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun hashPinSalted(pin: String): String {
        val salt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val dk = pbkdf2Pin(pin, salt, 210_000)
        return "v2:${Base64.encodeToString(salt, Base64.NO_WRAP)}:${Base64.encodeToString(dk, Base64.NO_WRAP)}"
    }

    private fun matchesStoredPin(inputPin: String, stored: String?): Pair<Boolean, Boolean> {
        if (stored.isNullOrBlank()) return false to false
        if (stored.startsWith("v2:")) {
            val parts = stored.removePrefix("v2:").split(":")
            if (parts.size != 2) return false to false
            return runCatching {
                val salt = Base64.decode(parts[0], Base64.NO_WRAP)
                val expected = Base64.decode(parts[1], Base64.NO_WRAP)
                val actual = pbkdf2Pin(inputPin, salt, 210_000)
                MessageDigest.isEqual(actual, expected) to false
            }.getOrDefault(false to false)
        }
        val sep = stored.indexOf(":")
        if (sep > 0) {
            return runCatching {
                val salt = Base64.decode(stored.substring(0, sep), Base64.NO_WRAP)
                val expected = Base64.decode(stored.substring(sep + 1), Base64.NO_WRAP)
                val actual = pbkdf2Pin(inputPin, salt, 100_000)
                val ok = MessageDigest.isEqual(actual, expected)
                ok to ok
            }.getOrDefault(false to false)
        }
        val legacyOk = MessageDigest.isEqual(
            legacySha256(inputPin).toByteArray(Charsets.UTF_8),
            stored.toByteArray(Charsets.UTF_8)
        )
        return legacyOk to legacyOk
    }

    fun isScreenshotBlocked(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SCREENSHOT_BLOCK, true)

    fun setScreenshotBlocked(activity: Activity, blocked: Boolean) {
        prefs(activity).edit().putBoolean(KEY_SCREENSHOT_BLOCK, blocked).commit()
        applyWindowSecurity(activity)
    }

    fun isStealthMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_STEALTH_MODE, false)

    fun setStealthMode(activity: Activity, enabled: Boolean) {
        prefs(activity).edit().putBoolean(KEY_STEALTH_MODE, enabled).commit()
        applyWindowSecurity(activity)
    }

    fun hasPinLock(context: Context): Boolean =
        !prefs(context).getString(KEY_NORMAL_PIN_HASH, null).isNullOrBlank()

    fun hasDuressPin(context: Context): Boolean =
        !prefs(context).getString(KEY_DURESS_PIN_HASH, null).isNullOrBlank()

    fun migrateLegacyPinIfNeeded(context: Context) {
        runCatching {
            val store = EncryptedTokenStore(context.applicationContext)
            val legacyPin = store.getLockPin().trim()
            if (legacyPin.length >= 4) {
                if (!hasPinLock(context)) {
                    prefs(context).edit()
                        .putString(KEY_NORMAL_PIN_HASH, hashPinSalted(legacyPin))
                        .commit()
                }
                store.saveLockPin("")
            }
        }
    }

    fun saveNormalPinPreservingDuress(context: Context, normalPin: String) {
        val sp = prefs(context)
        val ed = sp.edit()
        val clean = normalPin.trim()
        if (clean.length >= 4) {
            ed.putString(KEY_NORMAL_PIN_HASH, hashPinSalted(clean))
            isSessionUnlocked = true
        } else {
            ed.remove(KEY_NORMAL_PIN_HASH)
            ed.remove(KEY_DURESS_PIN_HASH)
            isSessionUnlocked = true
        }
        ed.commit()
        runCatching { EncryptedTokenStore(context.applicationContext).saveLockPin("") }
    }

    fun savePins(context: Context, normalPin: String, duressPin: String) {
        runCatching { EncryptedTokenStore(context.applicationContext).saveLockPin("") }
        val ed = prefs(context).edit()
        if (normalPin.length >= 4) {
            ed.putString(KEY_NORMAL_PIN_HASH, hashPinSalted(normalPin))
            isSessionUnlocked = true
        } else {
            ed.remove(KEY_NORMAL_PIN_HASH)
            isSessionUnlocked = true
        }
        if (duressPin.length >= 4 && duressPin != normalPin) {
            ed.putString(KEY_DURESS_PIN_HASH, hashPinSalted(duressPin))
        } else {
            ed.remove(KEY_DURESS_PIN_HASH)
        }
        ed.commit()
    }

    enum class PinVerifyResult { NORMAL_OK, DURESS_TRIGGERED, INVALID }

    fun verifyPin(context: Context, inputPin: String): PinVerifyResult {
        val sp = prefs(context)
        val duressStored = sp.getString(KEY_DURESS_PIN_HASH, null)
        val (duressMatch, duressLegacy) = matchesStoredPin(inputPin, duressStored)
        if (duressMatch) {
            if (duressLegacy) {
                sp.edit().putString(KEY_DURESS_PIN_HASH, hashPinSalted(inputPin)).commit()
            }
            return PinVerifyResult.DURESS_TRIGGERED
        }
        val normalStored = sp.getString(KEY_NORMAL_PIN_HASH, null)
        val (normalMatch, normalLegacy) = matchesStoredPin(inputPin, normalStored)
        if (normalMatch) {
            if (normalLegacy) {
                sp.edit().putString(KEY_NORMAL_PIN_HASH, hashPinSalted(inputPin)).commit()
            }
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
            appCtx.getSharedPreferences("hgchat_prefs", Context.MODE_PRIVATE).edit().clear().commit()
            prefs(appCtx).edit().clear().commit()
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
    var needsUnlock by remember {
        mutableStateOf(HgSecurityVault.hasPinLock(context) && !HgSecurityVault.isSessionUnlocked)
    }

    if (needsUnlock) {
        HgPinLockGate2026(
            onUnlocked = { needsUnlock = false },
            onDuressTriggered = {
                HgSecurityVault.executePanicWipe(activity, webViewProvider())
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
fun HgSecurityControlDialog2026(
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
    }}
