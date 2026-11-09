package com.birkneo.Renai.ui.chat.components

internal sealed class MessageSegment {
    data class Prose(val content: String) : MessageSegment()
    data class CodeBlock(val language: String, val code: String) : MessageSegment()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MessageSegment()
}

internal fun parseMessageSegments(text: String): List<MessageSegment> {
    val rawSegments = mutableListOf<MessageSegment>()
    if (!text.contains("```")) {
        rawSegments.add(MessageSegment.Prose(text))
    } else {
        val regex = Regex("""```([a-zA-Z0-9_+-]*)\n?([\s\S]*?)```""")
        var lastIndex = 0
        regex.findAll(text).forEach { match ->
            if (match.range.first > lastIndex) {
                val prose = text.substring(lastIndex, match.range.first).trim('\n')
                if (prose.isNotBlank()) {
                    rawSegments.add(MessageSegment.Prose(prose))
                }
            }
            val lang = match.groups[1]?.value?.trim().orEmpty()
            val code = match.groups[2]?.value?.trimEnd().orEmpty()
            rawSegments.add(MessageSegment.CodeBlock(lang, code))
            lastIndex = match.range.last + 1
        }
        if (lastIndex < text.length) {
            val remaining = text.substring(lastIndex)
            val openFenceIndex = remaining.indexOf("```")
            if (openFenceIndex >= 0) {
                val beforeFence = remaining.substring(0, openFenceIndex).trim('\n')
                if (beforeFence.isNotBlank()) {
                    rawSegments.add(MessageSegment.Prose(beforeFence))
                }
                val afterFence = remaining.substring(openFenceIndex + 3)
                val firstNewline = afterFence.indexOf('\n')
                val lang = if (firstNewline >= 0) afterFence.substring(0, firstNewline).trim() else ""
                val code = if (firstNewline >= 0) afterFence.substring(firstNewline + 1).trimEnd() else afterFence.trimEnd()
                rawSegments.add(MessageSegment.CodeBlock(lang, code))
            } else {
                val trimmedRemaining = remaining.trim('\n')
                if (trimmedRemaining.isNotBlank()) {
                    rawSegments.add(MessageSegment.Prose(trimmedRemaining))
                }
            }
        }
    }

    val finalSegments = mutableListOf<MessageSegment>()
    rawSegments.forEach { seg ->
        when (seg) {
            is MessageSegment.Prose -> finalSegments.addAll(splitProseIntoTables(seg.content))
            else -> finalSegments.add(seg)
        }
    }
    return if (finalSegments.isEmpty()) listOf(MessageSegment.Prose(text)) else finalSegments
}

private fun isTableSeparatorLine(line: String): Boolean {
    val trimmed = line.trim()
    if (!trimmed.contains('|') || !trimmed.contains('-')) return false
    val cells = parseTableCells(trimmed)
    return cells.isNotEmpty() && cells.all { cell ->
        cell.isNotEmpty() && cell.all { ch -> ch == '-' || ch == ':' || ch == ' ' } && cell.contains('-')
    }
}

private fun isTableCandidateLine(line: String): Boolean {
    val trimmed = line.trim()
    if (!trimmed.contains('|')) return false
    return trimmed.startsWith('|') || trimmed.endsWith('|') || trimmed.count { it == '|' } >= 2
}

private fun parseTableCells(line: String): List<String> {
    var trimmed = line.trim()
    if (trimmed.startsWith('|')) trimmed = trimmed.substring(1)
    if (trimmed.endsWith('|')) trimmed = trimmed.substring(0, trimmed.length - 1)
    return trimmed.split('|').map { it.trim() }
}

private fun splitProseIntoTables(prose: String): List<MessageSegment> {
    if (!prose.contains('|')) return listOf(MessageSegment.Prose(prose))
    val lines = prose.lines()
    val result = mutableListOf<MessageSegment>()
    val currentProseLines = mutableListOf<String>()

    fun flushProse() {
        val joined = currentProseLines.joinToString("\n").trim('\n')
        if (joined.isNotBlank()) {
            result.add(MessageSegment.Prose(joined))
        }
        currentProseLines.clear()
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val nextLine = lines.getOrNull(i + 1)
        if (isTableCandidateLine(line) && nextLine != null && isTableSeparatorLine(nextLine)) {
            flushProse()
            val headers = parseTableCells(line)
            val colCount = headers.size.coerceAtLeast(1)
            val rows = mutableListOf<List<String>>()
            i += 2 // skip header and separator
            while (i < lines.size && isTableCandidateLine(lines[i])) {
                if (!isTableSeparatorLine(lines[i])) {
                    val rawCells = parseTableCells(lines[i])
                    val normalized = List(colCount) { idx -> rawCells.getOrNull(idx).orEmpty() }
                    rows.add(normalized)
                }
                i++
            }
            result.add(MessageSegment.Table(headers = headers, rows = rows))
        } else {
            currentProseLines.add(line)
            i++
        }
    }
    flushProse()
    return if (result.isEmpty()) listOf(MessageSegment.Prose(prose)) else result
}
