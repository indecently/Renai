package com.birkneo.Renai.ui.settings

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.ui.chat.ChatViewModel
import com.birkneo.Renai.ui.personalization.model.PersonalizationConfig
import com.birkneo.Renai.ui.settings.sections.*
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiSharedKeys
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import com.birkneo.Renai.ui.theme.renaiSharedCapsuleBounds
import com.birkneo.Renai.ui.theme.renaiSkipToLookaheadSize
import com.birkneo.Renai.ui.theme.renaiStaggeredCapsuleEntrance
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    onNavigateToDeveloper: () -> Unit = {}
) {
    val context = LocalContext.current
    val view = LocalView.current
    val settingsManager = remember { GemmaContainer.getSettingsManager(context) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val modelPath by settingsManager.modelPath.collectAsState(initial = "")
    val homeWallpaperPath by settingsManager.homeWallpaperPath.collectAsState(initial = null)
    val personalizationConfig by settingsManager.personalizationConfig.collectAsState(initial = PersonalizationConfig())
    val bottomSearchBar by settingsManager.bottomSearchBar.collectAsState(initial = false)
    val modelStatus by viewModel.modelStatus.collectAsState()
    val localImageGenerationState by viewModel.localImageGenerationState.collectAsState()

    val lockEnabled by settingsManager.appLockEnabled.collectAsState(initial = false)
    val lockPassword by settingsManager.appLockPassword.collectAsState(initial = "")
    val webBrowsingEnabled by settingsManager.webBrowsingEnabled.collectAsState(initial = false)
    val maxWebTokens by settingsManager.maxWebTokens.collectAsState(initial = 800)

    // Isolate Localized Expansion States
    var securityExpanded by remember { mutableStateOf(false) }
    var modelExpanded by remember { mutableStateOf(false) }
    var hfExpanded by remember { mutableStateOf(false) }
    var localImageGenerationExpanded by remember { mutableStateOf(false) }
    var voiceTtsExpanded by remember { mutableStateOf(false) }
    var webBrowsingExpanded by remember { mutableStateOf(false) }
    var wallpaperExpanded by remember { mutableStateOf(false) }
    var aboutExpanded by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Spacer(modifier = Modifier.statusBarsPadding().height(84.dp))

                Box(modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 0)) {
                    SecuritySection(
                        settingsManager = settingsManager,
                        scope = scope,
                        expanded = securityExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            securityExpanded = !securityExpanded
                        },
                        lockEnabled = lockEnabled,
                        lockPassword = lockPassword
                    )
                }

                Box(modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 1)) {
                    ModelSection(
                        viewModel = viewModel,
                        settingsManager = settingsManager,
                        scope = scope,
                        expanded = modelExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            modelExpanded = !modelExpanded
                        },
                        modelPath = modelPath,
                        modelStatus = modelStatus
                    )
                }

                Box(modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 2)) {
                    HuggingFaceSection(
                        viewModel = viewModel,
                        expanded = hfExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            hfExpanded = !hfExpanded
                        },
                        activeModelPath = modelPath,
                        modelStatus = modelStatus
                    )
                }

                Box(modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 3)) {
                    LocalImageGenerationSection(
                        viewModel = viewModel,
                        state = localImageGenerationState,
                        expanded = localImageGenerationExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            localImageGenerationExpanded = !localImageGenerationExpanded
                        }
                    )
                }

                Box(modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 4)) {
                    VoiceTtsSection(
                        viewModel = viewModel,
                        settingsManager = settingsManager,
                        scope = scope,
                        expanded = voiceTtsExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            voiceTtsExpanded = !voiceTtsExpanded
                        }
                    )
                }

                Box(modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 5)) {
                    WebBrowsingSection(
                        viewModel = viewModel,
                        settingsManager = settingsManager,
                        scope = scope,
                        expanded = webBrowsingExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            webBrowsingExpanded = !webBrowsingExpanded
                        },
                        webBrowsingEnabled = webBrowsingEnabled,
                        maxWebTokens = maxWebTokens
                    )
                }

                Box(modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 6)) {
                    AppearanceSection(
                        settingsManager = settingsManager,
                        scope = scope,
                        expanded = wallpaperExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            wallpaperExpanded = !wallpaperExpanded
                        },
                        homeWallpaperPath = homeWallpaperPath,
                        bottomSearchBar = bottomSearchBar,
                        config = personalizationConfig,
                        onError = { message -> scope.launch { snackbarHostState.showSnackbar(message) } }
                    )
                }

                Box(
                    modifier = Modifier
                        .padding(bottom = 32.dp)
                        .renaiStaggeredCapsuleEntrance(index = 7)
                ) {
                    AboutSection(
                        settingsManager = settingsManager,
                        scope = scope,
                        expanded = aboutExpanded,
                        onExpandToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            aboutExpanded = !aboutExpanded
                        },
                        onNavigateToDeveloper = onNavigateToDeveloper
                    )
                }
            }

            // Floating Header Capsule (morphs directly from SearchControlPill's Settings button!)
            Surface(
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(16.dp)
                    .align(Alignment.TopStart)
                    .renaiSharedCapsuleBounds(
                        key = RenaiSharedKeys.GlobalSettingsPill,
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
                                AppIcons.Welcome,
                                contentDescription = "Back",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Global Settings",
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
