package com.birkneo.Renai.ui.mascot

import android.content.Context
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ai.agent.TraceEvent
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Coordinates of a single frame cell in the Dreadmire 8x11 sprite sheet (`192x208` px per cell).
 */
@Serializable
data class SpriteCell(
    val rowIndex: Int,
    val columnIndex: Int
)

/**
 * Pixel source rectangle within the `1536x2288` sprite sheet bitmap.
 */
data class SpritePixelRect(
    val srcX: Int,
    val srcY: Int,
    val width: Int,
    val height: Int
)

@Serializable
data class SpritesheetLayout(
    val columns: Int = 8,
    val rows: Int = 11,
    val cellWidth: Int = 192,
    val cellHeight: Int = 208,
    val lookDirectionCount: Int = 16,
    val neutralLookFrame: SpriteCell = SpriteCell(rowIndex = 0, columnIndex = 0)
)

@Serializable
data class LookDirectionSpec(
    val degrees: Float,
    val rowIndex: Int,
    val columnIndex: Int
)

@Serializable
data class DreadmireAssemblyManifest(
    val spritesheetPath: String = "spritesheet-extended-raw.png",
    val spritesheetLayout: SpritesheetLayout = SpritesheetLayout(),
    val lookDirections: List<LookDirectionSpec> = DreadmireManifest.DEFAULT_LOOK_DIRECTIONS
) {
    val columns: Int get() = spritesheetLayout.columns
    val rows: Int get() = spritesheetLayout.rows
    val cellWidth: Int get() = spritesheetLayout.cellWidth
    val cellHeight: Int get() = spritesheetLayout.cellHeight
    val sheetWidthPx: Int get() = columns * cellWidth
    val sheetHeightPx: Int get() = rows * cellHeight
    val neutralFrame: SpriteCell get() = spritesheetLayout.neutralLookFrame

    fun getCellPixelRect(row: Int, col: Int): SpritePixelRect =
        DreadmireManifest.getPixelRect(SpriteCell(rowIndex = row, columnIndex = col), spritesheetLayout)

    fun getAnimationFrameRect(state: DreadmireAnimationState, frameIndex: Int): SpritePixelRect {
        val cell = DreadmireManifest.getAnimationFrameCell(state, frameIndex)
        return DreadmireManifest.getPixelRect(cell, spritesheetLayout)
    }

    fun getLookDirectionSpec(angleDegrees: Float): LookDirectionSpec =
        DreadmireManifest.getLookDirectionSpec(angleDegrees, lookDirections)

    fun getLookDirectionCell(angleDegrees: Float): SpriteCell =
        DreadmireManifest.getLookDirectionCell(angleDegrees, lookDirections)

    fun getLookCellFromVector(dx: Float, dy: Float): SpriteCell =
        DreadmireManifest.getLookCellFromVector(dx, dy)
}

@Serializable
data class ValidationCellEntry(
    val state: String,
    val row: Int,
    val column: Int,
    val used: Boolean,
    val nontransparent_pixels: Int = 0,
    val opaque_chroma_key_pixels: Int = 0,
    val chroma_fringe_pixels: Int = 0
)

@Serializable
data class DreadmireValidationManifest(
    val ok: Boolean = true,
    val columns: Int = 8,
    val rows: Int = 11,
    val width: Int = 1536,
    val height: Int = 2288,
    val cells: List<ValidationCellEntry> = emptyList()
)

/**
 * All animated states defined in Dreadmire's extended sprite sheet (`validation-extended.json`).
 */
