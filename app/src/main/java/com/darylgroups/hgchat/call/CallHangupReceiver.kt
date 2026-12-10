package com.darylgroups.hgchat.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.darylgroups.hgchat.BuildConfig
import com.darylgroups.hgchat.security.EncryptedTokenStore
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class CallHangupReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_HANGUP_ACTIVE_CALL = "com.darylgroups.hgchat.ACTION_HANGUP_ACTIVE_CALL"
        private val executor = Executors.newSingleThreadExecutor()
    }

    override fun onReceive(context: Context, intent: Intent) {
        val chatId = intent.getStringExtra("chatId").orEmpty().ifEmpty { HgCallForegroundService.currentChatId }
        val callId = intent.getStringExtra("callId").orEmpty().ifEmpty { HgCallForegroundService.currentCallId }
        val isVideo = intent.getBooleanExtra("video", HgCallForegroundService.isVideoCall)
        val isGroup = intent.getBooleanExtra("isGroup", intent.getBooleanExtra("is_group", false))

        HgCallForegroundService.stop(context)

        context.sendBroadcast(Intent("com.darylgroups.hgchat.INTERNAL_WEB_HANGUP").apply {
            setPackage(context.packageName)
        })

        val store = EncryptedTokenStore(context.applicationContext)
        val jwt = store.getAuthToken()
        if (!isGroup && jwt.isNotEmpty() && chatId.isNotEmpty()) {
            executor.execute {
                try {
                    val url = URL("${BuildConfig.BASE_URL}/api/calls/ring")
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 6000
                        readTimeout = 6000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("Authorization", "Bearer $jwt")
                    }
                    val body = JSONObject().apply {
                        put("chat_id", chatId)
                        if (callId.isNotEmpty()) put("call_id", callId)
                        put("video", isVideo)
                        put("ended", true)
                    }.toString()
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    conn.responseCode
                    conn.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }
}
