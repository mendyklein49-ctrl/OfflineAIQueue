package com.offlineai.queue

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class DownloadProgress(
    val isDownloading: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0
)

class AppDownloadManager(
    private val context: Context,
    private val dao: MessageDao,
    private val settingsManager: SettingsManager
) {
    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val _progress = MutableStateFlow(DownloadProgress())
    val progress: StateFlow<DownloadProgress> = _progress.asStateFlow()

    init {
        createChannel()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Image Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress for downloaded AI images"
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    suspend fun downloadSingle(
        message: Message,
        aiName: String,
        toDownloadsFolder: Boolean = false
    ): String? = withContext(Dispatchers.IO) {
        val path = message.imagePath ?: return@withContext null
        val settings = settingsManager.downloadSettings.value
        val uri = ImageHelper.saveToGallery(
            context = context,
            sourcePath = path,
            aiName = aiName,
            prompt = message.promptUsed ?: message.text,
            qualityOption = settings.imageQuality,
            toDownloadsFolder = toDownloadsFolder
        )
        if (uri != null) {
            val uriStr = uri.toString()
            dao.markDownloaded(message.id, true, uriStr)
            uriStr
        } else {
            null
        }
    }

    suspend fun downloadAllInChat(chatId: String, aiName: String): Int = withContext(Dispatchers.IO) {
        val images = dao.getGeneratedImagesInChat(chatId)
        if (images.isEmpty()) return@withContext 0
        val toDownloads = settingsManager.downloadSettings.value.defaultFolder == DownloadFolderOption.DOWNLOADS
        _progress.value = DownloadProgress(isDownloading = true, completed = 0, total = images.size)
        var savedCount = 0

        images.forEachIndexed { index, msg ->
            updateProgressNotification(index + 1, images.size, aiName)
            if (!ImageHelper.isAlreadyDownloaded(context, msg)) {
                val saved = downloadSingle(msg, aiName, toDownloads)
                if (saved != null) savedCount++
            } else {
                savedCount++
            }
            _progress.value = DownloadProgress(isDownloading = true, completed = index + 1, total = images.size)
        }

        _progress.value = DownloadProgress(isDownloading = false, completed = images.size, total = images.size)
        showCompleteNotification("$savedCount/${images.size} images saved to Gallery")
        savedCount
    }

    suspend fun autoDownloadIfEnabled(message: Message, aiName: String) {
        val settings = settingsManager.downloadSettings.value
        if (settings.autoDownloadGenerated && message.type == MessageType.IMAGE_GENERATED) {
            val toDownloads = settings.defaultFolder == DownloadFolderOption.DOWNLOADS
            downloadSingle(message, aiName, toDownloads)
        }
    }

    fun notifyMultiAskImagesReady(count: Int, groupId: String) {
        if (count <= 0) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("multiAskGroupId", groupId)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            groupId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("$count images ready")
            .setContentText("Tap to compare & download all")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        notificationManager.notify(NOTIF_MULTI_READY_ID, notification)
    }

    private fun updateProgressNotification(current: Int, total: Int, aiName: String) {
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading $aiName images")
            .setContentText("Downloading $current/$total...")
            .setProgress(total, current, false)
            .setOngoing(true)
            .build()
        notificationManager.notify(NOTIF_PROGRESS_ID, notification)
    }

    private fun showCompleteNotification(text: String) {
        notificationManager.cancel(NOTIF_PROGRESS_ID)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Offline AI Queue")
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        notificationManager.notify(NOTIF_COMPLETE_ID, notification)
    }

    companion object {
        private const val CHANNEL_ID = "offline_ai_downloads"
        private const val NOTIF_PROGRESS_ID = 1001
        private const val NOTIF_COMPLETE_ID = 1002
        private const val NOTIF_MULTI_READY_ID = 1003
    }
}
