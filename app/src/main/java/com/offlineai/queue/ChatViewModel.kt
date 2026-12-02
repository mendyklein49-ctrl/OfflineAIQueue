package com.offlineai.queue

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

data class ChatSummary(
    val profile: AiProfile,
    val displayName: String,
    val lastMessagePreview: String,
    val lastTimestamp: Long,
    val unreadCount: Int,
    val isPinned: Boolean,
    val isHidden: Boolean
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val dao = db.messageDao()
    val settingsManager = SettingsManager(application)
    val downloadManager = AppDownloadManager(application, dao, settingsManager)

    private val _isWifiConnected = MutableStateFlow(checkWifiNow())
    val isWifiConnected: StateFlow<Boolean> = _isWifiConnected.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<Pair<String, String?>?>(null)
    val snackbarMessage: StateFlow<Pair<String, String?>?> = _snackbarMessage.asStateFlow()

    val chatSummaries: StateFlow<List<ChatSummary>> = combine(
        settingsManager.profiles,
        dao.getAllMessages(),
        dao.getAllChatMeta(),
        _searchQuery
    ) { profiles, allMessages, metaList, query ->
        val metaMap = metaList.associateBy { it.chatId }
        profiles
            .filter { it.isEnabled }
            .map { profile ->
                val meta = metaMap[profile.id]
                val chatMsgs = allMessages.filter { it.chatId == profile.id }
                val last = chatMsgs.firstOrNull()
                val preview = when {
                    last == null -> "Tap to start chatting with ${profile.name}"
                    last.type == MessageType.IMAGE_SENT -> "📷 Photo"
                    last.type == MessageType.IMAGE_GENERATED -> "🎨 Generated Image"
                    else -> last.text
                }
                ChatSummary(
                    profile = profile,
                    displayName = meta?.customName?.takeIf { it.isNotBlank() } ?: profile.name,
                    lastMessagePreview = preview,
                    lastTimestamp = last?.timestamp ?: 0L,
                    unreadCount = meta?.unreadCount ?: 0,
                    isPinned = meta?.isPinned ?: false,
                    isHidden = meta?.isHidden ?: false
                )
            }
            .filter { !it.isHidden }
            .filter {
                query.isBlank() ||
                    it.displayName.contains(query, ignoreCase = true) ||
                    it.lastMessagePreview.contains(query, ignoreCase = true)
            }
            .sortedWith(
                compareByDescending<ChatSummary> { it.isPinned }
                    .thenByDescending { it.lastTimestamp }
            )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        registerNetworkCallback()
    }

    private fun checkWifiNow(): Boolean {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun registerNetworkCallback() {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                _isWifiConnected.value = true
                SyncWorker.enqueue(getApplication())
            }

            override fun onLost(network: Network) {
                _isWifiConnected.value = checkWifiNow()
            }
        })
    }

    fun setSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun getMessages(chatId: String): Flow<List<Message>> = dao.getMessagesForChat(chatId)

    fun getMessagesByMultiAskGroup(groupId: String): Flow<List<Message>> =
        dao.getMessagesByMultiAskGroup(groupId)

    fun clearUnread(chatId: String) {
        viewModelScope.launch { dao.clearUnread(chatId) }
    }

    fun sendMessage(
        chatId: String,
        text: String,
        imageUris: List<Uri> = emptyList(),
        replyToId: String? = null,
        forceImageGen: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.unhideChat(chatId)
            val savedPaths = imageUris.mapNotNull {
                ImageHelper.saveUriToInternalStorage(getApplication(), it)
            }

            if (savedPaths.isEmpty()) {
                val msg = Message(
                    chatId = chatId,
                    text = text.trim(),
                    isUser = true,
                    status = MessageStatus.PENDING,
                    type = MessageType.TEXT,
                    promptUsed = if (forceImageGen) "[IMG_GEN]$text" else null,
                    replyToMessageId = replyToId
                )
                dao.insert(msg)
            } else {
                savedPaths.forEachIndexed { idx, path ->
                    val msg = Message(
                        chatId = chatId,
                        text = if (idx == 0) text.trim() else "",
                        imagePath = path,
                        isUser = true,
                        status = MessageStatus.PENDING,
                        type = MessageType.IMAGE_SENT,
                        replyToMessageId = if (idx == 0) replyToId else null
                    )
                    dao.insert(msg)
                }
            }
            SyncWorker.enqueue(getApplication())
        }
    }

    fun sendMultiAsk(
        selectedProfileIds: List<String>,
        text: String,
        imageUri: Uri?,
        isImageMode: Boolean
    ): String {
        val groupId = UUID.randomUUID().toString()
        viewModelScope.launch(Dispatchers.IO) {
            val savedPath = imageUri?.let {
                ImageHelper.saveUriToInternalStorage(getApplication(), it)
            }
            for (profileId in selectedProfileIds) {
                dao.unhideChat(profileId)
                val msg = Message(
                    chatId = profileId,
                    text = text.trim(),
                    imagePath = savedPath,
                    isUser = true,
                    status = MessageStatus.PENDING,
                    type = if (savedPath != null) MessageType.IMAGE_SENT else MessageType.TEXT,
                    promptUsed = if (isImageMode) "[IMG_GEN]$text" else null,
                    multiAskGroupId = groupId
                )
                dao.insert(msg)
            }
            SyncWorker.enqueue(getApplication())
        }
        return groupId
    }

    fun regenerateImage(message: Message) {
        val prompt = message.promptUsed ?: message.text
        sendMessage(
            chatId = message.chatId,
            text = prompt,
            forceImageGen = true
        )
    }

    fun downloadImage(message: Message, aiName: String, toDownloadsFolder: Boolean = false) {
        viewModelScope.launch {
            val uri = downloadManager.downloadSingle(message, aiName, toDownloadsFolder)
            if (uri != null) {
                _snackbarMessage.value = "✅ Image saved to Gallery" to uri
            } else {
                _snackbarMessage.value = "Failed to save image" to null
            }
        }
    }

    fun downloadAllInChat(chatId: String, aiName: String) {
        viewModelScope.launch {
            val count = downloadManager.downloadAllInChat(chatId, aiName)
            _snackbarMessage.value = "✅ Saved $count images to Gallery" to null
        }
    }

    fun deleteMessage(message: Message, alsoDeleteGalleryCopy: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            ImageHelper.deleteInternalImage(message.imagePath)
            if (alsoDeleteGalleryCopy) {
                ImageHelper.deleteDownloadedUri(getApplication(), message.downloadedUri)
            }
            dao.deleteById(message.id)
        }
    }

    fun deleteMultipleMessages(messages: List<Message>) {
        viewModelScope.launch(Dispatchers.IO) {
            messages.forEach { ImageHelper.deleteInternalImage(it.imagePath) }
            dao.deleteByIds(messages.map { it.id })
        }
    }

    fun clearChat(chatId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val imgs = dao.getImagesInChat(chatId)
            imgs.forEach { ImageHelper.deleteInternalImage(it.imagePath) }
            dao.deleteAllForChat(chatId)
        }
    }

    fun deleteChat(chatId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            clearChat(chatId)
            val meta = dao.getChatMeta(chatId) ?: ChatMeta(chatId = chatId)
            dao.upsertChatMeta(meta.copy(isHidden = true, unreadCount = 0, isPinned = false))
        }
    }

    fun renameChat(chatId: String, newName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val meta = dao.getChatMeta(chatId) ?: ChatMeta(chatId = chatId)
            dao.upsertChatMeta(meta.copy(customName = newName.trim()))
        }
    }

    fun togglePinChat(chatId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val meta = dao.getChatMeta(chatId) ?: ChatMeta(chatId = chatId)
            dao.upsertChatMeta(meta.copy(isPinned = !meta.isPinned))
        }
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }
}
