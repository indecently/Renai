package com.birkneo.Renai.ui.settings.sections

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.birkneo.Renai.settings.SettingsManager
import com.birkneo.Renai.ui.chat.ChatViewModel
import com.birkneo.Renai.ui.settings.components.InferenceParameterRow
import com.birkneo.Renai.ui.settings.components.SettingsSection
import com.birkneo.Renai.ui.theme.RenaiPillIconBadge
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun WebBrowsingSection(
    viewModel: ChatViewModel,
    settingsManager: SettingsManager,
    scope: CoroutineScope,
    expanded: Boolean,
    onExpandToggle: () -> Unit,
    webBrowsingEnabled: Boolean,
    maxWebTokens: Int
) {
    val view = LocalView.current

    SettingsSection(
        icon = Icons.Rounded.Public,
        title = "Web Browsing (Beta)",
        expanded = expanded,
        onExpandToggle = onExpandToggle
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Master Opt-In Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .renaiOrbitalBorder(
                        cornerRadius = 28.dp,
                        borderWidth = 1.dp,
                        baseAlpha = 0.14f,
                        glowAlpha = if (webBrowsingEnabled) 0.42f else 0.28f,
                        phaseOffsetDegrees = 120f
                    ),
                colors = CardDefaults.cardColors(
                    containerColor = if (webBrowsingEnabled) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    }
                ),
                shape = RoundedCornerShape(28.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Web Search & Tool Calling",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                            Text(
                                text = if (webBrowsingEnabled) "Active in Main Chat" else "Disabled (Default)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (webBrowsingEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            )
                        }

                        Switch(
                            checked = webBrowsingEnabled,
                            onCheckedChange = { isChecked ->
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                viewModel.setWebBrowsingEnabled(isChecked)
                            }
                        )
                    }

                    Text(
                        text = "Allows the assistant to query DuckDuckGo for live facts, inspect online documentation, and open an integrated miniature browser during chat.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp
                    )

                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .renaiOrbitalBorder(
                                cornerRadius = 24.dp,
                                borderWidth = 0.9.dp,
                                baseAlpha = 0.12f,
                                glowAlpha = 0.26f,
                                phaseOffsetDegrees = 240f
                            )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RenaiPillIconBadge(
                                icon = Icons.Rounded.Shield,
                                contentDescription = null,
                                size = 22.dp,
                                iconSize = 12.dp,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                                iconTint = MaterialTheme.colorScheme.secondary,
                                borderWidth = 0.85.dp,
                                phaseOffsetDegrees = 260f
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Available strictly in Main Chat. Off by default.",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Context window parameter row (enabled only when web browsing is active)
            if (webBrowsingEnabled) {
                InferenceParameterRow(
                    title = "Max Web Scraping Tokens",
                    description = "Context budget reserved for distilled web pages per turn.",
                    value = maxWebTokens.toFloat(),
                    valueRange = 300f..2000f,
                    isInteger = true,
                    onValueChange = { scope.launch { settingsManager.setMaxWebTokens(it.toInt()) } }
                )
            }
        }
    }
}
