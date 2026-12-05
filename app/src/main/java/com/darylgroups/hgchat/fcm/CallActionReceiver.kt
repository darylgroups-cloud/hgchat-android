package com.darylgroups.hgchat.fcm

import com.darylgroups.hgchat.security.HgSecurityVault
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.darylgroups.hgchat.bridge.HgWebBridge
import com.darylgroups.hgchat.security.EncryptedTokenStore

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val chatId = intent.getStringExtra("chatId").orEmpty()
        val callId = intent.getStringExtra("callId").orEmpty()
        HgCallNotifier.cancelCall(context, chatId, callId, markMissed = false)
        HgSecurityVault.declineCallDirectHttp(context.applicationContext, chatId, callId)
        val store = EncryptedTokenStore(context.applicationContext)
        HgWebBridge(context.applicationContext, store).notifyCallDeclined(chatId, callId)
    }
}
