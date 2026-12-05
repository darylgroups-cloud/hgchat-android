package com.darylgroups.hgchat.media

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.darylgroups.hgchat.R
import com.darylgroups.hgchat.security.EncryptedTokenStore
import java.io.IOException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.UUID
import java.util.concurrent.TimeUnit

class MediaUploadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val KEY_CHAT_ID = "chat_id"
        const val KEY_URI = "uri"
        const val KEY_FILE_NAME = "file_name"
        const val KEY_MIME_TYPE = "mime_type"
        const val KEY_REPLY_TO_ID = "reply_to_id"

        const val KEY_PROGRESS = "progress"
        const val KEY_STATUS_TEXT = "status_text"
        const val KEY_MEDIA_KEY = "media_key"
        const val KEY_MSG_TYPE = "msg_type"
        const val KEY_MESSAGE_ID = "message_id"
        const val KEY_ERROR = "error"

        private const val CHANNEL_ID = "hgchat_uploads_v1"

        fun enqueue(
            context: Context,
            chatId: String,
            uri: Uri,
            fileName: String = "",
            mimeType: String = "",
            replyToId: String = ""
        ): UUID {
            val data = workDataOf(
                KEY_CHAT_ID to chatId,
                KEY_URI to uri.toString(),
                KEY_FILE_NAME to fileName,
                KEY_MIME_TYPE to mimeType,
                KEY_REPLY_TO_ID to replyToId
            )
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<MediaUploadWorker>()
                .setInputData(data)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.SECONDS)
                .addTag("hgchat_media_upload")
                .addTag("chat_upload_$chatId")
                .build()

            val uniqueName = "upload_${chatId}_${uri.toString().hashCode()}"
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, request)
            return request.id
        }
    }

    private val notifManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    override suspend fun doWork(): Result {
        val chatId = inputData.getString(KEY_CHAT_ID).orEmpty()
        val uriStr = inputData.getString(KEY_URI).orEmpty()
        val fileName = inputData.getString(KEY_FILE_NAME).orEmpty().ifBlank { "Tệp đính kèm" }
        val mimeType = inputData.getString(KEY_MIME_TYPE).orEmpty()
        val replyToId = inputData.getString(KEY_REPLY_TO_ID).orEmpty()

        if (chatId.isBlank() || uriStr.isBlank()) {
            return Result.failure(workDataOf(KEY_ERROR to "Thiếu thông tin tệp tải lên"))
        }

        val notifId = (id.hashCode() and 0x7fffffff).coerceAtLeast(3000)
        runCatching {
            setForeground(buildForegroundInfo(notifId, fileName, 0, "Đang chuẩn bị tải lên..."))
        }

        val uploader = HgMediaUploader(applicationContext, EncryptedTokenStore(applicationContext))
        var lastNotifMs = 0L

        return try {
            val res = withTimeout(300_000L) {
                uploader.uploadAndSendMessage(
                chatId = chatId,
                uri = Uri.parse(uriStr),
                explicitName = fileName,
                explicitMime = mimeType,
                replyToId = replyToId
            ) { pct, statusText ->
                setProgressAsync(
                    workDataOf(
                        KEY_PROGRESS to pct,
                        KEY_FILE_NAME to fileName,
                        KEY_STATUS_TEXT to statusText
                    )
                )
                val now = System.currentTimeMillis()
                if (pct >= 100 || now - lastNotifMs >= 450L) {
                    lastNotifMs = now
                    notifManager.notify(
                        notifId,
                        buildNotification(fileName, pct, statusText)
                    )
                }
            }

                        }
            notifManager.cancel(notifId)
            Result.success(
                workDataOf(
                    KEY_MEDIA_KEY to res.mediaKey,
                    KEY_FILE_NAME to res.fileName,
                    KEY_MSG_TYPE to res.msgType,
                    KEY_MESSAGE_ID to res.messageId
                )
            )
        } catch (_: TimeoutCancellationException) {
            notifManager.cancel(notifId)
            Result.failure(workDataOf(KEY_ERROR to "Quá thời gian tải tệp lên, vui lòng thử lại"))
        } catch (ioe: IOException) {
            if (runAttemptCount < 1) {
                notifManager.notify(
                    notifId,
                    buildNotification(fileName, 0, "Mất kết nối, đang chờ mạng để tải tiếp...")
                )
                Result.retry()
            } else {
                notifManager.cancel(notifId)
                Result.failure(workDataOf(KEY_ERROR to (ioe.message ?: "Lỗi mạng khi tải tệp lên")))
            }
        } catch (e: Exception) {
            notifManager.cancel(notifId)
            Result.failure(workDataOf(KEY_ERROR to (e.message ?: "Tải tệp lên thất bại")))
        }
    }

    private fun buildForegroundInfo(
        notifId: Int,
        fileName: String,
        progress: Int,
        statusText: String
    ): ForegroundInfo {
        val notification = buildNotification(fileName, progress, statusText)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notifId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(notifId, notification)
        }
    }

    private fun buildNotification(
        fileName: String,
        progress: Int,
        statusText: String
    ) = run {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Tải tệp tin HG CHAT",
                NotificationManager.IMPORTANCE_LOW
            )
            notifManager.createNotificationChannel(ch)
        }
        NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Đang gửi: $fileName")
            .setContentText(statusText)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, progress.coerceIn(0, 100), progress <= 0)
            .build()
    }
}
