package com.medai.assistant.ui.chat

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.saveable.rememberSaveable
import com.yalantis.ucrop.UCrop
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import com.medai.assistant.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Translate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import com.medai.assistant.ui.theme.*

/**
 * Renders a markdown-like string into an AnnotatedString with:
 * - **bold** → bold text
 * - ## Heading → bold + teal coloured text
 * - • / - bullet lines → kept as-is (• prefix)
 * - Other * symbols stripped cleanly
 */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    baseColor: Color = MaterialTheme.colorScheme.onSurface,
    headingColor: Color = MaterialTheme.colorScheme.primary,
    fontSize: Int = 14
) {
    val annotated = buildAnnotatedString {
        val lines = text.split("\n")
        lines.forEachIndexed { lineIndex, rawLine ->
            val line = rawLine.trimStart()

            // Detect heading lines: ## Heading or **Heading**
            val headingMatch = Regex("^#{1,6}\\s+(.+)$").find(line)
            val boldLineMatch = if (headingMatch == null) Regex("^\\*\\*(.+)\\*\\*\\s*$").find(line) else null

            when {
                headingMatch != null -> {
                    // Render as bold + heading colour
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = headingColor, fontSize = (fontSize + 1).sp)) {
                        append(headingMatch.groupValues[1])
                    }
                }
                boldLineMatch != null -> {
                    // Full line bold (e.g. **Title**)
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = headingColor, fontSize = (fontSize + 1).sp)) {
                        append(boldLineMatch.groupValues[1])
                    }
                }
                else -> {
                    // Bullet lines
                    val bulletLine = if (line.startsWith("- ") || line.startsWith("• ")) {
                        "• " + line.removePrefix("- ").removePrefix("• ")
                    } else line

                    // Parse inline **bold** within the line
                    val parts = bulletLine.split(Regex("\\*\\*(.*?)\\*\\*"))
                    var isBold = false
                    // Re-split to get groups including captured ones
                    val inlineParts = Regex("\\*\\*(.*?)\\*\\*").findAll(bulletLine)
                    var cursor = 0
                    for (match in inlineParts) {
                        // Text before this bold span
                        val before = bulletLine.substring(cursor, match.range.first)
                        if (before.isNotEmpty()) {
                            withStyle(SpanStyle(color = baseColor, fontSize = fontSize.sp)) {
                                append(before)
                            }
                        }
                        // Bold span
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = baseColor, fontSize = fontSize.sp)) {
                            append(match.groupValues[1])
                        }
                        cursor = match.range.last + 1
                    }
                    // Remaining text after last bold
                    val tail = bulletLine.substring(cursor)
                    if (tail.isNotEmpty()) {
                        withStyle(SpanStyle(color = baseColor, fontSize = fontSize.sp)) {
                            // Strip any lone * or # symbols
                            append(tail.replace(Regex("[*#`~_]"), ""))
                        }
                    }
                }
            }

            if (lineIndex < lines.size - 1) append("\n")
        }
    }

    Text(
        text = annotated,
        modifier = modifier,
        lineHeight = (fontSize + 7).sp
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    conversationId: String? = null,
    onNavigateToHistory: () -> Unit,
    onLogout: () -> Unit,
    viewModel: ChatViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    var inputText by remember { mutableStateOf("") }
    var showMenu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    // rememberSaveable: the camera app can make Android recreate this screen while it is open
    var selectedImage by rememberSaveable { mutableStateOf<Uri?>(null) }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var cropSource by rememberSaveable { mutableStateOf<Uri?>(null) }
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    var showVoiceMenu by remember { mutableStateOf(false) }

    // Voice input: the system speech dialog does the listening (no RECORD_AUDIO prompt needed),
    // and we append what it heard to the text box so the user can edit it before sending.
    val voiceLauncher = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()?.trim()
            if (!spoken.isNullOrEmpty()) {
                inputText = if (inputText.isBlank()) spoken else inputText.trimEnd() + " " + spoken
            }
        }
    }

    fun startVoiceInput(languageTag: String) {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(
                RecognizerIntent.EXTRA_PROMPT,
                if (languageTag.startsWith("ta")) "தமிழில் பேசுங்கள்" else "Speak your question"
            )
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            voiceLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            viewModel.showMessage("Voice input is not available on this device.")
        }
    }

    fun copyAnswer(message: ChatMessage) {
        clipboard.setText(AnnotatedString(message.toShareText()))
        // Android 13+ shows its own "copied" confirmation; older versions show nothing.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareAnswer(message: ChatMessage) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message.toShareText())
        }
        context.startActivity(Intent.createChooser(send, "Share answer"))
    }

    val lastAnswerId = state.messages.lastOrNull()?.takeIf { !it.isUser && !it.isLoading }?.id

    // Crop step: removes table edges / background that hurt OCR. If the user backs out of the
    // crop screen we simply keep the uncropped photo (its EXIF rotation is fixed on send).
    val cropLauncher = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        val original = cropSource
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val out = UCrop.getOutput(result.data!!)
            if (out != null) selectedImage = out else selectedImage = original
        } else if (original != null) {
            selectedImage = original
        }
        cropSource = null
    }

    fun startCrop(source: Uri) {
        cropSource = source
        val options = UCrop.Options().apply {
            setFreeStyleCropEnabled(true)          // free-form: drag any edge
            setCompressionQuality(92)
            setHideBottomControls(false)
            setToolbarTitle("Crop the page")
            setShowCropGrid(true)
        }
        val intent = UCrop.of(source, viewModel.newCropUri())
            .withOptions(options)
            .withMaxResultSize(2048, 2048)
            .getIntent(context)
        cropLauncher.launch(intent)
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) startCrop(uri) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val photo = cameraUri
        if (success && photo != null) startCrop(photo)
        else viewModel.showImageError("No photo was taken.")
    }

    LaunchedEffect(conversationId) {
        viewModel.initializeConversation(conversationId)
    }

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.size - 1)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier.shadow(4.dp),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_medai_logo),
                            contentDescription = "MedAI Logo",
                            modifier = Modifier
                                .size(40.dp)
                                .border(2.dp, MaterialTheme.colorScheme.secondary, CircleShape)
                                .padding(2.dp)
                                .clip(CircleShape)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                "MedAI",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Tamil and English",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    RoundIconButton(
                        onClick = { viewModel.startNewConversation() },
                        size = 38.dp,
                        container = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Icon(
                            Icons.Default.Add, contentDescription = "New chat",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    RoundIconButton(
                        onClick = onNavigateToHistory,
                        size = 38.dp,
                        container = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Icon(
                            Icons.Default.History, contentDescription = "History",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp)
                        )
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false },
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            DropdownMenuItem(
                                text = { Text("Stop audio") },
                                leadingIcon = { Icon(Icons.Default.VolumeOff, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    viewModel.stopSpeaking()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Sign out") },
                                onClick = {
                                    showMenu = false
                                    onLogout()
                                }
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            val canSend = (inputText.isNotBlank() || selectedImage != null) &&
                !state.isLoading && !state.isSending
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                AnimatedVisibility(
                    visible = selectedImage != null,
                    enter = fadeIn() + scaleIn(initialScale = 0.9f),
                    exit = fadeOut() + scaleOut(targetScale = 0.9f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 6.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box {
                            AsyncImage(
                                model = selectedImage,
                                contentDescription = "Selected image",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(18.dp))
                                    .clickable { selectedImage?.let { startCrop(it) } }
                            )
                            IconButton(
                                onClick = { selectedImage = null },
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(24.dp)
                                    .background(Color(0xCC000000), CircleShape)
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Remove image",
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            "Tap the image to crop again. Add a question if you like, then send.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(32.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 8.dp,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        RoundIconButton(
                            onClick = {
                                val target = viewModel.newCameraUri()
                                cameraUri = target
                                cameraLauncher.launch(target)
                            },
                            enabled = !state.isLoading && !state.isSending,
                            size = 40.dp,
                            container = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Icon(
                                Icons.Default.PhotoCamera,
                                contentDescription = "Take photo",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        RoundIconButton(
                            onClick = {
                                imagePicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            enabled = !state.isLoading && !state.isSending,
                            size = 40.dp,
                            container = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Icon(
                                Icons.Default.AddPhotoAlternate,
                                contentDescription = "Upload image",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        TextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            placeholder = {
                                Text(if (selectedImage != null) "Ask about this image..." else "Ask in Tamil or English...")
                            },
                            modifier = Modifier.weight(1f),
                            maxLines = 4,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                disabledIndicatorColor = Color.Transparent
                            ),
                            trailingIcon = {
                                Box {
                                    IconButton(
                                        onClick = { showVoiceMenu = true },
                                        enabled = !state.isSending
                                    ) {
                                        Icon(
                                            Icons.Default.Mic,
                                            contentDescription = "Voice input",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = showVoiceMenu,
                                        onDismissRequest = { showVoiceMenu = false },
                                        shape = RoundedCornerShape(20.dp)
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Speak in English") },
                                            onClick = { showVoiceMenu = false; startVoiceInput("en-IN") }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("தமிழில் பேசுங்கள்") },
                                            onClick = { showVoiceMenu = false; startVoiceInput("ta-IN") }
                                        )
                                    }
                                }
                            }
                        )

                        val sendScale by animateFloatAsState(
                            targetValue = if (canSend) 1f else 0.85f,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                            label = "sendScale"
                        )
                        RoundIconButton(
                            onClick = {
                                // Clear the inputs only if the ViewModel accepted the send, so a
                                // rejected (duplicate) tap never eats what the user typed.
                                val img = selectedImage
                                val accepted = if (img != null) {
                                    viewModel.sendImage(img, inputText)
                                } else {
                                    viewModel.sendMessage(inputText)
                                }
                                if (accepted) {
                                    selectedImage = null
                                    inputText = ""
                                }
                            },
                            enabled = canSend,
                            filled = true,
                            size = 46.dp,
                            modifier = Modifier.graphicsLayer { scaleX = sendScale; scaleY = sendScale }
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                Text(
                    text = "For education only. Not for diagnosis or personal treatment.",
                    fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (state.messages.isEmpty() && !state.isLoading) {
                val pulse = rememberInfiniteTransition(label = "pulse")
                val ring by pulse.animateFloat(
                    initialValue = 0.92f, targetValue = 1.12f,
                    animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                    label = "ring"
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier
                                .size(120.dp)
                                .graphicsLayer { scaleX = ring; scaleY = ring }
                                .background(
                                    Brush.radialGradient(
                                        listOf(MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f), Color.Transparent)
                                    ),
                                    CircleShape
                                )
                        )
                        Image(
                            painter = painterResource(id = R.drawable.ic_medai_logo),
                            contentDescription = "MedAI Logo",
                            modifier = Modifier
                                .size(84.dp)
                                .shadow(12.dp, CircleShape)
                                .clip(CircleShape)
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = "What would you like to learn?",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Ask in Tamil or English, or send a photo of a page.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(22.dp))
                    val suggestions = listOf(
                        Triple(Icons.Default.Translate, "இரத்த அழுத்தம் என்றால் என்ன?", MaterialTheme.colorScheme.primary),
                        Triple(Icons.Default.MedicalServices, "Explain the conduction system of the heart", MaterialTheme.colorScheme.tertiary),
                        Triple(Icons.Default.AutoAwesome, "Mechanism of action of Metformin", MaterialTheme.colorScheme.secondary)
                    )
                    suggestions.forEachIndexed { index, (icon, text, accent) ->
                        Reveal(delayMillis = 200 + index * 120) {
                            SuggestionCard(icon = icon, text = text, accent = accent, onClick = { inputText = text })
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(state.messages, key = { it.id }) { message ->
                        MessageBubble(
                            message = message,
                            isLastAnswer = message.id == lastAnswerId,
                            actionsEnabled = !state.isSending,
                            onSpeakEn = { text -> viewModel.speakEnglish(text) },
                            onSpeakTa = { text -> viewModel.speakTamil(text) },
                            onStopSpeak = { viewModel.stopSpeaking() },
                            onCopy = { copyAnswer(message) },
                            onShare = { shareAnswer(message) },
                            onRegenerate = { viewModel.regenerateLast() }
                        )
                    }
                }
            }

            if (state.error != null) {
                Snackbar(
                    shape = RoundedCornerShape(20.dp),
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = Color.White,
                    action = {
                        TextButton(onClick = { viewModel.clearError() }) {
                            Text("Dismiss", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                ) {
                    Text(state.error ?: "")
                }
            }
        }
    }
}

@Composable
private fun SuggestionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    accent: Color,
    onClick: () -> Unit
) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "suggestionPress"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(22.dp))
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(accent.copy(alpha = 0.16f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun MessageBubble(
    message: ChatMessage,
    isLastAnswer: Boolean,
    actionsEnabled: Boolean,
    onSpeakEn: (String) -> Unit,
    onSpeakTa: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRegenerate: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    // Marigold is too light to read as text on white, so use a deeper amber in light mode.
    val tamilAccent = if (scheme.background.red > 0.5f) Color(0xFFB87408) else scheme.secondary
    if (message.isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .shadow(4.dp, RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp))
                    .clip(RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp))
                    .background(Brush.linearGradient(listOf(DeepTeal, Lagoon)))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Column {
                    if (message.imageUri != null) {
                        var showFull by remember { mutableStateOf(false) }
                        AsyncImage(
                            model = message.imageUri,
                            contentDescription = "Uploaded image",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 220.dp, height = 160.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { showFull = true }
                        )
                        if (showFull) {
                            Dialog(onDismissRequest = { showFull = false }) {
                                AsyncImage(
                                    model = message.imageUri,
                                    contentDescription = "Full image",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(24.dp))
                                        .clickable { showFull = false }
                                )
                            }
                        }
                        if (message.userText.isNotBlank()) Spacer(modifier = Modifier.height(8.dp))
                    }
                    if (message.userText.isNotBlank()) {
                        Text(
                            text = message.userText,
                            color = Color.White,
                            fontSize = 15.sp,
                            lineHeight = 22.sp
                        )
                    }
                }
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.Top
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_medai_logo),
                contentDescription = "MedAI Avatar",
                modifier = Modifier
                    .size(34.dp)
                    .border(1.5.dp, scheme.secondary, CircleShape)
                    .padding(2.dp)
                    .clip(CircleShape)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .animateContentSize(),
                color = scheme.surface,
                shape = RoundedCornerShape(6.dp, 24.dp, 24.dp, 24.dp),
                shadowElevation = 3.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, scheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    if (message.isLoading) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 6.dp)
                        ) {
                            TypingDots()
                            Spacer(modifier = Modifier.width(14.dp))
                            Text("Preparing your answer", fontSize = 14.sp, color = scheme.onSurfaceVariant)
                        }
                    } else if (message.outOfScope) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(scheme.error.copy(alpha = 0.10f))
                                .padding(12.dp)
                        ) {
                            Text(
                                text = message.englishAnswer
                                    ?: "This assistant is only for medical education and medical-related questions.",
                                color = scheme.error,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    } else {
                        if (!message.englishTranslation.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(scheme.surfaceVariant)
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = "Understood as: \"${message.englishTranslation}\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                        }

                        // English answer
                        SectionTag("English", scheme.primary)
                        Spacer(modifier = Modifier.height(8.dp))
                        MarkdownText(
                            text = message.englishAnswer ?: "",
                            baseColor = scheme.onSurface,
                            headingColor = scheme.primary,
                            fontSize = 14
                        )

                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 14.dp),
                            color = scheme.outlineVariant
                        )

                        // Tamil answer
                        SectionTag("தமிழ்", tamilAccent)
                        Spacer(modifier = Modifier.height(8.dp))
                        MarkdownText(
                            text = message.tamilExplanation ?: "",
                            baseColor = scheme.onSurface,
                            headingColor = tamilAccent,
                            fontSize = 14
                        )

                        // Key terms
                        if (message.keyTerms.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(scheme.primaryContainer.copy(alpha = 0.6f))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("Key terms", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = scheme.onPrimaryContainer)
                                message.keyTerms.forEach { (term, tamil) ->
                                    Text(
                                        "$term: $tamil",
                                        fontSize = 12.sp,
                                        color = scheme.onPrimaryContainer
                                    )
                                }
                            }
                        }

                        // Sources
                        if (message.sources.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text("Sources", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = scheme.onSurfaceVariant)
                            Spacer(Modifier.height(2.dp))
                            message.sources.forEach { src ->
                                Text("• $src", fontSize = 12.sp, color = scheme.onSurfaceVariant)
                            }
                        }

                        // Safety note
                        if (!message.safetyNote.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(scheme.secondaryContainer)
                                    .padding(12.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text("⚠️", fontSize = 13.sp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = message.safetyNote ?: "",
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = scheme.onSecondaryContainer
                                )
                            }
                        }

                        // Audio controls
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ActionChip(
                                label = "Listen in English",
                                onClick = { message.englishAnswer?.let { onSpeakEn(it) } },
                                icon = {
                                    Icon(Icons.Default.VolumeUp, contentDescription = "Play English", modifier = Modifier.size(16.dp), tint = scheme.onPrimaryContainer)
                                }
                            )
                            ActionChip(
                                label = "தமிழில் கேள்",
                                onClick = { message.tamilExplanation?.let { onSpeakTa(it) } },
                                icon = {
                                    Icon(Icons.Default.VolumeUp, contentDescription = "Play Tamil", modifier = Modifier.size(16.dp), tint = scheme.onSecondaryContainer)
                                },
                                container = scheme.secondaryContainer,
                                content = scheme.onSecondaryContainer
                            )
                            RoundIconButton(onClick = onStopSpeak, size = 34.dp) {
                                Icon(Icons.Default.VolumeOff, contentDescription = "Stop audio", tint = scheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
                            }
                        }

                        // Copy / Share / Regenerate
                        Spacer(Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RoundIconButton(onClick = onCopy, size = 34.dp) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy answer", tint = scheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
                            }
                            RoundIconButton(onClick = onShare, size = 34.dp) {
                                Icon(Icons.Default.Share, contentDescription = "Share answer", tint = scheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
                            }
                            if (isLastAnswer) {
                                RoundIconButton(onClick = onRegenerate, enabled = actionsEnabled, size = 34.dp) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Regenerate answer", tint = scheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Plain-text version of an answer for copy / share: markdown markers removed, both languages kept. */
private fun ChatMessage.toShareText(): String {
    fun String?.plain(): String = (this ?: "")
        .replace(Regex("(?m)^#{1,6}\\s*"), "")
        .replace("**", "")
        .trim()

    return buildString {
        if (outOfScope) {
            append(englishAnswer.plain())
        } else {
            append("English:\n").append(englishAnswer.plain())
            if (!tamilExplanation.isNullOrBlank()) {
                append("\n\nதமிழ்:\n").append(tamilExplanation.plain())
            }
            if (keyTerms.isNotEmpty()) {
                append("\n\nKey terms:")
                keyTerms.forEach { (term, tamil) -> append("\n• $term — $tamil") }
            }
            if (sources.isNotEmpty()) {
                append("\n\nSources:")
                sources.forEach { append("\n• $it") }
            }
            if (!safetyNote.isNullOrBlank()) append("\n\n⚠️ ").append(safetyNote.plain())
        }
        append("\n\n— MedAI Assistant (educational use only)")
    }.trim()
}
