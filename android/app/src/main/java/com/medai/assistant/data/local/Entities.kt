package com.medai.assistant.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** A chat session, stored only on this phone. */
@Entity(tableName = "conversations", indices = [Index("userId")])
data class ConversationEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long
)

/** One chat message (user or assistant), stored only on this phone. */
@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val isUser: Boolean,
    val userText: String = "",
    /** Absolute path of the image copy inside the app's private storage. */
    val imagePath: String? = null,
    val englishTranslation: String? = null,
    val englishAnswer: String? = null,
    val tamilExplanation: String? = null,
    /** JSON array of {term, tamil}. */
    val keyTermsJson: String? = null,
    val safetyNote: String? = null,
    /** JSON array of source strings (added in DB version 2). */
    val sourcesJson: String? = null,
    val outOfScope: Boolean = false,
    val createdAt: Long
)

/** Conversation row + a short preview of its latest message (for the history list). */
data class ConversationWithPreview(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val preview: String?
)
