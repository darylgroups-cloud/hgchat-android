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
    private val wsUrl: String,
    private val onPacket: (JSONObject) -> Unit,
    private val onStateChange: (Boolean) -> Unit = {}
) {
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
        val engine = HgCryptoEngine()
        crypto = engine

        val req = Request.Builder().url(wsUrl).build()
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
                        _isConnected.value = true
                        onStateChange(true)
                        flushOutbox()
                        onReconnectedListener?.invoke()
                    }
                    return
                }
                val decrypted = engine.decryptFrame(raw) ?: return
                val jsonText = decrypted.second.toString(Charsets.UTF_8)
                try {
                    onPacket(JSONObject(jsonText))
                } catch (_: Exception) {
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    onPacket(JSONObject(text))
                } catch (_: Exception) {
                }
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
        if (engine != null && engine.isReady && ws != null) {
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
        if (!engine.isReady) return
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
