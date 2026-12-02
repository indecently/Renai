package com.birkneo.Renai.ui.images

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ai.images.GeneratedImageRecord
import com.birkneo.Renai.ai.images.resolveManagedGeneratedImageFile
import com.birkneo.Renai.ui.chat.ChatViewModel
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiPillIconBadge
import com.birkneo.Renai.ui.theme.renaiActiveCapsuleBorder
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageGenerationScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit
) {
    val view = LocalView.current
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val generationState by viewModel.localImageGenerationState.collectAsStateWithLifecycle()
    val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
    val chatIsGenerating by viewModel.isGenerating.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var prompt by rememberSaveable { mutableStateOf("") }
    var selectedImagePath by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedImage = generationState.generatedImages.firstOrNull { it.imagePath == selectedImagePath }
        ?: generationState.generatedImages.firstOrNull()
    val chatModelBusy = chatIsGenerating || modelStatus is ModelStatus.Loading
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    LaunchedEffect(generationState.generatedImages.firstOrNull()?.createdAt) {
        generationState.generatedImages.firstOrNull()?.let { selectedImagePath = it.imagePath }
    }

    BackHandler(onBack = onBack)

    Scaffold(
        containerColor = colorScheme.background,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding()
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 860.dp),
                state = listState,
                contentPadding = PaddingValues(
                    start = 18.dp,
                    end = 18.dp,
                    top = statusBarTop + 86.dp,
                    bottom = innerPadding.calculateBottomPadding() + 32.dp
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                item(key = "image_intro") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(32.dp),
                        color = colorScheme.primaryContainer.copy(alpha = 0.52f),
                        border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.16f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            RenaiPillIconBadge(
                                icon = AppIcons.Image,
                                size = 50.dp,
                                iconSize = 24.dp,
                                containerColor = colorScheme.primary,
                                iconTint = colorScheme.onPrimary,
                                phaseOffsetDegrees = 40f
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Create something new",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "Describe an image and generate it locally. Your prompt stays on this device.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colorScheme.onPrimaryContainer.copy(alpha = 0.84f)
                                )
                            }
                        }
                    }
                }

                item(key = "image_model") {
                    ModelSetupCard(
                        isInstalled = generationState.modelInstalled,
                        isGenerating = generationState.isGenerating,
                        isDownloading = generationState.isDownloading,
                        isInstalling = generationState.isInstalling,
                        downloadProgress = generationState.downloadProgress,
                        onDownload = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            viewModel.downloadLocalImageModel()
                        },
                        onCancelDownload = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            viewModel.cancelLocalImageModelDownload()
                        },
                        onRemove = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            viewModel.removeLocalImageModel()
                        }
                    )
                }

                item(key = "image_prompt") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .renaiActiveCapsuleBorder(
                                active = generationState.isGenerating,
                                primaryColor = colorScheme.primary,
                                secondaryColor = colorScheme.tertiary,
                                cornerRadius = 32.dp,
                                borderWidth = 1.6.dp
                            ),
                        shape = RoundedCornerShape(32.dp),
                        color = colorScheme.surfaceContainerHigh,
                        border = if (generationState.isGenerating) {
                            null
                        } else {
                            BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.42f))
                        }
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Describe your image",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Start with an idea",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colorScheme.onSurfaceVariant
                                    )
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = colorScheme.surfaceContainerHighest
                                ) {
                                    Text(
                                        text = "${prompt.length}/2,000",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }

                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(vertical = 2.dp)
                            ) {
                                items(
                                    listOf(
                                        "Dreamlike landscape" to "A dreamlike landscape at golden hour, layered clouds, rich color, painterly detail",
                                        "Editorial portrait" to "An expressive editorial portrait, soft window light, natural skin texture, refined composition",
                                        "Miniature room" to "A cozy miniature reading room, isometric view, warm lamps, tiny books and plants",
                                        "Retro travel poster" to "A vintage travel poster for a quiet coastal town, bold shapes, limited colors, aged paper"
                                    ),
                                    key = { it.first }
                                ) { (label, starterPrompt) ->
                                    val isSelectedIdea = prompt == starterPrompt
                                    Surface(
                                        shape = CircleShape,
                                        color = if (isSelectedIdea) {
                                            colorScheme.primaryContainer
                                        } else {
                                            colorScheme.surfaceContainerHighest.copy(alpha = 0.78f)
                                        },
                                        border = BorderStroke(
                                            width = 1.dp,
                                            color = if (isSelectedIdea) {
                                                colorScheme.primary.copy(alpha = 0.45f)
                                            } else {
                                                colorScheme.outlineVariant.copy(alpha = 0.4f)
                                            }
                                        ),
                                        modifier = Modifier
                                            .renaiElasticPress()
                                            .clip(CircleShape)
                                            .clickable {
                                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                prompt = starterPrompt
                                            }
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (isSelectedIdea) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (isSelectedIdea) {
                                                colorScheme.onPrimaryContainer
                                            } else {
                                                colorScheme.onSurface
                                            },
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }

                            // Sculpted Material Neo Prompt Capsule
                            Surface(
                                shape = RoundedCornerShape(26.dp),
                                color = colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (prompt.isNotBlank()) {
                                        colorScheme.primary.copy(alpha = 0.35f)
                                    } else {
                                        colorScheme.outlineVariant.copy(alpha = 0.42f)
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 76.dp, max = 144.dp)
                                    ) {
                                        if (prompt.isEmpty()) {
                                            Text(
                                                text = "A quiet cabin beneath a sky full of stars…",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                            )
                                        }
                                        BasicTextField(
                                            value = prompt,
                                            onValueChange = { prompt = it.take(2_000) },
                                            enabled = !generationState.isGenerating,
                                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                                color = colorScheme.onSurface
                                            ),
                                            cursorBrush = SolidColor(colorScheme.primary),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    if (prompt.isNotEmpty() && !generationState.isGenerating) {
                                        Surface(
                                            shape = CircleShape,
                                            color = colorScheme.surfaceContainerHighest,
                                            modifier = Modifier
                                                .size(28.dp)
                                                .renaiElasticPress()
                                                .clip(CircleShape)
                                                .clickable {
                                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                    prompt = ""
                                                }
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "Clear prompt",
                                                    tint = colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (generationState.isGenerating) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Creating on device",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colorScheme.onSurfaceVariant
                                        )
                                        Surface(
                                            shape = CircleShape,
                                            color = colorScheme.primaryContainer
                                        ) {
                                            Text(
                                                text = "${(generationState.generationProgress * 100).toInt()}%",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                    LinearProgressIndicator(
                                        progress = { generationState.generationProgress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(7.dp)
                                            .clip(CircleShape),
                                        trackColor = colorScheme.surfaceContainerHighest,
                                        drawStopIndicator = {}
                                    )
                                    FilledTonalButton(
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            viewModel.cancelLocalImageGeneration()
                                        },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = colorScheme.errorContainer,
                                            contentColor = colorScheme.onErrorContainer
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 50.dp)
                                            .renaiElasticPress()
                                    ) {
                                        Icon(AppIcons.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(8.dp))
                                        Text("Stop generation", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            } else {
                                val canGenerate = generationState.modelInstalled && prompt.isNotBlank() && !chatModelBusy
                                Button(
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        viewModel.generateLocalImage(prompt)
                                    },
                                    enabled = canGenerate,
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .renaiElasticPress(enabled = canGenerate)
                                        .then(
                                            if (canGenerate) {
                                                Modifier.renaiOrbitalBorder(
                                                    isPill = true,
                                                    primaryColor = colorScheme.primary,
                                                    secondaryColor = colorScheme.tertiary,
                                                    glowAlpha = 0.45f,
                                                    phaseOffsetDegrees = 180f
                                                )
                                            } else {
                                                Modifier
                                            }
                                        )
                                ) {
                                    Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(19.dp))
                                    Spacer(Modifier.size(9.dp))
                                    Text("Generate image", fontWeight = FontWeight.SemiBold)
                                }
                                if (chatModelBusy) {
                                    Text(
                                        text = "Finish the current chat response before starting image generation.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                generationState.error?.let { error ->
                    item(key = "image_error") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            color = colorScheme.errorContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = error,
                                    modifier = Modifier.weight(1f),
                                    color = colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                FilledTonalButton(
                                    onClick = { viewModel.clearLocalImageGenerationError() },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Text("Dismiss", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }

                item(key = "image_output_title") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Your images",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Saved privately on this device",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        if (generationState.generatedImages.isNotEmpty()) {
                            Surface(
                                shape = CircleShape,
                                color = colorScheme.secondaryContainer
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        AppIcons.Storage,
                                        contentDescription = null,
                                        tint = colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "${generationState.generatedImages.size} recent",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "image_preview") {
                    if (selectedImage != null) {
                        GeneratedImagePreview(
                            image = selectedImage,
                            onUsePrompt = {
                                prompt = selectedImage.prompt
                                scope.launch { listState.animateScrollToItem(2) }
                            },
                            onRepeat = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                viewModel.generateLocalImage(selectedImage.prompt, selectedImage.seed)
                            },
                            onSave = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            saveGeneratedImageToPictures(context, selectedImage.imagePath)
                                        }
                                        snackbarHostState.showSnackbar("Image saved to Pictures/Renai.")
                                    } catch (error: Exception) {
                                        snackbarHostState.showSnackbar(
                                            error.message ?: "Could not save this image."
                                        )
                                    }
                                }
                            },
                            onShare = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                runCatching { shareGeneratedImage(context, selectedImage.imagePath) }
                                    .onFailure { error ->
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                error.message ?: "Could not share this image."
                                            )
                                        }
                                    }
                                    .onSuccess { shareIntent ->
                                        runCatching { context.startActivity(Intent.createChooser(shareIntent, "Share image")) }
                                            .onFailure {
                                                scope.launch { snackbarHostState.showSnackbar("No app could open the share menu.") }
                                            }
                                    }
                            },
                            onDelete = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                viewModel.deleteGeneratedImage(selectedImage.imagePath)
                            }
                        )
                    } else {
                        EmptyImagePreview()
                    }
                }

                if (generationState.generatedImages.isNotEmpty()) {
                    item(key = "image_history") {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(vertical = 4.dp)
                        ) {
                            items(generationState.generatedImages, key = { it.imagePath }) { image ->
                                val selected = image.imagePath == selectedImage?.imagePath
                                Surface(
                                    modifier = Modifier
                                        .size(76.dp)
                                        .renaiElasticPress()
                                        .then(
                                            if (selected) {
                                                Modifier.renaiOrbitalBorder(
                                                    isCircle = true,
                                                    borderWidth = 2.dp,
                                                    primaryColor = colorScheme.primary,
                                                    secondaryColor = colorScheme.tertiary,
                                                    glowAlpha = 0.72f
                                                )
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .clip(CircleShape)
                                        .clickable {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            selectedImagePath = image.imagePath
                                        },
                                    shape = CircleShape,
                                    border = if (selected) {
                                        BorderStroke(2.dp, colorScheme.primary)
                                    } else {
                                        BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.4f))
                                    },
                                    color = colorScheme.surfaceVariant
                                ) {
                                    AsyncImage(
                                        model = image.imagePath,
                                        contentDescription = image.prompt,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Floating Material Neo SmoothPillyPilly Top Header Capsule
            val studioStatusText = when {
                generationState.isGenerating -> "Creating"
                generationState.modelInstalled -> "Offline"
                else -> "Setup"
            }
            val studioStatusBg = when {
                generationState.isGenerating -> colorScheme.primaryContainer
                generationState.modelInstalled -> colorScheme.secondaryContainer
                else -> colorScheme.surfaceContainerHighest
            }
            val studioStatusFg = when {
                generationState.isGenerating -> colorScheme.onPrimaryContainer
                generationState.modelInstalled -> colorScheme.onSecondaryContainer
                else -> colorScheme.onSurfaceVariant
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .widthIn(max = 860.dp)
                    .fillMaxWidth()
                    .renaiOrbitalBorder(
                        isPill = true,
                        primaryColor = colorScheme.primary,
                        secondaryColor = colorScheme.tertiary,
                        glowAlpha = 0.36f,
                        phaseOffsetDegrees = 0f
                    ),
                shape = CircleShape,
                color = colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                shadowElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    FilledTonalIconButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onBack()
                        },
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = colorScheme.surfaceContainerHighest,
                            contentColor = colorScheme.onSurface
                        ),
                        modifier = Modifier
                            .size(40.dp)
                            .renaiElasticPress()
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Image Studio",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "On-device creation",
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }

                    Surface(
                        shape = CircleShape,
                        color = studioStatusBg
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(studioStatusFg)
                            )
                            Text(
                                text = studioStatusText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = studioStatusFg
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelSetupCard(
    isInstalled: Boolean,
    isGenerating: Boolean,
    isDownloading: Boolean,
    isInstalling: Boolean,
    downloadProgress: Float,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onRemove: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.42f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RenaiPillIconBadge(
                    icon = if (isInstalled) AppIcons.Check else AppIcons.Download,
                    size = 42.dp,
                    iconSize = 20.dp,
                    containerColor = if (isInstalled) {
                        colorScheme.secondaryContainer
                    } else {
                        colorScheme.primaryContainer
                    },
                    iconTint = if (isInstalled) {
                        colorScheme.onSecondaryContainer
                    } else {
                        colorScheme.onPrimaryContainer
                    },
                    phaseOffsetDegrees = 110f
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isInstalled) "Local image model ready" else "Set up the local model",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = if (isInstalled) "Generation runs offline on your device." else "One-time 2.1 GB model download.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }

            if (isDownloading) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Downloading model", style = MaterialTheme.typography.labelMedium)
                    Surface(shape = CircleShape, color = colorScheme.primaryContainer) {
                        Text(
                            text = "${(downloadProgress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                }
                LinearProgressIndicator(
                    progress = { downloadProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(CircleShape),
                    trackColor = colorScheme.surfaceContainerHighest,
                    drawStopIndicator = {}
                )
                FilledTonalButton(
                    onClick = onCancelDownload,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .renaiElasticPress()
                ) {
                    Text("Pause download")
                }
            } else if (isInstalling) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Installing model files…", style = MaterialTheme.typography.bodySmall)
                }
            } else if (isInstalled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    FilledTonalButton(
                        onClick = onRemove,
                        enabled = !isGenerating,
                        shape = CircleShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = colorScheme.surfaceContainerHigh,
                            contentColor = colorScheme.onSurfaceVariant
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        modifier = Modifier.renaiElasticPress(enabled = !isGenerating)
                    ) {
                        Text("Remove model", style = MaterialTheme.typography.labelMedium)
                    }
                }
            } else {
                Button(
                    onClick = onDownload,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .renaiElasticPress()
                        .renaiOrbitalBorder(isPill = true, glowAlpha = 0.42f)
                ) {
                    Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Download local model", fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = "Allow 6.5 GB of free storage for download and installation. 8 GB RAM is recommended.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun GeneratedImagePreview(
    image: GeneratedImageRecord,
    onUsePrompt: () -> Unit,
    onRepeat: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(32.dp),
        color = colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.38f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AsyncImage(
                model = image.imagePath,
                contentDescription = "Generated image: ${image.prompt}",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 440.dp)
                    .clip(RoundedCornerShape(24.dp))
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = image.prompt,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                image.seed?.let { seed ->
                    Surface(
                        shape = CircleShape,
                        color = colorScheme.surfaceContainerHighest
                    ) {
                        Text(
                            text = "Seed $seed",
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // SmoothPillyPilly Preview Action Dock
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .renaiOrbitalBorder(
                        isPill = true,
                        primaryColor = colorScheme.primary,
                        secondaryColor = colorScheme.secondary,
                        baseAlpha = 0.12f,
                        glowAlpha = 0.28f,
                        phaseOffsetDegrees = 200f
                    ),
                shape = CircleShape,
                color = colorScheme.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = onUsePrompt,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.renaiElasticPress()
                    ) {
                        Icon(AppIcons.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Reuse", style = MaterialTheme.typography.labelMedium)
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (image.seed != null) {
                            FilledTonalIconButton(
                                onClick = onRepeat,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(38.dp)
                                    .renaiElasticPress()
                            ) {
                                Icon(
                                    AppIcons.Refresh,
                                    contentDescription = "Repeat generation with seed ${image.seed}",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        FilledTonalIconButton(
                            onClick = onSave,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(38.dp)
                                .renaiElasticPress()
                        ) {
                            Icon(
                                AppIcons.Download,
                                contentDescription = "Save image to Pictures",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        FilledTonalIconButton(
                            onClick = onShare,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(38.dp)
                                .renaiElasticPress()
                        ) {
                            Icon(
                                AppIcons.Share,
                                contentDescription = "Share generated image",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        FilledTonalIconButton(
                            onClick = onDelete,
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = colorScheme.errorContainer,
                                contentColor = colorScheme.onErrorContainer
                            ),
                            modifier = Modifier
                                .size(38.dp)
                                .renaiElasticPress()
                        ) {
                            Icon(
                                AppIcons.Delete,
                                contentDescription = "Delete generated image",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun shareGeneratedImage(context: Context, imagePath: String): Intent {
    val generatedDirectory = File(context.filesDir, "image-generation/generated")
    val imageFile = resolveManagedGeneratedImageFile(generatedDirectory, imagePath)

    val imageUri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        imageFile
    )
    return Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, imageUri)
        clipData = ClipData.newUri(context.contentResolver, "Generated image", imageUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

private fun saveGeneratedImageToPictures(context: Context, imagePath: String): Uri {
    val generatedDirectory = File(context.filesDir, "image-generation/generated")
    val imageFile = resolveManagedGeneratedImageFile(generatedDirectory, imagePath)
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "Renai_${UUID.randomUUID()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Renai")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val destination = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("Could not create an image in Pictures.")
    try {
        val output = resolver.openOutputStream(destination, "w")
            ?: error("Could not open the new image file.")
        output.use { target -> FileInputStream(imageFile).use { it.copyTo(target) } }
        val publishValues = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        check(resolver.update(destination, publishValues, null, null) > 0) {
            "Could not finish saving the image."
        }
        return destination
    } catch (error: Exception) {
        resolver.delete(destination, null, null)
        throw error
    }
}

@Composable
private fun EmptyImagePreview() {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1.18f),
        shape = RoundedCornerShape(32.dp),
        color = colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.42f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            RenaiPillIconBadge(
                icon = AppIcons.Image,
                size = 68.dp,
                iconSize = 30.dp,
                containerColor = colorScheme.secondaryContainer,
                iconTint = colorScheme.onSecondaryContainer,
                phaseOffsetDegrees = 90f
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "Your next image starts here",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurface
            )
            Text(
                text = "Generated images stay in Image Studio and are separate from your chats.",
                modifier = Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}
