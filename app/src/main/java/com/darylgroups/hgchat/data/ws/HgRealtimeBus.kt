package com.darylgroups.hgchat.data.ws

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

object HgRealtimeBus {
    @Volatile
    var activeChatId: String = ""

    private val _inboxWsConnected = MutableStateFlow(false)
    val inboxWsConnected = _inboxWsConnected.asStateFlow()

    private val _chatRefreshFlow = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val chatRefreshFlow = _chatRefreshFlow.asSharedFlow()

    private val _inboxPacketsFlow = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val inboxPacketsFlow = _inboxPacketsFlow.asSharedFlow()

    private val _sessionKickedFlow = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val sessionKickedFlow = _sessionKickedFlow.asSharedFlow()

    fun setInboxConnected(connected: Boolean) {
        _inboxWsConnected.value = connected
    }

    fun notifyChatUpdated(chatId: String) {
        if (chatId.isNotBlank()) {
            _chatRefreshFlow.tryEmit(chatId)
        }
    }

    fun emitInboxPacket(pkt: JSONObject) {
        _inboxPacketsFlow.tryEmit(pkt.toString())
    }

    fun emitSessionKicked(reason: String = "Phiên trên thiết bị này đã bị thu hồi từ xa. Vui lòng đăng nhập lại.") {
        _sessionKickedFlow.tryEmit(reason)
    }
}
