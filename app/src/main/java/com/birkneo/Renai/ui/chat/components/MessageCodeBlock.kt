package com.birkneo.Renai.ui.chat.components

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.birkneo.Renai.ui.theme.AppIcons
import kotlinx.coroutines.delay

@Composable
internal fun CodeBlockIsland(
    language: String,
    code: String
) {
    val clipboardManager = LocalClipboardManager.current
    val view = LocalView.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val commentColor = MaterialTheme.colorScheme.outline
    val codeTextColor = MaterialTheme.colorScheme.onSurface

    val highlightedCode = remember(code, primaryColor, tertiaryColor, secondaryColor, commentColor, codeTextColor) {
        highlightCodeSyntax(
            code = code,
            keywordColor = primaryColor,
            stringColor = tertiaryColor,
            typeColor = secondaryColor,
            commentColor = commentColor,
            defaultColor = codeTextColor
        )
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Code Block Header Pill Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Code,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = language.ifBlank { "code" }.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Surface(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        clipboardManager.setText(AnnotatedString(code))
                        copied = true
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = if (copied) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                    } else {
                        Color.Transparent
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (copied) AppIcons.Check else AppIcons.Copy,
                            contentDescription = "Copy Code",
                            tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (copied) "Copied" else "Copy",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp)
            ) {
                Text(
                    text = highlightedCode,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 19.sp
                    )
                )
            }
        }
    }
}

private val syntaxTokenRegex = Regex(
    """(//[^\n]*|#[^\n]*)|("[^"\\]*(?:\\.[^"\\]*)*"|'[^'\\]*(?:\\.[^'\\]*)*')|\b(fun|val|var|class|object|interface|return|if|else|when|for|while|do|try|catch|finally|import|package|suspend|override|private|public|protected|internal|data|sealed|enum|companion|async|await|launch|const|def|from|as|in|is|null|true|false|void|int|boolean|let|function)\b|\b([A-Z][a-zA-Z0-9_]*)\b"""
)

private fun highlightCodeSyntax(
    code: String,
    keywordColor: Color,
    stringColor: Color,
    typeColor: Color,
    commentColor: Color,
    defaultColor: Color
): AnnotatedString {
    return buildAnnotatedString {
        withStyle(SpanStyle(color = defaultColor)) {
            var lastIndex = 0
            syntaxTokenRegex.findAll(code).forEach { match ->
                val start = match.range.first
                val end = match.range.last + 1
                if (start > lastIndex) {
                    append(code.substring(lastIndex, start))
                }
                when {
                    match.groups[1] != null -> {
                        withStyle(SpanStyle(color = commentColor, fontStyle = FontStyle.Italic)) {
                            append(match.value)
                        }
                    }
                    match.groups[2] != null -> {
                        withStyle(SpanStyle(color = stringColor)) {
                            append(match.value)
                        }
                    }
                    match.groups[3] != null -> {
                        withStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold)) {
                            append(match.value)
                        }
                    }
                    match.groups[4] != null -> {
                        withStyle(SpanStyle(color = typeColor)) {
                            append(match.value)
                        }
                    }
                    else -> append(match.value)
                }
                lastIndex = end
            }
            if (lastIndex < code.length) {
                append(code.substring(lastIndex))
            }
        }
    }
}
