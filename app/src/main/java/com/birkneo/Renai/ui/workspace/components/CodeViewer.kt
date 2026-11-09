package com.birkneo.Renai.ui.workspace.components

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.birkneo.Renai.ui.theme.AppIcons

// Syntax Highlight Helper
fun highlightCode(text: String, language: String): AnnotatedString {
    val keywords = setOf(
        "package", "import", "class", "fun", "val", "var", "override", "if", "else", "when", "return",
        "for", "while", "do", "try", "catch", "throw", "object", "interface", "sealed", "data", "enum",
        "def", "import", "from", "as", "global", "pass", "lambda", "const", "function", "let"
    )

    val lines = text.lines()
    return buildAnnotatedString {
        lines.forEachIndexed { lineIdx, line ->
            var remaining = line
            var colIdx = 0

            // Simple line tokenization
            while (colIdx < line.length) {
                if (line.substring(colIdx).startsWith("//") || line.substring(colIdx).startsWith("#")) {
                    withStyle(SpanStyle(color = Color(0xFF9E8B83))) {
                        append(line.substring(colIdx))
                    }
                    break
                } else if (line[colIdx] == '"' || line[colIdx] == '\'') {
                    val quoteChar = line[colIdx]
                    val nextQuote = line.indexOf(quoteChar, colIdx + 1)
                    val endIdx = if (nextQuote != -1) nextQuote + 1 else line.length
                    val stringToken = line.substring(colIdx, endIdx)
                    withStyle(SpanStyle(color = Color(0xFFA8E6CF))) {
                        append(stringToken)
                    }
                    colIdx = endIdx
                } else if (line[colIdx] == '@') {
                    val endIdx = line.indexOf(' ', colIdx).let { if (it == -1) line.length else it }
                    val annotationToken = line.substring(colIdx, endIdx)
                    withStyle(SpanStyle(color = Color(0xFFFFD166), fontWeight = FontWeight.Bold)) {
                        append(annotationToken)
                    }
                    colIdx = endIdx
                } else {
                    val wordMatch = Regex("^[a-zA-Z_][a-zA-Z0-9_]*").find(line.substring(colIdx))
                    if (wordMatch != null) {
                        val word = wordMatch.value
                        if (keywords.contains(word)) {
                            withStyle(SpanStyle(color = Color(0xFFFFB596), fontWeight = FontWeight.Bold)) {
                                append(word)
                            }
                        } else {
                            append(word)
                        }
                        colIdx += word.length
                    } else {
                        append(line[colIdx])
                        colIdx++
                    }
                }
            }

            if (lineIdx < lines.size - 1) {
                append("\n")
            }
        }
    }
}

