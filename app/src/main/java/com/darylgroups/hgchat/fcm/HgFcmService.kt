package com.darylgroups.hgchat.fcm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.darylgroups.hgchat.MainActivity
import com.darylgroups.hgchat.R
import com.darylgroups.hgchat.bridge.HgWebBridge
import com.darylgroups.hgchat.security.EncryptedTokenStore

class HgFcmService : FirebaseMessagingService() {

    companion object {
        @Volatile
        private var fcmWakeLock: PowerManager.WakeLock? = null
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
        val kind = data["kind"] ?: "message"
        val chatId = data["chatId"] ?: data["chat_id"] ?: ""
        val callId = data["callId"] ?: data["call_id"] ?: ""
        val title = data["title"] ?: message.notification?.title ?: "HG CHAT"
        val callerName = data["callerName"]?.takeIf { it.isNotBlank() }
            ?: title.removePrefix("Cuộc gọi đến - ").trim().ifEmpty { title }
        val body = data["body"] ?: message.notification?.body ?: "Bạn có tin nhắn mới"
        val isVideo = data["video"] == "true" || data["video"] == "1"
        val pushTs = data["ts"]?.toLongOrNull() ?: 0L

        if (kind == "missed_call") {
            HgCallNotifier.cancelCall(applicationContext, chatId, callId, callerName, isVideo, markMissed = true)
            return
        }

        if (kind == "call_ended") {
            HgCallNotifier.cancelCall(applicationContext, chatId, callId, markMissed = false)
            return
        }

        if (kind == "call") {
            if (pushTs > 0L && System.currentTimeMillis() - pushTs > 50_000L) {
                return
            }
            wakeScreenForCall()
            HgCallNotifier.showIncomingCall(applicationContext, chatId, callId, callerName, isVideo)
        } else {
            showMessageNotification(chatId, title, body)
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeScreenForCall() {
        try {
            fcmWakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {}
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
