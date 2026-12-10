package com.darylgroups.hgchat.fcm

import com.darylgroups.hgchat.security.HgSecurityVault
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.darylgroups.hgchat.MainActivity
import com.darylgroups.hgchat.R
import com.darylgroups.hgchat.call.CallRingActivity

object HgCallNotifier {
    const val ACTION_CLOSE_RING_UI = "VN_HGCHAT_CLOSE_RING_UI"
    const val ACTION_SHOW_INCOMING_UI = "VN_HGCHAT_SHOW_INCOMING_UI"
    const val CALL_NOTIF_ID = 9108
    private const val CHANNEL_CALLS = "hgchat_calls_v5"
    private const val CHANNEL_MISSED = "hgchat_missed_calls_v1"
    private const val DISMISS_TTL_MS = 45_000L

    @Volatile private var activeChatId: String = ""
    @Volatile private var activeCallId: String = ""

    fun isCallActive(chatId: String?, callId: String?): Boolean = isActiveCall(chatId, callId)

    fun isActiveCall(chatId: String?, callId: String?): Boolean {
        val cid = chatId?.trim().orEmpty()
        val call = callId?.trim().orEmpty()
        val curCall = activeCallId.trim()
        val curChat = activeChatId.trim()
        if (call.isNotEmpty() && curCall.isNotEmpty()) {
            return call == curCall
        }
        if (cid.isNotEmpty() && curChat.isNotEmpty()) {
            return cid == curChat && curCall.isNotEmpty()
        }
        return curCall.isNotEmpty()
    }



    @Volatile private var activeStartedAt: Long = 0L
    @Volatile private var activeWakeLock: PowerManager.WakeLock? = null
    @Volatile private var activeRingtone: Ringtone? = null
    @Volatile private var activeVibrator: Vibrator? = null
    private val dismissedKeys = LinkedHashMap<String, Long>()

