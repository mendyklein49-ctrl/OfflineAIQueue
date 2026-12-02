package com.offlineai.queue

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val db = AppDatabase.getInstance(applicationContext)
        val dao = db.messageDao()
        val settingsManager = SettingsManager(applicationContext)
        val apiService = AiApiService(applicationContext)
        val downloadManager = AppDownloadManager(applicationContext, dao, settingsManager)

        val pending = dao.getPendingMessages()
        if (pending.isEmpty()) return@withContext Result.success()

        var needsRetry = false
        val multiAskImageCounts = mutableMapOf<String, Int>()

        for (msg in pending) {
            val profile = settingsManager.getProfileById(msg.chatId) ?: continue
            dao.updateStatus(msg.id, MessageStatus.SENDING)

            val forceImageGen = msg.promptUsed != null && msg.type == MessageType.TEXT &&
                msg.promptUsed.startsWith("[IMG_GEN]")
            val actualPrompt = if (forceImageGen) {
                msg.promptUsed?.removePrefix("[IMG_GEN]") ?: msg.text
            } else {
                msg.text
            }

            when (val result = apiService.sendMessage(
                profile = profile,
                prompt = actualPrompt,
                imagePath = msg.imagePath,
                forceImageGeneration = forceImageGen
            )) {
                is AiApiResult.TextSuccess -> {
                    dao.updateStatus(msg.id, MessageStatus.DONE)
                    val reply = Message(
                        chatId = msg.chatId,
                        text = result.text,
                        isUser = false,
                        status = MessageStatus.DONE,
                        type = MessageType.TEXT,
                        multiAskGroupId = msg.multiAskGroupId
                    )
                    dao.insert(reply)
                    incrementUnread(dao, msg.chatId)
                }

                is AiApiResult.ImageSuccess -> {
                    dao.updateStatus(msg.id, MessageStatus.DONE)
                    val reply = Message(
                        chatId = msg.chatId,
                        text = actualPrompt,
                        imagePath = result.localPath,
                        isUser = false,
                        status = MessageStatus.DONE,
                        type = MessageType.IMAGE_GENERATED,
                        promptUsed = actualPrompt,
                        multiAskGroupId = msg.multiAskGroupId
                    )
                    dao.insert(reply)
                    incrementUnread(dao, msg.chatId)
                    downloadManager.autoDownloadIfEnabled(reply, profile.name)
                    msg.multiAskGroupId?.let { grp ->
                        multiAskImageCounts[grp] = (multiAskImageCounts[grp] ?: 0) + 1
                    }
                }

                is AiApiResult.Error -> {
                    if (result.shouldRetry) {
                        dao.updateStatus(msg.id, MessageStatus.PENDING)
                        needsRetry = true
                    } else {
                        dao.updateStatus(msg.id, MessageStatus.FAILED)
                        dao.insert(
                            Message(
                                chatId = msg.chatId,
                                text = "⚠️ ${result.message}",
                                isUser = false,
                                status = MessageStatus.DONE,
                                type = MessageType.TEXT,
                                multiAskGroupId = msg.multiAskGroupId
                            )
                        )
                    }
                }
            }
        }

        multiAskImageCounts.forEach { (groupId, count) ->
            if (count > 1) {
                downloadManager.notifyMultiAskImagesReady(count, groupId)
            }
        }

        if (needsRetry) Result.retry() else Result.success()
    }

    private suspend fun incrementUnread(dao: MessageDao, chatId: String) {
        val current = dao.getChatMeta(chatId) ?: ChatMeta(chatId = chatId)
        dao.upsertChatMeta(current.copy(unreadCount = current.unreadCount + 1, isHidden = false))
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "offline_ai_sync_worker"

        fun enqueue(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .build()

            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
