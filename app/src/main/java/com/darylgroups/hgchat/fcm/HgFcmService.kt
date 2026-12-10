package com.darylgroups.hgchat.fcm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.darylgroups.hgchat.MainActivity
import com.darylgroups.hgchat.R
import com.darylgroups.hgchat.bridge.HgWebBridge
import com.darylgroups.hgchat.call.HgCallForegroundService
import com.darylgroups.hgchat.crypto.HgZeroKnowledgeE2ee
import com.darylgroups.hgchat.security.EncryptedTokenStore
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class HgFcmService : FirebaseMessagingService() {

    companion object {
        @Volatile
        private var fcmWakeLock: PowerManager.WakeLock? = null
        private const val MAX_CALL_AGE_MS = 60_000L
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val store = EncryptedTokenStore(applicationContext)
        store.saveFcmToken(token)
        HgWebBridge(applicationContext, store).syncFcmTokenToServer()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val kind = (data["kind"] ?: "message").trim().lowercase()
        val chatId = (data["chatId"] ?: data["chat_id"] ?: "").trim()
        val callId = (data["callId"] ?: data["call_id"] ?: "").trim()
        val title = data["title"] ?: message.notification?.title ?: "HG CHAT"
        val callerName = data["callerName"]?.takeIf { it.isNotBlank() }
            ?: title.removePrefix("Cuộc gọi đến - ").trim().ifEmpty { title }
        val rawBody = data["body"] ?: message.notification?.body ?: "Bạn có tin nhắn mới"
        val isVideo = data["video"] == "true" || data["video"] == "1"
        val isGroup = data["is_group"] == "true" ||
                data["is_group"] == "1" ||
                (!data["chat_type"].isNullOrBlank() && data["chat_type"] != "direct")

        when (kind) {
            "missed_call" -> {
                HgCallNotifier.cancelCall(applicationContext, chatId, callId, callerName, isVideo, markMissed = true)
                return
            }
            "call_ended", "end_call", "call_cancelled" -> {
                HgCallNotifier.cancelCall(applicationContext, chatId, callId, markMissed = false)
                return
            }
            "call", "incoming_call" -> {
                if (isCallPushExpired(message, data["ts"])) {
                    return
                }
                if (HgCallNotifier.isCallActive(chatId, callId)) {
                    return
                }
                wakeScreenForCall()
                HgCallNotifier.showIncomingCall(applicationContext, chatId, callId, callerName, isVideo, isGroup)
                return
            }
        }

        if (chatId.isNotBlank()) {
            com.darylgroups.hgchat.data.ws.HgRealtimeBus.notifyChatUpdated(chatId)
            if (com.darylgroups.hgchat.data.ws.HgRealtimeBus.activeChatId == chatId) {
                return
            }
        }

        val displayBody = formatNotificationBody(chatId, rawBody)
        showMessageNotification(chatId, title, displayBody)
    }

    private fun isCallPushExpired(message: RemoteMessage, rawTsStr: String?): Boolean {
        val now = System.currentTimeMillis()
        val sentTime = message.sentTime
        if (sentTime > 0L) {
            val ageMs = now - sentTime
            return ageMs > MAX_CALL_AGE_MS
        }
        val rawTs = rawTsStr?.toLongOrNull() ?: 0L
        if (rawTs <= 0L) return false
        val normalizedTsMs = if (rawTs in 1L..9_999_999_999L) rawTs * 1000L else rawTs
        val diff = now - normalizedTsMs
        // Chỉ loại bỏ nếu chắc chắn đã quá cũ và không phải do đồng hồ máy chạy nhanh hơn server
        return diff > MAX_CALL_AGE_MS
    }

    private fun formatNotificationBody(chatId: String, rawBody: String): String {
        val trimmed = rawBody.trim()
        if ((trimmed.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX) || trimmed.startsWith(HgZeroKnowledgeE2ee.E2EE_FILE_PREFIX_V2))) {
            return "📎 Đã gửi một tệp đính kèm được mã hóa"
        }
        if ((trimmed.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX) || (trimmed.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V3) || trimmed.startsWith(HgZeroKnowledgeE2ee.E2EE_TEXT_PREFIX_V2)))) {
            if (chatId.isNotBlank()) {
                val decrypted = HgZeroKnowledgeE2ee.decryptText(applicationContext, chatId, trimmed)
                if (!decrypted.startsWith("[")) {
                    return decrypted
                }
            }
            return "🔒 Tin nhắn được mã hóa đầu cuối"
        }
        return rawBody
    }

    @Suppress("DEPRECATION")
    private fun wakeScreenForCall() {
        try {
            fcmWakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                "hgchat:fcm_call_wake"
            )
            wl.acquire(20_000L)
            fcmWakeLock = wl
        } catch (_: Exception) {
        }
    }

    private fun showMessageNotification(chatId: String, title: String, body: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notifId = (chatId.hashCode() and 0x7fffffff).coerceAtLeast(1000)
        val channelId = "hgchat_messages_v1"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(channelId, "Tin nhắn HG CHAT", NotificationManager.IMPORTANCE_HIGH)
            nm.createNotificationChannel(ch)
        }
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_chat_id", chatId)
        }
        val pi = PendingIntent.getActivity(
            this, notifId + 10, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(notifId, notif)
    }
}