enum class DreadmireAnimationState(
    val stateKey: String,
    val row: Int,
    val frameCount: Int,
    val defaultFrameDurationMs: Long,
    val displayName: String,
    val statusBadge: String,
    val loop: Boolean = true
) {
    IDLE(
        stateKey = "idle",
        row = 0,
        frameCount = 6,
        defaultFrameDurationMs = 210L,
        displayName = "Idle",
        statusBadge = "Ready"
    ),
    RUNNING_RIGHT(
        stateKey = "running-right",
        row = 1,
        frameCount = 8,
        defaultFrameDurationMs = 95L,
        displayName = "Dashing Right",
        statusBadge = "Executing"
    ),
    RUNNING_LEFT(
        stateKey = "running-left",
        row = 2,
        frameCount = 8,
        defaultFrameDurationMs = 95L,
        displayName = "Dashing Left",
        statusBadge = "Navigating"
    ),
    WAVING(
        stateKey = "waving",
        row = 3,
        frameCount = 4,
        defaultFrameDurationMs = 155L,
        displayName = "Waving",
        statusBadge = "Greeting"
    ),
    JUMPING(
        stateKey = "jumping",
        row = 4,
        frameCount = 5,
        defaultFrameDurationMs = 130L,
        displayName = "Celebrating",
        statusBadge = "Excited"
    ),
    FAILED(
        stateKey = "failed",
        row = 5,
        frameCount = 8,
        defaultFrameDurationMs = 165L,
        displayName = "Recovering",
        statusBadge = "Alert",
        loop = false
    ),
    WAITING(
        stateKey = "waiting",
        row = 6,
        frameCount = 6,
        defaultFrameDurationMs = 165L,
        displayName = "Attentive",
        statusBadge = "Listening"
    ),
    THINKING(
        stateKey = "running",
        row = 7,
        frameCount = 6,
        defaultFrameDurationMs = 145L,
        displayName = "Thinking",
        statusBadge = "Reasoning"
    ),
    REVIEW(
        stateKey = "review",
        row = 8,
        frameCount = 6,
        defaultFrameDurationMs = 155L,
        displayName = "Reviewing",
        statusBadge = "Inspecting"
    );

    val frameDurationMs: Long get() = defaultFrameDurationMs
    val displayLabel: String get() = displayName

    fun frameCells(): List<SpriteCell> =
        (0 until frameCount).map { col -> SpriteCell(rowIndex = row, columnIndex = col) }

    companion object {
        fun fromStateKey(key: String): DreadmireAnimationState {
            val normalized = key.trim().lowercase()
            return entries.find { it.stateKey == normalized } ?: IDLE
        }
    }
}

/**
 * Deterministic manifest authority for the Dreadmire in-app mascot (`1536x2288`, `8x11` grid of `192x208` cells).
 */
object DreadmireManifest {
    const val ASSET_SPRITESHEET_PATH = "dreadmire/spritesheet-extended.png"
    const val ASSET_ASSEMBLY_MANIFEST_PATH = "dreadmire/assembly-manifest.json"
    const val ASSET_VALIDATION_MANIFEST_PATH = "dreadmire/validation-extended.json"

    const val SHEET_WIDTH = 1536
    const val SHEET_HEIGHT = 2288
    const val COLUMNS = 8
    const val ROWS = 11
    const val CELL_WIDTH = 192
    const val CELL_HEIGHT = 208
    const val CELL_ASPECT_RATIO = CELL_WIDTH.toFloat() / CELL_HEIGHT.toFloat()

    val NEUTRAL_FRAME = SpriteCell(rowIndex = 0, columnIndex = 0)

    val DEFAULT_LOOK_DIRECTIONS: List<LookDirectionSpec> = listOf(
        LookDirectionSpec(degrees = 0.0f, rowIndex = 9, columnIndex = 0),
        LookDirectionSpec(degrees = 22.5f, rowIndex = 9, columnIndex = 1),
        LookDirectionSpec(degrees = 45.0f, rowIndex = 9, columnIndex = 2),
        LookDirectionSpec(degrees = 67.5f, rowIndex = 9, columnIndex = 3),
        LookDirectionSpec(degrees = 90.0f, rowIndex = 9, columnIndex = 4),
        LookDirectionSpec(degrees = 112.5f, rowIndex = 9, columnIndex = 5),
        LookDirectionSpec(degrees = 135.0f, rowIndex = 9, columnIndex = 6),
        LookDirectionSpec(degrees = 157.5f, rowIndex = 9, columnIndex = 7),
        LookDirectionSpec(degrees = 180.0f, rowIndex = 10, columnIndex = 0),
        LookDirectionSpec(degrees = 202.5f, rowIndex = 10, columnIndex = 1),
        LookDirectionSpec(degrees = 225.0f, rowIndex = 10, columnIndex = 2),
        LookDirectionSpec(degrees = 247.5f, rowIndex = 10, columnIndex = 3),
        LookDirectionSpec(degrees = 270.0f, rowIndex = 10, columnIndex = 4),
        LookDirectionSpec(degrees = 292.5f, rowIndex = 10, columnIndex = 5),
        LookDirectionSpec(degrees = 315.0f, rowIndex = 10, columnIndex = 6),
        LookDirectionSpec(degrees = 337.5f, rowIndex = 10, columnIndex = 7)
    )

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * Parses `assembly-manifest.json` content into a [DreadmireAssemblyManifest].
     */
    fun parseAssemblyManifest(jsonString: String): DreadmireAssemblyManifest {
        return runCatching {
            jsonParser.decodeFromString<DreadmireAssemblyManifest>(jsonString)
        }.getOrDefault(DreadmireAssemblyManifest())
    }

