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

    private fun createVaultPrefs(ctx: Context): android.content.SharedPreferences {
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
        return try {
            build()
        } catch (_: Exception) {
            try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    ctx.deleteSharedPreferences("hgchat_secure_vault")
                } else {
                    ctx.getSharedPreferences("hgchat_secure_vault", Context.MODE_PRIVATE).edit().clear().commit()
                }
            } catch (_: Exception) {}
            try {
                build()
            } catch (_: Exception) {
                ctx.getSharedPreferences("hgchat_fallback_vault", Context.MODE_PRIVATE)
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