    @Synchronized
    private fun pruneDismissed(now: Long) {
        val it = dismissedKeys.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value > DISMISS_TTL_MS) it.remove()
        }
    }

    @Synchronized
    private fun markDismissed(chatId: String, callId: String) {
        val now = System.currentTimeMillis()
        pruneDismissed(now)
        val cleanCall = callId.trim()
        val cleanChat = chatId.trim()
        if (cleanCall.isNotBlank()) {
            dismissedKeys["call:$cleanCall"] = now
        } else if (cleanChat.isNotBlank() && cleanChat != "incoming") {
            dismissedKeys["chat:$cleanChat"] = now
        }
    }

    @Synchronized
    private fun isRecentlyDismissed(chatId: String, callId: String): Boolean {
        val now = System.currentTimeMillis()
        pruneDismissed(now)
        val cleanCall = callId.trim()
        if (cleanCall.isNotBlank()) {
            return dismissedKeys.containsKey("call:$cleanCall")
        }
        val cleanChat = chatId.trim()
        if (cleanChat.isNotBlank() && cleanChat != "incoming") {
            val chatTs = dismissedKeys["chat:$cleanChat"] ?: 0L
            if (chatTs > 0L && now - chatTs < 3_500L) return true
        }
        return false
    }

    @Synchronized
    fun resetActiveSession(chatId: String = "", callId: String = "") {
        val cleanChat = chatId.trim()
        val cleanCall = callId.trim()
        val shouldReset = (cleanChat.isEmpty() && cleanCall.isEmpty()) ||
                (cleanCall.isNotEmpty() && cleanCall == activeCallId) ||
                (cleanChat.isNotEmpty() && cleanChat == activeChatId)
        if (shouldReset) {
            activeChatId = ""
            activeCallId = ""
            activeStartedAt = 0L
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireWakeLock(context: Context) {
        try {
            activeWakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {}
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                "hgchat:incoming_call_wake"
            )
            wl.acquire(20_000L)
            activeWakeLock = wl
        } catch (_: Exception) {}
    }

    @Synchronized
    fun startRinging(context: Context) {
        val appCtx = context.applicationContext
        if (activeRingtone == null) {
            try {
                val uri: Uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                if (activeRingtone?.isPlaying == true) return
                activeRingtone = RingtoneManager.getRingtone(appCtx, uri)?.apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        audioAttributes = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        isLooping = true
                    }
                    play()
                }
            } catch (_: Exception) {}
        }

        if (activeVibrator == null) {
            try {
                val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (appCtx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    appCtx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                }
                if (vib.hasVibrator()) {
                    val pattern = longArrayOf(0, 800, 500, 800, 700)
                    val effect = VibrationEffect.createWaveform(pattern, 0)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val attrs = VibrationAttributes.Builder()
                            .setUsage(VibrationAttributes.USAGE_RINGTONE)
                            .build()
                        vib.vibrate(effect, attrs)
                    } else {
                        @Suppress("DEPRECATION")
                        val audioAttrs = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                        @Suppress("DEPRECATION")
                        vib.vibrate(effect, audioAttrs)
                    }
                    activeVibrator = vib
                }
            } catch (_: Exception) {}
        }
    }

    @Synchronized
    fun stopRinging() {
        try {
            activeRingtone?.stop()
        } catch (_: Exception) {}
        activeRingtone = null
        try {
            activeVibrator?.cancel()
        } catch (_: Exception) {}
        activeVibrator = null
    }

    private fun isDuplicateIncomingCall(cleanChatId: String, cleanCallId: String, now: Long): Boolean {
        return when {
            cleanCallId.isNotEmpty() && activeCallId.isNotEmpty() ->
                cleanCallId == activeCallId && (now - activeStartedAt < 45_000L)
            cleanCallId.isNotEmpty() || activeCallId.isNotEmpty() ->
                false
            else ->
                cleanChatId.isNotEmpty() && cleanChatId == activeChatId && (now - activeStartedAt < 6_000L)
        }
    }

    fun registerForegroundIncomingCall(context: Context, chatId: String, callId: String): Boolean {
        val cleanChatId = if (chatId == "incoming" && activeChatId.isNotEmpty()) activeChatId else chatId.trim()
        val cleanCallId = callId.trim()
        if (isRecentlyDismissed(cleanChatId, cleanCallId)) return false
        val now = System.currentTimeMillis()
        if (isDuplicateIncomingCall(cleanChatId, cleanCallId, now)) return false
        if (activeChatId.isNotEmpty() || activeCallId.isNotEmpty()) {
            stopRinging()
            clearAllCallNotifications(context, activeChatId)
        }
        activeChatId = cleanChatId
        activeCallId = cleanCallId
        activeStartedAt = now
        startRinging(context)
        return true
    }

    fun showIncomingCall(
        context: Context,
        chatId: String,
        callId: String,
        callerName: String,
        isVideo: Boolean,
        isGroup: Boolean = false
    ) {
        val cleanChatId = if (chatId == "incoming" && activeChatId.isNotEmpty()) activeChatId else chatId.trim()
        val cleanCallId = callId.trim()
        if (isRecentlyDismissed(cleanChatId, cleanCallId)) return

        val now = System.currentTimeMillis()
        if (isDuplicateIncomingCall(cleanChatId, cleanCallId, now)) {
            return
        }

        if (activeChatId.isNotEmpty() || activeCallId.isNotEmpty()) {
            stopRinging()
            clearAllCallNotifications(context, activeChatId)
        }

        val displayCaller = if (HgSecurityVault.isStealthMode(context)) "Cuộc gọi bảo mật" else callerName
        val screenUnlocked = try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            pm.isInteractive && !km.isKeyguardLocked
        } catch (_: Exception) {
            false
        }

        if (MainActivity.isForeground && screenUnlocked) {
            activeChatId = cleanChatId
            activeCallId = cleanCallId
            activeStartedAt = now
            startRinging(context)
            context.sendBroadcast(Intent(ACTION_SHOW_INCOMING_UI).apply {
                setPackage(context.packageName)
                putExtra("chatId", cleanChatId)
                putExtra("callId", cleanCallId)
                putExtra("callerName", displayCaller)
                putExtra("isVideo", isVideo)
                putExtra("video", isVideo)
                putExtra("incoming_video", isVideo)
                putExtra("isGroup", isGroup)
                putExtra("is_group", isGroup)
            })
            return
        }

        activeChatId = cleanChatId
        activeCallId = cleanCallId
        activeStartedAt = now
        acquireWakeLock(context)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notifId = CALL_NOTIF_ID

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_CALLS,
                "Cuộc gọi đến HG CHAT",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Thông báo ưu tiên cuộc gọi thoại và video"
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setBypassDnd(true)
            }
            nm.createNotificationChannel(channel)
        }

        val fullScreenIntent = Intent(context, CallRingActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_USER_ACTION
            putExtra("chatId", cleanChatId)
            putExtra("callId", cleanCallId)
            putExtra("callerName", displayCaller)
            putExtra("isVideo", isVideo)
            putExtra("video", isVideo)
            putExtra("incoming_video", isVideo)
            putExtra("isGroup", isGroup)
            putExtra("is_group", isGroup)
            putExtra("notifId", notifId)
        }
        val fullScreenPi = PendingIntent.getActivity(
            context, notifId, fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val answerIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("incoming_chat_id", cleanChatId)
            putExtra("incoming_call_id", cleanCallId)
            putExtra("incoming_video", isVideo)
            putExtra("isGroup", isGroup)
            putExtra("is_group", isGroup)
            putExtra("chatId", cleanChatId)
            putExtra("callId", cleanCallId)
            putExtra("video", isVideo)
            putExtra("auto_answer", true)
            putExtra("autoAnswer", true)
            putExtra("cancel_notif_id", notifId)
        }
        val answerPi = PendingIntent.getActivity(
            context, notifId + 1, answerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val declineIntent = Intent(context, CallActionReceiver::class.java).apply {
            action = "VN_HGCHAT_DECLINE_CALL"
            putExtra("notifId", notifId)
            putExtra("chatId", cleanChatId)
            putExtra("callId", cleanCallId)
        }
        val declinePi = PendingIntent.getBroadcast(
            context, notifId + 2, declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        startRinging(context)

        context.sendBroadcast(Intent(ACTION_SHOW_INCOMING_UI).apply {
            setPackage(context.packageName)
            putExtra("chatId", cleanChatId)
            putExtra("callId", cleanCallId)
            putExtra("callerName", displayCaller)
            putExtra("isVideo", isVideo)
            putExtra("video", isVideo)
            putExtra("incoming_video", isVideo)
            putExtra("isGroup", isGroup)
            putExtra("is_group", isGroup)
        })

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val caller = Person.Builder()
                .setName(displayCaller)
                .setImportant(true)
                .build()
            val style = Notification.CallStyle.forIncomingCall(caller, declinePi, answerPi)
                .setIsVideo(isVideo)
            val notif = Notification.Builder(context, CHANNEL_CALLS)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setStyle(style)
                .addPerson(caller)
                .setFullScreenIntent(fullScreenPi, true)
                .setCategory(Notification.CATEGORY_CALL)
                .setOngoing(true)
                .build()
            nm.notify(notifId, notif)
        } else {
            val notif = NotificationCompat.Builder(context, CHANNEL_CALLS)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(displayCaller)
                .setContentText(if (isVideo) "Đang gọi Video HG CHAT..." else "Đang gọi Thoại HG CHAT...")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(Notification.CATEGORY_CALL)
                .setFullScreenIntent(fullScreenPi, true)
                .addAction(0, "Từ chối", declinePi)
                .addAction(0, "Nghe máy", answerPi)
                .setOngoing(true)
                .build()
            nm.notify(notifId, notif)
        }

        val canFull = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || nm.canUseFullScreenIntent()
        val canOverlay = Settings.canDrawOverlays(context)
        if (!MainActivity.isForeground && (!screenUnlocked || canOverlay || !canFull)) {
            try {
                context.startActivity(fullScreenIntent)
            } catch (_: Exception) {}
        }
    }

    fun markCallAnswered(context: Context, chatId: String, callId: String) {
        cancelCall(context, chatId, callId, markMissed = false)
        context.sendBroadcast(Intent(ACTION_CLOSE_RING_UI).apply {
            setPackage(context.packageName)
            putExtra("chatId", chatId)
            putExtra("callId", callId)
        })
    }

    fun showMissedCall(
        context: Context,
        chatId: String,
        callerName: String,
        isVideo: Boolean
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_MISSED,
                "Cuộc gọi nhỡ HG CHAT",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Thông báo khi bỏ lỡ cuộc gọi thoại hoặc video"
            }
            nm.createNotificationChannel(ch)
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (chatId.isNotEmpty() && chatId != "incoming") {
                putExtra("open_chat_id", chatId)
            }
        }
        val missedId = (if (chatId.isNotEmpty()) (chatId.hashCode() and 0x7fffffff) else 9001) + 5000
        val pi = PendingIntent.getActivity(
            context, missedId, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val label = if (isVideo) "Cuộc gọi video nhỡ" else "Cuộc gọi nhỡ"
        val notif = NotificationCompat.Builder(context, CHANNEL_MISSED)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(label)
            .setContentText(callerName.ifEmpty { "Thành viên HG CHAT" })
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(missedId, notif)
    }

    private fun clearAllCallNotifications(context: Context, chatId: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(CALL_NOTIF_ID)
        if (chatId.isNotEmpty()) nm.cancel(chatId.hashCode())
        nm.cancel("incoming".hashCode())
        nm.cancel(9001)
    }

    private fun broadcastCloseRing(context: Context, callId: String, chatId: String) {
        context.sendBroadcast(Intent(ACTION_CLOSE_RING_UI).apply {
            setPackage(context.packageName)
            putExtra("callId", callId)
            putExtra("chatId", chatId)
        })
        context.sendBroadcast(Intent(CallRingActivity.ACTION_CLOSE_RING).apply {
            setPackage(context.packageName)
            putExtra("callId", callId)
            putExtra("chatId", chatId)
        })
    }

    fun cancelCall(
        context: Context,
        chatId: String,
        callId: String = "",
        callerName: String = "",
        isVideo: Boolean = false,
        markMissed: Boolean = false
    ) {
        val targetChat = chatId.ifBlank { activeChatId }
        val targetCall = callId.ifBlank { activeCallId }
        val alreadyHandled = isRecentlyDismissed(targetChat, targetCall)
        markDismissed(targetChat, targetCall)
        resetActiveSession(targetChat, targetCall)
        stopRinging()
        clearAllCallNotifications(context, targetChat)
        broadcastCloseRing(context, targetCall, targetChat)
        if (markMissed && !alreadyHandled) {
            showMissedCall(context, targetChat, callerName, isVideo)
        }
    }

    fun cancelCallNotification(context: Context, callId: String, chatId: String) {
        resetActiveSession(chatId, callId)
        stopRinging()
        clearAllCallNotifications(context, chatId)
        broadcastCloseRing(context, callId, chatId)
    }
}