    /**
     * Parses `validation-extended.json` content into a [DreadmireValidationManifest].
     */
    fun parseValidationManifest(jsonString: String): DreadmireValidationManifest {
        return runCatching {
            jsonParser.decodeFromString<DreadmireValidationManifest>(jsonString)
        }.getOrDefault(DreadmireValidationManifest())
    }

    /**
     * Loads the assembly manifest from Android assets, falling back to default constants if unavailable.
     */
    fun loadAssemblyManifestFromAssets(context: Context): DreadmireAssemblyManifest {
        return runCatching {
            val raw = context.assets.open(ASSET_ASSEMBLY_MANIFEST_PATH).bufferedReader().use { it.readText() }
            parseAssemblyManifest(raw)
        }.getOrDefault(DreadmireAssemblyManifest())
    }

    /**
     * Computes the exact pixel source rectangle in the `1536x2288` sprite sheet for a given [SpriteCell].
     */
    fun getPixelRect(
        cell: SpriteCell,
        layout: SpritesheetLayout = SpritesheetLayout()
    ): SpritePixelRect {
        val safeRow = cell.rowIndex.coerceIn(0, layout.rows - 1)
        val safeCol = cell.columnIndex.coerceIn(0, layout.columns - 1)
        return SpritePixelRect(
            srcX = safeCol * layout.cellWidth,
            srcY = safeRow * layout.cellHeight,
            width = layout.cellWidth,
            height = layout.cellHeight
        )
    }

    /**
     * Resolves a frame cell for a given [DreadmireAnimationState] and frame index.
     */
    fun getAnimationFrameCell(state: DreadmireAnimationState, frameIndex: Int): SpriteCell {
        val safeFrame = if (state.frameCount > 0) {
            ((frameIndex % state.frameCount) + state.frameCount) % state.frameCount
        } else 0
        return SpriteCell(rowIndex = state.row, columnIndex = safeFrame)
    }

    val DEFAULT_MANIFEST = DreadmireAssemblyManifest()

    /**
     * Snaps any angle in degrees (`-∞..+∞`) to the nearest of the 16 directional [LookDirectionSpec] entries.
     */
    fun getLookDirectionSpec(
        angleDegrees: Float,
        lookDirections: List<LookDirectionSpec> = DEFAULT_LOOK_DIRECTIONS
    ): LookDirectionSpec {
        if (lookDirections.isEmpty()) {
            return LookDirectionSpec(degrees = 0f, rowIndex = NEUTRAL_FRAME.rowIndex, columnIndex = NEUTRAL_FRAME.columnIndex)
        }
        val normalized = ((angleDegrees % 360f) + 360f) % 360f
        val stepIndex = ((normalized / 22.5f).roundToInt()) % 16
        val targetDegrees = stepIndex * 22.5f
        return lookDirections.minByOrNull { spec ->
            val diff = kotlin.math.abs(spec.degrees - targetDegrees)
            minOf(diff, 360f - diff)
        } ?: lookDirections.first()
    }

