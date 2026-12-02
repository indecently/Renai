package com.birkneo.Renai.ui.chat

import android.Manifest
import android.content.Context
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.ui.chat.components.*
import com.birkneo.Renai.ui.mascot.DreadmireAnimationState
import com.birkneo.Renai.ui.mascot.DreadmireSprite
import com.birkneo.Renai.ui.personalization.components.PersonalizationBackground
import com.birkneo.Renai.ui.personalization.model.PersonalizationConfig
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.LocalRenaiInferenceActive
import com.birkneo.Renai.ui.theme.RenaiMotion
import com.birkneo.Renai.ui.theme.RenaiPillIconBadge
import com.birkneo.Renai.ui.theme.RenaiSharedKeys
import com.birkneo.Renai.ui.theme.renaiActiveCapsuleBorder
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import com.birkneo.Renai.ui.theme.renaiSharedCapsuleBounds
import com.birkneo.Renai.ui.theme.renaiSharedElement
import com.birkneo.Renai.ui.theme.renaiSkipToLookaheadSize
import com.birkneo.Renai.ui.theme.renaiStaggeredCapsuleEntrance
import com.birkneo.Renai.util.LocalTextDocumentReader
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalPermissionsApi::class)
@Composable
fun ChatScreen(
    sessionId: String,
    viewModel: ChatViewModel,
    onNavigateToSettings: () -> Unit,
    onNavigateToVoiceCall: () -> Unit = {},
    onBranchSession: (String, String?) -> Unit = { _, _ -> },
    respondToMessageId: String? = null
) {
    val context = LocalContext.current
    val settingsManager = remember { GemmaContainer.getSettingsManager(context) }
    val personalizationConfig by settingsManager.personalizationConfig.collectAsStateWithLifecycle(initialValue = PersonalizationConfig())
    val dbMessages by viewModel.dbMessages.collectAsStateWithLifecycle()
    val streamingMessage by viewModel.streamingMessage.collectAsStateWithLifecycle()
    val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
    val isGenerating by viewModel.isGenerating.collectAsStateWithLifecycle()
    val isSendingMessage by viewModel.isSendingMessage.collectAsStateWithLifecycle()
    val messageSendError by viewModel.messageSendError.collectAsStateWithLifecycle()
    val pendingMessageNavigation by viewModel.pendingMessageNavigation.collectAsStateWithLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val recordingAmplitude by viewModel.recordingAmplitude.collectAsStateWithLifecycle()
    val isCompressing by viewModel.isCompressingContext.collectAsStateWithLifecycle()
    val isSpeaking by viewModel.isSpeaking.collectAsStateWithLifecycle()
    val speakingMessageId by viewModel.speakingMessageId.collectAsStateWithLifecycle()
    val pendingImage by viewModel.pendingImageUri.collectAsStateWithLifecycle()
    val pendingExternalShare by viewModel.pendingExternalShare.collectAsStateWithLifecycle()
    val pendingAudio by viewModel.pendingAudioUri.collectAsStateWithLifecycle()
    val pendingDocument by viewModel.pendingTextDocument.collectAsStateWithLifecycle()
    val documentError by viewModel.textDocumentError.collectAsStateWithLifecycle()
    val webBrowsingEnabled by viewModel.webBrowsingEnabled.collectAsStateWithLifecycle()
    val isMiniBrowserOpen by viewModel.isMiniBrowserOpen.collectAsStateWithLifecycle()
    val miniBrowserUrl by viewModel.miniBrowserUrl.collectAsStateWithLifecycle()

    val view = LocalView.current
    val clipboardManager = LocalClipboardManager.current

    var backgroundUri by remember { mutableStateOf<String?>(null) }
    val chatDao = remember { com.birkneo.Renai.data.database.ChatDatabase.getDatabase(context).chatDao() }

    LaunchedEffect(sessionId) {
        viewModel.selectSession(sessionId)
        val session = chatDao.getSessionById(sessionId)
        backgroundUri = session?.backgroundUri
    }

    LaunchedEffect(sessionId, modelStatus, respondToMessageId) {
        if (respondToMessageId != null && modelStatus is ModelStatus.Ready) {
            viewModel.respondToBranchedUserMessage(sessionId, respondToMessageId)
        }
    }

    DisposableEffect(sessionId) {
        onDispose {
            viewModel.stopSpeaking()
            viewModel.discardActiveRecording()
        }
    }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    LaunchedEffect(sessionId, dbMessages, pendingMessageNavigation, isGenerating, streamingMessage) {
        val target = pendingMessageNavigation ?: return@LaunchedEffect
        if (target.sessionId != sessionId) return@LaunchedEffect
        val targetIndex = dbMessages.indexOfFirst { it.id == target.messageId }
        if (targetIndex >= 0) {
            val leadingItems = if (isGenerating || streamingMessage != null) 1 else 0
            listState.animateScrollToItem(targetIndex + leadingItems)
            viewModel.clearMessageNavigation(target)
        }
    }
    val isScrolledUp by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 120
        }
    }

    // Inertial Floating Header Bobbing Physics
    var rawScrollImpulse by remember { mutableFloatStateOf(0f) }
    val headerBobOffsetPx by animateFloatAsState(
        targetValue = rawScrollImpulse,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = 280f),
        label = "HeaderBobOffset"
    )
    val headerNestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (consumed.y != 0f) {
                    rawScrollImpulse = (rawScrollImpulse + consumed.y * 0.14f).coerceIn(-18f, 18f)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                rawScrollImpulse = 0f
                return Velocity.Zero
            }
        }
    }
    LaunchedEffect(listState.isScrollInProgress) {
        if (!listState.isScrollInProgress) {
            rawScrollImpulse = 0f
        }
    }

    var inputText by remember { mutableStateOf("") }
    LaunchedEffect(sessionId, pendingExternalShare) {
        val pending = pendingExternalShare?.takeIf { it.targetSessionId == sessionId }
            ?: return@LaunchedEffect
        val consumed = viewModel.consumePendingExternalShare(sessionId) ?: return@LaunchedEffect
        consumed.content.imageUri?.let(viewModel::setPendingImage)
        consumed.content.audioUri?.let(viewModel::setPendingAudio)
        consumed.content.document?.let(viewModel::setPendingTextDocument)
        consumed.content.text?.let { sharedText ->
            inputText = if (inputText.isBlank()) sharedText else "$inputText\n\n$sharedText"
        }
        viewModel.showExternalShareError(consumed.errorMessage)
    }
    var awaitingSproutForNextUserMessage by remember { mutableStateOf(false) }
    var sproutedUserMessageId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(dbMessages.firstOrNull()?.id) {
        val newest = dbMessages.firstOrNull()
        if (awaitingSproutForNextUserMessage && newest?.role == MessageRole.USER) {
            sproutedUserMessageId = newest.id
            awaitingSproutForNextUserMessage = false
        }
    }
    var showClearConfirmation by remember { mutableStateOf(false) }
    var showUndoConfirmation by remember { mutableStateOf(false) }
    var messageToDelete by remember { mutableStateOf<ChatMessage?>(null) }

    var showReasoningToast by remember { mutableStateOf(false) }
    val session by viewModel.getSessionFlow(sessionId).collectAsStateWithLifecycle(initialValue = null)
    val isReasoningMode = session?.isReasoningMode == true
    val isIncognitoSession = session?.isIncognito == true

    // Detect active Web Tool states from the streaming message
    val isSearchingWeb = streamingMessage?.isThinking == true &&
        streamingMessage?.text?.startsWith("Searching web", ignoreCase = true) == true
    val isReadingWebPage = streamingMessage?.isThinking == true &&
        streamingMessage?.text?.startsWith("Reading web page", ignoreCase = true) == true

    // Inertia Settings Spin State (spins while morphing without blocking navigation!)
    var settingsSpinCount by remember { mutableIntStateOf(0) }
    val settingsRotation by animateFloatAsState(
        targetValue = settingsSpinCount * 180f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 300f),
        label = "SettingsSpin"
    )

    // Breathing Scrim Alpha during generation / activity
    val customScrimAlpha by animateFloatAsState(
        targetValue = if (isGenerating || isRecording) 0.48f else 0.40f,
        animationSpec = tween(420),
        label = "BreathingScrimAlpha"
    )

    val cameraPermission = rememberPermissionState(Manifest.permission.CAMERA)
    val micPermission = rememberPermissionState(Manifest.permission.RECORD_AUDIO)

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.setPendingImage(it.toString()) }
    }
    val documentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            viewModel.setTextDocumentError(null)
            coroutineScope.launch {
                try {
                    val document = withContext(Dispatchers.IO) {
                        LocalTextDocumentReader.read(context, uri)
                    }
                    viewModel.setPendingTextDocument(document)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    viewModel.setTextDocumentError(error.message ?: "Could not read that document.")
                }
            }
        }
    }

    var cameraImageUri by remember { mutableStateOf<Uri?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) {
            cameraImageUri?.let { viewModel.setPendingImage(it.toString()) }
        }
    }

    // Reverse Layout Optimization: Scroll to bottom (index 0) on new messages unless user scrolled up
    LaunchedEffect(dbMessages.size, sessionId) {
        val hasPendingSearchNavigation = pendingMessageNavigation?.sessionId == sessionId
        if (dbMessages.isNotEmpty() && !isScrolledUp && !hasPendingSearchNavigation) {
            listState.animateScrollToItem(0)
        }
    }

    val isKeyboardVisible = WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp
    LaunchedEffect(isKeyboardVisible) {
        if (isKeyboardVisible && dbMessages.isNotEmpty()) {
            listState.animateScrollToItem(0)
        }
    }

    LaunchedEffect(isGenerating) {
        if (isGenerating) {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    CompositionLocalProvider(LocalRenaiInferenceActive provides (isGenerating || isCompressing)) {
    PersonalizationBackground(
        config = personalizationConfig,
        modifier = Modifier
            .fillMaxSize()
            .renaiSharedCapsuleBounds(
                key = RenaiSharedKeys.sessionContainer(sessionId),
                clipCornerRadius = 32.dp,
                zIndexInOverlay = 1f
            ),
        legibilityShield = true
    ) {
        if (backgroundUri != null) {
            AsyncImage(
                model = backgroundUri,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(radius = 16.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle),
                contentScale = ContentScale.Crop
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = customScrimAlpha))
            )
        }

        Scaffold(
            bottomBar = {
                Column(
                    modifier = Modifier
                        .background(Color.Transparent)
                        .navigationBarsPadding()
                        .imePadding()
                ) {
                    AnimatedVisibility(
                        visible = pendingImage != null || pendingAudio != null || pendingDocument != null,
                        enter = fadeIn(tween(200)) + expandVertically(spring(dampingRatio = 0.72f, stiffness = 380f)) +
                            scaleIn(initialScale = 0.88f, animationSpec = spring(dampingRatio = 0.70f, stiffness = 400f)),
                        exit = fadeOut(tween(150)) + shrinkVertically() + scaleOut(targetScale = 0.88f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            pendingImage?.let { uri ->
                                MediaPreviewItem(
                                    uri = uri,
                                    type = "image",
                                    onRemove = { viewModel.setPendingImage(null) }
                                )
                            }
                            pendingAudio?.let { uri ->
                                MediaPreviewItem(
                                    uri = uri,
                                    type = "audio",
                                    onRemove = { viewModel.setPendingAudio(null) }
                                )
                            }
                            pendingDocument?.let { document ->
                                TextDocumentPreviewItem(
                                    name = document.name,
                                    characterCount = document.text.length,
                                    onRemove = { viewModel.setPendingTextDocument(null) }
                                )
                            }
                        }
                    }
                    AnimatedVisibility(visible = documentError != null) {
                        Text(
                            text = documentError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                        )
                    }
                    AnimatedVisibility(visible = messageSendError != null) {
                        Text(
                            text = messageSendError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                        )
                    }

                    ChatInput(
                        text = inputText,
                        onTextChange = {
                            inputText = it
                            viewModel.clearMessageSendError()
                        },
                        onSend = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            val accepted = viewModel.sendMessage(inputText) {
                                inputText = ""
                                coroutineScope.launch { listState.animateScrollToItem(0) }
                            }
                            if (accepted) awaitingSproutForNextUserMessage = true
                        },
                        onStop = { viewModel.stopGeneration() },
                        onCameraClick = {
                            if (cameraPermission.status.isGranted) {
                                val uri = createTempImageUri(context)
                                cameraImageUri = uri
                                cameraLauncher.launch(uri)
                            } else {
                                cameraPermission.launchPermissionRequest()
                            }
                        },
                        onGalleryClick = { galleryLauncher.launch("image/*") },
                        onDocumentClick = {
                            documentLauncher.launch(
                                arrayOf(
                                    "text/*",
                                    "application/json",
                                    "application/xml",
                                    "application/x-yaml",
                                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                    "application/pdf"
                                )
                            )
                        },
                        onRecordToggle = { recording ->
                            if (micPermission.status.isGranted) {
                                if (recording) {
                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    viewModel.startRecording()
                                } else {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    viewModel.stopRecording()
                                }
                            } else {
                                micPermission.launchPermissionRequest()
                            }
                        },
                        isReasoningMode = isReasoningMode,
                        onReasoningToggle = { enabled ->
                            viewModel.updateSessionReasoning(sessionId, enabled)
                            if (enabled) {
                                showReasoningToast = true
                            }
                        },
                        isGenerating = isGenerating,
                        isSending = isSendingMessage,
                        isRecording = isRecording,
                        amplitude = recordingAmplitude,
                        enabled = modelStatus is ModelStatus.Ready && !isSendingMessage,
                        hasAttachment = pendingImage != null || pendingAudio != null || pendingDocument != null,
                        onVoiceCallClick = onNavigateToVoiceCall,
                        sessionId = sessionId
                    )
                }
            },
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = padding.calculateBottomPadding())
                    .nestedScroll(headerNestedScrollConnection)
            ) {
                if (dbMessages.isEmpty() && streamingMessage == null && !isGenerating) {
                    EmptyChatWelcomeIsland(
                        sessionId = sessionId,
                        webBrowsingEnabled = webBrowsingEnabled,
                        isIncognito = isIncognitoSession,
                        modelStatus = modelStatus,
                        isRecording = isRecording,
                        inputText = inputText,
                        hasAttachment = pendingImage != null || pendingAudio != null || pendingDocument != null,
                        onSuggestionClick = { prompt ->
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            inputText = prompt
                            if (modelStatus is ModelStatus.Ready) {
                                val accepted = viewModel.sendMessage(prompt) {
                                    inputText = ""
                                    coroutineScope.launch { listState.animateScrollToItem(0) }
                                }
                                if (accepted) awaitingSproutForNextUserMessage = true
                            } else {
                                inputText = prompt
                            }
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    val latestAssistantMessageId = remember(dbMessages) {
                        dbMessages.firstOrNull { it.role != MessageRole.USER }?.id
                    }
                    val activeAssistantGazeAngle = remember(
                        isGenerating,
                        isRecording,
                        isSpeaking,
                        inputText,
                        pendingImage,
                        pendingAudio,
                        pendingDocument
                    ) {
                        when {
                            isGenerating || isRecording || isSpeaking -> null
                            pendingImage != null || pendingAudio != null || pendingDocument != null -> 90f
                            inputText.isBlank() -> null
                            inputText.length < 12 -> 112.5f
                            inputText.length < 28 -> 90f
                            inputText.length < 52 -> 67.5f
                            else -> 45f
                        }
                    }

                    val topBarsPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        reverseLayout = true,
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom),
                        contentPadding = PaddingValues(
                            start = 8.dp,
                            end = 8.dp,
                            top = topBarsPadding + 80.dp,
                            bottom = 12.dp
                        )
                    ) {
                        if (isGenerating && streamingMessage == null) {
                            item(key = "placeholder") {
                                Box(
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = RenaiMotion.ItemFadeInSpec,
                                        placementSpec = RenaiMotion.ItemPlacementSpring,
                                        fadeOutSpec = RenaiMotion.ItemFadeOutSpec
                                    )
                                ) {
                                    StreamingPlaceholder()
                                }
                            }
                        }

                        streamingMessage?.let { msg ->
                            item(key = "streaming_active") {
                                MessageBubble(
                                    message = msg,
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = RenaiMotion.ItemFadeInSpec,
                                        placementSpec = RenaiMotion.ItemPlacementSpring,
                                        fadeOutSpec = RenaiMotion.ItemFadeOutSpec
                                    ),
                                    onLongClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                        clipboardManager.setText(AnnotatedString(msg.text))
                                    },
                                    onSpeak = { viewModel.speak(it, msg.id) },
                                    isSpeakingThisMessage = isSpeaking && speakingMessageId == msg.id,
                                    showAnimatedMascot = true,
                                    lookAngleDegrees = activeAssistantGazeAngle,
                                    canRegenerate = false,
                                    onCopy = { clipboardManager.setText(AnnotatedString(msg.text)) },
                                    onUrlClick = if (webBrowsingEnabled) { { url -> viewModel.openMiniBrowser(url) } } else null
                                )
                            }
                        }

                        items(
                            items = dbMessages,
                            key = { it.id }
                        ) { message ->
                            val isSpeakingThis = isSpeaking && speakingMessageId == message.id
                            val canRegenerateThis = !isGenerating &&
                                message.role != MessageRole.USER &&
                                message.id == latestAssistantMessageId
                            val shouldShowMascot = message.role != MessageRole.USER &&
                                ((streamingMessage == null && !isGenerating && message.id == latestAssistantMessageId) || isSpeakingThis)

                            MessageBubble(
                                message = message,
                                isFreshUserPrompt = message.id == sproutedUserMessageId,
                                modifier = Modifier.animateItem(
                                    fadeInSpec = RenaiMotion.ItemFadeInSpec,
                                    placementSpec = RenaiMotion.ItemPlacementSpring,
                                    fadeOutSpec = RenaiMotion.ItemFadeOutSpec
                                ),
                                onLongClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    clipboardManager.setText(AnnotatedString(message.text))
                                },
                                onSpeak = { viewModel.speak(it, message.id) },
                                isSpeakingThisMessage = isSpeakingThis,
                                showAnimatedMascot = shouldShowMascot,
                                lookAngleDegrees = if (shouldShowMascot) activeAssistantGazeAngle else null,
                                canRegenerate = canRegenerateThis,
                                onBranch = {
                                    viewModel.branchConversationAt(sessionId, message.id, onBranchSession)
                                },
                                canBranch = !isGenerating && !isSendingMessage,
                                onEdit = { viewModel.editMessage(message.id, it) },
                                onCopy = { clipboardManager.setText(AnnotatedString(message.text)) },
                                onDelete = { messageToDelete = message },
                                onRegenerate = { viewModel.regenerateResponse() },
                                onUrlClick = if (webBrowsingEnabled) { { url -> viewModel.openMiniBrowser(url) } } else null
                            )
                        }
                    }
                }

                // Floating Header Overlay (Translucent see-through pills with scroll inertia bobbing)
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .graphicsLayer {
                            translationY = headerBobOffsetPx
                        }
                ) {
                    AnimatedVisibility(visible = isCompressing) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .padding(horizontal = 32.dp),
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        // 1. Left Bubble (Status Island - 56.dp height matching Right Bubble)
                        val statusIslandActive = isGenerating || isRecording || isCompressing
                        val statusIslandColor = when {
                            isRecording -> MaterialTheme.colorScheme.error
                            isGenerating || isCompressing -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.outlineVariant
                        }
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shadowElevation = 4.dp,
                            tonalElevation = 2.dp,
                            modifier = Modifier
                                .height(56.dp)
                                .weight(1f, fill = false)
                                .renaiOrbitalBorder(
                                    isPill = true,
                                    borderWidth = 1.05.dp,
                                    baseAlpha = 0.14f,
                                    glowAlpha = 0.34f,
                                    phaseOffsetDegrees = 260f,
                                    enabled = !statusIslandActive
                                )
                                .renaiActiveCapsuleBorder(
                                    active = statusIslandActive,
                                    primaryColor = statusIslandColor,
                                    secondaryColor = statusIslandColor.copy(alpha = 0.25f),
                                    cornerRadius = 28.dp,
                                    borderWidth = 1.4.dp
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .padding(horizontal = 18.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f, fill = false),
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = session?.title?.takeIf { it.isNotBlank() } ?: "Chat",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .weight(1f, fill = false)
                                                .renaiSharedElement(
                                                    key = RenaiSharedKeys.sessionTitle(sessionId),
                                                    zIndexInOverlay = 2f
                                                )
                                        )
                                        if (isIncognitoSession) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
                                                border = androidx.compose.foundation.BorderStroke(
                                                    width = 0.8.dp,
                                                    color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)
                                                ),
                                                modifier = Modifier.wrapContentWidth(unbounded = false)
                                            ) {
                                                Text(
                                                    text = "INCOGNITO",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                    ModelStatusIndicator(
                                        status = modelStatus,
                                        isGenerating = isGenerating,
                                        isThinking = streamingMessage?.isThinking == true,
                                        isRecording = isRecording,
                                        isCompressing = isCompressing,
                                        isSpeaking = isSpeaking,
                                        isSearchingWeb = isSearchingWeb,
                                        isReadingWebPage = isReadingWebPage
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        // 2. Right Bubble (Control Island - 56.dp height morphing into ChatSettingsScreen)
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shadowElevation = 4.dp,
                            tonalElevation = 2.dp,
                            modifier = Modifier
                                .height(56.dp)
                                .renaiSharedCapsuleBounds(
                                    key = RenaiSharedKeys.chatSettingsIsland(sessionId),
                                    clipCornerRadius = 28.dp,
                                    zIndexInOverlay = 3f
                                )
                                .renaiOrbitalBorder(
                                    isPill = true,
                                    borderWidth = 1.05.dp,
                                    baseAlpha = 0.14f,
                                    glowAlpha = 0.38f,
                                    phaseOffsetDegrees = 80f
                                )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .renaiSkipToLookaheadSize()
                                    .fillMaxHeight()
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Surface(
                                    onClick = {
                                        if (!isGenerating) {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            showUndoConfirmation = true
                                        }
                                    },
                                    enabled = !isGenerating,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f),
                                    modifier = Modifier
                                        .size(38.dp)
                                        .renaiElasticPress(0.88f, enabled = !isGenerating)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = AppIcons.Reset,
                                            contentDescription = "Undo Last",
                                            tint = if (isGenerating) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Surface(
                                    onClick = {
                                        if (!isGenerating) {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            showClearConfirmation = true
                                        }
                                    },
                                    enabled = !isGenerating,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f),
                                    modifier = Modifier
                                        .size(38.dp)
                                        .renaiElasticPress(0.88f, enabled = !isGenerating)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = AppIcons.Delete,
                                            contentDescription = "Clear Chat",
                                            tint = if (isGenerating) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Surface(
                                    onClick = {
                                        if (!isGenerating) {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            settingsSpinCount++
                                            onNavigateToSettings()
                                        }
                                    },
                                    enabled = !isGenerating,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                    modifier = Modifier
                                        .size(38.dp)
                                        .renaiElasticPress(0.88f, enabled = !isGenerating)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = AppIcons.Settings,
                                            contentDescription = "Settings",
                                            tint = if (isGenerating) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .size(18.dp)
                                                .rotate(settingsRotation)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Floating Scroll-to-Bottom Pill Island
                AnimatedVisibility(
                    visible = isScrolledUp && dbMessages.isNotEmpty(),
                    enter = fadeIn(tween(180)) +
                        scaleIn(initialScale = 0.78f, animationSpec = spring(dampingRatio = 0.60f, stiffness = 420f)) +
                        expandVertically(spring(dampingRatio = 0.68f, stiffness = 380f)),
                    exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.82f) + shrinkVertically(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                ) {
                    Surface(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            coroutineScope.launch {
                                listState.animateScrollToItem(0)
                            }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .renaiElasticPress(0.92f)
                            .renaiOrbitalBorder(
                                isPill = true,
                                borderWidth = 1.dp,
                                baseAlpha = 0.16f,
                                glowAlpha = 0.44f,
                                phaseOffsetDegrees = 30f
                            )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (isGenerating) "↓ Streaming..." else "↓ Latest",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            // Reasoning Toast
            Box(modifier = Modifier.fillMaxSize().padding(bottom = 140.dp), contentAlignment = Alignment.BottomCenter) {
                AnimatedVisibility(
                    visible = showReasoningToast,
                    enter = fadeIn(tween(180)) +
                        scaleIn(initialScale = 0.84f, animationSpec = spring(dampingRatio = 0.62f, stiffness = 420f)) +
                        expandVertically(),
                    exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.88f) + shrinkVertically()
                ) {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        tonalElevation = 6.dp,
                        shadowElevation = 4.dp,
                        border = androidx.compose.foundation.BorderStroke(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Psychology,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                "Deep reasoning enabled",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    LaunchedEffect(Unit) {
                        delay(2000)
                        showReasoningToast = false
                    }
                }
            }

            if (showClearConfirmation) {
                AlertDialog(
                    onDismissRequest = { showClearConfirmation = false },
                    icon = { Icon(AppIcons.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    title = { Text("Clear Chat History?") },
                    text = { Text("This will permanently delete all messages in this session. This action cannot be undone.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                viewModel.clearChat()
                                showClearConfirmation = false
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Clear All")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showClearConfirmation = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            if (showUndoConfirmation) {
                AlertDialog(
                    onDismissRequest = { showUndoConfirmation = false },
                    icon = { Icon(AppIcons.Reset, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    title = { Text("Undo Last Exchange?") },
                    text = { Text("This will remove the last AI response and your last prompt. This action cannot be undone.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                viewModel.undoLastExchange()
                                showUndoConfirmation = false
                            }
                        ) {
                            Text("Undo")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showUndoConfirmation = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            messageToDelete?.let { message ->
                AlertDialog(
                    onDismissRequest = { messageToDelete = null },
                    icon = { Icon(AppIcons.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    title = { Text("Delete Message?") },
                    text = { Text("This will permanently remove this message from your history.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                viewModel.deleteMessageById(message.id)
                                messageToDelete = null
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Delete")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { messageToDelete = null }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            if (isMiniBrowserOpen && miniBrowserUrl != null) {
                MiniBrowserSheet(
                    initialUrl = miniBrowserUrl!!,
                    onDismiss = { viewModel.closeMiniBrowser() },
                    onSendPageToChat = { pagePrompt ->
                        if (modelStatus is ModelStatus.Ready && !isGenerating && !isSendingMessage) {
                            inputText = pagePrompt
                            val accepted = viewModel.sendMessage(pagePrompt) { inputText = "" }
                            if (accepted) awaitingSproutForNextUserMessage = true
                        } else {
                            inputText = pagePrompt
                        }
                    }
                )
            }
        }
    }
    }
}

@Composable
private fun EmptyChatWelcomeIsland(
    sessionId: String,
    webBrowsingEnabled: Boolean,
    isIncognito: Boolean = false,
    modelStatus: ModelStatus = ModelStatus.Ready,
    isRecording: Boolean = false,
    inputText: String = "",
    hasAttachment: Boolean = false,
    onSuggestionClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val suggestions = remember(sessionId, webBrowsingEnabled) {
        val random = kotlin.random.Random(sessionId.hashCode().toLong() xor System.nanoTime())
        val generalPool = listOf(
            "Explain a complex physics concept using everyday analogies",
            "Design a clean state-machine pattern in Kotlin",
            "Draft a focused 90-minute deep work routine",
            "Compare SQLite FTS5 and vector search trade-offs",
            "Give me 5 creative weekend micro-project ideas",
            "Break down how transformer attention works visually",
            "Refactor a callback-based API into Kotlin Flow",
            "Help me outline a concise technical design doc",
            "Suggest three practical habits to improve sleep quality",
            "Walk me through debugging a memory leak on Android",
            "Create a healthy 5-day high-protein meal plan",
            "Explain zero-knowledge proofs without heavy math",
            "Write a Python script to organize messy folders",
            "Turn a vague goal into concrete weekly milestones"
        ).shuffled(random)

        if (webBrowsingEnabled) {
            val webPool = listOf(
                "Search the web for today's biggest tech breakthroughs",
                "Look up the latest Kotlin and Android releases",
                "Find top open-source AI tools trending this week",
                "Check recent breakthroughs in battery technology",
                "Search for current SpaceX and space exploration news"
            ).shuffled(random)
            (listOf(webPool.first()) + generalPool.take(3)).shuffled(random)
        } else {
            generalPool.take(4)
        }
    }

    val heroState = remember(modelStatus, isIncognito, isRecording, inputText, hasAttachment) {
        when {
            modelStatus is ModelStatus.Error -> DreadmireAnimationState.FAILED
            modelStatus is ModelStatus.Loading -> DreadmireAnimationState.THINKING
            isRecording -> DreadmireAnimationState.WAITING
            inputText.isNotBlank() || hasAttachment -> DreadmireAnimationState.WAITING
            isIncognito -> DreadmireAnimationState.WAITING
            else -> DreadmireAnimationState.WAVING
        }
    }

    val heroGazeAngle = remember(isRecording, inputText, hasAttachment) {
        when {
            isRecording -> null
            hasAttachment -> 90f
            inputText.isBlank() -> null
            inputText.length < 12 -> 112.5f
            inputText.length < 28 -> 90f
            inputText.length < 52 -> 67.5f
            else -> 45f
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Surface(
            modifier = Modifier
                .renaiStaggeredCapsuleEntrance(
                    index = 0,
                    baseDelayMs = 30,
                    initialOffsetYDp = 28.dp,
                    initialScale = 0.90f
                )
                .renaiOrbitalBorder(
                    cornerRadius = 30.dp,
                    borderWidth = 1.05.dp,
                    baseAlpha = 0.16f,
                    glowAlpha = 0.40f,
                    phaseOffsetDegrees = 15f
                ),
            shape = RoundedCornerShape(30.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f),
            tonalElevation = 2.dp
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DreadmireSprite(
                    state = heroState,
                    lookAngleDegrees = heroGazeAngle,
                    interactiveTap = true,
                    cropFocusUpperBody = false,
                    modifier = Modifier.size(104.dp)
                )
                Text(
                    text = if (isIncognito) "Incognito Mode Active" else "How can I help today?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = when {
                        isIncognito -> "Messages in this session are wiped automatically when closed"
                        webBrowsingEnabled -> "On-device intelligence with live web search enabled"
                        else -> "Hardware-accelerated on-device intelligence"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f)
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            suggestions.forEachIndexed { index, prompt ->
                Surface(
                    onClick = { onSuggestionClick(prompt) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.82f),
                    modifier = Modifier
                        .renaiStaggeredCapsuleEntrance(
                            index = index + 1,
                            baseDelayMs = 36,
                            initialOffsetYDp = 24.dp,
                            initialScale = 0.92f
                        )
                        .renaiElasticPress(0.95f)
                        .renaiOrbitalBorder(
                            isPill = true,
                            borderWidth = 1.dp,
                            baseAlpha = 0.14f,
                            glowAlpha = 0.34f,
                            phaseOffsetDegrees = (index * 72f) + 35f
                        )
                ) {
                    Row(
                        modifier = Modifier.padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RenaiPillIconBadge(
                            icon = AppIcons.Lightbulb,
                            contentDescription = null,
                            size = 28.dp,
                            iconSize = 14.dp,
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                            iconTint = MaterialTheme.colorScheme.primary,
                            orbitalEnabled = false
                        )
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

fun createTempImageUri(context: Context): Uri {
    val file = File(context.cacheDir, "camera_capture_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

@Composable
private fun TextDocumentPreviewItem(
    name: String,
    characterCount: Int,
    onRemove: () -> Unit
) {
    Surface(
        modifier = Modifier.widthIn(max = 260.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(AppIcons.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(name, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge)
                Text("${characterCount} characters · local context",
                    maxLines = 1, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                Icon(AppIcons.Close, contentDescription = "Remove document", modifier = Modifier.size(18.dp))
            }
        }
    }
}
