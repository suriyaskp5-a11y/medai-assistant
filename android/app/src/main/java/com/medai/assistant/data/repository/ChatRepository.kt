package com.medai.assistant.data.repository

import com.medai.assistant.data.api.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ChatRepository @Inject constructor(
    private val api: MedAiApi
) {
    suspend fun getConversations(): Result<List<ConversationSummary>> = runCatching {
        api.getConversations()
    }

    suspend fun createConversation(title: String = "New Conversation"): Result<ConversationSummary> = runCatching {
        api.createConversation(CreateConversationRequest(title = title))
    }

    suspend fun getConversation(id: String): Result<ConversationDetail> = runCatching {
        api.getConversation(id)
    }

    suspend fun deleteConversation(id: String): Result<Unit> = runCatching {
        api.deleteConversation(id)
    }

    suspend fun sendMessage(conversationId: String, text: String): Result<MessageResponse> = runCatching {
        api.sendMessage(conversationId, SendMessageRequest(text = text))
    }

    suspend fun sendImageMessage(
        conversationId: String,
        imageBytes: ByteArray,
        text: String
    ): Result<MessageResponse> = runCatching {
        val imagePart = MultipartBody.Part.createFormData(
            "image",
            "upload.jpg",
            imageBytes.toRequestBody("image/jpeg".toMediaType())
        )
        val textBody = text.toRequestBody("text/plain".toMediaType())
        api.sendImageMessage(conversationId, imagePart, textBody)
    }
}
