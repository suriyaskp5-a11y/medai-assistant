package com.medai.assistant.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface ChatDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: ConversationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity)

    @Query(
        """
        SELECT c.id AS id, c.title AS title, c.createdAt AS createdAt, c.updatedAt AS updatedAt,
               (SELECT CASE
                         WHEN m.isUser = 1 THEN m.userText
                         ELSE COALESCE(m.englishAnswer, '')
                       END
                FROM messages m
                WHERE m.conversationId = c.id
                ORDER BY m.createdAt DESC LIMIT 1) AS preview
        FROM conversations c
        WHERE c.userId = :userId
        ORDER BY c.updatedAt DESC
        """
    )
    suspend fun getConversations(userId: String): List<ConversationWithPreview>

    @Query("SELECT * FROM conversations WHERE id = :id AND userId = :userId LIMIT 1")
    suspend fun getConversation(id: String, userId: String): ConversationEntity?

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    suspend fun getMessages(conversationId: String): List<MessageEntity>

    @Query(
        """
        SELECT * FROM messages
        WHERE conversationId = :conversationId AND (userText != '' OR englishAnswer IS NOT NULL)
        ORDER BY createdAt DESC LIMIT :limit
        """
    )
    suspend fun getRecentMessages(conversationId: String, limit: Int): List<MessageEntity>

    /** Same as [getRecentMessages] but only messages strictly older than [before] (used by Regenerate). */
    @Query(
        """
        SELECT * FROM messages
        WHERE conversationId = :conversationId AND createdAt < :before
              AND (userText != '' OR englishAnswer IS NOT NULL)
        ORDER BY createdAt DESC LIMIT :limit
        """
    )
    suspend fun getRecentMessagesBefore(conversationId: String, before: Long, limit: Int): List<MessageEntity>

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessage(id: String)

    @Query("SELECT imagePath FROM messages WHERE conversationId = :conversationId AND imagePath IS NOT NULL")
    suspend fun getImagePaths(conversationId: String): List<String>

    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateTitleAndTime(id: String, title: String, updatedAt: Long)

    @Query("UPDATE conversations SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touch(id: String, updatedAt: Long)

    @Query("DELETE FROM conversations WHERE id = :id AND userId = :userId")
    suspend fun deleteConversation(id: String, userId: String)
}
