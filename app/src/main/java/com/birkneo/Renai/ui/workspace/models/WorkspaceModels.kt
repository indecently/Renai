package com.birkneo.Renai.ui.workspace.models

import java.util.UUID

enum class ProjectTemplate(val displayName: String, val defaultFileName: String, val defaultContent: String, val language: String) {
    KOTLIN_ANDROID(
        displayName = "Kotlin / Android",
        defaultFileName = "MainActivity.kt",
        defaultContent = """package com.example.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Greeting("Mobile Agentic Workspace")
        }
    }
}

@Composable
fun Greeting(name: String) {
    Text(text = "Hello, ${'$'}name!")
}
""".trimIndent(),
        language = "kotlin"
    ),
    PYTHON_SCRIPT(
        displayName = "Python AI Agent",
        defaultFileName = "agent.py",
        defaultContent = """# Mobile AI Agent Script
import sys

def main():
    print("Executing AI Agent workflow...")
    # Add agent logic here

if __name__ == "__main__":
    main()
""".trimIndent(),
        language = "python"
    ),
    WEB_FRONTEND(
        displayName = "Web / HTML App",
        defaultFileName = "index.html",
        defaultContent = """<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>Renai Workspace</title>
    <style>
        body { font-family: sans-serif; background: #201a17; color: #ece0db; padding: 20px; }
        .card { background: #342a25; border-radius: 16px; padding: 20px; }
    </style>
</head>
<body>
    <div class="card">
        <h1>Agentic Workspace UI</h1>
        <p>Built with local AI inference.</p>
    </div>
</body>
</html>
""".trimIndent(),
        language = "html"
    ),
    CUSTOM(
        displayName = "Empty Workspace",
        defaultFileName = "README.md",
        defaultContent = """# Custom Coding Workspace

Use local Gemma AI inference to design, build, refactor, and test code on device.
""".trimIndent(),
        language = "markdown"
    )
}

data class WorkspaceProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String,
    val template: ProjectTemplate = ProjectTemplate.KOTLIN_ANDROID,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class WorkspaceFile(
    val id: String = UUID.randomUUID().toString(),
    val projectId: String,
    val path: String,
    val content: String,
    val language: String
)

enum class StepStatus {
    PENDING,
    IN_PROGRESS,
    COMPLETED,
    FAILED
}

data class AgentStep(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val description: String,
    val status: StepStatus = StepStatus.PENDING,
    val output: String? = null
)

// Agentic File System Diff Representation
enum class DiffLineType {
    UNCHANGED,
    ADDED,
    DELETED
}

data class DiffLine(
    val type: DiffLineType,
    val text: String,
    val oldLineNumber: Int? = null,
    val newLineNumber: Int? = null
)

object DiffCalculator {
    fun computeDiffLines(originalContent: String, proposedContent: String): List<DiffLine> {
        val originalLines = if (originalContent.isEmpty()) emptyList() else originalContent.lines()
        val proposedLines = if (proposedContent.isEmpty()) emptyList() else proposedContent.lines()

        if (originalLines.isEmpty() && proposedLines.isEmpty()) return emptyList()
        if (originalLines.isEmpty()) {
            return proposedLines.mapIndexed { idx, line ->
                DiffLine(DiffLineType.ADDED, line, null, idx + 1)
            }
        }
        if (proposedLines.isEmpty()) {
            return originalLines.mapIndexed { idx, line ->
                DiffLine(DiffLineType.DELETED, line, idx + 1, null)
            }
        }

        val m = originalLines.size
        val n = proposedLines.size

        // If line count is massive, use fast heuristic to avoid excessive memory on mobile
        if (m * n > 400_000) {
            val propSet = proposedLines.toSet()
            val origSet = originalLines.toSet()
            val result = mutableListOf<DiffLine>()
            var oldIdx = 1
            var newIdx = 1
            for (line in originalLines) {
                if (line !in propSet) {
                    result.add(DiffLine(DiffLineType.DELETED, line, oldIdx++, null))
                }
            }
            for (line in proposedLines) {
                if (line !in origSet) {
                    result.add(DiffLine(DiffLineType.ADDED, line, null, newIdx++))
                } else {
                    result.add(DiffLine(DiffLineType.UNCHANGED, line, oldIdx++, newIdx++))
                }
            }
            return result
        }

        // Longest Common Subsequence (LCS) table
        val lcs = Array(m + 1) { IntArray(n + 1) }
        for (i in 0 until m) {
            for (j in 0 until n) {
                lcs[i + 1][j + 1] = if (originalLines[i] == proposedLines[j]) {
                    lcs[i][j] + 1
                } else {
                    maxOf(lcs[i + 1][j], lcs[i][j + 1])
                }
            }
        }

        val diff = mutableListOf<DiffLine>()
        var i = m
        var j = n
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && originalLines[i - 1] == proposedLines[j - 1]) {
                diff.add(DiffLine(DiffLineType.UNCHANGED, originalLines[i - 1], i, j))
                i--
                j--
            } else if (j > 0 && (i == 0 || lcs[i][j - 1] >= lcs[i - 1][j])) {
                diff.add(DiffLine(DiffLineType.ADDED, proposedLines[j - 1], null, j))
                j--
            } else if (i > 0 && (j == 0 || lcs[i][j - 1] < lcs[i - 1][j])) {
                diff.add(DiffLine(DiffLineType.DELETED, originalLines[i - 1], i, null))
                i--
            }
        }
        return diff.reversed()
    }

    fun calculateDiffStats(originalContent: String, proposedContent: String): Pair<Int, Int> {
        val diff = computeDiffLines(originalContent, proposedContent)
        val additions = diff.count { it.type == DiffLineType.ADDED }
        val deletions = diff.count { it.type == DiffLineType.DELETED }
        return additions to deletions
    }
}

data class FileDiff(
    val path: String,
    val originalContent: String,
    val proposedContent: String,
    val additions: Int = DiffCalculator.calculateDiffStats(originalContent, proposedContent).first,
    val deletions: Int = DiffCalculator.calculateDiffStats(originalContent, proposedContent).second
)
