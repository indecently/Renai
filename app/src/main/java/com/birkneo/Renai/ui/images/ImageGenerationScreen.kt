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
import androidx.core.content.FileProvider
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ai.images.GeneratedImageRecord
import com.birkneo.Renai.ai.images.resolveManagedGeneratedImageFile
import com.birkneo.Renai.ui.chat.ChatViewModel
import com.birkneo.Renai.ui.theme.AppIcons

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageGenerationScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit
) {
    val view = LocalView.current
    val context = androidx.compose.ui.platform.LocalContext.current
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

    LaunchedEffect(generationState.generatedImages.firstOrNull()?.createdAt) {
        generationState.generatedImages.firstOrNull()?.let { selectedImagePath = it.imagePath }
    }

    BackHandler(onBack = onBack)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Image Studio", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "On-device creation",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().widthIn(max = 860.dp),
                state = listState,
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
            item(key = "image_intro") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(52.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Create something new",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                "Describe an image and generate it on this device. Your prompt stays here.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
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
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Describe your image", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Start with an idea",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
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
                                AssistChip(
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        prompt = starterPrompt
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = prompt,
                            onValueChange = { prompt = it.take(2_000) },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 3,
                            maxLines = 6,
                            shape = RoundedCornerShape(20.dp),
                            placeholder = { Text("A quiet cabin beneath a sky full of stars…") },
                            supportingText = { Text("${prompt.length}/2,000") }
                        )
                        if (generationState.isGenerating) {
                            Text(
                                "Creating on device · ${(generationState.generationProgress * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            LinearProgressIndicator(
                                progress = { generationState.generationProgress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedButton(
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    viewModel.cancelLocalImageGeneration()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(AppIcons.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text("Stop generation")
                            }
                        } else {
                            Button(
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    viewModel.generateLocalImage(prompt)
                                },
                                enabled = generationState.modelInstalled && prompt.isNotBlank() && !chatModelBusy,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp)
                            ) {
                                Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(19.dp))
                                Spacer(Modifier.size(9.dp))
                                Text("Generate image")
                            }
                            if (chatModelBusy) {
                                Text(
                                    "Finish the current chat response before starting image generation.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            generationState.error?.let { error ->
                item(key = "image_error") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                error,
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall
                            )
                            TextButton(onClick = { viewModel.clearLocalImageGenerationError() }) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }

            item(key = "image_output_title") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Your images", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Saved privately on this device",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (generationState.generatedImages.isNotEmpty()) {
                        AssistChip(
                            onClick = {},
                            label = { Text("${generationState.generatedImages.size} recent") },
                            leadingIcon = { Icon(AppIcons.Storage, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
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
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(vertical = 2.dp)
                    ) {
                        items(generationState.generatedImages, key = { it.imagePath }) { image ->
                            val selected = image.imagePath == selectedImage?.imagePath
                            Surface(
                                modifier = Modifier
                                    .size(78.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        selectedImagePath = image.imagePath
                                    },
                                shape = RoundedCornerShape(18.dp),
                                border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                                color = MaterialTheme.colorScheme.surfaceVariant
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    if (isInstalled) AppIcons.Check else AppIcons.Download,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (isInstalled) "Local image model ready" else "Set up the local model",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        if (isInstalled) "Generation runs offline on your device." else "One-time 2.1 GB model download.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (isDownloading) {
                Text("Downloading · ${(downloadProgress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(progress = { downloadProgress }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = onCancelDownload, modifier = Modifier.fillMaxWidth()) {
                    Text("Pause download")
                }
            } else if (isInstalling) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Installing model files…", style = MaterialTheme.typography.bodySmall)
                }
            } else if (isInstalled) {
                TextButton(
                    onClick = onRemove,
                    enabled = !isGenerating,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Remove model")
                }
            } else {
                Button(onClick = onDownload, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                    Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Download local model")
                }
                Text(
                    "Allow 6.5 GB of free storage for download and installation. 8 GB RAM is recommended.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AsyncImage(
                model = image.imagePath,
                contentDescription = "Generated image: ${image.prompt}",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 440.dp)
                    .clip(RoundedCornerShape(20.dp))
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        image.prompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                    image.seed?.let { seed ->
                        Text("Seed $seed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton(onClick = onUsePrompt) {
                    Icon(AppIcons.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Reuse")
                }
                if (image.seed != null) {
                    IconButton(onClick = onRepeat) {
                        Icon(AppIcons.Refresh, contentDescription = "Repeat generation with seed ${image.seed}")
                    }
                }
                IconButton(onClick = onSave) {
                    Icon(AppIcons.Download, contentDescription = "Save image to Pictures")
                }
                IconButton(onClick = onShare) {
                    Icon(AppIcons.Share, contentDescription = "Share generated image")
                }
                TextButton(onClick = onDelete) {
                    Icon(AppIcons.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Delete")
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
    Surface(
        modifier = Modifier.fillMaxWidth().aspectRatio(1.18f),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                modifier = Modifier.size(68.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(AppIcons.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("Your next image starts here", style = MaterialTheme.typography.titleSmall)
            Text(
                "Generated images stay in Image Studio and are separate from your chats.",
                modifier = Modifier.padding(top = 5.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
