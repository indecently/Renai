package com.birkneo.Renai.ui.chat.components

import android.content.Intent
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp

@Composable
internal fun FormattedProseBlock(
    text: String,
    contentColor: Color,
    linkColor: Color,
    inlineCodeBg: Color,
    onUrlClick: ((String) -> Unit)?
) {
    val context = LocalContext.current
    val view = LocalView.current

    val annotatedString = remember(text, contentColor, linkColor, inlineCodeBg) {
        buildMarkdownAnnotatedString(
            rawText = text,
            linkColor = linkColor,
            inlineCodeBg = inlineCodeBg
        )
    }

    ClickableText(
        text = annotatedString,
        style = MaterialTheme.typography.bodyLarge.copy(
            color = contentColor,
            lineHeight = 23.sp
        ),
        onClick = { offset ->
            annotatedString.getStringAnnotations(tag = "URL", start = offset, end = offset)
                .firstOrNull()?.let { annotation ->
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    val url = annotation.item
                    if (onUrlClick != null) {
                        onUrlClick(url)
                    } else {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        }
                    }
                }
        }
    )
}

private fun buildMarkdownAnnotatedString(
    rawText: String,
    linkColor: Color,
    inlineCodeBg: Color
): AnnotatedString {
    val lines = rawText.lines()
    return buildAnnotatedString {
        lines.forEachIndexed { lineIndex, rawLine ->
            val trimmedStart = rawLine.trimStart()
            when {
                trimmedStart.startsWith("### ") -> {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp)) {
                        appendInlineFormatted(trimmedStart.removePrefix("### "), linkColor, inlineCodeBg)
                    }
                }
                trimmedStart.startsWith("## ") -> {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp)) {
                        appendInlineFormatted(trimmedStart.removePrefix("## "), linkColor, inlineCodeBg)
                    }
                }
                trimmedStart.startsWith("# ") -> {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 19.sp)) {
                        appendInlineFormatted(trimmedStart.removePrefix("# "), linkColor, inlineCodeBg)
                    }
                }
                trimmedStart.startsWith("* ") || trimmedStart.startsWith("- ") -> {
                    val indentCount = rawLine.length - trimmedStart.length
                    if (indentCount > 0) append(" ".repeat(indentCount.coerceAtMost(6)))
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = linkColor)) {
                        append("•  ")
                    }
                    appendInlineFormatted(trimmedStart.substring(2), linkColor, inlineCodeBg)
                }
                else -> {
                    appendInlineFormatted(rawLine, linkColor, inlineCodeBg)
                }
            }
            if (lineIndex < lines.lastIndex) {
                append("\n")
            }
        }
    }
}

private val inlineTokenRegex = Regex(
    """(\[([^\]]+)\]\((https?://[^\s\)]+)\))|(https?://[^\s\(\)\[\]<>"]+)|(\*\*([^*]+)\*\*)|(`([^`]+)`)"""
)

internal fun AnnotatedString.Builder.appendInlineFormatted(
    line: String,
    linkColor: Color,
    inlineCodeBg: Color
) {
    var lastIndex = 0
    inlineTokenRegex.findAll(line).forEach { match ->
        val start = match.range.first
        val end = match.range.last + 1
        if (start > lastIndex) {
            append(line.substring(lastIndex, start))
        }

        when {
            // 1. Markdown link [label](url)
            match.groups[1] != null -> {
                val rawLabel = match.groups[2]?.value.orEmpty()
                val rawUrl = match.groups[3]?.value.orEmpty()
                val cleanUrl = rawUrl.trimEnd('.', ',', ';', ':', ')', ']')
                val displayLabel = if (rawLabel.startsWith("http://") || rawLabel.startsWith("https://")) {
                    formatCompactUrlDisplay(cleanUrl)
                } else {
                    rawLabel
                }
                pushStringAnnotation(tag = "URL", annotation = cleanUrl)
                withStyle(
                    SpanStyle(
                        color = linkColor,
                        textDecoration = TextDecoration.Underline,
                        fontWeight = FontWeight.SemiBold
                    )
                ) {
                    append(displayLabel)
                }
                pop()
            }
            // 2. Bare URL https://...
            match.groups[4] != null -> {
                val rawUrl = match.value
                val cleanUrl = rawUrl.trimEnd('.', ',', ';', ':', ')', ']')
                val trailing = rawUrl.substring(cleanUrl.length)
                pushStringAnnotation(tag = "URL", annotation = cleanUrl)
                withStyle(
                    SpanStyle(
                        color = linkColor,
                        textDecoration = TextDecoration.Underline,
                        fontWeight = FontWeight.SemiBold
                    )
                ) {
                    append(formatCompactUrlDisplay(cleanUrl))
                }
                pop()
                if (trailing.isNotEmpty()) {
                    append(trailing)
                }
            }
            // 3. Bold **text**
            match.groups[5] != null -> {
                val boldContent = match.groups[6]?.value.orEmpty()
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    if (boldContent.contains('`')) {
                        appendInlineFormatted(boldContent, linkColor, inlineCodeBg)
                    } else {
                        append(boldContent)
                    }
                }
            }
            // 4. Inline code `code`
            match.groups[7] != null -> {
                val codeContent = match.groups[8]?.value.orEmpty()
                withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = inlineCodeBg,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                ) {
                    append(" $codeContent ")
                }
            }
        }
        lastIndex = end
    }
    if (lastIndex < line.length) {
        append(line.substring(lastIndex))
    }
}
