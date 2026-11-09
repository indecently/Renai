package com.birkneo.Renai.ui.workspace.components

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ui.mascot.DreadmireAnimationState
import com.birkneo.Renai.ui.mascot.DreadmireAvatarBadge
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile

enum class WorkflowType(
    val title: String,
    val description: String,
    val icon: ImageVector,
    val promptTemplate: (file: WorkspaceFile?) -> String
) {
    ARCHITECTURE_PLAN(
        title = "Architecture & Plan",
        description = "Analyzes requirements and breaks down architectural design and multi-file setup.",
        icon = AppIcons.Build,
        promptTemplate = { file ->
            "Inspect the workspace files using list_files and read_file, then provide a comprehensive architectural breakdown, component table, and file structure plan for this project. ${file?.let { "Pay special attention to ${it.path}." } ?: ""}"
        }
    ),
    REFACTOR_FIX(
        title = "Refactor & Bug Fix",
        description = "Scans code for bugs, race conditions, memory leaks, and stages clean fixes.",
        icon = AppIcons.Reset,
        promptTemplate = { file ->
            val target = file?.path ?: "the active workspace file"
            "Audit $target for bugs, race conditions, memory leaks, and performance bottlenecks. Stage a clean refactored version using stage_edit and summarize the improvements."
        }
    ),
    UNIT_TEST_GEN(
        title = "Unit Test Generator",
        description = "Generates comprehensive unit test coverage with edge cases in a dedicated test file.",
        icon = AppIcons.Check,
        promptTemplate = { file ->
            val target = file?.path ?: "the active workspace file"
            "Analyze $target and create a comprehensive unit test suite covering core functionality and edge cases using create_file or stage_edit."
        }
    ),
    SECURITY_AUDIT(
        title = "Security & Quality Audit",
        description = "Checks code against modern Android, Kotlin, and OWASP security best practices.",
        icon = AppIcons.Shield,
        promptTemplate = { file ->
            val target = file?.path ?: "the workspace codebase"
            "Perform a thorough security and code quality audit on $target. Summarize findings in a Markdown table and stage any critical security fixes using stage_edit."
        }
    )
}

@Composable
fun AgenticWorkflowsPane(
    activeFile: WorkspaceFile?,
    onRunWorkflow: (prompt: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
            border = androidx.compose.foundation.BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.Build,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Agentic Workflows & Presets",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Trigger targeted AI agent tasks on your active workspace project.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        }

        WorkflowType.entries.forEach { workflow ->
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    workflow.icon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = workflow.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = workflow.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            val prompt = workflow.promptTemplate(activeFile)
                            onRunWorkflow(prompt)
                        },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Execute Workflow")
                    }
                }
            }
        }
    }
}
