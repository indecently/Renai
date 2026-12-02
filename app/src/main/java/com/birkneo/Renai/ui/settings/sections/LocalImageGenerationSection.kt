package com.birkneo.Renai.ui.settings.sections

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.birkneo.Renai.ai.images.LocalImageGenerationState
import com.birkneo.Renai.ui.chat.ChatViewModel
import com.birkneo.Renai.ui.images.cancelLocalImageModelDownload
import com.birkneo.Renai.ui.images.downloadLocalImageModel
import com.birkneo.Renai.ui.images.removeLocalImageModel
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import com.birkneo.Renai.ui.settings.components.SettingsSection

@Composable
fun LocalImageGenerationSection(
    viewModel: ChatViewModel,
    state: LocalImageGenerationState,
    expanded: Boolean,
    onExpandToggle: () -> Unit
) {
    val view = LocalView.current
    SettingsSection(
        icon = AppIcons.Image,
        title = "On-Device Image Generation",
        expanded = expanded,
        onExpandToggle = onExpandToggle
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .renaiOrbitalBorder(
                        cornerRadius = 28.dp,
                        borderWidth = 1.dp,
                        baseAlpha = 0.14f,
                        glowAlpha = 0.34f,
                        phaseOffsetDegrees = 200f
                    ),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)),
                shape = RoundedCornerShape(28.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (state.modelInstalled) "Local Stable Diffusion model ready" else "Create images without a cloud service",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = "Download a 2.1 GB Stable Diffusion 1.5 model. Image prompts and generated images stay on this device. Allow at least 6.5 GB free storage for download and installation; 8 GB RAM is recommended. The model is licensed under CreativeML OpenRAIL-M.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp
                    )
                    Text(
                        text = "Model: cuesetac/sd15-mediapipe · source: Hugging Face",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }

            if (state.isDownloading) {
                Text("Downloading model · ${(state.downloadProgress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(progress = { state.downloadProgress }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        viewModel.cancelLocalImageModelDownload()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Pause download") }
            } else if (state.isInstalling) {
                Text("Installing model files…", style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    "The model archive is being unpacked. RenAI will keep the weights on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (state.modelInstalled) {
                OutlinedButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        viewModel.removeLocalImageModel()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.isGenerating
                ) { Text("Remove image model") }
            } else {
                Button(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        viewModel.downloadLocalImageModel()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Download local image model · 2.1 GB") }
            }

            state.error?.let { message ->
                Spacer(Modifier.height(2.dp))
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