    /**
     * Snaps any angle in degrees (`-∞..+∞`) to the nearest of the 16 directional look frames
     * in rows 9 and 10 (`0°` through `337.5°` in `22.5°` increments).
     */
    fun getLookDirectionCell(
        angleDegrees: Float,
        lookDirections: List<LookDirectionSpec> = DEFAULT_LOOK_DIRECTIONS
    ): SpriteCell {
        if (lookDirections.isEmpty()) return NEUTRAL_FRAME
        val match = getLookDirectionSpec(angleDegrees, lookDirections)
        return SpriteCell(rowIndex = match.rowIndex, columnIndex = match.columnIndex)
    }

    /**
     * Computes the look angle in degrees (`0° = right/east`, `90° = down/south`, `180° = left/west`, `270° = up/north`)
     * from a normalized vector `(dx, dy)` and returns the corresponding 16-direction [SpriteCell].
     */
    fun getLookCellFromVector(dx: Float, dy: Float): SpriteCell {
        if (dx == 0f && dy == 0f) return NEUTRAL_FRAME
        val radians = atan2(dy.toDouble(), dx.toDouble())
        val degrees = Math.toDegrees(radians).toFloat()
        return getLookDirectionCell(degrees)
    }

    /**
     * Maps live Chat screen state to the most expressive [DreadmireAnimationState].
     */
    fun resolveChatMascotState(
        modelStatus: ModelStatus,
        isGenerating: Boolean,
        isThinking: Boolean = false,
        isRecording: Boolean = false,
        isCompressingContext: Boolean = false,
        isSpeaking: Boolean = false,
        isSearchingWeb: Boolean = false,
        isReadingWebPage: Boolean = false,
        isUserTyping: Boolean = false,
        hasInputText: Boolean = false
    ): DreadmireAnimationState {
        return when {
            modelStatus is ModelStatus.Error -> DreadmireAnimationState.FAILED
            modelStatus is ModelStatus.Loading -> DreadmireAnimationState.THINKING
            isRecording -> DreadmireAnimationState.WAITING
            isSearchingWeb -> DreadmireAnimationState.RUNNING_RIGHT
            isReadingWebPage -> DreadmireAnimationState.REVIEW
            isThinking || isGenerating -> DreadmireAnimationState.THINKING
            isCompressingContext -> DreadmireAnimationState.THINKING
            isSpeaking -> DreadmireAnimationState.WAVING
            hasInputText -> DreadmireAnimationState.REVIEW
            isUserTyping -> DreadmireAnimationState.WAITING
            modelStatus is ModelStatus.NotLoaded -> DreadmireAnimationState.WAITING
            else -> DreadmireAnimationState.IDLE
        }
    }

    /**
     * Maps live Workspace IDE state to the most expressive [DreadmireAnimationState].
     */
    fun resolveWorkspaceMascotState(
        isAgentGenerating: Boolean,
        pendingDiffCount: Int,
        latestTraceEvent: TraceEvent? = null,
        hasPersistenceError: Boolean = false
    ): DreadmireAnimationState {
        if (hasPersistenceError) return DreadmireAnimationState.FAILED
        if (isAgentGenerating) {
            return when (latestTraceEvent) {
                is TraceEvent.ToolExecution -> resolveTraceEventMascotState(latestTraceEvent)
                is TraceEvent.CodeDiffGenerated -> DreadmireAnimationState.REVIEW
                is TraceEvent.Error -> DreadmireAnimationState.FAILED
                else -> DreadmireAnimationState.THINKING
            }
        }
        if (pendingDiffCount > 0) return DreadmireAnimationState.REVIEW
        if (latestTraceEvent is TraceEvent.Completed) return DreadmireAnimationState.JUMPING
        if (latestTraceEvent is TraceEvent.Error) return DreadmireAnimationState.FAILED
        return DreadmireAnimationState.IDLE
    }

