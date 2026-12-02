package com.birkneo.Renai.ui.chat

import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.birkneo.Renai.data.database.ChatDatabase
import com.birkneo.Renai.ui.mascot.DreadmireAnimationState
import com.birkneo.Renai.ui.mascot.DreadmireAvatarBadge
import com.birkneo.Renai.ui.mascot.DreadmireSprite
import com.birkneo.Renai.ui.settings.components.SettingsLayoutGuard
import com.birkneo.Renai.ui.settings.components.SettingsSection
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiMotion
import com.birkneo.Renai.ui.theme.RenaiSharedKeys
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import com.birkneo.Renai.ui.theme.renaiSharedCapsuleBounds
import com.birkneo.Renai.ui.theme.renaiSkipToLookaheadSize
import com.birkneo.Renai.ui.theme.renaiStaggeredCapsuleEntrance
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatSettingsScreen(
    sessionId: String,
    viewModel: ChatViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val chatDao = remember { ChatDatabase.getDatabase(context).chatDao() }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val session by viewModel.getSessionFlow(sessionId).collectAsStateWithLifecycle(initialValue = null)
    val activeLtmFacts by viewModel.getActiveLtmFactsFlow(sessionId).collectAsStateWithLifecycle(initialValue = emptyList())
    val isIncognito = session?.isIncognito ?: false

    var personaOverride by remember { mutableStateOf<String?>(null) }

    val persona = personaOverride ?: session?.persona ?: ""
    val sessionMemory = remember(activeLtmFacts, session?.longTermMemory) {
        if (activeLtmFacts.isNotEmpty()) {
            activeLtmFacts.joinToString("\n") { it.toTaggedLine() }
        } else {
            session?.longTermMemory
        }
    }
    val chatPictureUri = session?.imageUri
    val backgroundUri = session?.backgroundUri

    var messageCount by remember { mutableIntStateOf(0) }
    var tokenEstimate by remember { mutableIntStateOf(0) }

    var memoryToEdit by remember { mutableStateOf<String?>(null) }
    var memoryToEditIndex by remember { mutableIntStateOf(-1) }
    var showAddMemoryDialog by remember { mutableStateOf(false) }

    val isCompressing by viewModel.isCompressingContext.collectAsState()

    // Isolate Localized Expansion States
    var sessionModeExpanded by remember { mutableStateOf(false) }
    var reasoningExpanded by remember { mutableStateOf(false) }
    var appearanceExpanded by remember { mutableStateOf(false) }
    var personaExpanded by remember { mutableStateOf(false) }
    var contextExpanded by remember { mutableStateOf(true) }

    val memoryItems = remember(activeLtmFacts, sessionMemory) {
        if (activeLtmFacts.isNotEmpty()) {
            activeLtmFacts.map { it.toTaggedLine() }
        } else if (sessionMemory.isNullOrBlank()) {
            emptyList()
        } else {
            com.birkneo.Renai.ai.LtmConsolidator.splitIntoAtomicFragments(sessionMemory)
        }
    }

    LaunchedEffect(sessionId, session, isCompressing) {
        if (!isCompressing) {
            val texts = if (isIncognito) {
                viewModel.dbMessages.value.map { it.text }
            } else {
                chatDao.getRecentMessagesForSession(sessionId, 1000).map { it.text }
            }
            messageCount = texts.size
            tokenEstimate = texts.sumOf { viewModel.estimateTokens(it) }
        }
    }

    val pictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            viewModel.updateSessionImage(sessionId, it.toString()) { message ->
                scope.launch { snackbarHostState.showSnackbar(message) }
            }
        }
    }

    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            viewModel.updateSessionBackground(sessionId, it.toString()) { message ->
                scope.launch { snackbarHostState.showSnackbar(message) }
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            // 1. Scrollable Content - Extends to top
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header Space (Status Bar + Header Height + Gap)
                item(key = "header_spacer") { Spacer(modifier = Modifier.statusBarsPadding().height(84.dp)) }

                // Session Mode Section
                item(key = "session_mode_section") {
                    SettingsSection(
                        icon = AppIcons.Palette,
                        title = "Session Mode & Visibility",
                        expanded = sessionModeExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            sessionModeExpanded = !sessionModeExpanded
                        },
                        modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 0)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Incognito Mode", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = if (isIncognito) "Chat history is volatile and will be wiped on exit."
                                    else "Chat history is persisted in secure storage.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                            Switch(
                                checked = !isIncognito,
                                onCheckedChange = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    viewModel.toggleIncognito(sessionId, !it)
                                }
                            )
                        }
                    }
                }

                // Appearance Section
                item(key = "appearance_section") {
                    SettingsSection(
                        icon = AppIcons.Edit,
                        title = "Appearance",
                        expanded = appearanceExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            appearanceExpanded = !appearanceExpanded
                        },
                        modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 1)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                if (chatPictureUri != null) {
                                    Box(
                                        modifier = Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AsyncImage(model = chatPictureUri, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    }
                                } else {
                                    DreadmireAvatarBadge(
                                        state = if (isCompressing) DreadmireAnimationState.THINKING else DreadmireAnimationState.WAVING,
                                        size = 64.dp,
                                        cropFocusUpperBody = false
                                    )
                                }
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Chat Picture", style = MaterialTheme.typography.titleSmall)
                                    Text("Visible on the home screen", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                                }
                                Button(
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        pictureLauncher.launch("image/*")
                                    },
                                    shape = RoundedCornerShape(24.dp),
                                    modifier = Modifier.renaiElasticPress(0.94f)
                                ) { Text("Change") }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (backgroundUri != null) {
                                        AsyncImage(model = backgroundUri, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    } else {
                                        Icon(AppIcons.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                    }
                                }
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Chat Background", style = MaterialTheme.typography.titleSmall)
                                    Text("Personalize the chat window", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                                }
                                Button(
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        backgroundLauncher.launch("image/*")
                                    },
                                    shape = RoundedCornerShape(24.dp),
                                    modifier = Modifier.renaiElasticPress(0.94f)
                                ) { Text("Set") }
                            }
                        }
                    }
                }

                // Persona Section
                item(key = "persona_section") {
                    SettingsSection(
                        icon = AppIcons.Psychology,
                        title = "Persona & Instructions",
                        expanded = personaExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            personaExpanded = !personaExpanded
                        },
                        modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 2)
                    ) {
                        OutlinedTextField(
                            value = persona,
                            onValueChange = {
                                personaOverride = it
                                viewModel.updateSessionPersona(sessionId, it)
                            },
                            label = { Text("Custom Instructions") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 3,
                            maxLines = 5,
                            shape = RoundedCornerShape(24.dp)
                        )
                    }
                }

                // Memory Section Title & Stats
                item(key = "context_stats_section") {
                    SettingsSection(
                        icon = AppIcons.Storage,
                        title = "Context & Stats",
                        expanded = contextExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            contextExpanded = !contextExpanded
                        },
                        modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 3)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("Messages", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                    Text("$messageCount", style = MaterialTheme.typography.titleMedium)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Raw History", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                    Text("$tokenEstimate", style = MaterialTheme.typography.titleMedium)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("LTM Anchor", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                    val anchorTokens = viewModel.estimateTokens(sessionMemory ?: "")
                                    Text("$anchorTokens", style = MaterialTheme.typography.titleMedium)
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            Text(text = "Long-Term Memory", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }

                // Flattened Memory Items
                if (memoryItems.isEmpty()) {
                    item(key = "empty_memory") {
                        Text(
                            "No long-term context stored yet. Tap '+ Add Fact' to pin a rule or 'Consolidate' to extract facts from chat.",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                } else {
                    itemsIndexed(memoryItems, key = { index, item -> "mem_${index}_${item.hashCode()}" }) { index, item ->
                        val tagMatch = Regex("^(\\[[A-Z]+])\\s*(.*)").find(item)
                        val badgeTag = tagMatch?.groupValues?.getOrNull(1)
                        val bodyText = tagMatch?.groupValues?.getOrNull(2)?.ifBlank { item } ?: item

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp)
                                .renaiStaggeredCapsuleEntrance(index = 4 + index.coerceAtMost(6))
                                .animateItem(
                                    fadeInSpec = RenaiMotion.ItemFadeInSpec,
                                    placementSpec = RenaiMotion.ItemPlacementSpring,
                                    fadeOutSpec = RenaiMotion.ItemFadeOutSpec
                                ),
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            tonalElevation = 1.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (badgeTag != null) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                        modifier = Modifier.padding(end = 8.dp)
                                    ) {
                                        Text(
                                            text = badgeTag.removePrefix("[").removeSuffix("]"),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = bodyText,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall
                                )
                                IconButton(
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        memoryToEdit = item; memoryToEditIndex = index
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(AppIcons.Edit, contentDescription = "Edit", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                }
                                IconButton(
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        val newList = memoryItems.toMutableList().apply { removeAt(index) }
                                        viewModel.updateSessionMemory(sessionId, if (newList.isEmpty()) null else newList.joinToString("\n"))
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(AppIcons.Delete, contentDescription = "Delete", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }

                // Memory Actions
                item(key = "memory_actions") {
                    SettingsLayoutGuard(visible = !isCompressing) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isCompressing) {
                                DreadmireSprite(
                                    state = DreadmireAnimationState.THINKING,
                                    modifier = Modifier.size(26.dp),
                                    cropFocusUpperBody = true
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Consolidating memory...", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            } else {
                                TextButton(onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    showAddMemoryDialog = true
                                }) {
                                    Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Add Fact")
                                }
                                TextButton(onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    viewModel.generateLongTermMemory(sessionId)
                                }) {
                                    Icon(AppIcons.Welcome, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Consolidate")
                                }
                            }
                            if (sessionMemory != null && !isCompressing) {
                                TextButton(
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        viewModel.clearChatMemory(sessionId)
                                    },
                                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                                ) {
                                    Icon(AppIcons.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Clear")
                                }
                            }
                        }
                    }
                }
            }

            if (showAddMemoryDialog) {
                EditMemoryDialog(
                    initialText = "[PREF] ",
                    onDismiss = { showAddMemoryDialog = false },
                    onConfirm = { addedText: String ->
                        if (addedText.isNotBlank()) {
                            val updatedList = memoryItems + addedText.trim()
                            viewModel.updateSessionMemory(sessionId, updatedList.joinToString("\n"))
                        }
                        showAddMemoryDialog = false
                    }
                )
            }

            if (memoryToEdit != null) {
                val initialText = memoryToEdit!!
                EditMemoryDialog(
                    initialText = initialText,
                    onDismiss = { memoryToEdit = null; memoryToEditIndex = -1 },
                    onConfirm = { updatedText: String ->
                        val newList = memoryItems.toMutableList().apply {
                            if (memoryToEditIndex in indices) set(memoryToEditIndex, updatedText)
                        }
                        viewModel.updateSessionMemory(sessionId, newList.joinToString("\n"))
                        memoryToEdit = null; memoryToEditIndex = -1
                    }
                )
            }

            // 2. Floating Header Capsule (morphs directly from ChatScreen's Right Control Island!)
            Surface(
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(16.dp)
                    .align(Alignment.TopStart)
                    .renaiSharedCapsuleBounds(
                        key = RenaiSharedKeys.chatSettingsIsland(sessionId),
                        clipCornerRadius = 28.dp,
                        zIndexInOverlay = 3f
                    )
                    .renaiOrbitalBorder(
                        isPill = true,
                        borderWidth = 1.1.dp,
                        baseAlpha = 0.16f,
                        glowAlpha = 0.40f
                    ),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                tonalElevation = 2.dp
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .renaiSkipToLookaheadSize()
                        .padding(start = 8.dp, end = 16.dp, top = 7.dp, bottom = 7.dp)
                ) {
                    Surface(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onBack()
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.8f),
                        modifier = Modifier
                            .size(36.dp)
                            .renaiElasticPress(0.88f)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Chat Settings",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Clip
                    )
                }
            }
        }
    }
}

@Composable
fun EditMemoryDialog(initialText: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Memory Snippet") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp)
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                shape = RoundedCornerShape(24.dp)
            ) { Text("Update") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(24.dp)
            ) { Text("Cancel") }
        }
    )
}
