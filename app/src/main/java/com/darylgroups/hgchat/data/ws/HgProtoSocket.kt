package com.darylgroups.hgchat.data.ws

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.darylgroups.hgchat.data.crypto.HgCryptoEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

data class QueuedWsPacket(
    val id: String,
    val scopeKey: String,
    val opcode: Byte,
    val payloadJson: String,
    val createdAt: Long
)

data class OfflineOutboxMessage(
    val clientMsgId: String,
    val chatId: String,
    val senderId: String,
    val content: String,
    val msgType: String,
    val replyToId: String,
    val createdAt: Long
)

object HgOfflineOutboxStore {
    private const val PREFS_NAME = "hgchat_offline_outbox_v1"
    private const val FALLBACK_PREFS_NAME = "hgchat_offline_outbox_fallback_v1"
    private const val KEY_WS_OUTBOX = "ws_outbox_arr"
    private const val KEY_MSG_OUTBOX = "msg_outbox_arr"
    private const val MAX_WS_QUEUE_SIZE = 200
    private const val MAX_MSG_QUEUE_SIZE = 200

    private val lock = Any()
    @Volatile private var appCtx: Context? = null
    @Volatile private var cachedPrefs: SharedPreferences? = null

    fun init(context: Context) {
        if (appCtx == null) {
            appCtx = context.applicationContext
        }
    }

    fun isInitialized(): Boolean = appCtx != null

    private fun prefs(): SharedPreferences? {
        cachedPrefs?.let { return it }
        val ctx = appCtx ?: return null
        synchronized(lock) {
            cachedPrefs?.let { return it }
            val created = runCatching {
                val masterKey = MasterKey.Builder(ctx)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    ctx,
                    PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            }.getOrElse {
                ctx.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            }
            cachedPrefs = created
            return created
        }
    }

    fun enqueueWsPacket(scopeKey: String, opcode: Byte, payloadJson: String) {
        if (scopeKey.isBlank() || payloadJson.isBlank()) return
        val sp = prefs() ?: return
        synchronized(lock) {
            val arr = runCatching { JSONArray(sp.getString(KEY_WS_OUTBOX, "[]") ?: "[]") }.getOrDefault(JSONArray())
            val item = JSONObject().apply {
                put("id", UUID.randomUUID().toString())
                put("scope_key", scopeKey)
                put("opcode", opcode.toInt())
                put("payload_json", payloadJson)
                put("created_at", System.currentTimeMillis())
            }
            arr.put(item)
            val trimmed = if (arr.length() > MAX_WS_QUEUE_SIZE) {
                JSONArray().apply {
                    for (i in (arr.length() - MAX_WS_QUEUE_SIZE) until arr.length()) {
                        put(arr.get(i))
                    }
                }
            } else arr
            sp.edit().putString(KEY_WS_OUTBOX, trimmed.toString()).commit()
        }
    }

