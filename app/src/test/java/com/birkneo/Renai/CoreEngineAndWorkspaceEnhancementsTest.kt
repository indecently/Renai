package com.birkneo.Renai

import com.birkneo.Renai.ui.workspace.models.DiffCalculator
import com.birkneo.Renai.ui.workspace.models.DiffLineType
import com.birkneo.Renai.ui.workspace.models.FileDiff
import org.junit.Assert.*
import org.junit.Test

class CoreEngineAndWorkspaceEnhancementsTest {

    @Test
    fun testDiffCalculatorComputesAdditionsDeletionsAndUnchanged() {
        val original = """
            fun greet() {
                println("Hello Old")
                println("Same")
            }
        """.trimIndent()

        val proposed = """
            fun greet() {
                println("Hello New")
                println("Same")
                println("Added Line")
            }
        """.trimIndent()

        val diffLines = DiffCalculator.computeDiffLines(original, proposed)
        assertTrue(diffLines.isNotEmpty())

        val additions = diffLines.filter { it.type == DiffLineType.ADDED }
        val deletions = diffLines.filter { it.type == DiffLineType.DELETED }
        val unchanged = diffLines.filter { it.type == DiffLineType.UNCHANGED }

        assertTrue("Should detect added lines", additions.isNotEmpty())
        assertTrue("Should detect deleted lines", deletions.isNotEmpty())
        assertTrue("Should detect unchanged lines", unchanged.isNotEmpty())

        assertTrue(deletions.any { it.text.contains("Hello Old") })
        assertTrue(additions.any { it.text.contains("Hello New") })
        assertTrue(additions.any { it.text.contains("Added Line") })
        assertTrue(unchanged.any { it.text.contains("Same") })
    }

    @Test
    fun testDiffCalculatorPureCreationAndDeletion() {
        // Pure creation
        val created = DiffCalculator.computeDiffLines("", "line 1\nline 2")
        assertEquals(2, created.size)
        assertTrue(created.all { it.type == DiffLineType.ADDED })

        // Pure deletion
        val deleted = DiffCalculator.computeDiffLines("line 1\nline 2", "")
        assertEquals(2, deleted.size)
        assertTrue(deleted.all { it.type == DiffLineType.DELETED })
    }

    @Test
    fun testFileDiffAccurateLineStats() {
        val original = "A\nB\nC"
        val proposed = "A\nB2\nC\nD"

        val fileDiff = FileDiff(
            path = "test.txt",
            originalContent = original,
            proposedContent = proposed
        )

        val (additions, deletions) = DiffCalculator.calculateDiffStats(original, proposed)
        assertEquals(additions, fileDiff.additions)
        assertEquals(deletions, fileDiff.deletions)
        assertTrue(fileDiff.additions >= 2) // B2 and D
        assertTrue(fileDiff.deletions >= 1) // B
    }

    @Test
    fun testDiffCalculatorIdenticalContent() {
        val code = "val x = 1\nval y = 2"
        val diffLines = DiffCalculator.computeDiffLines(code, code)
        assertEquals(2, diffLines.size)
        assertTrue(diffLines.all { it.type == DiffLineType.UNCHANGED })

        val (additions, deletions) = DiffCalculator.calculateDiffStats(code, code)
        assertEquals(0, additions)
        assertEquals(0, deletions)
    }
}
