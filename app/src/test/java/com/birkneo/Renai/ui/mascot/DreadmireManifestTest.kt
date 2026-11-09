package com.birkneo.Renai.ui.mascot

import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ai.agent.TraceEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DreadmireManifestTest {

    @Test
    fun `parseAssemblyManifest parses bundled assembly-manifest json accurately`() {
        val assetFile = File("src/main/assets/dreadmire/assembly-manifest.json")
        assertTrue("Bundled assembly-manifest.json should exist in assets/dreadmire/", assetFile.exists())

        val jsonText = assetFile.readText()
        val manifest = DreadmireManifest.parseAssemblyManifest(jsonText)

        assertEquals(8, manifest.columns)
        assertEquals(11, manifest.rows)
        assertEquals(192, manifest.cellWidth)
        assertEquals(208, manifest.cellHeight)
        assertEquals(1536, manifest.sheetWidthPx)
        assertEquals(2288, manifest.sheetHeightPx)
        assertEquals(SpriteCell(rowIndex = 0, columnIndex = 0), manifest.neutralFrame)
        assertEquals(16, manifest.lookDirections.size)

        // Verify first and last look directions
        val firstLook = manifest.lookDirections.first()
        assertEquals(0.0f, firstLook.degrees, 0.01f)
        assertEquals(SpriteCell(rowIndex = 9, columnIndex = 0), SpriteCell(firstLook.rowIndex, firstLook.columnIndex))

        val lastLook = manifest.lookDirections.last()
        assertEquals(337.5f, lastLook.degrees, 0.01f)
        assertEquals(SpriteCell(rowIndex = 10, columnIndex = 7), SpriteCell(lastLook.rowIndex, lastLook.columnIndex))
    }

    @Test
    fun `parseValidationManifest parses bundled validation-extended json and matches animation states`() {
        val validationFile = File("src/main/assets/dreadmire/validation-extended.json")
        assertTrue("Bundled validation-extended.json should exist in assets/dreadmire/", validationFile.exists())

        val spritesheetFile = File("src/main/assets/dreadmire/spritesheet-extended.png")
        assertTrue("Bundled spritesheet-extended.png should exist in assets/dreadmire/", spritesheetFile.exists())
        assertTrue("Bundled spritesheet-extended.png should be non-empty", spritesheetFile.length() > 1_000_000L)

        val report = DreadmireManifest.parseValidationManifest(validationFile.readText())
        assertTrue(report.ok)
        assertEquals(8, report.columns)
        assertEquals(11, report.rows)
        assertEquals(88, report.cells.size)

        // Verify every DreadmireAnimationState row and frameCount matches validation-extended.json
        DreadmireAnimationState.entries.forEach { state ->
            val rowCells = report.cells.filter { it.row == state.row }
            assertEquals(8, rowCells.size)
            val usedCells = rowCells.filter { it.used }
            assertEquals(
                "Frame count for ${state.name} (row ${state.row}) must match validation-extended.json",
                usedCells.size,
                state.frameCount
            )
            assertTrue("All used cells in row ${state.row} must have non-transparent pixels", usedCells.all { it.nontransparent_pixels > 0 })
        }
    }

    @Test
    fun `getCellPixelRect and getAnimationFrameRect compute exact 192x208 cell bounds`() {
        val manifest = DreadmireManifest.DEFAULT_MANIFEST

        // Neutral frame (0, 0)
        val neutralRect = manifest.getCellPixelRect(0, 0)
        assertEquals(SpritePixelRect(srcX = 0, srcY = 0, width = 192, height = 208), neutralRect)

        // Thinking row (row 7), frame 5
        val thinkingRect = manifest.getAnimationFrameRect(DreadmireAnimationState.THINKING, 5)
        assertEquals(SpritePixelRect(srcX = 5 * 192, srcY = 7 * 208, width = 192, height = 208), thinkingRect)

        // Bottom-right look cell (row 10, col 7)
        val lastLookRect = manifest.getCellPixelRect(10, 7)
        assertEquals(SpritePixelRect(srcX = 7 * 192, srcY = 10 * 208, width = 192, height = 208), lastLookRect)
        assertEquals(manifest.sheetWidthPx, lastLookRect.srcX + lastLookRect.width)
        assertEquals(manifest.sheetHeightPx, lastLookRect.srcY + lastLookRect.height)
    }

    @Test
    fun `getLookDirectionCell snaps angles across 0 to 360 wrap-around accurately`() {
        val manifest = DreadmireManifest.DEFAULT_MANIFEST

        assertEquals(SpriteCell(9, 0), manifest.getLookDirectionCell(0f))
        assertEquals(SpriteCell(9, 0), manifest.getLookDirectionCell(360f))
        assertEquals(SpriteCell(9, 0), manifest.getLookDirectionCell(355f))
        assertEquals(SpriteCell(9, 4), manifest.getLookDirectionCell(90f))
        assertEquals(SpriteCell(10, 0), manifest.getLookDirectionCell(180f))
        assertEquals(SpriteCell(10, 4), manifest.getLookDirectionCell(270f))
        assertEquals(SpriteCell(10, 7), manifest.getLookDirectionCell(-22.5f))

        // Vector gaze helper
        assertEquals(SpriteCell(9, 0), manifest.getLookCellFromVector(10f, 0f))
        assertEquals(SpriteCell(9, 4), manifest.getLookCellFromVector(0f, 10f))
        assertEquals(manifest.neutralFrame, manifest.getLookCellFromVector(0f, 0f))
    }

    @Test
    fun `contextual state resolvers map Chat, Workspace, TraceEvent and Onboarding states properly`() {
        // Chat state resolution
        assertEquals(
            DreadmireAnimationState.FAILED,
            resolveChatMascotState(
                modelStatus = ModelStatus.Error("OOM"),
                isGenerating = false,
                isRecording = false,
                isCompressingContext = false
            )
        )
        assertEquals(
            DreadmireAnimationState.WAITING,
            resolveChatMascotState(
                modelStatus = ModelStatus.Ready,
                isGenerating = false,
                isRecording = true,
                isCompressingContext = false
            )
        )
        assertEquals(
            DreadmireAnimationState.THINKING,
            resolveChatMascotState(
                modelStatus = ModelStatus.Ready,
                isGenerating = true,
                isRecording = false,
                isCompressingContext = false
            )
        )
        assertEquals(
            DreadmireAnimationState.REVIEW,
            resolveChatMascotState(
                modelStatus = ModelStatus.Ready,
                isGenerating = false,
                isRecording = false,
                isCompressingContext = false,
                hasInputText = true
            )
        )

        // TraceEvent state resolution
        assertEquals(
            DreadmireAnimationState.THINKING,
            resolveTraceEventMascotState(TraceEvent.Thought("Planning refactor"))
        )
        assertEquals(
            DreadmireAnimationState.REVIEW,
            resolveTraceEventMascotState(TraceEvent.ToolExecution("read_file", "MainActivity.kt"))
        )
        assertEquals(
            DreadmireAnimationState.RUNNING_RIGHT,
            resolveTraceEventMascotState(TraceEvent.ToolExecution("stage_edit", "MainActivity.kt"))
        )
        assertEquals(
            DreadmireAnimationState.JUMPING,
            resolveTraceEventMascotState(TraceEvent.Completed("Done"))
        )
        assertEquals(
            DreadmireAnimationState.FAILED,
            resolveTraceEventMascotState(TraceEvent.Error("Syntax error"))
        )
        assertFalse(DreadmireAnimationState.FAILED.loop)
        assertTrue(DreadmireAnimationState.IDLE.loop)
    }
}
