package com.darylgroups.hgchat.data.crypto

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class HgCryptoEngine {

    companion object {
        const val MAGIC_0: Byte = 0x48 // 'H'
        const val MAGIC_1: Byte = 0x47 // 'G'
        const val VERSION: Byte = 0x01

        const val OP_HANDSHAKE: Byte = 0x01
        const val OP_MSG_BIN: Byte = 0x02
        const val OP_ACK: Byte = 0x03
        const val OP_EPHEMERAL: Byte = 0x04
        const val OP_STREAM_CHUNK: Byte = 0x05

        const val HEADER_LEN = 11
        const val HANDSHAKE_BODY_LEN = 36
        const val AUTH_TAG_BITS = 128
    }

    private val random = SecureRandom()
    private val privKey = X25519PrivateKeyParameters(random)
    private val pubKey = privKey.generatePublicKey()
    private val localSalt = ByteArray(4).also { random.nextBytes(it) }

    @Volatile private var remoteSalt: ByteArray? = null
    @Volatile private var sharedSecret: ByteArray? = null
    private var txSeq: Long = 0L
    private var rxMaxSeq: Long = 0L
    private var rxWindow: Long = 0L

    val isReady: Boolean
        get() = sharedSecret != null && remoteSalt != null

    fun buildHandshakeHello(): ByteArray {
        val frame = ByteArray(HEADER_LEN + HANDSHAKE_BODY_LEN)
        writeHeader(frame, OP_HANDSHAKE, 0x00, 0L, HANDSHAKE_BODY_LEN)
        System.arraycopy(pubKey.encoded, 0, frame, HEADER_LEN, 32)
        System.arraycopy(localSalt, 0, frame, HEADER_LEN + 32, 4)
        return frame
    }

    @Synchronized
    fun acceptHandshakeResponse(frame: ByteArray): Boolean {
        if (frame.size < HEADER_LEN + HANDSHAKE_BODY_LEN) return false
        if (frame[0] != MAGIC_0 || frame[1] != MAGIC_1 || frame[2] != VERSION) return false
        if (frame[3] != OP_HANDSHAKE) return false

        val serverPubBytes = frame.copyOfRange(HEADER_LEN, HEADER_LEN + 32)
        val serverSalt = frame.copyOfRange(HEADER_LEN + 32, HEADER_LEN + 36)

        val agreement = X25519Agreement()
        agreement.init(privKey)
        val secret = ByteArray(agreement.agreementSize)
        agreement.calculateAgreement(X25519PublicKeyParameters(serverPubBytes, 0), secret, 0)

        sharedSecret = deriveSessionKeyHkdf(secret, localSalt, serverSalt)
        remoteSalt = serverSalt
        txSeq = 0L
        rxMaxSeq = 0L
        rxWindow = 0L
        return true
    }

    @Synchronized
    fun encryptFrame(opcode: Byte, flags: Byte, plaintext: ByteArray): ByteArray {
        val secret = sharedSecret ?: throw IllegalStateException("Handshake chưa hoàn tất")
        txSeq += 1L
        val seq = txSeq
        val cipherLen = plaintext.size + 16
        val frame = ByteArray(HEADER_LEN + cipherLen)
        writeHeader(frame, opcode, flags, seq, cipherLen)

        val aad = frame.copyOfRange(0, HEADER_LEN)
        val nonce = buildNonce(localSalt, 0x01, seq)

        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(secret), AUTH_TAG_BITS, nonce, aad))
        val outOff = cipher.processBytes(plaintext, 0, plaintext.size, frame, HEADER_LEN)
        cipher.doFinal(frame, HEADER_LEN + outOff)
        return frame
    }

    @Synchronized
    fun decryptFrame(frame: ByteArray): Pair<Byte, ByteArray>? {
        val secret = sharedSecret ?: return null
        val rSalt = remoteSalt ?: return null
        if (frame.size < HEADER_LEN + 16) return null
        if (frame[0] != MAGIC_0 || frame[1] != MAGIC_1 || frame[2] != VERSION) return null

        val opcode = frame[3]
        val buf = ByteBuffer.wrap(frame).order(ByteOrder.BIG_ENDIAN)
        val seq = buf.getInt(5).toLong() and 0xFFFFFFFFL
        val payloadLen = buf.getShort(9).toInt() and 0xFFFF
        if (seq == 0L || frame.size != HEADER_LEN + payloadLen) return null
        if (!checkAndUpdateReplayWindow(seq)) return null

        val aad = frame.copyOfRange(0, HEADER_LEN)
        val nonce = buildNonce(rSalt, 0x02, seq)

        return try {
            val cipher = ChaCha20Poly1305()
            cipher.init(false, AEADParameters(KeyParameter(secret), AUTH_TAG_BITS, nonce, aad))
            val plain = ByteArray(cipher.getOutputSize(payloadLen))
            val outOff = cipher.processBytes(frame, HEADER_LEN, payloadLen, plain, 0)
            val finLen = cipher.doFinal(plain, outOff)
            opcode to plain.copyOf(outOff + finLen)
        } catch (_: Exception) {
            null
        }
    }

    private fun checkAndUpdateReplayWindow(seq: Long): Boolean {
        if (rxMaxSeq == 0L) {
            rxMaxSeq = seq
            rxWindow = 1L
            return true
        }
        if (seq > rxMaxSeq) {
            val shift = seq - rxMaxSeq
            rxWindow = if (shift >= 64L) 1L else (rxWindow shl shift.toInt()) or 1L
            rxMaxSeq = seq
            return true
        }
        val diff = rxMaxSeq - seq
        if (diff >= 64L) return false
        val mask = 1L shl diff.toInt()
        if ((rxWindow and mask) != 0L) return false
        rxWindow = rxWindow or mask
        return true
    }

    private fun writeHeader(dst: ByteArray, opcode: Byte, flags: Byte, seq: Long, payloadLen: Int) {
        dst[0] = MAGIC_0
        dst[1] = MAGIC_1
        dst[2] = VERSION
        dst[3] = opcode
        dst[4] = flags
        val buf = ByteBuffer.wrap(dst).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(5, seq.toInt())
        buf.putShort(9, payloadLen.toShort())
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun deriveSessionKeyHkdf(sharedSecret: ByteArray, initiatorSalt: ByteArray, responderSalt: ByteArray): ByteArray {
        val prefix = "hg-proto-v1:".toByteArray(Charsets.UTF_8)
        val salt = ByteArray(prefix.size + 8)
        System.arraycopy(prefix, 0, salt, 0, prefix.size)
        System.arraycopy(initiatorSalt, 0, salt, prefix.size, 4)
        System.arraycopy(responderSalt, 0, salt, prefix.size + 4, 4)

        val prk = hmacSha256(salt, sharedSecret)
        val info = "chacha20poly1305-session-key".toByteArray(Charsets.UTF_8)
        val expandInput = ByteArray(info.size + 1)
        System.arraycopy(info, 0, expandInput, 0, info.size)
        expandInput[info.size] = 0x01.toByte()
        return hmacSha256(prk, expandInput)
    }

    private fun buildNonce(salt: ByteArray, role: Byte, seq: Long): ByteArray {
        val nonce = ByteArray(12)
        System.arraycopy(salt, 0, nonce, 0, 4)
        nonce[4] = role
        // bytes 5..7 = 0x00
        ByteBuffer.wrap(nonce).order(ByteOrder.BIG_ENDIAN).putInt(8, seq.toInt())
        return nonce
    }
}
