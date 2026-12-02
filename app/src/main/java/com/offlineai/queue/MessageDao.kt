package com.offlineai.queue

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {

    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp ASC")
    fun getMessagesForChat(chatId: String): Flow<List<Message>>

    @Query("SELECT * FROM messages ORDER BY timestamp DESC")
    fun getAllMessages(): Flow<List<Message>>

    @Query("SELECT * FROM messages WHERE status IN ('PENDING', 'FAILED') ORDER BY timestamp ASC")
    suspend fun getPendingMessages(): List<Message>

    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun getMessageById(id: String): Message?

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND type IN ('IMAGE_GENERATED', 'IMAGE_SENT') AND imagePath IS NOT NULL ORDER BY timestamp ASC")
    suspend fun getImagesInChat(chatId: String): List<Message>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND type = 'IMAGE_GENERATED' AND imagePath IS NOT NULL ORDER BY timestamp ASC")
    suspend fun getGeneratedImagesInChat(chatId: String): List<Message>

    @Query("SELECT * FROM messages WHERE multiAskGroupId = :groupId ORDER BY timestamp ASC")
    fun getMessagesByMultiAskGroup(groupId: String): Flow<List<Message>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: Message)

    @Update
    suspend fun update(message: Message)

    @Query("UPDATE messages SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: MessageStatus)

    @Query("UPDATE messages SET isDownloaded = :downloaded, downloadedUri = :uri WHERE id = :id")
    suspend fun markDownloaded(id: String, downloaded: Boolean, uri: String?)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM messages WHERE chatId = :chatId")
    suspend fun deleteAllForChat(chatId: String)

    @Query("SELECT * FROM chat_meta")
    fun getAllChatMeta(): Flow<List<ChatMeta>>

    @Query("SELECT * FROM chat_meta WHERE chatId = :chatId LIMIT 1")
    suspend fun getChatMeta(chatId: String): ChatMeta?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChatMeta(meta: ChatMeta)

    @Query("UPDATE chat_meta SET unreadCount = 0 WHERE chatId = :chatId")
    suspend fun clearUnread(chatId: String)

    @Query("UPDATE chat_meta SET isHidden = 0 WHERE chatId = :chatId")
    suspend fun unhideChat(chatId: String)
}
