package com.darylgroups.hgchat.bridge

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.JavascriptInterface
import com.darylgroups.hgchat.BuildConfig
import com.darylgroups.hgchat.call.HgCallForegroundService
import com.darylgroups.hgchat.crypto.HgZeroKnowledgeE2ee
import com.darylgroups.hgchat.fcm.HgCallNotifier
import com.darylgroups.hgchat.media.MediaUploadWorker
import com.darylgroups.hgchat.security.EncryptedTokenStore
import com.darylgroups.hgchat.security.HgSecurityVault
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class HgWebBridge(
    private val context: Context,
    private val store: EncryptedTokenStore,
    private val onRequestPermissions: () -> Unit = {},
    private val onKeepScreenOn: (Boolean) -> Unit = {},
    private val onHaptic: (Int) -> Unit = {},
    private val onGoogleSignIn: () -> Unit = {},
    private val onCallStateChanged: (Boolean, Boolean) -> Unit = { _, _ -> },
    private val onRequestPip: () -> Unit = {}
) {
    companion object {
        private val sharedIoExecutor = Executors.newCachedThreadPool()
    }

    private var callAudioFocusRequest: AudioFocusRequest? = null

    @JavascriptInterface
    fun getDeviceId(): String = store.getOrCreateDeviceId()

    @JavascriptInterface
    fun getDeviceName(): String {
        val brand = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val raw = when {
            model.isBlank() && brand.isBlank() -> "Android Device"
            model.startsWith(brand, ignoreCase = true) -> model
            brand.isBlank() -> model
            else -> "${brand.replaceFirstChar { it.uppercase() }} $model"
        }
        val clean = raw.filter { it in ' '..'~' }.trim().ifBlank { "Android Device" }
        return "$clean (Android)"
    }

    @JavascriptInterface
    fun getAuthToken(): String = store.getAuthToken()

    @JavascriptInterface
    fun dismissIncomingCall(chatId: String, callId: String) {
        HgCallNotifier.markCallAnswered(context, chatId, callId)
    }

    @JavascriptInterface
    fun setCallForegroundState(
        active: Boolean,
        video: Boolean,
        chatId: String?,
        callId: String?,
        peerName: String?
    ) {
        setCallForegroundState(active, video, chatId, callId, peerName, HgCallForegroundService.isGroupCall)
    }

    @JavascriptInterface
    fun setCallForegroundState(
        active: Boolean,
        video: Boolean,
        chatId: String?,
        callId: String?,
        peerName: String?,
        isGroup: Boolean
    ) {
        val cid = chatId.orEmpty()
        val call = callId.orEmpty()
        if (active) {
            dismissIncomingCall(cid, call)
            HgCallForegroundService.start(
                context = context,
                chatId = cid,
                callId = call,
                peerName = peerName.orEmpty(),
                video = video,
                isGroup = isGroup
            )
        } else {
            HgCallNotifier.cancelCall(context, cid, call, markMissed = false)
            HgCallForegroundService.stop(context)
        }
        onCallStateChanged(active, video)
    }

    @JavascriptInterface
    fun enqueueNativeUpload(chatId: String, uriString: String, fileName: String, mimeType: String): String {
        val workId = MediaUploadWorker.enqueue(
            context = context,
            chatId = chatId,
            uri = Uri.parse(uriString),
            fileName = fileName,
            mimeType = mimeType
        )
        return workId.toString()
    }

    @JavascriptInterface
    fun enterCallPip() {
        onRequestPip()
    }

    @JavascriptInterface
    fun signInWithGoogle() {
        onGoogleSignIn()
    }

    @JavascriptInterface
    fun setAuthToken(token: String?) {
        val clean = token?.trim().orEmpty()
        if (clean.isEmpty()) return
        val changed = clean != store.getAuthToken()
        if (changed) {
            store.saveAuthToken(clean)
        }
        syncFcmTokenToServer()
    }

    @JavascriptInterface
    fun onLogout() {
        store.saveAuthToken("")
        HgZeroKnowledgeE2ee.clearMemoryCache()
        com.darylgroups.hgchat.data.ws.HgOfflineOutboxStore.clearAll()
        HgCallForegroundService.stop(context)
        HgCallNotifier.markCallAnswered(context, "", "")
    }

    @JavascriptInterface
    fun triggerIncomingCall(chatId: String?, callId: String?, callerName: String?, isVideo: Boolean) {
        triggerIncomingCall(chatId, callId, callerName, isVideo, false)
    }

    @JavascriptInterface
    fun triggerIncomingCall(
        chatId: String?,
        callId: String?,
        callerName: String?,
        isVideo: Boolean,
        isGroup: Boolean
    ) {
        val cid = chatId?.trim().orEmpty().ifEmpty { "incoming" }
        val call = callId?.trim().orEmpty()
        if (HgCallNotifier.isCallActive(cid, call)) {
            return
        }
        val name = callerName?.trim().orEmpty().ifEmpty { "Cuộc gọi đến HG CHAT" }
        HgCallNotifier.showIncomingCall(context, cid, call, name, isVideo, isGroup)
    }

    @JavascriptInterface
    fun requestDevicePermissions() {
        onRequestPermissions()
    }

    @JavascriptInterface
    fun getPlatformInfo(): String {
        return JSONObject().apply {
            put("platform", "android-native")
            put("version", BuildConfig.VERSION_NAME)
            put("deviceName", getDeviceName())
            put("googleNative", true)
        }.toString()
    }

    @JavascriptInterface
    fun hasBluetoothAudio(): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.availableCommunicationDevices.any {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
            } else {
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    @JavascriptInterface
    fun setAudioRoute(route: String) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (am.mode != AudioManager.MODE_IN_COMMUNICATION) {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
            }
            when (route.lowercase()) {
                "bluetooth" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val btDev = am.availableCommunicationDevices.firstOrNull {
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                        }
                        if (btDev != null) {
                            am.setCommunicationDevice(btDev)
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        applySafeAudioRoute(am, false)
                        @Suppress("DEPRECATION")
                        am.startBluetoothSco()
                        @Suppress("DEPRECATION")
                        am.isBluetoothScoOn = true
                    }
                }
                "speaker" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val spkDev = am.availableCommunicationDevices.firstOrNull {
                            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                        }
                        if (spkDev != null) {
                            am.setCommunicationDevice(spkDev)
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        try {
                            am.stopBluetoothSco()
                            am.isBluetoothScoOn = false
                        } catch (_: Exception) {
                        }
                        @Suppress("DEPRECATION")
                        applySafeAudioRoute(am, true)
                    }
                }
                else -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val earDev = am.availableCommunicationDevices.firstOrNull {
                            it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                        }
                        if (earDev != null) {
                            am.setCommunicationDevice(earDev)
                        } else {
                            am.clearCommunicationDevice()
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        try {
                            am.stopBluetoothSco()
                            am.isBluetoothScoOn = false
                        } catch (_: Exception) {
                        }
                        @Suppress("DEPRECATION")
                        applySafeAudioRoute(am, false)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    @JavascriptInterface
    fun setSpeakerphoneOn(enabled: Boolean) {
        setAudioRoute(if (enabled) "speaker" else "earpiece")
    }

    @JavascriptInterface
    fun setKeepScreenOn(enabled: Boolean) {
        onKeepScreenOn(enabled)
    }

    @JavascriptInterface
    fun haptic(style: Int) {
        onHaptic(style)
    }

    @JavascriptInterface
    fun declineCall(chatId: String?, callId: String?) {
        notifyCallDeclined(chatId.orEmpty(), callId.orEmpty())
    }

    private fun resolveFreshJwt(): String {
        val fresh = runCatching {
            FirebaseAuth.getInstance().currentUser?.let {
                Tasks.await(it.getIdToken(false), 6, TimeUnit.SECONDS).token
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
        if (!fresh.isNullOrBlank()) {
            store.saveAuthToken(fresh)
            return fresh
        }
        return store.getAuthToken()
    }

    @JavascriptInterface
    fun notifyCallEnded(chatId: String?, callId: String?, durationSec: Int) {
        val cid = chatId.orEmpty()
        val call = callId.orEmpty()
        if (cid.isEmpty() && call.isEmpty()) return

        sharedIoExecutor.execute {
            val jwt = resolveFreshJwt()
            if (jwt.isEmpty()) return@execute
            try {
                val url = URL("${BuildConfig.BASE_URL}/api/calls/ring")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 6000
                    readTimeout = 6000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer $jwt")
                    setRequestProperty("X-Device-Id", store.getOrCreateDeviceId())
                    setRequestProperty("X-Device-Name", getDeviceName())
                }
                val body = JSONObject().apply {
                    put("chat_id", cid)
                    if (call.isNotEmpty()) put("call_id", call)
                    put("ended", true)
                    put("duration_sec", durationSec)
                }.toString()
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    @JavascriptInterface
    fun openFullScreenCallSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                val i = Intent(
                    Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                    Uri.parse("package:${context.packageName}")
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivity(i)
            } catch (_: Exception) {
            }
        }
    }

    @JavascriptInterface
    fun openOverlaySettings() {
        try {
            val i = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(i)
        } catch (_: Exception) {
        }
    }

    @JavascriptInterface
    fun openOemBackgroundSettings() {
        val m = Build.MANUFACTURER.lowercase()
        val candidates = when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> listOf(
                Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT)
            )
            m.contains("oppo") || m.contains("realme") -> listOf(
                Intent().setClassName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                Intent().setClassName("com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity")
            )
            m.contains("vivo") -> listOf(
                Intent().setClassName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                Intent().setClassName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")
            )
            m.contains("samsung") -> listOf(
                Intent().setClassName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")
            )
            else -> emptyList()
        }
        for (it in candidates) {
            try {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(it)
                return
            } catch (_: Exception) {
            }
        }
        openBatteryOptimizationSettings()
    }

    @JavascriptInterface
    fun openBatteryOptimizationSettings() {
        try {
            val direct = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(direct)
        } catch (_: Exception) {
            try {
                val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
            } catch (_: Exception) {
            }
        }
    }

    @JavascriptInterface
    fun openAppNotificationSettings() {
        try {
            val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(i)
        } catch (_: Exception) {
            openAppDetailsSettings()
        }
    }

    @JavascriptInterface
    fun openAppDetailsSettings() {
        try {
            val i = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(i)
        } catch (_: Exception) {
        }
    }

    fun syncFcmTokenToServer() {
        sharedIoExecutor.execute {
            val jwt = resolveFreshJwt()
            if (jwt.isEmpty()) return@execute

            var fcm = store.getFcmToken()
            if (fcm.isEmpty()) {
                fcm = runCatching {
                    Tasks.await(FirebaseMessaging.getInstance().token, 6, TimeUnit.SECONDS)
                }.getOrNull()?.trim().orEmpty()
                if (fcm.isNotEmpty()) {
                    store.saveFcmToken(fcm)
                }
            }
            if (fcm.isEmpty()) return@execute

            try {
                val deviceName = getDeviceName()
                val url = URL("${BuildConfig.BASE_URL}/api/push/subscribe")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer $jwt")
                    setRequestProperty("X-Device-Id", store.getOrCreateDeviceId())
                    setRequestProperty("X-Device-Name", deviceName)
                }
                val body = JSONObject().apply {
                    put("endpoint", "fcm://$fcm")
                    put("p256dh", "fcm")
                    put("auth", "fcm")
                    put("device_name", "$deviceName (FCM)")
                }.toString()
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    fun notifyCallDeclined(chatId: String, callId: String) {
        HgSecurityVault.declineCallDirectHttp(context, chatId, callId)
        if (chatId.isEmpty() && callId.isEmpty()) return

        sharedIoExecutor.execute {
            val jwt = resolveFreshJwt()
            if (jwt.isEmpty()) return@execute
            try {
                val deviceName = getDeviceName()
                val url = URL("${BuildConfig.BASE_URL}/api/calls/ring")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 6000
                    readTimeout = 6000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer $jwt")
                    setRequestProperty("X-Device-Id", store.getOrCreateDeviceId())
                    setRequestProperty("X-Device-Name", deviceName)
                }
                val body = JSONObject().apply {
                    put("chat_id", chatId)
                    if (callId.isNotEmpty()) put("call_id", callId)
                    put("declined", true)
                }.toString()
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    @JavascriptInterface
    fun setCallAudioMode(active: Boolean, video: Boolean) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (active) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .build()
                    callAudioFocusRequest = req
                    am.requestAudioFocus(req)
                } else {
                    @Suppress("DEPRECATION")
                    am.requestAudioFocus(null, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                }
                if (am.mode != AudioManager.MODE_IN_COMMUNICATION) {
                    am.mode = AudioManager.MODE_IN_COMMUNICATION
                }
                val initialRoute = when {
                    hasBluetoothAudio() -> "bluetooth"
                    video -> "speaker"
                    else -> "earpiece"
                }
                setAudioRoute(initialRoute)
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    am.clearCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    try {
                        am.stopBluetoothSco()
                        am.isBluetoothScoOn = false
                    } catch (_: Exception) {
                    }
                    @Suppress("DEPRECATION")
                    applySafeAudioRoute(am, false)
                }
                am.mode = AudioManager.MODE_NORMAL
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    callAudioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                    callAudioFocusRequest = null
                } else {
                    @Suppress("DEPRECATION")
                    am.abandonAudioFocus(null)
                }
            }
        } catch (_: Exception) {
        }
    }
}

