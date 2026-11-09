package com.birkneo.Renai.ui.chat.components

import android.content.Intent
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun RichMessageContent(
    text: String,
    isUser: Boolean = false,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    onUrlClick: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val view = LocalView.current
    val linkColor = if (isUser) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.primary
    }
    val inlineCodeBg = if (isUser) {
        MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)
    }

    val segments = remember(text) { parseMessageSegments(text) }
    val allExtractedUrls = remember(text) {
        val urlRegex = Regex("""(\[([^\]]+)\]\((https?://[^\s\)]+)\))|(https?://[^\s\(\)\[\]<>"]+)""")
        val set = LinkedHashSet<String>()
        urlRegex.findAll(text).forEach { match ->
            val rawUrl = match.groups[3]?.value ?: match.value
            val cleanUrl = rawUrl.trimEnd('.', ',', ';', ':', ')', ']')
            if (cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
                set.add(cleanUrl)
            }
        }
        set.toList()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        segments.forEach { segment ->
            when (segment) {
                is MessageSegment.Prose -> {
                    FormattedProseBlock(
                        text = segment.content,
                        contentColor = contentColor,
                        linkColor = linkColor,
                        inlineCodeBg = inlineCodeBg,
                        onUrlClick = onUrlClick
                    )
                }
                is MessageSegment.CodeBlock -> {
                    CodeBlockIsland(
                        language = segment.language,
                        code = segment.code
                    )
                }
                is MessageSegment.Table -> {
                    MarkdownTableIsland(
                        headers = segment.headers,
                        rows = segment.rows,
                        linkColor = linkColor,
                        inlineCodeBg = inlineCodeBg
                    )
                }
            }
        }

        if (allExtractedUrls.isNotEmpty() && !isUser) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                allExtractedUrls.forEachIndexed { index, url ->
                    Surface(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            if (onUrlClick != null) {
                                onUrlClick(url)
                            } else {
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    context.startActivity(intent)
                                }
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 10.sp
                                )
                            }
                            Text(
                                text = extractCleanDomain(url),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun extractCleanDomain(url: String): String {
    return runCatching {
        Uri.parse(url).host?.removePrefix("www.") ?: url
    }.getOrDefault(url)
}

internal fun formatCompactUrlDisplay(url: String): String {
    return runCatching {
        val uri = Uri.parse(url)
        val host = uri.host?.removePrefix("www.") ?: return url
        val path = uri.path?.trimEnd('/') ?: ""
        if (path.isEmpty() || path == "/") {
            host
        } else {
            val shortPath = if (path.length > 24) path.take(22) + "…" else path
            "$host$shortPath"
        }
    }.getOrDefault(url)
}
