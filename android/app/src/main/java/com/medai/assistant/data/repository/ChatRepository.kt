package com.medai.assistant.data.repository

import com.google.firebase.auth.FirebaseAuth
import com.google.gson.Gson
import com.medai.assistant.data.api.HistoryTurnDto
import com.medai.assistant.data.api.KeyMedicalTerm
import com.medai.assistant.data.api.MedAiApi
import com.medai.assistant.data.api.MessageResponse
import com.medai.assistant.data.api.StatelessMessageRequest
import com.medai.assistant.data.local.ChatDao
import com.medai.assistant.data.local.ConversationEntity
import com.medai.assistant.data.local.ConversationWithPreview
import com.medai.assistant.data.local.ImageProcessor
import com.medai.assistant.data.local.MessageEntity
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Chat data lives ON THE PHONE (Room database + private image files).
 * The server is only used to get an AI answer; it receives the question and a few recent
 * turns for context, and stores nothing.
 */
@Singleton
class ChatRepository @Inject constructor(
    private val api: MedAiApi,
    private val dao: ChatDao,
    private val auth: FirebaseAuth,
    private val images: ImageProcessor
) {
    private val gson = Gson()

    /** History is separated per signed-in account so a shared phone does not mix chats. */
    private fun userId(): String = auth.currentUser?.uid ?: "local"

    // ------------------------------------------------------------------ conversations

    suspend fun getConversations(): Result<List<ConversationWithPreview>> = runCatching {
        dao.getConversations(userId())
    }

    suspend fun createConversation(): Result<String> = runCatching {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        dao.insertConversation(
            ConversationEntity(
                id = id,
                userId = userId(),
                title = DEFAULT_TITLE,
                createdAt = now,
                updatedAt = now
            )
        )
        id
    }

    suspend fun getMessages(conversationId: String): Result<List<MessageEntity>> = runCatching {
        // Ownership check: only this account's conversations can be opened.
        dao.getConversation(conversationId, userId()) ?: error("Conversation not found")
        dao.getMessages(conversationId)
    }

    suspend fun deleteConversation(id: String): Result<Unit> = runCatching {
        val paths = dao.getImagePaths(id)
        dao.deleteConversation(id, userId())   // messages removed by ON DELETE CASCADE
        images.deleteImages(paths)
    }

    // ------------------------------------------------------------------ local saves

    /** Saves the user's message (and a private copy of its image) locally. */
    suspend fun saveUserMessage(
        conversationId: String,
        text: String,
        imagePath: String? = null
    ): MessageEntity {
        val now = System.currentTimeMillis()
        val entity = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            isUser = true,
            userText = text,
            imagePath = imagePath,
            createdAt = now
        )
        dao.insertMessage(entity)
        val conv = dao.getConversation(conversationId, userId())
        val newTitle = when {
            conv?.title != DEFAULT_TITLE -> null
            text.isNotBlank() -> text.take(60)
            imagePath != null -> "📷 Image"
            else -> null
        }
        if (newTitle != null) dao.updateTitleAndTime(conversationId, newTitle, now)
        else dao.touch(conversationId, now)
        return entity
    }

    suspend fun saveAssistantMessage(conversationId: String, r: MessageResponse): MessageEntity {
        val now = System.currentTimeMillis()
        val entity = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            isUser = false,
            englishTranslation = r.english_question_translation,
            englishAnswer = r.english_answer,
            tamilExplanation = r.tamil_explanation,
            keyTermsJson = gson.toJson(r.key_medical_terms),
            safetyNote = r.safety_note,
            sourcesJson = gson.toJson(r.sources ?: emptyList<String>()),
            outOfScope = r.out_of_scope,
            createdAt = now
        )
        dao.insertMessage(entity)
        dao.touch(conversationId, now)
        return entity
    }

    suspend fun deleteMessage(id: String) = dao.deleteMessage(id)

    fun parseKeyTerms(json: String?): List<Pair<String, String>> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            gson.fromJson(json, Array<KeyMedicalTerm>::class.java).map { it.term to it.tamil }
        }.getOrDefault(emptyList())
    }

    fun parseSources(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            gson.fromJson(json, Array<String>::class.java).filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    // ------------------------------------------------------------------ AI calls

    /** Last few turns (read from the local DB) that give the AI conversational context. */
    suspend fun buildHistory(
        conversationId: String,
        limit: Int = 10,
        before: Long? = null
    ): List<HistoryTurnDto> =
        (if (before == null) dao.getRecentMessages(conversationId, limit)
        else dao.getRecentMessagesBefore(conversationId, before, limit)).reversed().mapNotNull { m ->
            if (m.isUser) m.userText.takeIf { it.isNotBlank() }?.let { HistoryTurnDto("user", it) }
            else m.englishAnswer?.takeIf { it.isNotBlank() }?.let { HistoryTurnDto("assistant", it) }
        }

    suspend fun askText(text: String, history: List<HistoryTurnDto>): Result<MessageResponse> = runCatching {
        api.sendStatelessMessage(StatelessMessageRequest(text = text, history = history))
    }

    suspend fun askImage(
        imageBytes: ByteArray,
        text: String,
        history: List<HistoryTurnDto>
    ): Result<MessageResponse> = runCatching {
        val imagePart = MultipartBody.Part.createFormData(
            "image",
            "upload.jpg",
            imageBytes.toRequestBody("image/jpeg".toMediaType())
        )
        api.sendStatelessImage(
            image = imagePart,
            text = text.toRequestBody("text/plain".toMediaType()),
            history = gson.toJson(history).toRequestBody("text/plain".toMediaType())
        )
    }

    companion object {
        const val DEFAULT_TITLE = "New Conversation"
    }
}
