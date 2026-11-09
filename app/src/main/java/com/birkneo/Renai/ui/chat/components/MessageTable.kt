package com.birkneo.Renai.ui.chat.components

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
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun MarkdownTableIsland(
    headers: List<String>,
    rows: List<List<String>>,
    linkColor: Color,
    inlineCodeBg: Color
) {
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val headerBgColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
    val evenRowBgColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
    val oddRowBgColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f)

    val columnWidths = remember(headers, rows) {
        headers.indices.map { colIndex ->
            val headerLen = headers[colIndex].replace("`", "").replace("**", "").length
            val maxRowLen = rows.maxOfOrNull { row ->
                row.getOrNull(colIndex)?.replace("`", "")?.replace("**", "")?.length ?: 0
            } ?: 0
            val maxChars = maxOf(headerLen, maxRowLen)
            val calculated = (maxChars * 7 + 28).coerceIn(108, 220)
            calculated.dp
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(width = 1.dp, color = borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            Column(modifier = Modifier.width(IntrinsicSize.Max)) {
                // Header Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .background(headerBgColor),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    headers.forEachIndexed { colIndex, headerText ->
                        val colWidth = columnWidths.getOrElse(colIndex) { 140.dp }
                        val annotatedHeader = remember(headerText, linkColor, inlineCodeBg) {
                            buildAnnotatedString {
                                appendInlineFormatted(headerText, linkColor, inlineCodeBg)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .width(colWidth)
                                .fillMaxHeight()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = annotatedHeader,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (colIndex < headers.lastIndex) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .width(1.dp)
                                    .background(borderColor)
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = borderColor)

                // Data Rows
                rows.forEachIndexed { rowIndex, rowCells ->
                    val rowBg = if (rowIndex % 2 == 0) evenRowBgColor else oddRowBgColor
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .background(rowBg),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        rowCells.forEachIndexed { colIndex, cellText ->
                            val colWidth = columnWidths.getOrElse(colIndex) { 140.dp }
                            val annotatedCell = remember(cellText, linkColor, inlineCodeBg) {
                                buildAnnotatedString {
                                    appendInlineFormatted(cellText, linkColor, inlineCodeBg)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .width(colWidth)
                                    .fillMaxHeight()
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(
                                    text = annotatedCell,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        lineHeight = 20.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            if (colIndex < rowCells.lastIndex) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .width(1.dp)
                                        .background(borderColor)
                                )
                            }
                        }
                    }
                    if (rowIndex < rows.lastIndex) {
                        HorizontalDivider(thickness = 0.5.dp, color = borderColor)
                    }
                }
            }
        }
    }
}
