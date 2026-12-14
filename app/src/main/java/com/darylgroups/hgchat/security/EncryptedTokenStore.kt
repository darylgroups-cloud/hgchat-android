package com.darylgroups.hgchat.security

import android.content.Context
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom
import java.util.UUID

class EncryptedTokenStore(context: Context) {
    private val appContext = context.applicationContext

    private val prefs = createVaultPrefs(appContext)

    @Volatile
    private var memAuthToken: String? = null

    @Volatile
    private var memDeviceId: String? = null

    fun saveEncryptedCache(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    fun getEncryptedCache(key: String): String = prefs.getString(key, "") ?: ""

    fun clearSessionCache() {
        memAuthToken = null
        prefs.edit()
            .remove("auth_jwt")
            .remove("cached_chats_arr")
            .remove("cached_me_root")
            .apply()
    }

    private fun purgeLegacyPlaintextVault(ctx: Context, name: String) {
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                ctx.deleteSharedPreferences(name)
            } else {
                ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
            }
        }
    }

    private fun createVolatileMemoryPrefs(): android.content.SharedPreferences {
        val map = java.util.concurrent.ConcurrentHashMap<String, Any?>()
        return object : android.content.SharedPreferences {
            override fun getAll(): MutableMap<String, *> = HashMap(map)
            override fun getString(key: String?, defValue: String?): String? =
                (key?.let { map[it] } as? String) ?: defValue
            @Suppress("UNCHECKED_CAST")
            override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
                (key?.let { map[it] } as? MutableSet<String>) ?: defValues
            override fun getInt(key: String?, defValue: Int): Int = (key?.let { map[it] } as? Int) ?: defValue
            override fun getLong(key: String?, defValue: Long): Long = (key?.let { map[it] } as? Long) ?: defValue
            override fun getFloat(key: String?, defValue: Float): Float = (key?.let { map[it] } as? Float) ?: defValue
            override fun getBoolean(key: String?, defValue: Boolean): Boolean =
                (key?.let { map[it] } as? Boolean) ?: defValue
            override fun contains(key: String?): Boolean = key != null && map.containsKey(key)
            override fun edit(): android.content.SharedPreferences.Editor =
                object : android.content.SharedPreferences.Editor {
                    private val staged = HashMap<String, Any?>()
                    private val removals = HashSet<String>()
                    private var clearAll = false
                    override fun putString(k: String?, v: String?) = apply { if (k != null) staged[k] = v }
                    override fun putStringSet(k: String?, v: MutableSet<String>?) = apply { if (k != null) staged[k] = v }
                    override fun putInt(k: String?, v: Int) = apply { if (k != null) staged[k] = v }
                    override fun putLong(k: String?, v: Long) = apply { if (k != null) staged[k] = v }
                    override fun putFloat(k: String?, v: Float) = apply { if (k != null) staged[k] = v }
                    override fun putBoolean(k: String?, v: Boolean) = apply { if (k != null) staged[k] = v }
                    override fun remove(k: String?) = apply { if (k != null) removals.add(k) }
                    override fun clear() = apply { clearAll = true }
                    override fun commit(): Boolean {
                        if (clearAll) map.clear()
                        removals.forEach { map.remove(it) }
                        for ((k, v) in staged) {
                            if (v == null) map.remove(k) else map[k] = v
                        }
                        return true
                    }
                    override fun apply() { commit() }
                }
            override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
            override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        }
    }

    private fun createVaultPrefs(ctx: Context): android.content.SharedPreferences {
        purgeLegacyPlaintextVault(ctx, "hgchat_fallback_vault")
        fun build(): android.content.SharedPreferences {
            val mk = MasterKey.Builder(ctx)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                ctx,
                "hgchat_secure_vault",
                mk,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
        try {
            return build()
        } catch (_: Exception) {
            // Thử lại 1 nhịp ngắn phòng trường hợp Android Keystore vừa khởi động lại sau khi cập nhật app
            runCatching { Thread.sleep(60L) }
            try {
                return build()
            } catch (_: Exception) {
                // Chỉ xóa file prefs của token store trước; giữ nguyên MasterKey để không làm mất khóa E2EE
                purgeLegacyPlaintextVault(ctx, "hgchat_secure_vault")
                try {
                    return build()
                } catch (_: Exception) {
                    runCatching {
                        val ks = java.security.KeyStore.getInstance("AndroidKeyStore")
                        ks.load(null)
                        if (ks.containsAlias(MasterKey.DEFAULT_MASTER_KEY_ALIAS)) {
                            ks.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                        }
                    }
                    return try {
                        build()
                    } catch (_: Exception) {
                        // Tuyệt đối không ghi token / khóa SQLCipher / PIN xuống file plaintext trên ổ đĩa
                        createVolatileMemoryPrefs()
                    }
                }
            }
        }
    }

    fun saveAuthToken(token: String) {
        memAuthToken = token
        prefs.edit().putString("auth_jwt", token).apply()
    }

    fun getAuthToken(): String {
        memAuthToken?.let { if (it.isNotEmpty()) return it }
        val loaded = prefs.getString("auth_jwt", "") ?: ""
        if (loaded.isNotEmpty()) memAuthToken = loaded
        return loaded
    }

    fun saveFcmToken(token: String) {
        prefs.edit().putString("fcm_token", token).apply()
    }

    fun getFcmToken(): String = prefs.getString("fcm_token", "") ?: ""

    fun getOrCreateDeviceId(): String {
        memDeviceId?.let { if (it.isNotBlank()) return it }
        val existing = prefs.getString("hg_device_id", null)
        if (!existing.isNullOrBlank()) {
            memDeviceId = existing
            return existing
        }
        val generated = "and_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        memDeviceId = generated
        prefs.edit().putString("hg_device_id", generated).apply()
        return generated
    }

    fun hasPromptedFullScreenIntent(): Boolean = prefs.getBoolean("prompted_fsi", false)

    fun setPromptedFullScreenIntent(done: Boolean) {
        prefs.edit().putBoolean("prompted_fsi", done).apply()
    }

    fun getOrCreateDbPassphrase(): ByteArray {
        val existing = prefs.getString("sqlcipher_db_key_b64", null)
        if (!existing.isNullOrBlank()) {
            val decoded = runCatching { Base64.decode(existing, Base64.NO_WRAP) }.getOrNull()
            if (decoded != null && decoded.size == 32) return decoded
        }
        val key = ByteArray(32)
        SecureRandom().nextBytes(key)
        val encoded = Base64.encodeToString(key, Base64.NO_WRAP)
        prefs.edit().putString("sqlcipher_db_key_b64", encoded).apply()
        return key
    }

    fun saveLockPin(pin: String) {
        if (pin.isBlank()) prefs.edit().remove("app_lock_pin").apply()
        else prefs.edit().putString("app_lock_pin", pin.trim()).apply()
    }

    fun getLockPin(): String = prefs.getString("app_lock_pin", "") ?: ""

    fun setBiometricLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("app_biometric_lock", enabled).apply()
    }

    fun isBiometricLockEnabled(): Boolean = prefs.getBoolean("app_biometric_lock", false)

    fun setGpsShareEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("gps_share_enabled", enabled).apply()
    }

    fun isGpsShareEnabled(): Boolean = prefs.getBoolean("gps_share_enabled", true)

}
