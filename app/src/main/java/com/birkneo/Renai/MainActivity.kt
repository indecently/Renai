package com.birkneo.Renai

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.birkneo.Renai.ai.ModelPersistenceService
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.data.parseExternalShare
import com.birkneo.Renai.util.AppLockLifecyclePolicy
import com.birkneo.Renai.service.RenaiAssistantTileService
import com.birkneo.Renai.ui.assistant.AssistantOverlaySheet
import com.birkneo.Renai.ui.chat.ChatScreen
import com.birkneo.Renai.ui.chat.ChatSettingsScreen
import com.birkneo.Renai.ui.chat.ChatViewModel
import com.birkneo.Renai.ui.chat.closeSession
import com.birkneo.Renai.ui.chat.discardActiveRecording
import com.birkneo.Renai.ui.chat.selectSession
import com.birkneo.Renai.ui.chat.createNewSession
import com.birkneo.Renai.ui.chat.endVoiceCall
import com.birkneo.Renai.ui.components.AppBootLoadingScreen
import com.birkneo.Renai.ui.components.GlobalLoadingOverlay
import com.birkneo.Renai.ui.components.LockScreen
import com.birkneo.Renai.ui.isolates.IsolatesScreen
import com.birkneo.Renai.ui.images.ImageGenerationScreen
import com.birkneo.Renai.ui.navigation.Screen
import com.birkneo.Renai.ui.onboarding.OnboardingScreen
import com.birkneo.Renai.ui.settings.DeveloperScreen
import com.birkneo.Renai.ui.settings.SettingsScreen
import com.birkneo.Renai.ui.startup.AppStartupPhase
import com.birkneo.Renai.ui.startup.StartupUiTarget
import com.birkneo.Renai.ui.theme.LocalGemmaChatTheme
import com.birkneo.Renai.ui.theme.LocalRenaiInferenceActive
import com.birkneo.Renai.ui.theme.LocalRenaiSharedTransitionScope
import com.birkneo.Renai.ui.theme.RenaiMotion
import com.birkneo.Renai.ui.voice.VoiceCallScreen
import com.birkneo.Renai.ui.workspace.WorkspaceScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val intentFlow = MutableStateFlow<Intent?>(null)
    private val _assistantIntentConsumed = MutableStateFlow(false)
    private val lockTimeoutHandler = Handler(Looper.getMainLooper())
    private var activeChatViewModel: ChatViewModel? = null
    private var appScreenLockEnabled = false
    private var backgroundedAtElapsedRealtime: Long? = null
    private val relockAfterBackground = Runnable {
        relockForBackground()
    }

    private fun relockForBackground() {
        val viewModel = activeChatViewModel ?: return
        viewModel.setUnlocked(false)
        if (viewModel.isTransientUnlock.value) {
            viewModel.closeSession()
            viewModel.setTransientUnlock(false)
        }
    }

    override fun onStart() {
        super.onStart()
        lockTimeoutHandler.removeCallbacks(relockAfterBackground)
        val backgroundedAt = backgroundedAtElapsedRealtime
        backgroundedAtElapsedRealtime = null
        if (AppLockLifecyclePolicy.shouldRelock(backgroundedAt, SystemClock.elapsedRealtime())) {
            relockForBackground()
        }
    }

    override fun onPause() {
        if (appScreenLockEnabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations || isFinishing) return
        val backgroundedAt = SystemClock.elapsedRealtime()
        backgroundedAtElapsedRealtime = backgroundedAt
        lockTimeoutHandler.postDelayed(
            relockAfterBackground,
            AppLockLifecyclePolicy.BACKGROUND_GRACE_PERIOD_MILLIS
        )
    }

    override fun onDestroy() {
        lockTimeoutHandler.removeCallbacks(relockAfterBackground)
        activeChatViewModel = null
        super.onDestroy()
    }

    // OPTIMIZATION: Memory Pressure Watchdog
    // Automatically flushes caches if the system is low on RAM to prevent OOM
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        GemmaContainer.getDebugBridgeOrNull()?.emit("lifecycle", "trim_memory", "onTrimMemory(level=$level)")
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL) {
            val inference = GemmaContainer.getGemmaInference(applicationContext)
            if (!inference.isConversationActive()) {
                // Non-destructive cleanup: only flush if not actively chatting
                inference.cleanupMediaCache()
                com.birkneo.Renai.ui.mascot.DreadmireSpriteSheetCache.trimMemory()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        _assistantIntentConsumed.value = false // Every incoming entry intent must be processed.
        intentFlow.value = intent
    }

    private fun isAssistantRelatedIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        return intent.action == Intent.ACTION_ASSIST ||
            intent.action == Intent.ACTION_VOICE_COMMAND ||
            intent.action == "android.intent.action.ASSISTANT" ||
            intent.getBooleanExtra(RenaiAssistantTileService.EXTRA_SHOW_ASSISTANT_OVERLAY, false) ||
            !intent.getStringExtra(ModelPersistenceService.EXTRA_ASSISTANT_HANDOFF_SESSION_ID).isNullOrBlank()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (isAssistantRelatedIntent(intent)) {
            _assistantIntentConsumed.value = false
        }
        intentFlow.value = intent

        setContent {
            LocalGemmaChatTheme {
                val viewModel: ChatViewModel = viewModel()
                activeChatViewModel = viewModel

                // OPTIMIZATION: Root-level state observation is minimized.
                // modelStatus is now observed internally by GlobalLoadingOverlay.
                val isUnlocked by viewModel.isUnlocked.collectAsState()
                val isTransientUnlock by viewModel.isTransientUnlock.collectAsState()

                val context = androidx.compose.ui.platform.LocalContext.current
                val settingsManager = remember { GemmaContainer.getSettingsManager(context) }
                val lockEnabled by settingsManager.appLockEnabled
                    .map<Boolean, Boolean?> { it }
                    .collectAsState(initial = null)
                appScreenLockEnabled = lockEnabled == true

                val currentIntent by intentFlow.collectAsState()
                val isIntentConsumed by _assistantIntentConsumed.collectAsState()

                // Digital Assistant Trigger Logic - MOVE UP to ensure state is set before UI evaluation
                LaunchedEffect(currentIntent) {
                    if (isAssistantRelatedIntent(currentIntent)) {
                        viewModel.setTransientUnlock(true)
                    }
                }

                val isLockedState = lockEnabled == true && !isUnlocked && !isTransientUnlock
                val startupPhase by remember(viewModel) {
                    viewModel.startupState.map { it.phase }.distinctUntilChanged()
                }.collectAsState(initial = AppStartupPhase.INITIALIZING_SYSTEM)

                LaunchedEffect(startupPhase) {
                    if (startupPhase == AppStartupPhase.STABILIZING) {
                        repeat(2) { withFrameNanos { } }
                        viewModel.notifyPostModelFramesSettled()
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    if (lockEnabled != null) {
                        CompositionLocalProvider(
                            LocalRenaiInferenceActive provides (startupPhase == AppStartupPhase.LOADING_MODEL)
                        ) {
                            AnimatedContent(
                                targetState = isLockedState,
                                transitionSpec = {
                                    (fadeIn(tween(300, easing = RenaiMotion.ExpressiveSpatialEasing)) +
                                        scaleIn(
                                            initialScale = 0.92f,
                                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 340f)
                                        )) togetherWith
                                        (scaleOut(
                                            targetScale = 1.06f,
                                            animationSpec = spring(dampingRatio = 0.85f, stiffness = 380f)
                                        ) + fadeOut(tween(220)))
                                },
                                label = "LockToAppMorph"
                            ) { locked ->
                                if (locked) {
                                    LaunchedEffect(Unit) {
                                        repeat(3) { withFrameNanos { } }
                                        viewModel.notifyStartupUiSettled(StartupUiTarget.LOCK_SCREEN)
                                    }
                                    LockScreen(
                                        onUnlock = { viewModel.verifyAndUnlock(it) },
                                        getRetryRemainingMillis = { viewModel.getAppLockRetryRemainingMillis() },
                                        onIncognitoChat = { viewModel.triggerIncognitoChat() }
                                    )
                                } else {
                                    MainApp(
                                        viewModel = viewModel,
                                        intent = currentIntent,
                                        isIntentConsumed = isIntentConsumed,
                                        onIntentConsumed = { _assistantIntentConsumed.value = true }
                                    )
                                }
                            }
                        }
                    }
                    GlobalLoadingOverlay(
                        statusFlow = viewModel.modelStatus,
                        startupStateFlow = viewModel.startupState
                    )
                    AppBootLoadingScreen(
                        startupStateFlow = viewModel.startupState
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MainApp(
    viewModel: ChatViewModel,
    intent: Intent? = null,
    isIntentConsumed: Boolean = false,
    onIntentConsumed: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val view = LocalView.current
    val settingsManager = remember { GemmaContainer.getSettingsManager(context) }
    val assistantManager = remember { GemmaContainer.getAssistantInferenceManager(context) }
    val scope = rememberCoroutineScope()

    val onboardingCompleted by settingsManager.onboardingCompleted.collectAsState(initial = null)
    val modelPathFlow = settingsManager.modelPath.collectAsState(initial = "")
    val modelPath = modelPathFlow.value

    val isGenerating by viewModel.isGenerating.collectAsState()
    val isTransientUnlock by viewModel.isTransientUnlock.collectAsState()
    val pendingIncognitoChat by viewModel.pendingIncognitoChat.collectAsState()
    val isInAppOverlayVisible by assistantManager.isInAppOverlayVisible.collectAsState()

    // Determine starting screen based on persistent state
    val startScreen = remember(onboardingCompleted, modelPath) {
        if (onboardingCompleted == false && (modelPath == null || modelPath.isEmpty())) {
            Screen.Onboarding
        } else {
            Screen.Isolates
        }
    }

    if (onboardingCompleted == null) {
        return
    }

    val backStack = rememberNavBackStack(startScreen)
    LaunchedEffect(startScreen) {
        repeat(3) { withFrameNanos { } }
        viewModel.notifyStartupUiSettled(StartupUiTarget.MAIN_APP)
    }
    val debugBridge = remember { GemmaContainer.getDebugBridge(context) }
    androidx.compose.runtime.DisposableEffect(viewModel, backStack) {
        val componentActivity = context as? ComponentActivity
        if (componentActivity != null) {
            com.birkneo.Renai.debug.DebugHostBinder.attach(
                activity = componentActivity,
                viewModel = viewModel,
                navigateToRoute = { route, sessionId ->
                    val resolvedSessionId = sessionId?.takeIf { it.isNotBlank() } ?: viewModel.currentSessionId
                    val target: Screen? = when (route.lowercase(java.util.Locale.ROOT)) {
                        "isolates" -> Screen.Isolates
                        "chat" -> resolvedSessionId?.let { Screen.Chat(it) }
                        "settings" -> Screen.Settings
                        "chatsettings" -> resolvedSessionId?.let { Screen.ChatSettings(it) }
                        "onboarding" -> Screen.Onboarding
                        "developer" -> Screen.Developer
                        "workspace" -> Screen.Workspace
                        "imagegeneration" -> Screen.ImageGeneration
                        "voicecall" -> resolvedSessionId?.let { Screen.VoiceCall(it) }
                        else -> null
                    }
                    if (target != null) {
                        if (target is Screen.Chat) viewModel.selectSession(target.sessionId)
                        backStack.add(target)
                        true
                    } else false
                },
                navigateBack = {
                    if (backStack.size > 1) {
                        backStack.removeAt(backStack.lastIndex)
                        true
                    } else false
                },
                currentRouteProvider = { backStack.lastOrNull()?.toString() ?: "Unknown" },
                setUnlockedProvider = { unlocked -> viewModel.setUnlocked(unlocked) }
            )
        }
        onDispose { }
    }

    // Digital Assistant Overlay & Handoff Trigger Logic
    LaunchedEffect(intent, isIntentConsumed, onboardingCompleted, modelPath) {
        if (intent != null && !isIntentConsumed) {
            val handoffSessionId = intent.getStringExtra(ModelPersistenceService.EXTRA_ASSISTANT_HANDOFF_SESSION_ID)
            val showOverlay = intent.getBooleanExtra(RenaiAssistantTileService.EXTRA_SHOW_ASSISTANT_OVERLAY, false) ||
                intent.action == Intent.ACTION_ASSIST ||
                intent.action == Intent.ACTION_VOICE_COMMAND ||
                intent.action == "android.intent.action.ASSISTANT"

            if (!handoffSessionId.isNullOrBlank()) {
                onIntentConsumed()
                assistantManager.hideInAppOverlay()
                val currentChat = backStack.lastOrNull() as? Screen.Chat
                if (currentChat?.sessionId != handoffSessionId) {
                    backStack.add(Screen.Chat(sessionId = handoffSessionId))
                }
            } else if (showOverlay) {
                onIntentConsumed()
                val activeVoiceService = com.birkneo.Renai.service.GemmaAssistantService.activeInstance
                if (activeVoiceService != null) {
                    val shown = runCatching {
                        activeVoiceService.showSession(
                            Bundle(),
                            android.service.voice.VoiceInteractionSession.SHOW_WITH_ASSIST or android.service.voice.VoiceInteractionSession.SHOW_WITH_SCREENSHOT
                        )
                    }.isSuccess
                    if (shown) return@LaunchedEffect
                }
                assistantManager.showInAppOverlay()
            } else {
                val sharedImageUri = intent.getParcelableExtra(
                    Intent.EXTRA_STREAM,
                    android.net.Uri::class.java
                )?.toString()
                val sharedContent = parseExternalShare(
                    action = intent.action,
                    mimeType = intent.type,
                    sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT),
                    subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT),
                    streamUri = sharedImageUri
                ) ?: return@LaunchedEffect

                // Keep the share pending while first-run setup is incomplete; the effect reruns
                // when onboarding or model setup changes, without losing the incoming payload.
                if (onboardingCompleted == false && modelPath.isNullOrEmpty()) return@LaunchedEffect

                onIntentConsumed()
                assistantManager.hideInAppOverlay()
                viewModel.createNewSession(title = "Shared content") { sessionId ->
                    viewModel.prepareExternalShare(sessionId, sharedContent)
                    backStack.add(Screen.Chat(sessionId = sessionId))
                }
            }
        }
    }

    LaunchedEffect(pendingIncognitoChat) {
        if (pendingIncognitoChat) {
            viewModel.createNewSession(isIncognito = true) { sessionId ->
                viewModel.consumeIncognitoChat()
                backStack.add(Screen.Chat(sessionId = sessionId))
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        SharedTransitionLayout(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            CompositionLocalProvider(LocalRenaiSharedTransitionScope provides this) {
                NavDisplay(
                    backStack = backStack,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    sharedTransitionScope = this@SharedTransitionLayout,
                    transitionSpec = RenaiMotion.forwardTransitionSpec(),
                    popTransitionSpec = RenaiMotion.popTransitionSpec(),
                    predictivePopTransitionSpec = RenaiMotion.predictivePopTransitionSpec(),
                    onBack = {
                        if (isInAppOverlayVisible) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            assistantManager.hideInAppOverlay()
                        } else if (!isGenerating && backStack.size > 1) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            // Digital Assistant transient state handling
                            if (isTransientUnlock && backStack.size == 2 && backStack.last() is Screen.Chat) {
                                viewModel.closeSession((backStack.last() as? Screen.Chat)?.sessionId) // HARD WIPE ephemeral assistant session
                                viewModel.setTransientUnlock(false)
                                backStack.removeAt(backStack.size - 1) // FIX: Remove screen to avoid Ghost Chat
                            } else {
                                // Regular back navigation - if leaving chat, close session to ensure cleanup
                                val currentScreen = backStack.last()
                                if (currentScreen is Screen.Chat) {
                                    viewModel.closeSession(currentScreen.sessionId)
                                    val previousChat = backStack.getOrNull(backStack.lastIndex - 1) as? Screen.Chat
                                    if (previousChat != null) viewModel.selectSession(previousChat.sessionId)
                                } else if (currentScreen is Screen.VoiceCall) {
                                    viewModel.endVoiceCall()
                                }
                                backStack.removeAt(backStack.size - 1)
                            }
                        } else if (backStack.size > 1 && backStack.last() is Screen.VoiceCall) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            viewModel.endVoiceCall()
                            backStack.removeAt(backStack.size - 1)
                        }
                    }
                ) { key ->
                    when (key) {
                        is Screen.Onboarding -> NavEntry(key) {
                            OnboardingScreen(
                                viewModel = viewModel,
                                onComplete = {
                                    scope.launch {
                                        settingsManager.setOnboardingCompleted(true)
                                        viewModel.setUnlocked(true) // Auto-unlock on first setup
                                        // Replace current screen with Isolates
                                        backStack.removeAt(backStack.size - 1)
                                        backStack.add(Screen.Isolates)
                                    }
                                }
                            )
                        }
                        is Screen.Isolates -> NavEntry(key = key) {
                            IsolatesScreen(
                                viewModel = viewModel,
                                onSessionSelected = { id ->
                                    if (!isGenerating && (backStack.last() as? Screen.Chat)?.sessionId != id) {
                                        backStack.add(Screen.Chat(sessionId = id))
                                    }
                                },
                                onNavigateToSettings = {
                                    if (!isGenerating && backStack.last() !is Screen.Settings) {
                                        backStack.add(Screen.Settings)
                                    }
                                },
                                onNavigateToWorkspace = {
                                    if (!isGenerating && backStack.last() !is Screen.Workspace) {
                                        backStack.add(Screen.Workspace)
                                    }
                                },
                                onNavigateToImageGeneration = {
                                    if (!isGenerating && backStack.last() !is Screen.ImageGeneration) {
                                        backStack.add(Screen.ImageGeneration)
                                    }
                                }
                            )
                        }
                        is Screen.Chat -> NavEntry(key = key) {
                            ChatScreen(
                                viewModel = viewModel,
                                sessionId = key.sessionId,
                                onNavigateToSettings = {
                                    if (backStack.last() !is Screen.ChatSettings) {
                                        viewModel.discardActiveRecording()
                                        backStack.add(Screen.ChatSettings(sessionId = key.sessionId))
                                    }
                                },
                                onNavigateToVoiceCall = {
                                    if (backStack.last() !is Screen.VoiceCall) {
                                        viewModel.discardActiveRecording()
                                        backStack.add(Screen.VoiceCall(sessionId = key.sessionId))
                                    }
                                },
                                onBranchSession = { branchedSessionId, respondToMessageId ->
                                    if (!isGenerating && backStack.last() == key) {
                                        backStack.add(
                                            Screen.Chat(
                                                sessionId = branchedSessionId,
                                                respondToMessageId = respondToMessageId
                                            )
                                        )
                                    }
                                },
                                respondToMessageId = key.respondToMessageId
                            )
                        }
                        is Screen.VoiceCall -> NavEntry(
                            key = key,
                            metadata = RenaiMotion.voiceCallBloomTransitionSpec<NavKey>()
                        ) {
                            VoiceCallScreen(
                                sessionId = key.sessionId,
                                viewModel = viewModel,
                                onEndCall = {
                                    if (backStack.size > 1 && backStack.last() is Screen.VoiceCall) {
                                        backStack.removeAt(backStack.size - 1)
                                    }
                                }
                            )
                        }
                        is Screen.ChatSettings -> NavEntry(
                            key = key,
                            metadata = RenaiMotion.settingsSheetTransitionSpec<NavKey>()
                        ) {
                            ChatSettingsScreen(
                                sessionId = key.sessionId,
                                viewModel = viewModel,
                                onBack = {
                                    if (backStack.size > 1) {
                                        backStack.removeAt(backStack.size - 1)
                                    }
                                }
                            )
                        }
                        is Screen.Settings -> NavEntry(
                            key = key,
                            metadata = RenaiMotion.settingsSheetTransitionSpec<NavKey>()
                        ) {
                            SettingsScreen(
                                viewModel = viewModel,
                                onBack = {
                                    if (backStack.size > 1) {
                                        backStack.removeAt(backStack.size - 1)
                                    }
                                },
                                onNavigateToDeveloper = {
                                    if (!isGenerating && backStack.last() !is Screen.Developer) {
                                        backStack.add(Screen.Developer)
                                    }
                                }
                            )
                        }
                        is Screen.Developer -> NavEntry(
                            key = key,
                            metadata = RenaiMotion.settingsSheetTransitionSpec<NavKey>()
                        ) {
                            DeveloperScreen(
                                viewModel = viewModel,
                                onBack = {
                                    if (backStack.size > 1) {
                                        backStack.removeAt(backStack.size - 1)
                                    }
                                }
                            )
                        }
                        is Screen.Workspace -> NavEntry(key = key) {
                            WorkspaceScreen(
                                viewModel = viewModel,
                                onBack = {
                                    if (backStack.size > 1) {
                                        backStack.removeAt(backStack.size - 1)
                                    }
                                }
                            )
                        }
                        is Screen.ImageGeneration -> NavEntry(key = key) {
                            ImageGenerationScreen(
                                viewModel = viewModel,
                                onBack = {
                                    if (backStack.size > 1) {
                                        backStack.removeAt(backStack.size - 1)
                                    }
                                }
                            )
                        }
                        else -> NavEntry(key) { }
                    }
                }
            }
        }

        // Floating Digital Assistant Overlay (when triggered in-app or via Quick Settings Tile fallback)
        AnimatedVisibility(
            visible = isInAppOverlayVisible,
            enter = fadeIn(tween(200)) + slideInVertically(
                initialOffsetY = { it / 6 },
                animationSpec = spring(dampingRatio = 0.80f, stiffness = 360f)
            ),
            exit = fadeOut(tween(160)) + slideOutVertically(
                targetOffsetY = { it / 6 },
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 380f)
            )
        ) {
            AssistantOverlaySheet(
                manager = assistantManager,
                onDismissOverlay = {
                    assistantManager.hideInAppOverlay()
                },
                onOpenInFullChat = { sessionId ->
                    assistantManager.hideInAppOverlay()
                    val currentChat = backStack.lastOrNull() as? Screen.Chat
                    if (currentChat?.sessionId != sessionId) {
                        backStack.add(Screen.Chat(sessionId = sessionId))
                    }
                }
            )
        }

        debugBridge.OverlayHost(
            currentRoute = backStack.lastOrNull()?.toString() ?: "Unknown"
        )
    }
}