    fun getWsPackets(scopeKey: String): List<QueuedWsPacket> {
        if (scopeKey.isBlank()) return emptyList()
        val sp = prefs() ?: return emptyList()
        synchronized(lock) {
            val arr = runCatching { JSONArray(sp.getString(KEY_WS_OUTBOX, "[]") ?: "[]") }.getOrDefault(JSONArray())
            val out = mutableListOf<QueuedWsPacket>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("scope_key") != scopeKey) continue
                val id = obj.optString("id")
                val payloadJson = obj.optString("payload_json")
                if (id.isBlank() || payloadJson.isBlank()) continue
                out.add(
                    QueuedWsPacket(
                        id = id,
                        scopeKey = scopeKey,
                        opcode = obj.optInt("opcode", HgCryptoEngine.OP_MSG_BIN.toInt()).toByte(),
                        payloadJson = payloadJson,
                        createdAt = obj.optLong("created_at", 0L)
                    )
                )
            }
            return out.sortedBy { it.createdAt }
        }
    }

    fun removeWsPacket(id: String) {
        if (id.isBlank()) return
        val sp = prefs() ?: return
        synchronized(lock) {
            val arr = runCatching { JSONArray(sp.getString(KEY_WS_OUTBOX, "[]") ?: "[]") }.getOrDefault(JSONArray())
            val next = JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("id") != id) next.put(obj)
            }
            sp.edit().putString(KEY_WS_OUTBOX, next.toString()).commit()
        }
    }

    fun enqueueMessage(
        chatId: String,
        senderId: String,
        content: String,
        msgType: String = "text",
        replyToId: String = ""
    ): OfflineOutboxMessage {
        val now = System.currentTimeMillis()
        val clientMsgId = "local_${now}_${UUID.randomUUID().toString().take(8)}"
        val item = OfflineOutboxMessage(
            clientMsgId = clientMsgId,
            chatId = chatId,
            senderId = senderId,
            content = content,
            msgType = msgType,
            replyToId = replyToId,
            createdAt = now
        )
        val sp = prefs() ?: return item
        synchronized(lock) {
            val arr = runCatching { JSONArray(sp.getString(KEY_MSG_OUTBOX, "[]") ?: "[]") }.getOrDefault(JSONArray())
            arr.put(JSONObject().apply {
                put("client_msg_id", item.clientMsgId)
                put("chat_id", item.chatId)
                put("sender_id", item.senderId)
                put("content", item.content)
                put("msg_type", item.msgType)
                put("reply_to_id", item.replyToId)
                put("created_at", item.createdAt)
            })
            val trimmed = if (arr.length() > MAX_MSG_QUEUE_SIZE) {
                JSONArray().apply {
                    for (i in (arr.length() - MAX_MSG_QUEUE_SIZE) until arr.length()) {
                        put(arr.get(i))
                    }
                }
            } else arr
            sp.edit().putString(KEY_MSG_OUTBOX, trimmed.toString()).commit()
        }
        return item
    }

    fun getPendingMessages(chatId: String? = null): List<OfflineOutboxMessage> {
        val sp = prefs() ?: return emptyList()
        synchronized(lock) {
            val arr = runCatching { JSONArray(sp.getString(KEY_MSG_OUTBOX, "[]") ?: "[]") }.getOrDefault(JSONArray())
            val out = mutableListOf<OfflineOutboxMessage>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val cid = obj.optString("chat_id")
                if (cid.isBlank()) continue
                if (!chatId.isNullOrBlank() && cid != chatId) continue
                val clientMsgId = obj.optString("client_msg_id")
                val content = obj.optString("content")
                if (clientMsgId.isBlank() || content.isBlank()) continue
                out.add(
                    OfflineOutboxMessage(
                        clientMsgId = clientMsgId,
                        chatId = cid,
                        senderId = obj.optString("sender_id"),
                        content = content,
                        msgType = obj.optString("msg_type", "text").ifBlank { "text" },
                        replyToId = obj.optString("reply_to_id"),
                        createdAt = obj.optLong("created_at", 0L)
                    )
                )
            }
            return out.sortedBy { it.createdAt }
        }
    }

    fun removePendingMessage(clientMsgId: String) {
        if (clientMsgId.isBlank()) return
        val sp = prefs() ?: return
        synchronized(lock) {
            val arr = runCatching { JSONArray(sp.getString(KEY_MSG_OUTBOX, "[]") ?: "[]") }.getOrDefault(JSONArray())
            val next = JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("client_msg_id") != clientMsgId) next.put(obj)
            }
            sp.edit().putString(KEY_MSG_OUTBOX, next.toString()).commit()
        }
    }

    fun clearAll() {
        val sp = prefs() ?: return
        synchronized(lock) {
            sp.edit()
                .remove(KEY_WS_OUTBOX)
                .remove(KEY_MSG_OUTBOX)
                .commit()
        }
    }
}

