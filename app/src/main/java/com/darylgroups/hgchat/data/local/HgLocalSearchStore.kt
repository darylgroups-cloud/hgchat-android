package com.darylgroups.hgchat.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase as PlatformSQLiteDatabase
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.darylgroups.hgchat.data.model.ChatMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.security.SecureRandom
import java.text.Normalizer

object HgLocalSearchStore {
    private const val DB_FILE_NAME = "hgchat_local_search_fts.db"
    private const val KEY_PREFS = "hgchat_local_search_key_v1"
    private const val KEY_DB_PASS = "sqlcipher_pass_hex"

    @Volatile private var cipherLoaded = false
    @Volatile private var dbInstance: SQLiteDatabase? = null
    @Volatile private var ftsEnabled = true
    private val dbLock = Any()

    fun normalizeVietnamese(input: String): String {
        if (input.isBlank()) return ""
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        val noMarks = decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return noMarks
            .replace('đ', 'd')
            .replace('Đ', 'd')
            .lowercase()
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    internal fun buildFtsQuery(normalized: String): String {
        val tokens = normalized
            .split(" ")
            .map { it.replace(Regex("[^a-z0-9]"), "") }
            .filter { it.isNotEmpty() }
            .take(8)
        if (tokens.isEmpty()) return ""
        return tokens.joinToString(" ") { "\"$it\"*" }
    }

    internal fun matchesNormalizedQuery(content: String, query: String): Boolean {
        val normQuery = normalizeVietnamese(query)
        if (normQuery.isEmpty()) return false
        val normContent = normalizeVietnamese(content)
        if (normContent.isEmpty()) return false
        val tokens = normQuery.split(" ").filter { it.isNotEmpty() }
        return tokens.all { normContent.contains(it) }
    }

    private fun isIndexableMessage(msg: ChatMessage): Boolean {
        if (msg.id.isBlank() || msg.chatId.isBlank()) return false
        if (msg.msgType != "text" && msg.msgType != "file") return false
        val c = msg.content.trim()
        if (c.isEmpty()) return false
        if (
            c.startsWith("hg_e2ee:") ||
            c.startsWith("hg_loc:") ||
            c.startsWith("[Tin nhắn mã hóa E2EE") ||
            c.startsWith("[Khóa phiên nhắn tin") ||
            c.startsWith("⏳ ")
        ) {
            return false
        }
        return true
    }

    private fun getOrCreateDbPassphrase(context: Context): String {
        val appCtx = context.applicationContext
        val masterKey = MasterKey.Builder(appCtx)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val prefs = EncryptedSharedPreferences.create(
            appCtx,
            KEY_PREFS,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        val existing = prefs.getString(KEY_DB_PASS, null)
        if (!existing.isNullOrBlank() && existing.length >= 32) return existing
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val hex = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(KEY_DB_PASS, hex).apply()
        return hex
    }

    private fun openDb(context: Context): SQLiteDatabase? {
        dbInstance?.let { if (it.isOpen) return it }
        synchronized(dbLock) {
            dbInstance?.let { if (it.isOpen) return it }
            return runCatching {
                if (!cipherLoaded) {
                    System.loadLibrary("sqlcipher")
                    cipherLoaded = true
                }
                val appCtx = context.applicationContext
                val dbFile: File = appCtx.getDatabasePath(DB_FILE_NAME)
                dbFile.parentFile?.mkdirs()
                val pass = getOrCreateDbPassphrase(appCtx)
                val db = SQLiteDatabase.openOrCreateDatabase(
                    dbFile.absolutePath,
                    pass,
                    null,
                    null
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS msg_cache (
                        id TEXT PRIMARY KEY,
                        chat_id TEXT NOT NULL,
                        sender_id TEXT NOT NULL,
                        sender_name TEXT NOT NULL DEFAULT '',
                        msg_type TEXT NOT NULL DEFAULT 'text',
                        content TEXT NOT NULL,
                        content_norm TEXT NOT NULL,
                        created_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_cache_chat_time ON msg_cache(chat_id, created_at DESC)")
                ftsEnabled = runCatching {
                    db.execSQL(
                        "CREATE VIRTUAL TABLE IF NOT EXISTS msg_fts USING fts5(msg_id UNINDEXED, chat_id UNINDEXED, content_norm)"
                    )
                    true
                }.getOrDefault(false)
                dbInstance = db
                db
            }.getOrNull()
        }
    }

    suspend fun indexMessages(context: Context, list: List<ChatMessage>) = withContext(Dispatchers.IO) {
        val valid = list.filter { isIndexableMessage(it) }
        if (valid.isEmpty()) return@withContext
        val db = openDb(context) ?: return@withContext
        synchronized(dbLock) {
            runCatching {
                db.beginTransaction()
                try {
                    for (m in valid) {
                        val norm = normalizeVietnamese(m.content)
                        if (norm.isEmpty()) continue
                        db.execSQL(
                            "INSERT OR REPLACE INTO msg_cache (id, chat_id, sender_id, sender_name, msg_type, content, content_norm, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                            arrayOf<Any>(m.id, m.chatId, m.senderId, m.senderName, m.msgType, m.content, norm, m.createdAt)
                        )
                        if (ftsEnabled) {
                            db.execSQL("DELETE FROM msg_fts WHERE msg_id = ?", arrayOf<Any>(m.id))
                            db.execSQL(
                                "INSERT INTO msg_fts (msg_id, chat_id, content_norm) VALUES (?, ?, ?)",
                                arrayOf<Any>(m.id, m.chatId, norm)
                            )
                        }
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }
    }

    suspend fun searchMessages(
        context: Context,
        query: String,
        chatId: String? = null,
        limit: Int = 60
    ): List<ChatMessage> = withContext(Dispatchers.IO) {
        val normQuery = normalizeVietnamese(query)
        if (normQuery.isEmpty()) return@withContext emptyList()
        val db = openDb(context) ?: return@withContext emptyList()
        val out = mutableListOf<ChatMessage>()
        synchronized(dbLock) {
            val ftsQ = if (ftsEnabled) buildFtsQuery(normQuery) else ""
            val ftsOk = if (ftsQ.isNotEmpty()) {
                runCatching {
                    val sql = if (!chatId.isNullOrBlank()) {
                        "SELECT m.id, m.chat_id, m.sender_id, m.sender_name, m.msg_type, m.content, m.created_at " +
                            "FROM msg_fts f JOIN msg_cache m ON m.id = f.msg_id " +
                            "WHERE msg_fts MATCH ? AND m.chat_id = ? ORDER BY m.created_at DESC LIMIT ?"
                    } else {
                        "SELECT m.id, m.chat_id, m.sender_id, m.sender_name, m.msg_type, m.content, m.created_at " +
                            "FROM msg_fts f JOIN msg_cache m ON m.id = f.msg_id " +
                            "WHERE msg_fts MATCH ? ORDER BY m.created_at DESC LIMIT ?"
                    }
                    val args = if (!chatId.isNullOrBlank()) {
                        arrayOf(ftsQ, chatId, limit.toString())
                    } else {
                        arrayOf(ftsQ, limit.toString())
                    }
                    db.rawQuery(sql, args).use { c ->
                        while (c.moveToNext()) {
                            out.add(
                                ChatMessage(
                                    id = c.getString(0),
                                    chatId = c.getString(1),
                                    senderId = c.getString(2),
                                    senderName = c.getString(3),
                                    content = c.getString(5),
                                    msgType = c.getString(4),
                                    createdAt = c.getLong(6)
                                )
                            )
                        }
                    }
                    true
                }.getOrDefault(false)
            } else {
                false
            }

            if (!ftsOk && out.isEmpty()) {
                runCatching {
                    val likeArg = "%$normQuery%"
                    val sql = if (!chatId.isNullOrBlank()) {
                        "SELECT id, chat_id, sender_id, sender_name, msg_type, content, created_at " +
                            "FROM msg_cache WHERE chat_id = ? AND content_norm LIKE ? ORDER BY created_at DESC LIMIT ?"
                    } else {
                        "SELECT id, chat_id, sender_id, sender_name, msg_type, content, created_at " +
                            "FROM msg_cache WHERE content_norm LIKE ? ORDER BY created_at DESC LIMIT ?"
                    }
                    val args = if (!chatId.isNullOrBlank()) {
                        arrayOf(chatId, likeArg, limit.toString())
                    } else {
                        arrayOf(likeArg, limit.toString())
                    }
                    db.rawQuery(sql, args).use { c ->
                        while (c.moveToNext()) {
                            out.add(
                                ChatMessage(
                                    id = c.getString(0),
                                    chatId = c.getString(1),
                                    senderId = c.getString(2),
                                    senderName = c.getString(3),
                                    content = c.getString(5),
                                    msgType = c.getString(4),
                                    createdAt = c.getLong(6)
                                )
                            )
                        }
                    }
                }
            }
        }
        out
    }

    fun clearAll(context: Context) {
        synchronized(dbLock) {
            runCatching {
                dbInstance?.close()
                dbInstance = null
                val dbFile = context.applicationContext.getDatabasePath(DB_FILE_NAME)
                if (dbFile.exists()) {
                    PlatformSQLiteDatabase.deleteDatabase(dbFile)
                }
            }
        }
    }
}
