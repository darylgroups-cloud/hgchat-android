package com.darylgroups.hgchat.crypto

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class HgZeroKnowledgeE2eeTest {

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun b64Decode(str: String): ByteArray = Base64.getDecoder().decode(str)

    @Test
    fun e2eeV3RatchetAndWireFormatMatchCrossPlatformVectors() {
        val stream = javaClass.classLoader?.getResourceAsStream("e2ee_v3_vectors.json")
        assertNotNull("Thiếu file e2ee_v3_vectors.json trong test/resources", stream)
        val root = JSONObject(stream!!.bufferedReader().use { it.readText() })

        val rawRoomKey = hexToBytes(root.getString("roomKeyHex"))
        val initialCk = HgZeroKnowledgeE2ee.deriveInitialSenderChainKey(
            rawRoomKey = rawRoomKey,
            chatId = root.getString("chatId"),
            ver = root.getInt("ver"),
            senderUid = root.getString("senderUid"),
            senderDev = root.getString("senderDev")
        )
        assertEquals(root.getString("initialChainKeyB64"), b64(initialCk))

        var ck = initialCk.copyOf()
        val steps = root.getJSONArray("steps")
        for (i in 0 until steps.length()) {
            val step = steps.getJSONObject(i)
            val idx = step.getInt("index")
            val (mk, nextCk) = HgZeroKnowledgeE2ee.ratchetStep(ck, idx)

            assertEquals("messageKey lệch tại bước $idx", step.getString("messageKeyB64"), b64(mk))
            assertEquals("nextChainKey lệch tại bước $idx", step.getString("nextChainKeyB64"), b64(nextCk))

            val wire = step.getString("wire")
            val parts = wire.split(":")
            assertEquals(8, parts.size)
            val header = parts.take(6).joinToString(":")
            assertEquals(step.getString("header"), header)

            val iv = b64Decode(parts[6])
            val cipherBytes = b64Decode(parts[7])
            val keySpec = SecretKeySpec(mk, "AES")

            val enc = Cipher.getInstance("AES/GCM/NoPadding")
            enc.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(128, iv))
            enc.updateAAD(header.toByteArray(Charsets.UTF_8))
            val encrypted = enc.doFinal(step.getString("plaintext").toByteArray(Charsets.UTF_8))
            assertEquals("ciphertext lệch tại bước $idx", parts[7], b64(encrypted))

            val dec = Cipher.getInstance("AES/GCM/NoPadding")
            dec.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, iv))
            dec.updateAAD(header.toByteArray(Charsets.UTF_8))
            val plain = String(dec.doFinal(cipherBytes), Charsets.UTF_8)
            assertEquals(step.getString("plaintext"), plain)

            try {
                val bad = Cipher.getInstance("AES/GCM/NoPadding")
                bad.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, iv))
                bad.updateAAD("$header:tampered".toByteArray(Charsets.UTF_8))
                bad.doFinal(cipherBytes)
                fail("AAD bị sửa phải bị từ chối")
            } catch (_: AEADBadTagException) {
            }

            ck = nextCk.copyOf()
        }
    }

    @Test
    fun cloudKeyVaultV3MatchesCrossPlatformVector() {
        val stream = javaClass.classLoader?.getResourceAsStream("vault_v3_vectors.json")
        assertNotNull("Thiếu file vault_v3_vectors.json trong test/resources", stream)
        val root = JSONObject(stream!!.bufferedReader().use { it.readText() })

        val passphrase = root.getString("passphrase")
        val saltB64 = root.getString("keySaltB64")
        val derived = HgZeroKnowledgeE2ee.deriveVaultKeyPbkdf2(
            passphrase = passphrase,
            salt = b64Decode(saltB64),
            iterations = root.getInt("iterations")
        )
        assertEquals(root.getString("derivedKeyB64"), b64(derived))

        val decrypted = HgZeroKnowledgeE2ee.decryptRoomKeysVaultV3(
            encryptedVault = root.getString("encryptedVault"),
            keySaltB64 = saltB64,
            passphrase = passphrase
        )
        val expectedRoomsObj = root.getJSONObject("rooms")
        assertEquals(expectedRoomsObj.length(), decrypted.size)
        val keys = expectedRoomsObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            assertEquals(expectedRoomsObj.getString(k), decrypted[k])
        }

        val reEncrypted = HgZeroKnowledgeE2ee.encryptRoomKeysVaultV3(
            roomsMap = decrypted,
            passphrase = passphrase
        )
        val roundtrip = HgZeroKnowledgeE2ee.decryptRoomKeysVaultV3(
            encryptedVault = reEncrypted.getString("encrypted_vault"),
            keySaltB64 = reEncrypted.getString("key_salt"),
            passphrase = passphrase
        )
        assertEquals(decrypted, roundtrip)

        try {
            HgZeroKnowledgeE2ee.decryptRoomKeysVaultV3(
                encryptedVault = root.getString("encryptedVault"),
                keySaltB64 = saltB64,
                passphrase = "HGK1-WRONG-PASS-9999"
            )
            fail("Sai mật khẩu khôi phục phải báo lỗi")
        } catch (_: IllegalArgumentException) {
        }
    }
}
