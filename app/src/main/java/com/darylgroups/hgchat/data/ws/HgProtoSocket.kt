package com.darylgroups.hgchat.data.ws

import android.os.Handler
import android.os.Looper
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
import org.json.JSONObject
import java.util.concurrent.ConcurrentLinkedQueue

class HgProtoSocket(
    private val client: OkHttpClient,
    private val wsUrlProvider: () -> String,
    private val onPacket: (JSONObject) -> Unit,
    private val onStateChange: (Boolean) -> Unit = {},
    private val authPayloadProvider: (() -> JSONObject?)? = null
) {
    constructor(
        client: OkHttpClient,
        wsUrl: String,
        onPacket: (JSONObject) -> Unit,
        onStateChange: (Boolean) -> Unit = {}
    ) : this(client, { wsUrl }, onPacket, onStateChange, null)

    @Volatile private var authed = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingOutbox = ConcurrentLinkedQueue<Pair<Byte, String>>()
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
                _isConnected.value = false
                onStateChange(false)
                scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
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
                ws.send(frame.toByteString(0, frame.size))
                return
            } catch (_: Exception) {
            }
        }
        if (opcode != HgCryptoEngine.OP_EPHEMERAL) {
            pendingOutbox.add(opcode to text)
        }
    }

    private fun flushOutbox() {
        val engine = crypto ?: return
        val ws = webSocket ?: return
        if (!engine.isReady || !authed) return
        while (true) {
            val item = pendingOutbox.poll() ?: break
            try {
                val frame = engine.encryptFrame(item.first, 0x02, item.second.toByteArray(Charsets.UTF_8))
                ws.send(frame.toByteString(0, frame.size))
            } catch (_: Exception) {
                break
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
        mainHandler.removeCallbacksAndMessages(null)
        try {
            webSocket?.close(1000, "client_close")
        } catch (_: Exception) {
        }
        webSocket = null
        crypto = null
    }
}