    /**
     * Maps a specific ReAct [TraceEvent] to its corresponding [DreadmireAnimationState].
     */
    fun resolveTraceEventMascotState(event: TraceEvent): DreadmireAnimationState {
        return when (event) {
            is TraceEvent.Thought -> DreadmireAnimationState.THINKING
            is TraceEvent.ToolExecution -> {
                val tool = event.toolName.lowercase()
                when {
                    tool.contains("read") || tool.contains("search") || tool.contains("list") -> DreadmireAnimationState.REVIEW
                    tool.contains("delete") -> DreadmireAnimationState.RUNNING_LEFT
                    else -> DreadmireAnimationState.RUNNING_RIGHT
                }
            }
            is TraceEvent.Observation -> DreadmireAnimationState.REVIEW
            is TraceEvent.CodeDiffGenerated -> DreadmireAnimationState.REVIEW
            is TraceEvent.Completed -> DreadmireAnimationState.JUMPING
            is TraceEvent.Error -> DreadmireAnimationState.FAILED
        }
    }

    /**
     * Maps the 7 Onboarding pages (`0..6`) and current model/security state to Dreadmire's animation state.
     */
    fun resolveOnboardingMascotState(
        pageIndex: Int,
        modelStatus: ModelStatus = ModelStatus.NotLoaded,
        permissionsGranted: Boolean = false,
        passwordMismatch: Boolean = false
    ): DreadmireAnimationState {
        return when (pageIndex) {
            0 -> DreadmireAnimationState.WAVING
            1 -> DreadmireAnimationState.JUMPING
            2 -> if (permissionsGranted) DreadmireAnimationState.JUMPING else DreadmireAnimationState.WAITING
            3 -> when (modelStatus) {
                is ModelStatus.Ready -> DreadmireAnimationState.JUMPING
                is ModelStatus.Loading -> DreadmireAnimationState.THINKING
                is ModelStatus.Error -> DreadmireAnimationState.FAILED
                ModelStatus.NotLoaded -> DreadmireAnimationState.WAITING
            }
            4 -> DreadmireAnimationState.REVIEW
            5 -> if (passwordMismatch) DreadmireAnimationState.FAILED else DreadmireAnimationState.WAITING
            6 -> DreadmireAnimationState.JUMPING
            else -> DreadmireAnimationState.IDLE
        }
    }
}

fun resolveChatMascotState(
    modelStatus: ModelStatus,
    isGenerating: Boolean,
    isThinking: Boolean = false,
    isRecording: Boolean = false,
    isCompressingContext: Boolean = false,
    isSpeaking: Boolean = false,
    isSearchingWeb: Boolean = false,
    isReadingWebPage: Boolean = false,
    isUserTyping: Boolean = false,
    hasInputText: Boolean = false
): DreadmireAnimationState = DreadmireManifest.resolveChatMascotState(
    modelStatus = modelStatus,
    isGenerating = isGenerating,
    isThinking = isThinking,
    isRecording = isRecording,
    isCompressingContext = isCompressingContext,
    isSpeaking = isSpeaking,
    isSearchingWeb = isSearchingWeb,
    isReadingWebPage = isReadingWebPage,
    isUserTyping = isUserTyping,
    hasInputText = hasInputText
)

fun resolveWorkspaceMascotState(
    isAgentGenerating: Boolean,
    pendingDiffCount: Int,
    latestTraceEvent: TraceEvent? = null,
    hasPersistenceError: Boolean = false
): DreadmireAnimationState = DreadmireManifest.resolveWorkspaceMascotState(
    isAgentGenerating = isAgentGenerating,
    pendingDiffCount = pendingDiffCount,
    latestTraceEvent = latestTraceEvent,
    hasPersistenceError = hasPersistenceError
)

fun resolveTraceEventMascotState(event: TraceEvent): DreadmireAnimationState =
    DreadmireManifest.resolveTraceEventMascotState(event)

fun resolveOnboardingMascotState(
    pageIndex: Int,
    modelStatus: ModelStatus = ModelStatus.NotLoaded,
    permissionsGranted: Boolean = false,
    passwordMismatch: Boolean = false
): DreadmireAnimationState = DreadmireManifest.resolveOnboardingMascotState(
    pageIndex = pageIndex,
    modelStatus = modelStatus,
    permissionsGranted = permissionsGranted,
    passwordMismatch = passwordMismatch
)
