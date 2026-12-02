package com.birkneo.Renai.ui.isolates

import android.content.Intent
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.entity.ChatSession
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.ui.chat.*
import com.birkneo.Renai.ui.isolates.components.*
import com.birkneo.Renai.ui.personalization.components.PersonalizationBackground
import com.birkneo.Renai.ui.personalization.model.PersonalizationConfig
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiMotion
import com.birkneo.Renai.ui.theme.RenaiPillIconBadge
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IsolatesScreen(
    viewModel: ChatViewModel,
    onSessionSelected: (String) -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToWorkspace: () -> Unit = {},
    onNavigateToImageGeneration: () -> Unit = {}
) {
    val context = LocalContext.current
    val view = LocalView.current
    val settingsManager = remember { GemmaContainer.getSettingsManager(context) }
    val personalizationConfig by settingsManager.personalizationConfig.collectAsState(initial = PersonalizationConfig())
    val bottomSearchBar by settingsManager.bottomSearchBar.collectAsState(initial = false)
    val workspaceEnabled by settingsManager.workspaceEnabled.collectAsState(initial = false)
    val sessions by viewModel.sessions.collectAsState()
    val filteredSessions by viewModel.filteredSessions.collectAsState()
    val searchMatchPreviews by viewModel.searchMatchPreviews.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val sortOrder by viewModel.sortOrder.collectAsState()

    val isGenerating by viewModel.isGenerating.collectAsState()
    val localImageGeneration by viewModel.localImageGenerationState.collectAsState()
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var markdownExportPending by remember { mutableStateOf<String?>(null) }
    var archiveExportPending by remember { mutableStateOf<Pair<ChatSession, List<ChatMessage>>?>(null) }
    val markdownExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        val markdown = markdownExportPending
        markdownExportPending = null
        if (uri != null && markdown != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val output = context.contentResolver.openOutputStream(uri, "wt")
                            ?: error("Could not open the selected file.")
                        output.use { it.write(markdown.toByteArray(StandardCharsets.UTF_8)) }
                    }
                    snackbarHostState.showSnackbar("Conversation saved as Markdown.")
                } catch (error: Exception) {
                    snackbarHostState.showSnackbar(
                        "Could not save conversation: ${error.message ?: "storage error"}"
                    )
                }
            }
        }
    }
    val archiveExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val pending = archiveExportPending
        archiveExportPending = null
        if (uri != null && pending != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val output = context.contentResolver.openOutputStream(uri, "w")
                            ?: error("Could not open the selected archive file.")
                        output.use {
                            ConversationArchiveExporter.writeArchive(
                                session = pending.first,
                                messages = pending.second,
                                mediaDirectory = File(context.filesDir, "media"),
                                output = it
                            )
                        }
                    }
                    snackbarHostState.showSnackbar("Conversation archive saved.")
                } catch (error: Exception) {
                    runCatching { context.contentResolver.delete(uri, null, null) }
                    snackbarHostState.showSnackbar(
                        "Could not export conversation: ${error.message ?: "storage error"}"
                    )
                }
            }
        }
    }
    val archiveImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val stagingDirectory = File(
                    context.cacheDir,
                    "conversation-import-${java.util.UUID.randomUUID()}"
                )
                try {
                    val archive = withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error("Could not open the selected conversation archive.")
                        input.use { ConversationArchiveImporter.extract(it, stagingDirectory) }
                    }
                    val restored = withContext(Dispatchers.IO) {
                        viewModel.restoreConversationArchive(archive)
                    }
                    snackbarHostState.showSnackbar("${restored.title} restored.")
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    snackbarHostState.showSnackbar(
                        "Could not restore conversation: ${error.message ?: "invalid archive"}"
                    )
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) { stagingDirectory.deleteRecursively() }
                }
            }
        }
    }

    var sessionToDelete by remember { mutableStateOf<ChatSession?>(null) }

    // Selection Mode State
    var isSelectionMode by remember { mutableStateOf(false) }
    var showBulkDeleteConfirmation by remember { mutableStateOf(false) }
    val selectedSessionIds = remember { mutableStateListOf<String>() }

    BackHandler(enabled = isSelectionMode) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        isSelectionMode = false
        selectedSessionIds.clear()
    }

    val favoriteSessions = remember(sessions) {
        sessions.filter { it.isFavorite }.sortedByDescending { it.timestamp }.take(4)
    }

    var sessionToRename by remember { mutableStateOf<ChatSession?>(null) }

    // Inertia Settings Spin State (spins while morphing without blocking navigation!)
    var settingsSpinCount by remember { mutableIntStateOf(0) }
    val settingsRotation by animateFloatAsState(
        targetValue = settingsSpinCount * 180f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 300f),
        label = "SettingsSpin"
    )

    PersonalizationBackground(config = personalizationConfig) {

        Scaffold(
            containerColor = if (personalizationConfig.engineType != com.birkneo.Renai.ui.personalization.model.WallpaperEngineType.DEFAULT) Color.Transparent else MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                AnimatedContent(
                    targetState = isSelectionMode,
                    transitionSpec = {
                        (slideInVertically(
                            initialOffsetY = { -it / 2 },
                            animationSpec = spring(dampingRatio = 0.78f, stiffness = 380f)
                        ) + fadeIn()) togetherWith
                            (slideOutVertically(
                                targetOffsetY = { -it / 2 },
                                animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f)
                            ) + fadeOut())
                    },
                    label = "IsolatesTopBarMorph"
                ) { selectionMode ->
                    if (selectionMode) {
                        SelectionToolbar(
                            selectedCount = selectedSessionIds.size,
                            onCancel = {
                                isSelectionMode = false
                                selectedSessionIds.clear()
                            },
                            onDelete = {
                                showBulkDeleteConfirmation = selectedSessionIds.isNotEmpty()
                            }
                        )
                    } else if (!bottomSearchBar) {
                        SearchControlPill(
                            searchQuery = searchQuery,
                            onSearchQueryChange = { viewModel.setSearchQuery(it) },
                            sortOrder = sortOrder,
                            onSortOrderChange = { viewModel.setSortOrder(it) },
                            onSettingsClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                settingsSpinCount++
                                onNavigateToSettings()
                            },
                            settingsRotation = settingsRotation,
                            modifier = Modifier
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                                tonalElevation = 2.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .renaiOrbitalBorder(
                                        isPill = true,
                                        borderWidth = 1.dp,
                                        baseAlpha = 0.14f,
                                        glowAlpha = 0.36f
                                    )
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.padding(start = 18.dp, end = 10.dp, top = 9.dp, bottom = 9.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Home",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (sessions.isEmpty()) "Ready for a new chat" else "${sessions.size} conversations",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                                    ) {
                                        Text(
                                            text = "Local AI",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = 92.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (favoriteSessions.isNotEmpty() && searchQuery.isBlank()) {
                    item(key = "favorites_section") {
                        Column(
                            modifier = Modifier.animateItem(
                                fadeInSpec = RenaiMotion.ItemFadeInSpec,
                                placementSpec = RenaiMotion.ItemPlacementSpring,
                                fadeOutSpec = RenaiMotion.ItemFadeOutSpec
                            )
                        ) {
                            IsolatesSectionHeader(
                                title = "Favorites",
                                count = favoriteSessions.size,
                                icon = Icons.Rounded.Star,
                                accentColor = MaterialTheme.colorScheme.primary,
                                phaseOffsetDegrees = 40f,
                                modifier = Modifier.padding(bottom = 10.dp)
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)
                            ) {
                                items(favoriteSessions, key = { "fav_${it.id}" }) { session ->
                                    FavoriteItem(
                                        session = session,
                                        onClick = { onSessionSelected(session.id) },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = RenaiMotion.ItemFadeInSpec,
                                            placementSpec = RenaiMotion.ItemPlacementSpring,
                                            fadeOutSpec = RenaiMotion.ItemFadeOutSpec
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "recent_header") {
                    IsolatesSectionHeader(
                        title = if (searchQuery.isBlank()) "Recent Chats" else "Search Results",
                        count = filteredSessions.size,
                        icon = if (searchQuery.isBlank()) Icons.Rounded.ChatBubbleOutline else Icons.Rounded.Search,
                        accentColor = if (searchQuery.isBlank()) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        phaseOffsetDegrees = 140f,
                        modifier = Modifier
                            .padding(bottom = 4.dp)
                            .animateItem(
                                fadeInSpec = RenaiMotion.ItemFadeInSpec,
                                placementSpec = RenaiMotion.ItemPlacementSpring,
                                fadeOutSpec = RenaiMotion.ItemFadeOutSpec
                            )
                    )
                }

                if (filteredSessions.isEmpty()) {
                    item(key = "empty_isolates") {
                        Box(
                            modifier = Modifier.animateItem(
                                fadeInSpec = RenaiMotion.ItemFadeInSpec,
                                placementSpec = RenaiMotion.ItemPlacementSpring,
                                fadeOutSpec = RenaiMotion.ItemFadeOutSpec
                            )
                        ) {
                            EmptyIsolatesView()
                        }
                    }
                } else {
                    items(filteredSessions, key = { it.id }) { session ->
                        val isSelected = remember(selectedSessionIds) {
                            derivedStateOf { session.id in selectedSessionIds }
                        }

                        IsolateItem(
                            session = session,
                            isSelected = isSelected.value,
                            searchMatchPreview = searchMatchPreviews[session.id]?.snippet,
                            modifier = Modifier.animateItem(
                                fadeInSpec = RenaiMotion.ItemFadeInSpec,
                                placementSpec = RenaiMotion.ItemPlacementSpring,
                                fadeOutSpec = RenaiMotion.ItemFadeOutSpec
                            ),
                            onClick = {
                                if (isSelectionMode) {
                                    if (session.id in selectedSessionIds) {
                                        selectedSessionIds.remove(session.id)
                                        if (selectedSessionIds.isEmpty()) isSelectionMode = false
                                    } else {
                                        selectedSessionIds.add(session.id)
                                    }
                                } else {
                                    if (searchQuery.trim().length >= 2) {
                                        searchMatchPreviews[session.id]?.messageId?.let { messageId ->
                                            viewModel.requestMessageNavigation(session.id, messageId)
                                        }
                                    }
                                    onSessionSelected(session.id)
                                }
                            },
                            onDelete = { if (!isGenerating) sessionToDelete = session },
                            onFavoriteToggle = { viewModel.toggleFavorite(session.id, !session.isFavorite) },
                            onDuplicate = { viewModel.duplicateSession(session.id) },
                            onRename = { sessionToRename = session },
                            onCopyAll = {
                                scope.launch {
                                    val text = viewModel.getFullChatText(session.id)
                                    clipboardManager.setText(AnnotatedString(text))
                                }
                            },
                            onShare = {
                                scope.launch {
                                    val markdown = viewModel.getSessionMarkdown(session.id)
                                    if (markdown.isNotBlank()) {
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, session.title)
                                            putExtra(Intent.EXTRA_TEXT, markdown)
                                        }
                                        context.startActivity(
                                            Intent.createChooser(shareIntent, "Share conversation")
                                        )
                                    }
                                }
                            },
                            onExportMarkdown = {
                                scope.launch {
                                    val markdown = viewModel.getSessionMarkdown(session.id)
                                    if (markdown.isBlank()) {
                                        snackbarHostState.showSnackbar("This conversation has no content to save.")
                                    } else {
                                        markdownExportPending = markdown
                                        markdownExportLauncher.launch(
                                            ConversationExportFormatter.fileName(session.title)
                                        )
                                    }
                                }
                            },
                            onExportArchive = {
                                scope.launch {
                                    val messages = viewModel.getSessionMessagesForExport(session.id)
                                    archiveExportPending = session to messages
                                    archiveExportLauncher.launch(
                                        ConversationExportFormatter.archiveFileName(session.title)
                                    )
                                }
                            },
                            onEnterSelectionMode = {
                                isSelectionMode = true
                                selectedSessionIds.add(session.id)
                            }
                        )
                    }
                }
            }

            sessionToDelete?.let { session ->
                AlertDialog(
                    onDismissRequest = { sessionToDelete = null },
                    icon = { Icon(AppIcons.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    title = { Text("Delete Chat?") },
                    text = { Text("This will permanently remove '${session.title}'.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                viewModel.deleteSession(session)
                                sessionToDelete = null
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Delete")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { sessionToDelete = null }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            if (showBulkDeleteConfirmation) {
                val selectedCount = sessions.count { it.id in selectedSessionIds }
                AlertDialog(
                    onDismissRequest = { showBulkDeleteConfirmation = false },
                    icon = { Icon(AppIcons.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    title = { Text("Delete selected chats?") },
                    text = {
                        Text(
                            "Permanently remove $selectedCount selected ${if (selectedCount == 1) "chat" else "chats"} and their attachments? This can't be undone."
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                val toDelete = sessions.filter { it.id in selectedSessionIds }
                                toDelete.forEach(viewModel::deleteSession)
                                showBulkDeleteConfirmation = false
                                isSelectionMode = false
                                selectedSessionIds.clear()
                            },
                            enabled = selectedCount > 0,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Delete $selectedCount")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showBulkDeleteConfirmation = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            sessionToRename?.let { session ->
                RenameSessionDialog(
                    initialTitle = session.title,
                    onDismiss = { sessionToRename = null },
                    onConfirm = { newTitle ->
                        viewModel.updateSessionTitle(session.id, newTitle)
                        sessionToRename = null
                    }
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            if (!isSelectionMode) {
                FabMenu(
                    isGenerating = isGenerating,
                    bottomSearchBar = bottomSearchBar,
                    workspaceEnabled = workspaceEnabled,
                    imageGenerationInProgress = localImageGeneration.isGenerating,
                    onOpenWorkspace = onNavigateToWorkspace,
                    onOpenImageGeneration = onNavigateToImageGeneration,
                    onImportConversationArchive = {
                        archiveImportLauncher.launch(
                            arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                        )
                    },
                    onNewSession = { isIncognito, preallocatedSessionId ->
                        viewModel.createNewSession(
                            isIncognito = isIncognito,
                            sessionId = preallocatedSessionId
                        ) { id ->
                            onSessionSelected(id)
                        }
                    }
                )
            }

            if (!isSelectionMode && bottomSearchBar) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .imePadding()
                        .zIndex(1f)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    SearchControlPill(
                        searchQuery = searchQuery,
                        onSearchQueryChange = { viewModel.setSearchQuery(it) },
                        sortOrder = sortOrder,
                        onSortOrderChange = { viewModel.setSortOrder(it) },
                        onSettingsClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            settingsSpinCount++
                            onNavigateToSettings()
                        },
                        settingsRotation = settingsRotation,
                        modifier = Modifier.fillMaxWidth(),
                        useNavigationPadding = false
                    )
                }
            }
        }
    }
}

@Composable
private fun IsolatesSectionHeader(
    title: String,
    count: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accentColor: Color,
    phaseOffsetDegrees: Float,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
    ) {
        RenaiPillIconBadge(
            icon = icon,
            contentDescription = null,
            size = 26.dp,
            iconSize = 14.dp,
            containerColor = accentColor.copy(alpha = 0.14f),
            iconTint = accentColor,
            borderWidth = 0.9.dp,
            baseAlpha = 0.16f,
            glowAlpha = 0.40f,
            phaseOffsetDegrees = phaseOffsetDegrees
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
            modifier = Modifier.renaiOrbitalBorder(
                isCircle = true,
                borderWidth = 0.85.dp,
                baseAlpha = 0.12f,
                glowAlpha = 0.28f,
                phaseOffsetDegrees = phaseOffsetDegrees + 90f
            )
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}
