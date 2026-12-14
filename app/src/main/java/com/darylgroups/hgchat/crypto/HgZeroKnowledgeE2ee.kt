package com.darylgroups.hgchat.crypto

import java.security.KeyStore
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object HgZeroKnowledgeE2ee {
    const val E2EE_TEXT_PREFIX = "hg_e2ee:v1:"
    const val E2EE_TEXT_PREFIX_V2 = "hg_e2ee:v2:"
    const val E2EE_TEXT_PREFIX_V3 = "hg_e2ee:v3:"
    const val E2EE_FILE_PREFIX = "hg_e2ee_file:v1:"
    const val E2EE_FILE_PREFIX_V2 = "hg_e2ee_file:v2:"
    const val E2EE_FILE_CHUNK_SIZE = 6 * 1024 * 1024
    const val RATCHET_EPOCH_LIMIT = 50
    private const val PIN_DEV_PREFIX = "pin_dev:"
    private const val CHAIN_V3_PREFIX = "chain_v3:"
    private const val MK_V3_PREFIX = "mk_v3:"
    private val changedDevicesCache = ConcurrentHashMap<String, List<PeerDeviceKey>>()

    private const val LEGACY_PREFS_NAME = "hgchat_e2ee_keystore_v1"
    private const val SECURE_PREFS_NAME = "hgchat_e2ee_secure_keystore_v1"
    private const val KEY_PUB_SPKI = "identity_ecdh_pub_spki"
    private const val KEY_PRIV_PKCS8 = "identity_ecdh_priv_pkcs8"
    private const val ROOM_KEY_PREFIX = "room_aes_raw:"
    private const val ROOM_KEY_V2_PREFIX = "room_aes_v2:"

    private val roomKeyCache = ConcurrentHashMap<String, ByteArray>() // key: "$chatId:v$ver"
    private val roomCurrentVersion = ConcurrentHashMap<String, Int>()
    private val roomStatusCache = ConcurrentHashMap<String, String>()
    private val secureRandom = SecureRandom()
    @Volatile private var cachedSecurePrefs: SharedPreferences? = null

    data class PeerDeviceKey(
        val userId: String,
        val deviceId: String,
        val publicKey: String
    )

    data class EncryptedFileEnvelope(
        val fileKeyB64: String,
        val baseIvB64: String,
        val name: String,
        val mime: String,
        val size: Long,
        val chunkSize: Int
    )

    private fun b64Encode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun b64UrlEncode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE)

    fun verifyAndPinDevices(context: Context, chatId: String, devices: List<PeerDeviceKey>): List<PeerDeviceKey> {
        val sp = prefs(context)
        val ed = sp.edit()
        var dirty = false
        val trusted = mutableListOf<PeerDeviceKey>()
        val changed = mutableListOf<PeerDeviceKey>()
        for (d in devices) {
            if (d.userId.isBlank() || d.deviceId.isBlank() || d.publicKey.isBlank()) continue
            val pinKey = "$PIN_DEV_PREFIX${d.userId}:${d.deviceId}"
            val pinned = sp.getString(pinKey, null)
            if (pinned.isNullOrBlank()) {
                ed.putString(pinKey, d.publicKey)
                dirty = true
                trusted.add(d)
            } else if (pinned == d.publicKey) {
                trusted.add(d)
            } else {
                changed.add(d)
            }
        }
        if (dirty) ed.apply()
        if (changed.isNotEmpty()) {
            changedDevicesCache[chatId] = changed
            roomStatusCache[chatId] = "key_changed"
        } else {
            changedDevicesCache.remove(chatId)
        }
        return trusted
    }

    fun getChangedDevicesForChat(chatId: String): List<PeerDeviceKey> =
        changedDevicesCache[chatId].orEmpty()

    fun trustChangedKeysForChat(context: Context, chatId: String) {
        val changed = changedDevicesCache.remove(chatId).orEmpty()
        if (changed.isNotEmpty()) {
            val ed = prefs(context).edit()
            for (d in changed) {
                ed.putString("$PIN_DEV_PREFIX${d.userId}:${d.deviceId}", d.publicKey)
            }
            ed.apply()
        }
        if (roomStatusCache[chatId] == "key_changed") {
            roomStatusCache[chatId] = "verified"
        }
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    internal fun deriveInitialSenderChainKey(
        rawRoomKey: ByteArray,
        chatId: String,
        ver: Int,
        senderUid: String,
        senderDev: String
    ): ByteArray {
        return hkdfSha256(
            ikm = rawRoomKey,
            salt = "hgchat-sender-chain-v3:$chatId:v$ver".toByteArray(Charsets.UTF_8),
            info = "$senderUid:$senderDev".toByteArray(Charsets.UTF_8)
        )
    }

    internal fun ratchetStep(chainKey: ByteArray, index: Int): Pair<ByteArray, ByteArray> {
        val mkInput = ByteBuffer.allocate(5).put(0x01.toByte()).putInt(index).array()
        val ckInput = ByteBuffer.allocate(5).put(0x02.toByte()).putInt(index).array()
        val messageKey = hmacSha256(chainKey, mkInput)
        val nextChainKey = hmacSha256(chainKey, ckInput)
        chainKey.fill(0)
        return messageKey to nextChainKey
    }

    private fun b64Decode(str: String): ByteArray {
        var norm = str.trim().replace("-", "+").replace("_", "/")
        val rem = norm.length % 4
        if (rem > 0) norm += "=".repeat(4 - rem)
        return Base64.decode(norm, Base64.DEFAULT)
    }

    private fun resetCorruptedMasterKeyAndPrefs(appCtx: Context, prefsName: String) {
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                appCtx.deleteSharedPreferences(prefsName)
            } else {
                appCtx.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
            }
        }
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            if (ks.containsAlias(MasterKey.DEFAULT_MASTER_KEY_ALIAS)) {
                ks.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            }
        }
    }

    private fun createEncryptedPrefs(appCtx: Context, prefsName: String): SharedPreferences {
        val masterKey = MasterKey.Builder(appCtx)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            appCtx,
            prefsName,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun deletePrefsOnly(appCtx: Context, prefsName: String) {
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                appCtx.deleteSharedPreferences(prefsName)
            } else {
                appCtx.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
            }
        }
    }

    private fun prefs(context: Context): SharedPreferences {
        cachedSecurePrefs?.let { return it }
        synchronized(this) {
            cachedSecurePrefs?.let { return it }
            val appCtx = context.applicationContext
            val resolved = try {
                createEncryptedPrefs(appCtx, SECURE_PREFS_NAME)
            } catch (_: Exception) {
                runCatching { Thread.sleep(60L) }
                try {
                    createEncryptedPrefs(appCtx, SECURE_PREFS_NAME)
                } catch (_: Exception) {
                    deletePrefsOnly(appCtx, SECURE_PREFS_NAME)
                    try {
                        createEncryptedPrefs(appCtx, SECURE_PREFS_NAME)
                    } catch (_: Exception) {
                        resetCorruptedMasterKeyAndPrefs(appCtx, SECURE_PREFS_NAME)
                        try {
                            createEncryptedPrefs(appCtx, SECURE_PREFS_NAME)
                        } catch (fatal: Exception) {
                            throw IllegalStateException(
                                "Android Keystore không khả dụng — từ chối lưu khóa E2EE dưới dạng không mã hóa.",
                                fatal
                            )
                        }
                    }
                }
            }

            runCatching {
                val legacy = appCtx.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
                val legacyAll = legacy.all
                if (!legacyAll.isNullOrEmpty()) {
                    val ed = resolved.edit()
                    for ((k, v) in legacyAll) {
                        if (v is String && resolved.getString(k, null).isNullOrBlank()) {
                            ed.putString(k, v)
                        }
                    }
                    ed.commit()
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    appCtx.deleteSharedPreferences(LEGACY_PREFS_NAME)
                } else {
                    legacy.edit().clear().commit()
                }
            }
            cachedSecurePrefs = resolved
            return resolved
        }
    }

    fun getCurrentRoomVersion(chatId: String): Int =
        roomCurrentVersion[chatId] ?: 1

    fun setCurrentRoomVersion(chatId: String, version: Int) {
        roomCurrentVersion[chatId] = maxOf(1, version)
    }

    fun evictRoomKey(context: Context, chatId: String) {
        roomKeyCache.keys.filter { it.startsWith("$chatId:") }.forEach { roomKeyCache.remove(it) }
        roomCurrentVersion.remove(chatId)
        roomStatusCache.remove(chatId)
        changedDevicesCache.remove(chatId)
        val sp = prefs(context)
        val ed = sp.edit().remove("$ROOM_KEY_PREFIX$chatId")
        sp.all.keys.filter {
            it.startsWith("$ROOM_KEY_V2_PREFIX$chatId:") ||
            it.startsWith("$CHAIN_V3_PREFIX$chatId:") ||
            it.startsWith("$MK_V3_PREFIX$chatId:")
        }.forEach { ed.remove(it) }
        ed.apply()
    }

    @Synchronized
    fun resetAllRoomRatchetAndKeys(context: Context) {
        clearMemoryCache()
        val sp = prefs(context)
        val ed = sp.edit()
        sp.all.keys.filter {
            it.startsWith(ROOM_KEY_PREFIX) ||
            it.startsWith(ROOM_KEY_V2_PREFIX) ||
            it.startsWith(CHAIN_V3_PREFIX) ||
            it.startsWith(MK_V3_PREFIX)
        }.forEach { ed.remove(it) }
        ed.apply()
    }

    fun clearMemoryCache() {
        roomKeyCache.clear()
        roomCurrentVersion.clear()
        roomStatusCache.clear()
        changedDevicesCache.clear()
    }

    fun getRoomStatus(chatId: String): String =
        roomStatusCache[chatId] ?: "none"

    @Synchronized
    fun getOrCreateIdentityKeyPair(context: Context): KeyPair {
        val sp = prefs(context)
        val savedPub = sp.getString(KEY_PUB_SPKI, null)
        val savedPriv = sp.getString(KEY_PRIV_PKCS8, null)
        if (!savedPub.isNullOrBlank() && !savedPriv.isNullOrBlank()) {
            try {
                val kf = KeyFactory.getInstance("EC")
                val pub = kf.generatePublic(X509EncodedKeySpec(b64Decode(savedPub)))
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(b64Decode(savedPriv)))
                return KeyPair(pub, priv)
            } catch (_: Exception) {
            }
        }
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        val pair = kpg.generateKeyPair()
        sp.edit()
            .putString(KEY_PUB_SPKI, b64Encode(pair.public.encoded))
            .putString(KEY_PRIV_PKCS8, b64Encode(pair.private.encoded))
            .apply()
        return pair
    }

    fun exportPublicKeySpkiB64(context: Context): String =
        b64Encode(getOrCreateIdentityKeyPair(context).public.encoded)

    private val minBackupPassphraseLen = 12
    private val argon2MemoryKb = 65_536 // 64 MiB
    private val argon2Iterations = 3
    private val argon2Parallelism = 1

    fun generateRecoveryKey(): String {
        val raw = ByteArray(24).also { secureRandom.nextBytes(it) }
        val b64 = Base64.encodeToString(raw, Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE)
            .uppercase()
        return "HGK1-" + b64.chunked(4).joinToString("-")
    }

    fun buildEncryptedBackupPayload(context: Context, passphrase: String): JSONObject {
        val cleanPass = passphrase.trim()
        require(cleanPass.length >= minBackupPassphraseLen) {
            "Mật khẩu hoặc khóa khôi phục E2EE cần tối thiểu $minBackupPassphraseLen ký tự"
        }
        val pair = getOrCreateIdentityKeyPair(context)
        val salt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
        val wrapKey = deriveArgon2idAesKey(cleanPass, salt)

        val cipherBytes = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(wrapKey, "AES"), GCMParameterSpec(128, iv))
            cipher.doFinal(pair.private.encoded)
        } finally {
            wrapKey.fill(0)
        }

        return JSONObject().apply {
            put("public_key", b64Encode(pair.public.encoded))
            put("encrypted_private_key", "v2:argon2id:${b64Encode(iv)}:${b64Encode(cipherBytes)}")
            put("key_salt", b64Encode(salt))
            put("kdf", "argon2id-64m-3t-1p")
            put("key_version", 2)
        }
    }

    fun restoreFromEncryptedBackup(
        context: Context,
        publicKeySpkiB64: String,
        encryptedPrivateKey: String,
        keySaltB64: String,
        passphrase: String
    ): Boolean {
        val cleanPass = passphrase.trim()
        require(cleanPass.isNotEmpty()) { "Vui lòng nhập mật khẩu hoặc khóa khôi phục E2EE" }

        val rawEnc = encryptedPrivateKey.trim()
        val useArgon2 = rawEnc.startsWith("v2:argon2id:")
        if (useArgon2) {
            require(cleanPass.length >= minBackupPassphraseLen) {
                "Mật khẩu khôi phục E2EE chuẩn v2 cần tối thiểu $minBackupPassphraseLen ký tự"
            }
        }
        val cleanEnc = when {
            useArgon2 -> rawEnc.removePrefix("v2:argon2id:")
            rawEnc.startsWith("v1:") -> rawEnc.removePrefix("v1:")
            else -> rawEnc
        }
        val sep = cleanEnc.indexOf(":")
        require(sep > 0) { "Dữ liệu sao lưu khóa trên máy chủ không hợp lệ" }

        val iv: ByteArray
        val cipherBytes: ByteArray
        val salt: ByteArray
        val pubBytes: ByteArray
        try {
            iv = b64Decode(cleanEnc.substring(0, sep))
            cipherBytes = b64Decode(cleanEnc.substring(sep + 1))
            salt = b64Decode(keySaltB64)
            pubBytes = b64Decode(publicKeySpkiB64)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Dữ liệu sao lưu khóa trên máy chủ bị lỗi định dạng.")
        }

        val pkcs8Bytes = try {
            val unwrapKey = if (useArgon2) {
                deriveArgon2idAesKey(cleanPass, salt)
            } else {
                derivePbkdf2AesKey(cleanPass, salt)
            }
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(unwrapKey, "AES"), GCMParameterSpec(128, iv))
                cipher.doFinal(cipherBytes)
            } finally {
                unwrapKey.fill(0)
            }
        } catch (_: AEADBadTagException) {
            throw IllegalArgumentException("Mật khẩu khôi phục E2EE không đúng.")
        } catch (_: GeneralSecurityException) {
            throw IllegalArgumentException("Mật khẩu khôi phục E2EE không đúng.")
        }

        val priv: PrivateKey
        val pub: PublicKey
        try {
            val kf = KeyFactory.getInstance("EC")
            priv = kf.generatePrivate(PKCS8EncodedKeySpec(pkcs8Bytes))
            pub = kf.generatePublic(X509EncodedKeySpec(pubBytes))
        } catch (_: Exception) {
            throw IllegalArgumentException("Không thể tái tạo cặp khóa E2EE từ bản sao lưu.")
        }

        val sp = prefs(context)
        val editor = sp.edit()
        sp.all.keys.filter { it.startsWith(ROOM_KEY_PREFIX) || it.startsWith(ROOM_KEY_V2_PREFIX) }.forEach { editor.remove(it) }
        editor
            .putString(KEY_PUB_SPKI, b64Encode(pub.encoded))
            .putString(KEY_PRIV_PKCS8, b64Encode(priv.encoded))
            .apply()

        clearMemoryCache()
        return true
    }

    private fun deriveArgon2idAesKey(passphrase: String, salt: ByteArray): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withMemoryAsKB(argon2MemoryKb)
            .withIterations(argon2Iterations)
            .withParallelism(argon2Parallelism)
            .build()
        val gen = Argon2BytesGenerator()
        gen.init(params)
        val out = ByteArray(32)
        gen.generateBytes(passphrase.toByteArray(Charsets.UTF_8), out, 0, out.size)
        return out
    }

    private fun derivePbkdf2AesKey(passphrase: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 150_000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
        val macExtract = Mac.getInstance("HmacSHA256")
        macExtract.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = macExtract.doFinal(ikm)

        val macExpand = Mac.getInstance("HmacSHA256")
        macExpand.init(SecretKeySpec(prk, "HmacSHA256"))
        macExpand.update(info)
        macExpand.update(0x01.toByte())
        return macExpand.doFinal()
    }

    private fun derivePairwiseWrapKey(myPriv: PrivateKey, peerPubSpkiB64: String, chatId: String): ByteArray {
        val kf = KeyFactory.getInstance("EC")
        val peerPub: PublicKey = kf.generatePublic(X509EncodedKeySpec(b64Decode(peerPubSpkiB64)))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(myPriv)
        ka.doPhase(peerPub, true)
        val sharedSecret = ka.generateSecret()
        return hkdfSha256(
            ikm = sharedSecret,
            salt = "hgchat-room-wrap:$chatId".toByteArray(Charsets.UTF_8),
            info = "aes-gcm-256".toByteArray(Charsets.UTF_8)
        )
    }

    fun getCachedRoomKey(
        context: Context,
        chatId: String,
        version: Int = getCurrentRoomVersion(chatId)
    ): ByteArray? {
        val ver = maxOf(1, version)
        val memKey = "$chatId:v$ver"
        roomKeyCache[memKey]?.let {
            if (ver == getCurrentRoomVersion(chatId)) {
                roomStatusCache[chatId] = "verified"
            }
            return it
        }
        val sp = prefs(context)
        val savedV2 = sp.getString("$ROOM_KEY_V2_PREFIX$chatId:$ver", null)
        if (!savedV2.isNullOrBlank()) {
            val raw = runCatching { b64Decode(savedV2) }.getOrNull()
            if (raw != null && raw.size == 32) {
                roomKeyCache[memKey] = raw
                if (ver == getCurrentRoomVersion(chatId)) {
                    roomStatusCache[chatId] = "verified"
                }
                return raw
            }
        }
        if (ver == 1) {
            val legacyB64 = sp.getString("$ROOM_KEY_PREFIX$chatId", null) ?: return null
            val raw = runCatching { b64Decode(legacyB64) }.getOrNull()
            if (raw != null && raw.size == 32) {
                roomKeyCache[memKey] = raw
                if (ver == getCurrentRoomVersion(chatId)) {
                    roomStatusCache[chatId] = "verified"
                }
                return raw
            }
        }
        return null
    }

    fun saveRoomKey(
        context: Context,
        chatId: String,
        rawRoomKey: ByteArray,
        version: Int = getCurrentRoomVersion(chatId),
        verified: Boolean = true
    ) {
        val ver = maxOf(1, version)
        roomKeyCache["$chatId:v$ver"] = rawRoomKey
        if (ver >= getCurrentRoomVersion(chatId)) {
            roomCurrentVersion[chatId] = ver
            roomStatusCache[chatId] = if (verified) "verified" else "pending"
        }
        prefs(context).edit()
            .putString("$ROOM_KEY_V2_PREFIX$chatId:$ver", b64Encode(rawRoomKey))
            .apply()
    }

    fun unwrapAndStoreRoomKey(
        context: Context,
        chatId: String,
        encryptedRoomKey: String,
        keyVersion: Int = 1,
        allowedSenderPubs: Set<String> = emptySet()
    ): ByteArray? {
        val clean = encryptedRoomKey.trim().removePrefix("v1:")
        val parts = clean.split(":")
        if (parts.size != 3) return null
        if (allowedSenderPubs.isNotEmpty() && !allowedSenderPubs.contains(parts[0])) {
            return null
        }
        val ver = maxOf(1, keyVersion)
        return try {
            val pair = getOrCreateIdentityKeyPair(context)
            val wrapKey = derivePairwiseWrapKey(pair.private, parts[0], chatId)
            val iv = b64Decode(parts[1])
            val cipherBytes = b64Decode(parts[2])
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(wrapKey, "AES"), GCMParameterSpec(128, iv))
            val rawRoomKey = cipher.doFinal(cipherBytes)
            saveRoomKey(context, chatId, rawRoomKey, version = ver, verified = true)
            rawRoomKey
        } catch (_: Exception) {
            roomStatusCache[chatId] = "pending"
            null
        }
    }

    fun createAndWrapRoomKeyEnvelopes(
        context: Context,
        chatId: String,
        peerDevices: List<PeerDeviceKey>,
        keyVersion: Int = 1,
        myUserId: String = "",
        myDeviceId: String = ""
    ): JSONArray {
        val ver = maxOf(1, keyVersion)
        val pair = getOrCreateIdentityKeyPair(context)
        val myPubB64 = b64Encode(pair.public.encoded)
        val rawRoomKey = ByteArray(32).also { secureRandom.nextBytes(it) }
        val envelopes = JSONArray()

        val verifiedPeers = verifyAndPinDevices(context, chatId, peerDevices)
        val dedup = LinkedHashMap<String, PeerDeviceKey>()
        for (d in verifiedPeers) {
            dedup["${d.userId}:${d.deviceId}"] = d
        }

        for (d in dedup.values) {
            try {
                val wrapKey = derivePairwiseWrapKey(pair.private, d.publicKey, chatId)
                val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(wrapKey, "AES"), GCMParameterSpec(128, iv))
                val wrapped = cipher.doFinal(rawRoomKey)
                envelopes.put(JSONObject().apply {
                    put("user_id", d.userId)
                    put("device_id", d.deviceId)
                    put("encrypted_room_key", "$myPubB64:${b64Encode(iv)}:${b64Encode(wrapped)}")
                    put("key_version", ver)
                })
            } catch (_: Exception) {
            }
        }

        val hasSelf = myDeviceId.isNotBlank() && dedup.values.any { it.deviceId == myDeviceId }
        val resolvedUid = myUserId.ifBlank { dedup.values.firstOrNull()?.userId.orEmpty() }
        if (!hasSelf && myDeviceId.isNotBlank() && resolvedUid.isNotBlank()) {
            runCatching {
                val wrapKey = derivePairwiseWrapKey(pair.private, myPubB64, chatId)
                val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(wrapKey, "AES"), GCMParameterSpec(128, iv))
                val wrapped = cipher.doFinal(rawRoomKey)
                envelopes.put(JSONObject().apply {
                    put("user_id", resolvedUid)
                    put("device_id", myDeviceId)
                    put("encrypted_room_key", "$myPubB64:${b64Encode(iv)}:${b64Encode(wrapped)}")
                    put("key_version", ver)
                })
            }
        }

        if (envelopes.length() > 0) {
            saveRoomKey(context, chatId, rawRoomKey, version = ver, verified = true)
        }
        return envelopes
    }

    fun wrapExistingRoomKeyForPeers(
        context: Context,
        chatId: String,
        rawRoomKey: ByteArray,
        peerDevices: List<PeerDeviceKey>,
        keyVersion: Int = 1,
        myDeviceId: String = "",
        hasMyServerEnvelope: Boolean = true
    ): JSONArray {
        val ver = maxOf(1, keyVersion)
        val pair = getOrCreateIdentityKeyPair(context)
        val myPubB64 = b64Encode(pair.public.encoded)
        val envelopes = JSONArray()

        val verifiedPeers = verifyAndPinDevices(context, chatId, peerDevices)
        val dedup = LinkedHashMap<String, PeerDeviceKey>()
        for (d in verifiedPeers) {
            dedup["${d.userId}:${d.deviceId}"] = d
        }

        for (d in dedup.values) {
            if (myDeviceId.isNotBlank() && d.deviceId == myDeviceId && hasMyServerEnvelope) continue
            try {
                val wrapKey = derivePairwiseWrapKey(pair.private, d.publicKey, chatId)
                val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(wrapKey, "AES"), GCMParameterSpec(128, iv))
                val wrapped = cipher.doFinal(rawRoomKey)
                envelopes.put(JSONObject().apply {
                    put("user_id", d.userId)
                    put("device_id", d.deviceId)
                    put("encrypted_room_key", "$myPubB64:${b64Encode(iv)}:${b64Encode(wrapped)}")
                    put("key_version", ver)
                })
            } catch (_: Exception) {
            }
        }
        return envelopes
    }

    fun shouldAutoRotateEpoch(context: Context, chatId: String, senderUserId: String, senderDeviceId: String): Boolean {
        if (senderUserId.isBlank() || senderDeviceId.isBlank()) return false
        val ver = getCurrentRoomVersion(chatId)
        val raw = prefs(context).getString("$CHAIN_V3_PREFIX$chatId:$ver:$senderUserId:$senderDeviceId", null) ?: return false
        val idx = raw.substringBefore(":").toIntOrNull() ?: 0
        return idx >= RATCHET_EPOCH_LIMIT
    }

    @Synchronized
    fun encryptTextStrict(
        context: Context,
        chatId: String,
        plainText: String,
        senderUserId: String = "",
        senderDeviceId: String = ""
    ): String? {
        if (plainText.isBlank()) return null
        if (
            plainText.startsWith(E2EE_TEXT_PREFIX_V3) ||
            plainText.startsWith(E2EE_TEXT_PREFIX_V2) ||
            plainText.startsWith(E2EE_TEXT_PREFIX) ||
            plainText.startsWith(E2EE_FILE_PREFIX_V2) ||
            plainText.startsWith(E2EE_FILE_PREFIX)
        ) {
            return plainText
        }
        val ver = getCurrentRoomVersion(chatId)
        val roomKey = getCachedRoomKey(context, chatId, ver) ?: return null

        if (senderUserId.isNotBlank() && senderDeviceId.isNotBlank()) {
            return try {
                val sp = prefs(context)
                val chainKeyName = "$CHAIN_V3_PREFIX$chatId:$ver:$senderUserId:$senderDeviceId"
                val stored = sp.getString(chainKeyName, null)
                val idx: Int
                val ckBytes: ByteArray
                if (!stored.isNullOrBlank() && stored.contains(":")) {
                    idx = stored.substringBefore(":").toIntOrNull() ?: 0
                    ckBytes = b64Decode(stored.substringAfter(":"))
                } else {
                    idx = 0
                    ckBytes = deriveInitialSenderChainKey(roomKey, chatId, ver, senderUserId, senderDeviceId)
                }
                val (messageKey, nextChainKey) = ratchetStep(ckBytes, idx)
                val uidB64u = b64UrlEncode(senderUserId.toByteArray(Charsets.UTF_8))
                val devB64u = b64UrlEncode(senderDeviceId.toByteArray(Charsets.UTF_8))
                val header = "$E2EE_TEXT_PREFIX_V3$ver:$uidB64u:$devB64u:$idx"

                val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(messageKey, "AES"), GCMParameterSpec(128, iv))
                cipher.updateAAD(header.toByteArray(Charsets.UTF_8))
                val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))

                sp.edit()
                    .putString(chainKeyName, "${idx + 1}:${b64Encode(nextChainKey)}")
                    .putString("$MK_V3_PREFIX$chatId:$ver:$senderUserId:$senderDeviceId:$idx", b64Encode(messageKey))
                    .apply()
                messageKey.fill(0)
                nextChainKey.fill(0)

                "$header:${b64Encode(iv)}:${b64Encode(cipherBytes)}"
            } catch (_: Exception) {
                null
            }
        }

        return try {
            val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(roomKey, "AES"), GCMParameterSpec(128, iv))
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            "$E2EE_TEXT_PREFIX_V2$ver:${b64Encode(iv)}:${b64Encode(cipherBytes)}"
        } catch (_: Exception) {
            null
        }
    }

    private data class DecryptAttemptResult(
        val text: String,
        val shouldRetryWithResync: Boolean = false,
        val targetVersion: Int = 1
    )

    private fun evictFailedVersionState(
        context: Context,
        chatId: String,
        ver: Int,
        mkStoreKey: String? = null,
        chainKeyName: String? = null
    ) {
        roomKeyCache.remove("$chatId:v$ver")
        roomCurrentVersion.remove(chatId)
        val sp = prefs(context)
        val ed = sp.edit()
            .remove("$ROOM_KEY_V2_PREFIX$chatId:$ver")
        if (ver == 1) {
            ed.remove("$ROOM_KEY_PREFIX$chatId")
        }
        if (!mkStoreKey.isNullOrBlank()) ed.remove(mkStoreKey)
        if (!chainKeyName.isNullOrBlank()) ed.remove(chainKeyName)
        ed.apply()
    }

    @JvmOverloads
    fun decryptText(
        context: Context,
        chatId: String,
        content: String,
        allowRetry: Boolean = true,
        onResyncRoomKey: ((chatId: String, version: Int) -> Boolean)? = null
    ): String {
        val first = decryptTextInternal(context, chatId, content)
        if (first.shouldRetryWithResync && allowRetry && onResyncRoomKey != null) {
            val synced = runCatching { onResyncRoomKey(chatId, first.targetVersion) }.getOrDefault(false)
            if (synced) {
                return decryptTextInternal(context, chatId, content).text
            }
        }
        return first.text
    }

    suspend fun decryptTextAsync(
        context: Context,
        chatId: String,
        content: String,
        allowRetry: Boolean = true,
        onResyncRoomKey: (suspend (chatId: String, version: Int) -> Boolean)? = null
    ): String {
        val first = decryptTextInternal(context, chatId, content)
        if (first.shouldRetryWithResync && allowRetry && onResyncRoomKey != null) {
            val synced = runCatching { onResyncRoomKey(chatId, first.targetVersion) }.getOrDefault(false)
            if (synced) {
                return decryptTextInternal(context, chatId, content).text
            }
        }
        return first.text
    }

    @Synchronized
    private fun decryptTextInternal(context: Context, chatId: String, content: String): DecryptAttemptResult {
        val isV3 = content.startsWith(E2EE_TEXT_PREFIX_V3)
        val isV2 = content.startsWith(E2EE_TEXT_PREFIX_V2)
        val isV1 = content.startsWith(E2EE_TEXT_PREFIX)
        if (!isV3 && !isV2 && !isV1) return DecryptAttemptResult(content)

        if (isV3) {
            val parts = content.removePrefix(E2EE_TEXT_PREFIX_V3).split(":")
            if (parts.size != 6) return DecryptAttemptResult("[Bản mã v3 không hợp lệ]")
            val ver = maxOf(1, parts[0].toIntOrNull() ?: 1)
            val uidB64u = parts[1]
            val devB64u = parts[2]
            val idx = maxOf(0, parts[3].toIntOrNull() ?: 0)
            val ivB64 = parts[4]
            val cipherB64 = parts[5]

            val senderUid = runCatching { String(b64Decode(uidB64u), Charsets.UTF_8) }.getOrDefault("")
            val senderDev = runCatching { String(b64Decode(devB64u), Charsets.UTF_8) }.getOrDefault("")
            val header = "$E2EE_TEXT_PREFIX_V3$ver:$uidB64u:$devB64u:$idx"
            val sp = prefs(context)
            val mkStoreKey = "$MK_V3_PREFIX$chatId:$ver:$senderUid:$senderDev:$idx"

            val chainKeyName = "$CHAIN_V3_PREFIX$chatId:$ver:$senderUid:$senderDev"
            var mkB64 = sp.getString(mkStoreKey, null)
            var pendingEd: SharedPreferences.Editor? = null
            if (mkB64.isNullOrBlank()) {
                val roomKey = getCachedRoomKey(context, chatId, ver)
                    ?: return DecryptAttemptResult(
                        text = "[Tin nhắn mã hóa E2EE — đang chờ đồng bộ khóa từ thiết bị khác]",
                        shouldRetryWithResync = true,
                        targetVersion = ver
                    )
                val stored = sp.getString(chainKeyName, null)
                val hasStored = !stored.isNullOrBlank() && stored.contains(":")
                var curIdx = if (hasStored) stored!!.substringBefore(":").toIntOrNull() ?: 0 else 0
                val isHistoricalBackfill = hasStored && idx < curIdx
                var ckBytes: ByteArray = if (isHistoricalBackfill) {
                    if (idx > 10000) {
                        return DecryptAttemptResult("[Khóa phiên nhắn tin đã xoay (Forward Secrecy)]")
                    }
                    curIdx = 0
                    deriveInitialSenderChainKey(roomKey, chatId, ver, senderUid, senderDev)
                } else if (hasStored) {
                    b64Decode(stored!!.substringAfter(":"))
                } else {
                    deriveInitialSenderChainKey(roomKey, chatId, ver, senderUid, senderDev)
                }
                if (!isHistoricalBackfill && (idx < curIdx || idx - curIdx > 10000)) {
                    ckBytes.fill(0)
                    return DecryptAttemptResult("[Khóa phiên nhắn tin đã xoay (Forward Secrecy)]")
                }
                val ed = sp.edit()
                val cacheFromIdx = if (idx - curIdx > 64) idx - 64 else curIdx
                while (curIdx <= idx) {
                    val (stepMk, nextCk) = ratchetStep(ckBytes, curIdx)
                    val stepMkB64 = b64Encode(stepMk)
                    if (curIdx >= cacheFromIdx) {
                        ed.putString("$MK_V3_PREFIX$chatId:$ver:$senderUid:$senderDev:$curIdx", stepMkB64)
                    }
                    if (curIdx == idx) mkB64 = stepMkB64
                    stepMk.fill(0)
                    ckBytes = nextCk
                    curIdx += 1
                }
                if (!isHistoricalBackfill) {
                    ed.putString(chainKeyName, "$curIdx:${b64Encode(ckBytes)}")
                }
                pendingEd = ed
                ckBytes.fill(0)
            }

            if (mkB64.isNullOrBlank()) {
                return DecryptAttemptResult("[Không giải mã được tin nhắn v3 trên thiết bị này]")
            }
            return try {
                val rawMk = b64Decode(mkB64)
                val iv = b64Decode(ivB64)
                val cipherBytes = b64Decode(cipherB64)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(rawMk, "AES"), GCMParameterSpec(128, iv))
                cipher.updateAAD(header.toByteArray(Charsets.UTF_8))
                val plain = String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
                rawMk.fill(0)
                pendingEd?.apply()
                DecryptAttemptResult(plain)
            } catch (_: Exception) {
                evictFailedVersionState(context, chatId, ver, mkStoreKey, chainKeyName)
                DecryptAttemptResult(
                    text = "[Không giải mã được tin nhắn v3 trên thiết bị này]",
                    shouldRetryWithResync = true,
                    targetVersion = ver
                )
            }
        }

        val ver: Int
        val ivB64: String
        val cipherB64: String
        if (isV2) {
            val parts = content.removePrefix(E2EE_TEXT_PREFIX_V2).split(":")
            if (parts.size != 3) return DecryptAttemptResult("[Bản mã v2 không hợp lệ]")
            ver = maxOf(1, parts[0].toIntOrNull() ?: 1)
            ivB64 = parts[1]
            cipherB64 = parts[2]
        } else {
            val body = content.removePrefix(E2EE_TEXT_PREFIX)
            val sep = body.indexOf(":")
            if (sep <= 0) return DecryptAttemptResult("[Bản mã không hợp lệ]")
            ver = 1
            ivB64 = body.substring(0, sep)
            cipherB64 = body.substring(sep + 1)
        }

        val roomKey = getCachedRoomKey(context, chatId, ver)
            ?: return DecryptAttemptResult(
                text = "[Tin nhắn mã hóa E2EE — đang chờ đồng bộ khóa từ thiết bị khác]",
                shouldRetryWithResync = true,
                targetVersion = ver
            )
        return try {
            val iv = b64Decode(ivB64)
            val cipherBytes = b64Decode(cipherB64)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(roomKey, "AES"), GCMParameterSpec(128, iv))
            DecryptAttemptResult(String(cipher.doFinal(cipherBytes), Charsets.UTF_8))
        } catch (_: Exception) {
            evictFailedVersionState(context, chatId, ver)
            DecryptAttemptResult(
                text = "[Không giải mã được tin nhắn trên thiết bị này]",
                shouldRetryWithResync = true,
                targetVersion = ver
            )
        }
    }

    fun encryptFileToTempFile(
        context: Context,
        chatId: String,
        inputUri: Uri,
        fileName: String,
        mimeType: String,
        outEncFile: File
    ): String? {
        val ver = getCurrentRoomVersion(chatId)
        val roomKey = getCachedRoomKey(context, chatId, ver) ?: return null
        return try {
            val fileKeyRaw = ByteArray(32).also { secureRandom.nextBytes(it) }
            val fileKeySpec = SecretKeySpec(fileKeyRaw, "AES")
            val baseIv = ByteArray(12).also { secureRandom.nextBytes(it) }

            val input = context.contentResolver.openInputStream(inputUri) ?: return null
            var totalPlainBytes = 0L
            var chunkIndex = 0
            input.use { stream ->
                outEncFile.outputStream().use { out ->
                    val chunkBuf = ByteArray(E2EE_FILE_CHUNK_SIZE)
                    while (true) {
                        var offset = 0
                        while (offset < chunkBuf.size) {
                            val n = stream.read(chunkBuf, offset, chunkBuf.size - offset)
                            if (n <= 0) break
                            offset += n
                        }
                        if (offset == 0 && chunkIndex > 0) break
                        val chunkIv = deriveChunkIv(baseIv, chunkIndex)
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.ENCRYPT_MODE, fileKeySpec, GCMParameterSpec(128, chunkIv))
                        val encChunk = cipher.doFinal(chunkBuf, 0, offset)
                        out.write(encChunk)
                        totalPlainBytes += offset.toLong()
                        chunkIndex += 1
                        if (offset < chunkBuf.size) break
                    }
                    out.flush()
                }
            }

            val envJson = JSONObject().apply {
                put("v", 1)
                put("fk", b64Encode(fileKeyRaw))
                put("iv", b64Encode(baseIv))
                put("name", fileName.ifBlank { "attachment.bin" })
                put("mime", mimeType.ifBlank { "application/octet-stream" })
                put("size", totalPlainBytes)
                put("cs", E2EE_FILE_CHUNK_SIZE)
            }

            val metaIv = ByteArray(12).also { secureRandom.nextBytes(it) }
            val metaCipher = Cipher.getInstance("AES/GCM/NoPadding")
            metaCipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(roomKey, "AES"), GCMParameterSpec(128, metaIv))
            val metaEncBytes = metaCipher.doFinal(envJson.toString().toByteArray(Charsets.UTF_8))
            "$E2EE_FILE_PREFIX_V2$ver:${b64Encode(metaIv)}:${b64Encode(metaEncBytes)}"
        } catch (_: Exception) {
            runCatching { outEncFile.delete() }
            null
        }
    }

    fun parseFileEnvelope(context: Context, chatId: String, encryptedMeta: String): EncryptedFileEnvelope? {
        val isV2 = encryptedMeta.startsWith(E2EE_FILE_PREFIX_V2)
        val isV1 = encryptedMeta.startsWith(E2EE_FILE_PREFIX)
        if (!isV2 && !isV1) return null

        val ver: Int
        val ivB64: String
        val cipherB64: String
        if (isV2) {
            val parts = encryptedMeta.removePrefix(E2EE_FILE_PREFIX_V2).split(":")
            if (parts.size != 3) return null
            ver = maxOf(1, parts[0].toIntOrNull() ?: 1)
            ivB64 = parts[1]
            cipherB64 = parts[2]
        } else {
            val body = encryptedMeta.removePrefix(E2EE_FILE_PREFIX)
            val sep = body.indexOf(":")
            if (sep <= 0) return null
            ver = 1
            ivB64 = body.substring(0, sep)
            cipherB64 = body.substring(sep + 1)
        }

        val roomKey = getCachedRoomKey(context, chatId, ver) ?: return null
        return try {
            val iv = b64Decode(ivB64)
            val cipherBytes = b64Decode(cipherB64)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(roomKey, "AES"), GCMParameterSpec(128, iv))
            val json = JSONObject(String(cipher.doFinal(cipherBytes), Charsets.UTF_8))
            EncryptedFileEnvelope(
                fileKeyB64 = json.optString("fk"),
                baseIvB64 = json.optString("iv"),
                name = json.optString("name", "attachment.bin"),
                mime = json.optString("mime", "application/octet-stream"),
                size = json.optLong("size", 0L),
                chunkSize = json.optInt("cs", E2EE_FILE_CHUNK_SIZE)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun deriveChunkIv(baseIv: ByteArray, chunkIndex: Int): ByteArray {
        val iv = baseIv.copyOf(12)
        val buf = ByteBuffer.wrap(iv)
        val tail = buf.getInt(8)
        buf.putInt(8, tail xor chunkIndex)
        return iv
    }

    fun decryptFileBytes(encryptedBytes: ByteArray, envelope: EncryptedFileEnvelope): ByteArray {
        val fileKey = SecretKeySpec(b64Decode(envelope.fileKeyB64), "AES")
        val baseIv = b64Decode(envelope.baseIvB64)
        val encChunkSize = envelope.chunkSize + 16
        val totalChunks = maxOf(1, (encryptedBytes.size + encChunkSize - 1) / encChunkSize)
        val out = ByteArrayOutputStream(encryptedBytes.size)

        for (i in 0 until totalChunks) {
            val start = i * encChunkSize
            val end = minOf(encryptedBytes.size, start + encChunkSize)
            val slice = encryptedBytes.copyOfRange(start, end)
            val chunkIv = deriveChunkIv(baseIv, i)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, fileKey, GCMParameterSpec(128, chunkIv))
            out.write(cipher.doFinal(slice))
        }
        return out.toByteArray()
    }

    private const val VAULT_PREFIX_V3 = "v3:pbkdf2:"
    private const val VAULT_AAD_V3 = "hg_vault:v3"
    private const val VAULT_PBKDF2_ITERATIONS = 600_000

    private fun jvmB64Encode(bytes: ByteArray): String =
        java.util.Base64.getEncoder().encodeToString(bytes)

    private fun jvmB64Decode(str: String): ByteArray {
        var norm = str.trim().replace("-", "+").replace("_", "/")
        val rem = norm.length % 4
        if (rem > 0) norm += "=".repeat(4 - rem)
        return java.util.Base64.getDecoder().decode(norm)
    }

    internal fun deriveVaultKeyPbkdf2(
        passphrase: String,
        salt: ByteArray,
        iterations: Int = VAULT_PBKDF2_ITERATIONS
    ): ByteArray {
        val cleanPass = passphrase.trim()
        require(cleanPass.length >= minBackupPassphraseLen) {
            "Mã khôi phục hoặc mật khẩu E2EE cần tối thiểu $minBackupPassphraseLen ký tự"
        }
        val spec = PBEKeySpec(cleanPass.toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    internal fun encryptRoomKeysVaultV3(
        roomsMap: Map<String, String>,
        passphrase: String,
        customSalt: ByteArray? = null,
        customIv: ByteArray? = null
    ): JSONObject {
        val salt = customSalt?.copyOf() ?: ByteArray(16).also { secureRandom.nextBytes(it) }
        val iv = customIv?.copyOf() ?: ByteArray(12).also { secureRandom.nextBytes(it) }
        val roomsJson = JSONObject()
        roomsMap.keys.sorted().forEach { k ->
            val v = roomsMap[k]
            if (!v.isNullOrBlank()) roomsJson.put(k, v)
        }
        val plainJson = JSONObject().apply {
            put("v", 3)
            put("rooms", roomsJson)
        }.toString().toByteArray(Charsets.UTF_8)

        val wrapKey = deriveVaultKeyPbkdf2(passphrase, salt)
        val cipherBytes = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(wrapKey, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(VAULT_AAD_V3.toByteArray(Charsets.UTF_8))
            cipher.doFinal(plainJson)
        } finally {
            wrapKey.fill(0)
        }

        return JSONObject().apply {
            put("encrypted_vault", "$VAULT_PREFIX_V3${jvmB64Encode(iv)}:${jvmB64Encode(cipherBytes)}")
            put("key_salt", jvmB64Encode(salt))
            put("kdf", "pbkdf2-sha256-600000")
            put("vault_version", 3)
            put("room_count", roomsJson.length())
        }
    }

    internal fun decryptRoomKeysVaultV3(
        encryptedVault: String,
        keySaltB64: String,
        passphrase: String
    ): Map<String, String> {
        val raw = encryptedVault.trim()
        require(raw.startsWith(VAULT_PREFIX_V3)) {
            "Định dạng bản sao lưu Cloud Key Vault không được hỗ trợ."
        }
        val rest = raw.removePrefix(VAULT_PREFIX_V3)
        val sep = rest.indexOf(":")
        require(sep > 0) { "Dữ liệu Cloud Key Vault bị lỗi cấu trúc." }

        val iv = jvmB64Decode(rest.substring(0, sep))
        val cipherBytes = jvmB64Decode(rest.substring(sep + 1))
        val salt = jvmB64Decode(keySaltB64)
        val unwrapKey = deriveVaultKeyPbkdf2(passphrase, salt)
        val plainText = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(unwrapKey, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(VAULT_AAD_V3.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (_: AEADBadTagException) {
            throw IllegalArgumentException("Mã khôi phục HGK1- hoặc mật khẩu không đúng.")
        } catch (_: GeneralSecurityException) {
            throw IllegalArgumentException("Mã khôi phục HGK1- hoặc mật khẩu không đúng.")
        } finally {
            unwrapKey.fill(0)
        }

        val root = JSONObject(plainText)
        val roomsObj = root.optJSONObject("rooms")
            ?: throw IllegalArgumentException("Nội dung bản sao lưu khóa phòng không hợp lệ.")
        val result = linkedMapOf<String, String>()
        val it = roomsObj.keys()
        while (it.hasNext()) {
            val key = it.next()
            val value = roomsObj.optString(key)
            if (key.isNotBlank() && value.isNotBlank()) {
                result[key] = value
            }
        }
        return result
    }

    fun collectAllLocalRoomKeys(context: Context): Map<String, String> {
        val rooms = linkedMapOf<String, String>()
        val sp = prefs(context)
        for ((k, v) in sp.all) {
            val rawB64 = v as? String ?: continue
            if (k.startsWith(ROOM_KEY_V2_PREFIX)) {
                val rest = k.removePrefix(ROOM_KEY_V2_PREFIX)
                val sep = rest.lastIndexOf(':')
                if (sep > 0) {
                    val chatId = rest.substring(0, sep)
                    val ver = rest.substring(sep + 1).toIntOrNull() ?: 1
                    rooms["$chatId:v$ver"] = rawB64
                }
            } else if (k.startsWith(ROOM_KEY_PREFIX)) {
                val chatId = k.removePrefix(ROOM_KEY_PREFIX)
                val tag = "$chatId:v1"
                if (!rooms.containsKey(tag)) rooms[tag] = rawB64
            }
        }
        for ((memKey, rawBytes) in roomKeyCache) {
            if (!rooms.containsKey(memKey) && rawBytes.size == 32) {
                rooms[memKey] = jvmB64Encode(rawBytes)
            }
        }
        return rooms
    }

    fun buildRoomKeysVaultPayload(
        context: Context,
        passphrase: String,
        existingVault: JSONObject? = null
    ): JSONObject {
        val merged = linkedMapOf<String, String>()
        val prevEnc = existingVault?.optString("encrypted_vault").orEmpty()
        val prevSalt = existingVault?.optString("key_salt").orEmpty()
        if (prevEnc.isNotBlank() && prevSalt.isNotBlank()) {
            runCatching { decryptRoomKeysVaultV3(prevEnc, prevSalt, passphrase) }
                .getOrNull()
                ?.let { merged.putAll(it) }
        }
        merged.putAll(collectAllLocalRoomKeys(context))
        return encryptRoomKeysVaultV3(merged, passphrase)
    }

    fun restoreRoomKeysFromVaultPayload(
        context: Context,
        encryptedVault: String,
        keySaltB64: String,
        passphrase: String
    ): Int {
        val rooms = decryptRoomKeysVaultV3(encryptedVault, keySaltB64, passphrase)
        val maxVerByChat = mutableMapOf<String, Int>()
        var restored = 0
        for ((entryKey, rawB64) in rooms) {
            val sep = entryKey.lastIndexOf(":v")
            if (sep <= 0) continue
            val chatId = entryKey.substring(0, sep)
            val ver = entryKey.substring(sep + 2).toIntOrNull() ?: continue
            if (chatId.isBlank() || ver < 1) continue
            val rawBytes = runCatching { jvmB64Decode(rawB64) }.getOrNull() ?: continue
            if (rawBytes.size != 32) continue
            saveRoomKey(context, chatId, rawBytes, ver)
            val prev = maxVerByChat[chatId] ?: 0
            if (ver > prev) maxVerByChat[chatId] = ver
            roomStatusCache[chatId] = "verified"
            restored += 1
        }
        for ((chatId, maxVer) in maxVerByChat) {
            setCurrentRoomVersion(chatId, maxVer)
        }
        val sp = prefs(context)
        val ed = sp.edit()
        sp.all.keys.filter { it.startsWith(CHAIN_V3_PREFIX) || it.startsWith(MK_V3_PREFIX) }
            .forEach { ed.remove(it) }
        ed.apply()
        return restored
    }

}
