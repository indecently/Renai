package com.birkneo.Renai.ui.workspace.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.window.PopupProperties
import com.birkneo.Renai.ui.mascot.DreadmireAnimationState
import com.birkneo.Renai.ui.mascot.DreadmireAvatarBadge
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiNeuralWave
import com.birkneo.Renai.ui.theme.renaiActiveCapsuleBorder
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import com.birkneo.Renai.ui.workspace.models.WorkspaceProject

enum class WorkspacePane(val title: String) {
    AGENT_HUB("Hub"),
    FILES("Files"),
    WORKFLOWS("Workflows"),
    VITALS("Vitals")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceFloatingHeader(
    activeProject: WorkspaceProject,
    projects: List<WorkspaceProject>,
    onSelectProject: (WorkspaceProject) -> Unit,
    onCreateProjectClick: () -> Unit,
    onDeleteProjectClick: (WorkspaceProject) -> Unit = {},
    onImportProjectClick: () -> Unit = {},
    onExportProjectClick: () -> Unit = {},
    activePane: WorkspacePane,
    onSelectPane: (WorkspacePane) -> Unit,
    fileCount: Int,
    pendingDiffCount: Int = 0,
    isGenerating: Boolean = false,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    var showProjectMenu by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Top Row: Back + Project Switcher Island + Live Agent Status Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Left Floating Island: Back + Project Switcher
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
                tonalElevation = 3.dp,
                modifier = Modifier.renaiOrbitalBorder(
                    isPill = true,
                    borderWidth = 1.dp,
                    baseAlpha = 0.15f,
                    glowAlpha = 0.36f,
                    phaseOffsetDegrees = 20f
                )
            ) {
                Row(
                    modifier = Modifier.padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onBack()
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f),
                        modifier = Modifier
                            .size(34.dp)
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

                    Spacer(modifier = Modifier.width(6.dp))

                    Box {
                        Surface(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                showProjectMenu = true
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                            modifier = Modifier
                                .height(34.dp)
                                .renaiElasticPress(0.95f)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp)
                            ) {
                                Icon(
                                    AppIcons.Folder,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = activeProject.name,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Icon(
                                    Icons.Rounded.ArrowDropDown,
                                    contentDescription = "Select Project",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showProjectMenu,
                            onDismissRequest = { showProjectMenu = false },
                            modifier = Modifier
                                .width(250.dp)
                                .background(Color.Transparent),
                            shape = RoundedCornerShape(32.dp),
                            containerColor = Color.Transparent,
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp,
                            offset = DpOffset(x = 0.dp, y = 8.dp),
                            properties = PopupProperties(focusable = true, clippingEnabled = true)
                        ) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(32.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = androidx.compose.foundation.BorderStroke(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                shadowElevation = 6.dp,
                                tonalElevation = 3.dp
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "WORKSPACE PROJECTS",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                    )
                                    projects.forEach { proj ->
                                        val isSelected = proj.id == activeProject.id
                                        Surface(
                                            onClick = {
                                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                onSelectProject(proj)
                                                showProjectMenu = false
                                            },
                                            shape = RoundedCornerShape(20.dp),
                                            color = if (isSelected)
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                            else
                                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    AppIcons.Folder,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp),
                                                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Spacer(modifier = Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = proj.name,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                                    )
                                                    Text(
                                                        text = proj.template.displayName,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.outline
                                                    )
                                                }
                                                if (projects.size > 1) {
                                                    IconButton(
                                                        onClick = {
                                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                            onDeleteProjectClick(proj)
                                                            showProjectMenu = false
                                                        },
                                                        modifier = Modifier.size(28.dp)
                                                    ) {
                                                        Icon(
                                                            AppIcons.Delete,
                                                            contentDescription = "Delete Project",
                                                            modifier = Modifier.size(15.dp),
                                                            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
                                                        )
                                                    }
                                                } else if (isSelected) {
                                                    Icon(
                                                        AppIcons.Check,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(16.dp),
                                                        tint = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    WorkspaceProjectMenuAction(
                                        label = "Import Project",
                                        icon = AppIcons.Download,
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            showProjectMenu = false
                                            onImportProjectClick()
                                        }
                                    )

                                    WorkspaceProjectMenuAction(
                                        label = "Export Current Project",
                                        icon = AppIcons.Upload,
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            showProjectMenu = false
                                            onExportProjectClick()
                                        }
                                    )

                                    Surface(
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            showProjectMenu = false
                                            onCreateProjectClick()
                                        },
                                        shape = RoundedCornerShape(20.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                AppIcons.Add,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = "New Project",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Right Floating Island: Agent Status & Pending Diff Pill (Clean status dot without top-bar mascot)
            val statusBorderColor = when {
                pendingDiffCount > 0 -> MaterialTheme.colorScheme.tertiary
                isGenerating -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outlineVariant
            }
            Surface(
                onClick = {
                    if (pendingDiffCount > 0) {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onSelectPane(WorkspacePane.FILES)
                    }
                },
                shape = CircleShape,
                color = when {
                    pendingDiffCount > 0 -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f)
                    isGenerating -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                    else -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)
                },
                modifier = Modifier
                    .height(42.dp)
                    .renaiElasticPress(0.94f, enabled = pendingDiffCount > 0)
                    .renaiOrbitalBorder(
                        cornerRadius = 21.dp,
                        borderWidth = 1.dp,
                        baseAlpha = 0.14f,
                        glowAlpha = 0.34f,
                        phaseOffsetDegrees = 290f,
                        enabled = !isGenerating && pendingDiffCount == 0
                    )
                    .renaiActiveCapsuleBorder(
                        active = isGenerating || pendingDiffCount > 0,
                        primaryColor = statusBorderColor,
                        secondaryColor = statusBorderColor.copy(alpha = 0.25f),
                        cornerRadius = 21.dp,
                        borderWidth = 1.4.dp
                    )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isGenerating) {
                        RenaiNeuralWave(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(width = 13.dp, height = 10.dp),
                            barCount = 3,
                            isActive = true
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(
                                    if (pendingDiffCount > 0) MaterialTheme.colorScheme.tertiary
                                    else MaterialTheme.colorScheme.secondary,
                                    CircleShape
                                )
                        )
                    }
                    Text(
                        text = when {
                            pendingDiffCount > 0 -> "$pendingDiffCount Review"
                            isGenerating -> "Agent Active"
                            else -> "ReAct Ready"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            pendingDiffCount > 0 -> MaterialTheme.colorScheme.onTertiaryContainer
                            isGenerating -> MaterialTheme.colorScheme.onPrimaryContainer
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }
        }

        // Bottom Row: 4-Pane Segmented Pill Bar (Hub, Files, Workflows, Vitals)
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            border = androidx.compose.foundation.BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                WorkspacePane.entries.forEach { pane ->
                    val isSelected = pane == activePane
                    val icon = when (pane) {
                        WorkspacePane.AGENT_HUB -> AppIcons.Psychology
                        WorkspacePane.FILES -> AppIcons.Folder
                        WorkspacePane.WORKFLOWS -> AppIcons.Build
                        WorkspacePane.VITALS -> AppIcons.Tune
                    }
                    val labelText = when (pane) {
                        WorkspacePane.FILES -> if (pendingDiffCount > 0) "Files ($fileCount•$pendingDiffCount)" else "Files ($fileCount)"
                        else -> pane.title
                    }

                    val pillColor by animateColorAsState(
                        targetValue = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        animationSpec = tween(220),
                        label = "WorkspaceTabBg"
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(220),
                        label = "WorkspaceTabFg"
                    )

                    Surface(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onSelectPane(pane)
                        },
                        shape = CircleShape,
                        color = pillColor,
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .renaiElasticPress(0.94f)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                icon,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = contentColor
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = labelText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = contentColor,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceProjectMenuAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.secondary
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