class HgProtoSocket(
    private val client: OkHttpClient,
    private val wsUrlProvider: () -> String,
    private val onPacket: (JSONObject) -> Unit,
    private val onStateChange: (Boolean) -> Unit = {},
    private val authPayloadProvider: (() -> JSONObject?)? = null,
    context: Context? = null,
    private val outboxScopeKey: String = "",
    private val httpFallbackSender: ((Byte, JSONObject) -> Boolean)? = null
) {
    constructor(
        client: OkHttpClient,
        wsUrl: String,
        onPacket: (JSONObject) -> Unit,
        onStateChange: (Boolean) -> Unit = {}
    ) : this(client, { wsUrl }, onPacket, onStateChange, null, null, "", null)

    init {
        if (context != null) {
            HgOfflineOutboxStore.init(context)
        }
    }

    @Volatile private var authed = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingOutbox = ConcurrentLinkedQueue<Pair<Byte, String>>()
    private val outboxFlushLock = Any()
    private val _isConnected = MutableStateFlow(false)
    val isConnectedFlow: StateFlow<Boolean> = _isConnected
    @Volatile private var onReconnectedListener: (() -> Unit)? = null

    fun setOnReconnectedListener(listener: (() -> Unit)?) {
        onReconnectedListener = listener
    }
    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var crypto: HgCryptoEngine? = null
    @Volatile private var closedByUser = false
    private var retryAttempt = 0

    fun connect() {
        closedByUser = false
        authed = false
        val engine = HgCryptoEngine()
        crypto = engine

        val req = Request.Builder().url(wsUrlProvider()).build()
        webSocket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                retryAttempt = 0
                val hello = engine.buildHandshakeHello()
                webSocket.send(hello.toByteString(0, hello.size))
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val raw = bytes.toByteArray()
                if (!engine.isReady) {
                    if (engine.acceptHandshakeResponse(raw)) {
                        val authObj = authPayloadProvider?.invoke()
                        if (authPayloadProvider != null) {
                            if (authObj == null) {
                                webSocket.close(4001, "Missing auth payload")
                                return
                            }
                            try {
                                val frame = engine.encryptFrame(
                                    HgCryptoEngine.OP_MSG_BIN,
                                    0x02,
                                    authObj.toString().toByteArray(Charsets.UTF_8)
                                )
                                webSocket.send(frame.toByteString(0, frame.size))
                            } catch (_: Exception) {
                                webSocket.close(1011, "Auth encrypt failed")
                            }
                        } else {
                            authed = true
                            _isConnected.value = true
                            onStateChange(true)
                            flushOutbox()
                            onReconnectedListener?.invoke()
                        }
                    }
                    return
                }
                val decrypted = engine.decryptFrame(raw) ?: return
                val jsonText = decrypted.second.toString(Charsets.UTF_8)
                try {
                    val pkt = JSONObject(jsonText)
                    if (pkt.optString("type") == "auth_ok") {
                        authed = true
                        _isConnected.value = true
                        onStateChange(true)
                        flushOutbox()
                        onReconnectedListener?.invoke()
                        return
                    }
                    onPacket(pkt)
                } catch (_: Exception) {
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                // Reject unencrypted plaintext frames
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                authed = false
                _isConnected.value = false
                onStateChange(false)
                if (code == 4001 && reason.contains("session_kicked", ignoreCase = true)) {
                    closedByUser = true
                    HgRealtimeBus.emitSessionKicked()
                    return
                }
                scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                authed = false
                _isConnected.value = false
                onStateChange(false)
                scheduleReconnect()
            }
        })
    }

    fun sendJson(opcode: Byte, payload: JSONObject) {
        val text = payload.toString()
        val engine = crypto
        val ws = webSocket
        if (engine != null && engine.isReady && authed && ws != null) {
            try {
                val flags: Byte = if (opcode == HgCryptoEngine.OP_EPHEMERAL) 0x04 else 0x02
                val frame = engine.encryptFrame(opcode, flags, text.toByteArray(Charsets.UTF_8))
                if (ws.send(frame.toByteString(0, frame.size))) {
                    return
                }
            } catch (_: Exception) {
            }
        }
        if (opcode != HgCryptoEngine.OP_EPHEMERAL) {
            if (outboxScopeKey.isNotBlank() && HgOfflineOutboxStore.isInitialized()) {
                HgOfflineOutboxStore.enqueueWsPacket(outboxScopeKey, opcode, text)
            } else {
                pendingOutbox.add(opcode to text)
            }
        }
    }

    fun flushPendingOutbox() {
        flushOutbox()
    }

    private fun flushOutbox() {
        synchronized(outboxFlushLock) {
            val engine = crypto
            val ws = webSocket
            val wsReady = engine != null && engine.isReady && authed && ws != null

            while (true) {
                val item = pendingOutbox.peek() ?: break
                val sent = if (wsReady) {
                    runCatching {
                        val frame = engine!!.encryptFrame(item.first, 0x02, item.second.toByteArray(Charsets.UTF_8))
                        ws!!.send(frame.toByteString(0, frame.size))
                    }.getOrDefault(false)
                } else if (httpFallbackSender != null) {
                    runCatching {
                        httpFallbackSender?.invoke(item.first, JSONObject(item.second)) == true
                    }.getOrDefault(false)
                } else {
                    false
                }
                if (sent) {
                    pendingOutbox.poll()
                } else {
                    break
                }
            }

            if (outboxScopeKey.isNotBlank() && HgOfflineOutboxStore.isInitialized()) {
                val persisted = HgOfflineOutboxStore.getWsPackets(outboxScopeKey)
                for (pkt in persisted) {
                    val sent = if (wsReady) {
                        runCatching {
                            val frame = engine!!.encryptFrame(pkt.opcode, 0x02, pkt.payloadJson.toByteArray(Charsets.UTF_8))
                            ws!!.send(frame.toByteString(0, frame.size))
                        }.getOrDefault(false)
                    } else if (httpFallbackSender != null) {
                        runCatching {
                            httpFallbackSender?.invoke(pkt.opcode, JSONObject(pkt.payloadJson)) == true
                        }.getOrDefault(false)
                    } else {
                        false
                    }
                    if (sent) {
                        HgOfflineOutboxStore.removeWsPacket(pkt.id)
                    } else {
                        break
                    }
                }
            }
        }
    }

    private fun scheduleReconnect() {
        if (closedByUser) return
        val delayMs = minOf(10_000L, 1000L * (1L shl minOf(retryAttempt, 3)))
        retryAttempt += 1
        mainHandler.postDelayed({
            if (!closedByUser) connect()
        }, delayMs)
    }

    fun close() {
        closedByUser = true
        authed = false
        mainHandler.removeCallbacksAndMessages(null)
        try {
            webSocket?.close(1000, "client_close")
        } catch (_: Exception) {
        }
        webSocket = null
        crypto = null
    }
}