@Composable
fun CodeViewer(
    fileName: String,
    codeContent: String,
    language: String = "kotlin",
    onContentChange: ((String) -> Unit)? = null,
    onApplyToFile: (() -> Unit)? = null,
    proposedDiffContent: String? = null,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val clipboardManager = LocalClipboardManager.current
    var isEditing by remember { mutableStateOf(false) }
    var showDiffMode by remember(proposedDiffContent) { mutableStateOf(proposedDiffContent != null) }
    var editableText by remember(codeContent) { mutableStateOf(codeContent) }

    val highlightedText = remember(editableText, language) {
        highlightCode(editableText, language)
    }

    val lines = remember(editableText) { editableText.lines() }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Code Header Toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        AppIcons.Code,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (proposedDiffContent != null) {
                        val isDelete = proposedDiffContent == com.birkneo.Renai.ui.chat.AGENT_PROPOSED_DELETE_SENTINEL
                        val stats = remember(codeContent, proposedDiffContent) {
                            if (isDelete) {
                                0 to codeContent.lines().size
                            } else {
                                com.birkneo.Renai.ui.workspace.models.DiffCalculator.calculateDiffStats(codeContent, proposedDiffContent)
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "+${stats.first}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF81C784)
                                )
                                Text(
                                    text = "-${stats.second}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFEF9A9A)
                                )
                            }
                        }

                        FilterChip(
                            selected = showDiffMode,
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                showDiffMode = !showDiffMode
                            },
                            label = { Text("Diff", style = MaterialTheme.typography.labelSmall) },
                            shape = CircleShape
                        )
                    }

                    if (onApplyToFile != null) {
                        Surface(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                onApplyToFile()
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    AppIcons.Check,
                                    contentDescription = "Apply to File",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    if (onContentChange != null) {
                        Surface(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                if (isEditing) {
                                    onContentChange(editableText)
                                }
                                isEditing = !isEditing
                            },
                            shape = CircleShape,
                            color = if (isEditing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (isEditing) AppIcons.Check else AppIcons.Edit,
                                    contentDescription = if (isEditing) "Save Code" else "Edit Code",
                                    tint = if (isEditing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    Surface(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            clipboardManager.setText(AnnotatedString(editableText))
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                AppIcons.Copy,
                                contentDescription = "Copy Code",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

            if (showDiffMode && proposedDiffContent != null) {
                // Unified Diff View Mode (Handles Create, Edit, and Delete proposals)
                val isDeleteProposal = proposedDiffContent == com.birkneo.Renai.ui.chat.AGENT_PROPOSED_DELETE_SENTINEL
                val diffLines = remember(codeContent, proposedDiffContent) {
                    if (isDeleteProposal) {
                        codeContent.lines().mapIndexed { idx, line ->
                            com.birkneo.Renai.ui.workspace.models.DiffLine(
                                type = com.birkneo.Renai.ui.workspace.models.DiffLineType.DELETED,
                                text = line,
                                oldLineNumber = idx + 1,
                                newLineNumber = null
                            )
                        }
                    } else {
                        com.birkneo.Renai.ui.workspace.models.DiffCalculator.computeDiffLines(codeContent, proposedDiffContent)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        diffLines.forEach { diffLine ->
                            val bgColor = when (diffLine.type) {
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.DELETED -> Color(0x28FF5252)
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.ADDED -> Color(0x2500FF88)
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.UNCHANGED -> Color.Transparent
                            }
                            val textColor = when (diffLine.type) {
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.DELETED -> Color(0xFFEF9A9A)
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.ADDED -> Color(0xFF81C784)
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.UNCHANGED -> MaterialTheme.colorScheme.onSurface
                            }
                            val prefix = when (diffLine.type) {
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.DELETED -> "- "
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.ADDED -> "+ "
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.UNCHANGED -> "  "
                            }
                            val lineNumStr = when (diffLine.type) {
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.DELETED -> "${diffLine.oldLineNumber ?: ""}"
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.ADDED -> "${diffLine.newLineNumber ?: ""}"
                                com.birkneo.Renai.ui.workspace.models.DiffLineType.UNCHANGED -> "${diffLine.newLineNumber ?: diffLine.oldLineNumber ?: ""}"
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(bgColor, shape = RoundedCornerShape(4.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = lineNumStr,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                    ),
                                    modifier = Modifier.width(36.dp)
                                )
                                Text(
                                    text = "$prefix${diffLine.text}",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        color = textColor
                                    )
                                )
                            }
                        }
                    }
                }
            } else if (isEditing && onContentChange != null) {
                // Inline Code Editor Mode
                OutlinedTextField(
                    value = editableText,
                    onValueChange = { editableText = it },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    )
                )
            } else {
                // Syntax Highlighted View Mode
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                        // Line numbers column
                        Column(
                            modifier = Modifier.padding(end = 10.dp),
                            horizontalAlignment = Alignment.End
                        ) {
                            lines.indices.forEach { index ->
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        lineHeight = 19.sp,
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                    )
                                )
                            }
                        }

                        // Vertical separator
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .width(1.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        // Highlighted Code Text
                        Text(
                            text = highlightedText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 19.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                    }
                }
            }
        }
    }
}