private var hgLastAudioRouteTarget: Boolean? = null
private var hgLastAudioRouteAtMs: Long = 0L
private val hgAudioRouteHandler = android.os.Handler(android.os.Looper.getMainLooper())
private var hgPendingAudioRouteRunnable: Runnable? = null

private fun applySafeAudioRoute(am: AudioManager, enableSpeaker: Boolean) {
    val now = android.os.SystemClock.elapsedRealtime()
    if (hgLastAudioRouteTarget == enableSpeaker && (now - hgLastAudioRouteAtMs) < 1000L) {
        return
    }
    hgPendingAudioRouteRunnable?.let { hgAudioRouteHandler.removeCallbacks(it) }
    val task = Runnable {
        try {
            if (am.mode != AudioManager.MODE_IN_COMMUNICATION) {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
            }
            @Suppress("DEPRECATION")
            if (am.isSpeakerphoneOn != enableSpeaker) {
                am.isSpeakerphoneOn = enableSpeaker
            }
            hgLastAudioRouteTarget = enableSpeaker
            hgLastAudioRouteAtMs = android.os.SystemClock.elapsedRealtime()
        } catch (_: Throwable) {
        }
    }
    hgPendingAudioRouteRunnable = task
    hgAudioRouteHandler.postDelayed(task, 250L)
}