package com.medai.assistant.ui.chat

import android.content.Context
import android.net.Uri
import android.speech.tts.TextToSpeech
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medai.assistant.data.api.HistoryTurnDto
import com.medai.assistant.data.api.MessageResponse
import com.medai.assistant.data.local.ImageProcessor
import com.medai.assistant.data.local.MessageEntity
import com.medai.assistant.data.repository.ChatRepository
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val userText: String,
    val imageUri: String? = null,
    val englishTranslation: String? = null,
    val englishAnswer: String? = null,
    val tamilExplanation: String? = null,
    val keyTerms: List<Pair<String, String>> = emptyList(),
    val safetyNote: String? = null,
    val sources: List<String> = emptyList(),
    val outOfScope: Boolean = false,
    val isLoading: Boolean = false,
    val createdAt: Long = 0L
)

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val conversationId: String? = null,
    val isLoading: Boolean = false,
    /** True from the moment a send / regenerate starts until its answer (or error) is shown. */
    val isSending: Boolean = false,
    val isSpeakingEn: Boolean = false,
    val isSpeakingTa: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val imageProcessor: ImageProcessor,
    @ApplicationContext private val context: Context
) : ViewModel(), TextToSpeech.OnInitListener {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState = _uiState.asStateFlow()

    private var ttsEn: TextToSpeech? = null
    private var ttsTa: TextToSpeech? = null
    private var ttsEnReady = false
    private var ttsTaReady = false

    /**
     * Synchronous re-entrancy guard. A StateFlow update is only seen by the UI on the next
     * recomposition, so two fast taps could both pass an `isSending` check on the state alone
     * (and both create a conversation / call the AI). compareAndSet closes that window.
     */
    private val sendGuard = AtomicBoolean(false)

    private fun beginSend(): Boolean {
        if (!sendGuard.compareAndSet(false, true)) return false
        _uiState.update { it.copy(isSending = true, error = null) }
        return true
    }

    private fun endSend() {
        sendGuard.set(false)
        _uiState.update { it.copy(isSending = false) }
    }

    init {
        ttsEn = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = ttsEn?.setLanguage(Locale.ENGLISH)
                ttsEnReady = (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED)
            }
        }
        ttsTa = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val tamilLocale = Locale("ta", "IN")
                val result = ttsTa?.setLanguage(tamilLocale)
                ttsTaReady = (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED)
            }
        }
    }

    override fun onInit(status: Int) {}

    fun initializeConversation(existingId: String? = null) {
        if (!existingId.isNullOrBlank() && existingId != _uiState.value.conversationId) {
            loadConversation(existingId)
        }
        // New chats are created lazily on the first message, so no empty conversations pile up.
    }

    fun startNewConversation() {
        stopSpeaking()
        _uiState.update { ChatUiState() }
    }

    private fun MessageEntity.toChatMessage(): ChatMessage =
        if (isUser) {
            ChatMessage(
                id = id,
                isUser = true,
                userText = userText,
                imageUri = imagePath?.let { Uri.fromFile(File(it)).toString() },
                createdAt = createdAt
            )
        } else {
            ChatMessage(
                id = id,
                isUser = false,
                userText = "",
                englishTranslation = englishTranslation,
                englishAnswer = englishAnswer,
                tamilExplanation = tamilExplanation,
                keyTerms = chatRepository.parseKeyTerms(keyTermsJson),
                safetyNote = safetyNote,
                sources = chatRepository.parseSources(sourcesJson),
                outOfScope = outOfScope,
                createdAt = createdAt
            )
        }

    /** Loads a saved chat from the phone's own database (works offline). */
    fun loadConversation(id: String) {
        stopSpeaking()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            chatRepository.getMessages(id)
                .onSuccess { entities ->
                    _uiState.update {
                        it.copy(
                            conversationId = id,
                            messages = entities.map { e -> e.toChatMessage() },
                            isLoading = false
                        )
                    }
                }
                .onFailure {
                    _uiState.update { state ->
                        state.copy(isLoading = false, error = "Failed to load conversation")
                    }
                }
        }
    }

    /** Returns the current conversation id, creating a local conversation if needed. */
    private suspend fun ensureConversationId(): String? {
        _uiState.value.conversationId?.let { return it }
        val id = chatRepository.createConversation().getOrNull() ?: return null
        _uiState.update { it.copy(conversationId = id) }
        return id
    }

    private suspend fun showAssistant(convId: String, response: MessageResponse) {
        val saved = chatRepository.saveAssistantMessage(convId, response)
        _uiState.update { state ->
            state.copy(messages = state.messages.filterNot { it.isLoading } + saved.toChatMessage())
        }
    }

    /** Thrown when a picked image cannot be decoded (corrupt file, out of memory, ...). */
    private class ImageReadException : Exception("Could not read that image")

    /** Maps a failure to a friendly message using exception TYPES / HTTP status codes, not text. */
    private fun showError(error: Throwable, imageRequest: Boolean = false) {
        if (error is CancellationException) throw error   // runCatching also catches cancellation

        val genericFailure = if (imageRequest) "Could not analyse the image. Please try again."
        else "Connection error. Please tap send again."
        val coldStart = "Server is waking up or busy. Please tap send again in a few seconds."

        val message = when (error) {
            is HttpException -> when (error.code()) {
                429 -> "The AI service is at capacity right now. Please try again shortly."
                401 -> "Session expired. Please sign in again."
                413 -> "Image is too large."
                415 -> "Unsupported image type. Use JPEG, PNG or WebP."
                502, 503, 504 -> coldStart
                else -> if (imageRequest) genericFailure
                else "Server error (${error.code()}). Please try again."
            }
            is SocketTimeoutException -> coldStart
            is UnknownHostException, is ConnectException ->
                "No internet connection. Please check your network and try again."
            is ImageReadException -> "Could not read that image. Please try another one."
            else -> genericFailure
        }
        _uiState.update { state ->
            state.copy(messages = state.messages.filterNot { it.isLoading }, error = message)
        }
    }

    private fun loadingBubble() = ChatMessage(id = "loading", isUser = false, userText = "", isLoading = true)

    fun showMessage(message: String) {
        _uiState.update { it.copy(error = message) }
    }

    /** Returns false (and does nothing) if empty or another send is already running. */
    fun sendMessage(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !beginSend()) return false

        viewModelScope.launch {
            try {
                val convId = ensureConversationId() ?: run {
                    _uiState.update { it.copy(error = "Could not create a local chat. Storage full?") }
                    return@launch
                }
                // History must be read BEFORE this message is saved, so it is not sent twice.
                val history = chatRepository.buildHistory(convId)
                val userMsg = chatRepository.saveUserMessage(convId, trimmed)
                _uiState.update { it.copy(messages = it.messages + userMsg.toChatMessage() + loadingBubble()) }

                chatRepository.askText(trimmed, history)
                    .onSuccess { showAssistant(convId, it) }
                    .onFailure { showError(it) }
            } finally {
                endSend()
            }
        }
        return true
    }

    // ---------------------------------------------------------------------
    // Image upload (gallery / camera, EXIF-corrected, cropped) + OCR
    // ---------------------------------------------------------------------

    /** On-device OCR (ML Kit): free, offline, unlimited. Input is already upright. */
    private suspend fun extractText(uri: Uri): String = withContext(Dispatchers.IO) {
        try {
            val image = InputImage.fromFilePath(context, uri)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                recognizer.process(image).await().text.trim()
            } finally {
                recognizer.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
    }

    private companion object {
        const val DENSE_PAGE_CHARS = 300      // below this the image is analysed by the vision model
        const val MIN_HINT_CHARS = 20
        const val IMAGE_TEXT_LIMIT = 1900     // backend limit is 2000 chars
        const val HINT_PREFIX = "\n\n[Text detected on the image by OCR - may contain errors]:\n"
    }

    /** Temp URI the system camera app writes the photo into. */
    fun newCameraUri(): Uri = imageProcessor.createCameraTarget()

    /** Temp URI where the crop screen writes its result. */
    fun newCropUri(): Uri = imageProcessor.createCropTarget()

    fun showImageError(message: String) = showMessage(message)

    /**
     * Gets an answer for an already-saved (upright, private) image:
     * on-device OCR first (free); if there is no readable text, Gemini vision.
     */
    private suspend fun answerImage(
        savedUri: Uri,
        text: String,
        history: List<HistoryTurnDto>
    ): Result<MessageResponse> {
        val scanned = extractText(savedUri)
        // Only treat the picture as a "textbook page" when it is really a dense page of readable
        // Latin text. Short text (diagram labels, medicine strips, lab values) or unreadable text
        // (e.g. Tamil, which this OCR cannot read) must go to the vision model so the picture
        // itself is analysed.
        if (isDenseReadableText(scanned)) {
            val prompt = buildString {
                append("📖 Textbook page scan.\n")
                append("Explain the key concepts on this page clearly for a medical student.\n")
                if (text.isNotBlank()) append("Student's question: $text\n")
                append("\nPage text:\n${scanned.take(6000)}")
            }
            return chatRepository.askText(prompt, history)
        }
        val bytes = imageProcessor.toUprightJpeg(savedUri)
            ?: return Result.failure(ImageReadException())
        // Pass short OCR text along as a hint (backend accepts <= 2000 chars of text).
        val hint = if (scanned.length >= MIN_HINT_CHARS && looksLikeReadableText(scanned)) {
            val budget = (IMAGE_TEXT_LIMIT - text.length - HINT_PREFIX.length).coerceAtLeast(0)
            if (budget >= MIN_HINT_CHARS) HINT_PREFIX + scanned.take(budget) else ""
        } else ""
        val question = text.ifBlank { "Please explain what this image shows." }
        return chatRepository.askImage(bytes, question + hint, history)
    }

    /** Mostly letters/digits/punctuation => OCR really read text rather than noise. */
    private fun looksLikeReadableText(s: String): Boolean {
        val chars = s.filterNot { it.isWhitespace() }
        if (chars.isEmpty()) return false
        val good = chars.count { it.isLetterOrDigit() || it in ".,;:()-%/+=°µ'\"" }
        return good.toFloat() / chars.length >= 0.8f
    }

    private fun isDenseReadableText(s: String): Boolean =
        s.length >= DENSE_PAGE_CHARS && looksLikeReadableText(s)

    /** Returns false (and does nothing) if another send is already running. */
    fun sendImage(uri: Uri, caption: String): Boolean {
        val text = caption.trim()
        if (!beginSend()) return false

        viewModelScope.launch {
            try {
                val convId = ensureConversationId() ?: run {
                    _uiState.update { it.copy(error = "Could not create a local chat. Storage full?") }
                    return@launch
                }

                // 1. Make a permanent, upright (EXIF-corrected) private copy on the phone.
                val savedPath = imageProcessor.saveToPrivateStorage(uri)
                if (savedPath == null) {
                    _uiState.update { it.copy(error = "Could not read that image. Please try another one.") }
                    return@launch
                }
                val savedUri = Uri.fromFile(File(savedPath))

                val history = chatRepository.buildHistory(convId)
                val userMsg = chatRepository.saveUserMessage(convId, text, savedPath)
                _uiState.update { it.copy(messages = it.messages + userMsg.toChatMessage() + loadingBubble()) }

                // 2. OCR on the phone, or Gemini vision for diagrams / photos
                answerImage(savedUri, text, history)
                    .onSuccess { showAssistant(convId, it) }
                    .onFailure { showError(it, imageRequest = true) }
            } finally {
                imageProcessor.clearTemp()
                endSend()
            }
        }
        return true
    }

    // ---------------------------------------------------------------------
    // Regenerate
    // ---------------------------------------------------------------------

    /**
     * Asks the AI the same question again and replaces the LAST answer with the new one.
     * The old answer is kept (and shown again) if the new request fails.
     */
    fun regenerateLast() {
        val state = _uiState.value
        val convId = state.conversationId ?: return
        val oldAnswer = state.messages.lastOrNull() ?: return
        if (oldAnswer.isUser || oldAnswer.isLoading) return
        val question = state.messages.dropLast(1).lastOrNull { it.isUser } ?: return
        if (!beginSend()) return

        viewModelScope.launch {
            try {
                stopSpeaking()
                _uiState.update { s ->
                    s.copy(messages = s.messages.filterNot { it.id == oldAnswer.id } + loadingBubble())
                }
                // Context = everything BEFORE the question being re-asked.
                val history = chatRepository.buildHistory(convId, before = question.createdAt)
                val isImage = question.imageUri != null
                val result = if (isImage) {
                    answerImage(Uri.parse(question.imageUri), question.userText, history)
                } else {
                    chatRepository.askText(question.userText, history)
                }
                result
                    .onSuccess { response ->
                        chatRepository.deleteMessage(oldAnswer.id)
                        showAssistant(convId, response)
                    }
                    .onFailure { error ->
                        _uiState.update { s ->
                            s.copy(messages = s.messages.filterNot { it.isLoading } + oldAnswer)
                        }
                        showError(error, imageRequest = isImage)
                    }
            } finally {
                endSend()
            }
        }
    }

    /**
     * Clean markdown symbols before passing text to TTS.
     * Removes ##, **, *, _, ~, `, bullets, links — so only natural language is spoken.
     */
    private fun cleanForTTS(text: String): String {
        return text
            .replace(Regex("#{1,6}\\s*"), "")           // Remove ## headings
            .replace(Regex("\\*\\*(.*?)\\*\\*"), "$1")  // Remove **bold**
            .replace(Regex("\\*(.*?)\\*"), "$1")         // Remove *italic*
            .replace(Regex("__(.*?)__"), "$1")           // Remove __bold__
            .replace(Regex("_(.*?)_"), "$1")             // Remove _italic_
            .replace(Regex("~~(.*?)~~"), "$1")           // Remove ~~strikethrough~~
            .replace(Regex("`{1,3}[^`]*`{1,3}"), "")    // Remove `code`
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1") // Remove [links](url)
            .replace(Regex("^[•\\-\\*]\\s+", RegexOption.MULTILINE), "") // Remove bullet - or •
            .replace(Regex("^\\d+\\.\\s+", RegexOption.MULTILINE), "")   // Remove 1. 2. list numbers
            .replace(Regex("[*#_~`]"), "")               // Remove any remaining symbols
            .replace(Regex("\\s{2,}"), " ")              // Collapse multiple spaces
            .replace(Regex("\n{2,}"), ". ")              // Replace double newlines with pause
            .replace("\n", " ")                          // Replace single newlines with space
            .trim()
    }

    fun speakEnglish(text: String) {
        stopSpeaking()
        if (ttsEnReady) {
            _uiState.update { it.copy(isSpeakingEn = true, isSpeakingTa = false) }
            ttsEn?.speak(cleanForTTS(text), TextToSpeech.QUEUE_FLUSH, null, "en_utt")
        } else {
            _uiState.update { it.copy(error = "English TTS not ready on this device.") }
        }
    }

    fun speakTamil(text: String) {
        stopSpeaking()
        if (ttsTaReady) {
            _uiState.update { it.copy(isSpeakingTa = true, isSpeakingEn = false) }
            ttsTa?.speak(cleanForTTS(text), TextToSpeech.QUEUE_FLUSH, null, "ta_utt")
        } else {
            _uiState.update {
                it.copy(error = "Tamil voice pack not found. Enable Google Text-to-Speech Tamil voice in Phone Settings.")
            }
        }
    }

    fun stopSpeaking() {
        ttsEn?.stop()
        ttsTa?.stop()
        _uiState.update { it.copy(isSpeakingEn = false, isSpeakingTa = false) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    override fun onCleared() {
        super.onCleared()
        ttsEn?.shutdown()
        ttsTa?.shutdown()
    }
}
