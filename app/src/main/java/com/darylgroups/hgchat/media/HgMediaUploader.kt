package com.darylgroups.hgchat.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.darylgroups.hgchat.BuildConfig
import com.darylgroups.hgchat.crypto.HgZeroKnowledgeE2ee
import com.darylgroups.hgchat.data.api.HgApiClient
import com.darylgroups.hgchat.data.api.*
import com.darylgroups.hgchat.security.EncryptedTokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class MediaUploadResult(
    val mediaKey: String,
    val fileName: String,
    val msgType: String,
    val messageId: String
)

class HgMediaUploader(
    private val context: Context,
    private val store: EncryptedTokenStore
) {
    companion object {
        const val SINGLE_PUT_MAX_BYTES = 25L * 1024L * 1024L
        const val MULTIPART_MAX_BYTES = 500L * 1024L * 1024L
        private const val PARALLEL_STREAMS = 3
        private const val SIGN_BATCH_SIZE = 8
        private const val RESUME_TTL_MS = 20L * 60L * 60L * 1000L
        private const val PREFS_NAME = "hgchat_mpu_resume"
    }

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val resumePrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val apiHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val jwt = runCatching {
                val fbUser = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
                if (fbUser != null) {
                    com.google.android.gms.tasks.Tasks.await(fbUser.getIdToken(false), 8, TimeUnit.SECONDS).token
                } else null
            }.getOrNull()?.takeIf { it.isNotBlank() }?.also { store.saveAuthToken(it) } ?: store.getAuthToken()
            val deviceId = store.getOrCreateDeviceId()
            val deviceName = (android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).trim().ifBlank { "Android App" }
            val b = chain.request().newBuilder()
                .header("Accept", "application/json")
                .header("X-Device-Id", deviceId)
                .header("X-Device-Name", deviceName)
            if (jwt.isNotEmpty()) b.header("Authorization", "Bearer $jwt")
            val resp = chain.proceed(b.build())
            if (resp.code == 401 && com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null) {
                resp.close()
                val renewed = runCatching {
                    val u = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
                    if (u != null) {
                        com.google.android.gms.tasks.Tasks.await(u.getIdToken(true), 8, TimeUnit.SECONDS).token
                    } else null
                }.getOrNull()?.takeIf { it.isNotBlank() }?.also { store.saveAuthToken(it) } ?: store.getAuthToken()
                val retry = chain.request().newBuilder()
                    .header("Accept", "application/json")
                    .header("X-Device-Id", deviceId)
                    .header("X-Device-Name", deviceName)
                if (renewed.isNotEmpty()) retry.header("Authorization", "Bearer $renewed")
                return@addInterceptor chain.proceed(retry.build())
            }
            resp
        }
        .build()

    private val r2Http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun uploadAndSendMessage(
        chatId: String,
        uri: Uri,
        explicitName: String = "",
        explicitMime: String = "",
        replyToId: String = "",
        onProgress: (percent: Int, statusText: String) -> Unit = { _, _ -> }
    ): MediaUploadResult = withContext(Dispatchers.IO) {
        val (resolvedName, resolvedSize) = queryUriMeta(uri)
        val fileName = explicitName.trim().ifEmpty { resolvedName }
        val mimeType = explicitMime.trim()
            .ifEmpty { context.contentResolver.getType(uri).orEmpty() }
            .ifEmpty { "application/octet-stream" }
        val msgType = inferMsgType(mimeType)

        if (resolvedSize <= 0L) {
            throw IllegalArgumentException("Không xác định được dung lượng tệp hoặc tệp trống")
        }
        if (resolvedSize > MULTIPART_MAX_BYTES) {
            throw IllegalArgumentException("Tệp vượt quá giới hạn tối đa 500MB")
        }

        onProgress(0, "Đang mã hóa đầu cuối tệp...")
        val apiBridge = HgApiClient(store)
        if (!apiBridge.ensureChatE2eeReady(chatId)) {
            throw IOException("Chưa đồng bộ được khóa E2EE cho phòng chat. Đã chặn tải tệp gốc lên máy chủ.")
        }
        val encTempFile = java.io.File(context.cacheDir, "e2ee_up_${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}.bin")
        val encryptedMeta = HgZeroKnowledgeE2ee.encryptFileToTempFile(
            context = context,
            chatId = chatId,
            inputUri = uri,
            fileName = fileName,
            mimeType = mimeType,
            outEncFile = encTempFile
        ) ?: throw IOException("Không thể mã hóa đầu cuối tệp đính kèm. Đã chặn tải tệp gốc lên máy chủ.")

        try {
            val encUri = Uri.fromFile(encTempFile)
            val encSize = encTempFile.length()
            val serverFileName = "encrypted.enc"
            val serverMime = "application/octet-stream"

            val mediaKey = if (encSize <= SINGLE_PUT_MAX_BYTES) {
                uploadSinglePut(chatId, encUri, serverFileName, serverMime, encSize, onProgress)
            } else {
                uploadMultipartChunked(chatId, encUri, serverFileName, serverMime, encSize, onProgress)
            }

            onProgress(99, "Đang gửi tin nhắn...")
            val messageId = attachMediaMessage(chatId, encryptedMeta, msgType, mediaKey, replyToId)
            onProgress(100, "Đã gửi xong")

            MediaUploadResult(
                mediaKey = mediaKey,
                fileName = fileName,
                msgType = msgType,
                messageId = messageId
            )
        } finally {
            runCatching { encTempFile.delete() }
        }
    }

    private fun uploadSinglePut(
        chatId: String,
        uri: Uri,
        fileName: String,
        mimeType: String,
        fileSize: Long,
        onProgress: (Int, String) -> Unit
    ): String {
        onProgress(0, "Đang khởi tạo tải lên...")
        val reqJson = JSONObject().apply {
            put("chat_id", chatId)
            put("file_name", fileName)
            put("mime_type", mimeType)
            put("size_bytes", fileSize)
        }
        val ticketReq = Request.Builder()
            .url("${BuildConfig.BASE_URL}/api/media/presign-upload")
            .post(reqJson.toString().toRequestBody(jsonMedia))
            .build()

        val (uploadUrl, mediaKey) = apiHttp.newCall(ticketReq).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val err = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                throw IOException(err.ifEmpty { "Khởi tạo tải tệp thất bại (${res.code})" })
            }
            val obj = JSONObject(raw)
            obj.getString("upload_url") to obj.getString("media_key")
        }

        var lastPct = -1
        val body = UriSliceRequestBody(
            context = context,
            uri = uri,
            offset = 0L,
            length = fileSize,
            mimeType = mimeType
        ) { written ->
            val pct = ((written * 98L) / fileSize).toInt().coerceIn(0, 98)
            if (pct != lastPct) {
                lastPct = pct
                onProgress(pct, "Đang tải lên ($pct%)...")
            }
        }

        val putReq = Request.Builder()
            .url(uploadUrl)
            .put(body)
            .build()

        r2Http.newCall(putReq).execute().use { res ->
            if (!res.isSuccessful) {
                throw IOException("Tải tệp lên R2 thất bại (${res.code})")
            }
        }
        return mediaKey
    }

    private suspend fun uploadMultipartChunked(
        chatId: String,
        uri: Uri,
        fileName: String,
        mimeType: String,
        fileSize: Long,
        onProgress: (Int, String) -> Unit
    ): String {
        val resumeKey = buildResumeKey(chatId, uri, fileName, fileSize)
        var state = loadSavedState(resumeKey)

        if (state == null) {
            onProgress(0, "Đang khởi tạo tải phân đoạn...")
            val initBody = JSONObject().apply {
                put("chat_id", chatId)
                put("file_name", fileName)
                put("mime_type", mimeType)
                put("size_bytes", fileSize)
            }
            val initReq = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/media/multipart/init")
                .post(initBody.toString().toRequestBody(jsonMedia))
                .build()

            state = apiHttp.newCall(initReq).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                    throw IOException(err.ifEmpty { "Khởi tạo multipart thất bại (${res.code})" })
                }
                val obj = JSONObject(raw)
                SavedMpuState(
                    uploadId = obj.getString("upload_id"),
                    mediaKey = obj.getString("media_key"),
                    partSize = obj.getLong("part_size"),
                    totalParts = obj.getInt("total_parts"),
                    completedParts = ConcurrentHashMap()
                )
            }
            saveState(resumeKey, state)
        }

        val activeState = state
        val initialDoneBytes = (1..activeState.totalParts).sumOf { p ->
            if (activeState.completedParts.containsKey(p)) {
                partLength(p, activeState.partSize, fileSize)
            } else {
                0L
            }
        }
        val completedBytes = AtomicLong(initialDoneBytes)
        val inFlightBytes = ConcurrentHashMap<Int, Long>()
        val lastReportedPct = AtomicLong(-1L)

        fun reportProgress() {
            val totalUploaded = completedBytes.get() + inFlightBytes.values.sum()
            val pct = ((totalUploaded * 98L) / fileSize).toInt().coerceIn(0, 98)
            val prev = lastReportedPct.get()
            if (pct.toLong() != prev && lastReportedPct.compareAndSet(prev, pct.toLong())) {
                onProgress(pct, "Đang tải tệp lớn ($pct%)...")
            }
        }

        reportProgress()

        val missingParts = (1..activeState.totalParts).filter { !activeState.completedParts.containsKey(it) }
        val semaphore = Semaphore(PARALLEL_STREAMS)

        for (batchStart in missingParts.indices step SIGN_BATCH_SIZE) {
            val batch = missingParts.subList(
                batchStart,
                minOf(batchStart + SIGN_BATCH_SIZE, missingParts.size)
            )
            val signBody = JSONObject().apply {
                put("media_key", activeState.mediaKey)
                put("upload_id", activeState.uploadId)
                put("part_numbers", JSONArray(batch))
            }
            val signReq = Request.Builder()
                .url("${BuildConfig.BASE_URL}/api/media/multipart/sign-parts")
                .post(signBody.toString().toRequestBody(jsonMedia))
                .build()

            val urlsMap = apiHttp.newCall(signReq).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    if (res.code == 403 || res.code == 404) {
                        clearState(resumeKey)
                    }
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                    throw IOException(err.ifEmpty { "Cấp chữ ký phân đoạn thất bại (${res.code})" })
                }
                val urlsObj = JSONObject(raw).getJSONObject("urls")
                batch.associateWith { p -> urlsObj.getString(p.toString()) }
            }

            coroutineScope {
                batch.map { partNum ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val partUrl = urlsMap[partNum]
                                ?: throw IOException("Thiếu liên kết phân đoạn $partNum")
                            val offset = (partNum - 1).toLong() * activeState.partSize
                            val len = partLength(partNum, activeState.partSize, fileSize)

                            val sliceBody = UriSliceRequestBody(
                                context = context,
                                uri = uri,
                                offset = offset,
                                length = len,
                                mimeType = null
                            ) { written ->
                                inFlightBytes[partNum] = written
                                reportProgress()
                            }

                            val putPartReq = Request.Builder()
                                .url(partUrl)
                                .put(sliceBody)
                                .build()

                            val etag = r2Http.newCall(putPartReq).execute().use { res ->
                                if (!res.isSuccessful) {
                                    inFlightBytes.remove(partNum)
                                    throw IOException("Tải phân đoạn $partNum thất bại (${res.code})")
                                }
                                (res.header("ETag") ?: res.header("etag")).orEmpty()
                            }

                            if (etag.isBlank()) {
                                throw IOException("R2 không trả về ETag cho phân đoạn $partNum")
                            }
                            inFlightBytes.remove(partNum)
                            completedBytes.addAndGet(len)
                            activeState.completedParts[partNum] = etag
                            saveState(resumeKey, activeState)
                            reportProgress()
                        }
                    }
                }.awaitAll()
            }
        }

        onProgress(98, "Đang ghép tệp trên máy chủ...")
        val partsArr = JSONArray()
        for (p in 1..activeState.totalParts) {
            val etag = activeState.completedParts[p]
                ?: throw IOException("Thiếu ETag phân đoạn $p")
            partsArr.put(
                JSONObject().apply {
                    put("part_number", p)
                    put("etag", etag)
                }
            )
        }

        val completeBody = JSONObject().apply {
            put("media_key", activeState.mediaKey)
            put("upload_id", activeState.uploadId)
            put("parts", partsArr)
        }
        val completeReq = Request.Builder()
            .url("${BuildConfig.BASE_URL}/api/media/multipart/complete")
            .post(completeBody.toString().toRequestBody(jsonMedia))
            .build()

        apiHttp.newCall(completeReq).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val err = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                throw IOException(err.ifEmpty { "Hoàn tất ghép tệp trên R2 thất bại (${res.code})" })
            }
        }

        clearState(resumeKey)
        return activeState.mediaKey
    }

    private fun attachMediaMessage(
        chatId: String,
        fileName: String,
        msgType: String,
        mediaKey: String,
        replyToId: String
    ): String {
        val payload = JSONObject().apply {
            put("content", fileName)
            put("msg_type", msgType)
            put("media_key", mediaKey)
            if (replyToId.isNotEmpty()) put("reply_to_id", replyToId)
        }
        val req = Request.Builder()
            .url("${BuildConfig.BASE_URL}/api/chats/${java.net.URLEncoder.encode(chatId, "UTF-8")}/messages")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        return apiHttp.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw IOException("Gửi tin nhắn đính kèm thất bại (${res.code})")
            }
            JSONObject(raw).optJSONObject("message")?.optString("id").orEmpty()
        }
    }

    private fun queryUriMeta(uri: Uri): Pair<String, Long> {
        var name = ""
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx).orEmpty()
                    val sizeIdx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        if (size <= 0L) {
            runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0L) size = afd.length
                }
            }
        }
        // file:// tu cache copy
        if (size <= 0L && uri.scheme == "file") {
            runCatching {
                val f = java.io.File(uri.path ?: "")
                if (f.exists()) size = f.length()
            }
        }
        if (size <= 0L) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    var total = 0L
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n.toLong()
                    }
                    if (total > 0L) size = total
                }
            }
        }
        if (name.isBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "attachment.bin" } ?: "attachment.bin"
        }
        return name to size
    }

    private fun inferMsgType(mime: String): String {
        return when {
            mime.startsWith("image/") -> "image"
            mime.startsWith("audio/") -> "audio"
            mime.startsWith("video/") -> "video"
            else -> "file"
        }
    }

    private fun partLength(partNumber: Int, partSize: Long, fileSize: Long): Long {
        val start = (partNumber - 1).toLong() * partSize
        val end = minOf(fileSize, partNumber.toLong() * partSize)
        return (end - start).coerceAtLeast(0L)
    }

    private fun buildResumeKey(chatId: String, uri: Uri, fileName: String, fileSize: Long): String {
        val raw = "$chatId|$uri|$fileName|$fileSize"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return "mpu_" + digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun loadSavedState(key: String): SavedMpuState? {
        val raw = resumePrefs.getString(key, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val updatedAt = obj.optLong("updated_at", 0L)
            if (System.currentTimeMillis() - updatedAt > RESUME_TTL_MS) {
                clearState(key)
                return null
            }
            val partsObj = obj.optJSONObject("parts") ?: JSONObject()
            val map = ConcurrentHashMap<Int, String>()
            val keys = partsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val pNum = k.toIntOrNull()
                val etag = partsObj.optString(k)
                if (pNum != null && etag.isNotBlank()) {
                    map[pNum] = etag
                }
            }
            SavedMpuState(
                uploadId = obj.getString("upload_id"),
                mediaKey = obj.getString("media_key"),
                partSize = obj.getLong("part_size"),
                totalParts = obj.getInt("total_parts"),
                completedParts = map
            )
        }.getOrNull()
    }

    private fun saveState(key: String, state: SavedMpuState) {
        val partsObj = JSONObject()
        for ((p, etag) in state.completedParts) {
            partsObj.put(p.toString(), etag)
        }
        val root = JSONObject().apply {
            put("upload_id", state.uploadId)
            put("media_key", state.mediaKey)
            put("part_size", state.partSize)
            put("total_parts", state.totalParts)
            put("parts", partsObj)
            put("updated_at", System.currentTimeMillis())
        }
        resumePrefs.edit().putString(key, root.toString()).apply()
    }

    private fun clearState(key: String) {
        resumePrefs.edit().remove(key).apply()
    }

    private data class SavedMpuState(
        val uploadId: String,
        val mediaKey: String,
        val partSize: Long,
        val totalParts: Int,
        val completedParts: ConcurrentHashMap<Int, String>
    )
}

private class UriSliceRequestBody(
    private val context: Context,
    private val uri: Uri,
    private val offset: Long,
    private val length: Long,
    private val mimeType: String?,
    private val onBytesWritten: (Long) -> Unit
) : RequestBody() {
    override fun contentType(): MediaType? = mimeType?.toMediaTypeOrNull()
    override fun contentLength(): Long = length

    override fun writeTo(sink: BufferedSink) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Không thể mở luồng đọc tệp từ thiết bị")
        input.use { stream ->
            var toSkip = offset
            while (toSkip > 0L) {
                val skipped = stream.skip(toSkip)
                if (skipped <= 0L) {
                    if (stream.read() == -1) throw IOException("Dữ liệu tệp ngắn hơn vị trí phân đoạn")
                    toSkip -= 1L
                } else {
                    toSkip -= skipped
                }
            }
            val buffer = ByteArray(65536)
            var remaining = length
            var sent = 0L
            while (remaining > 0L) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val n = stream.read(buffer, 0, toRead)
                if (n <= 0) throw IOException("Luồng dữ liệu tệp bị ngắt")
                sink.write(buffer, 0, n)
                remaining -= n
                sent += n
                onBytesWritten(sent)
            }
            sink.flush()
        }
    }
}
