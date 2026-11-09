package com.birkneo.Renai.ui.mascot

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Core Compose sprite-sheet renderer for **Dreadmire**, Renai's animated assistant mascot.
 *
 * Renders directly from the shared [DreadmireSpriteSheetCache] (`1536x2288` RGBA PNG, `8x11` cells of
 * `192x208` px) using hardware-accelerated `Canvas.drawImage` sub-rect blitting.
 *
 * Features:
 * - Frame-accurate animation across all 9 action rows (`IDLE`, `RUNNING_RIGHT`, `RUNNING_LEFT`,
 *   `WAVING`, `JUMPING`, `FAILED`, `WAITING`, `THINKING`, `REVIEW`).
 * - Organic idle breathing/blinking cadence so Dreadmire feels alive rather than robotic.
 * - 16-direction gaze tracking (`0°`–`337.5°` in `22.5°` increments on rows 9 & 10) via [lookAngleDegrees].
 * - Interactive tap reaction: tapping Dreadmire triggers a friendly `WAVING` or `JUMPING` burst with haptics.
 */
@Composable
fun DreadmireSprite(
    modifier: Modifier = Modifier,
    state: DreadmireAnimationState = DreadmireAnimationState.IDLE,
    lookAngleDegrees: Float? = null,
    interactiveTap: Boolean = false,
    animate: Boolean = true,
    cropFocusUpperBody: Boolean = false,
    contentDescriptionLabel: String = "Dreadmire AI Companion",
    onTap: (() -> Unit)? = null
) {
    val assets by rememberDreadmireAssets()
    val spriteSheet = assets.first
    val manifest = assets.second
    val view = LocalView.current

    // Interactive transient reaction when the user taps Dreadmire
    var tapReactionState by remember { mutableStateOf<DreadmireAnimationState?>(null) }
    var tapCount by remember { mutableIntStateOf(0) }

    val effectiveState = tapReactionState ?: state

    LaunchedEffect(tapReactionState, tapCount) {
        val reaction = tapReactionState ?: return@LaunchedEffect
        val burstDurationMs = reaction.frameDurationMs * reaction.frameCount * 2L
        delay(burstDurationMs.coerceIn(700L, 1600L))
        tapReactionState = null
    }

    var currentFrame by remember(effectiveState) { mutableIntStateOf(0) }

    LaunchedEffect(effectiveState, animate, lookAngleDegrees) {
        if (!animate || (lookAngleDegrees != null && tapReactionState == null)) {
            currentFrame = 0
            return@LaunchedEffect
        }
        currentFrame = 0
        while (true) {
            val baseDelay = effectiveState.frameDurationMs
            // Give IDLE a natural pause on frame 0 so blinking (col 3) & subtle motion feel organic
            val frameDelay = when {
                effectiveState == DreadmireAnimationState.IDLE && currentFrame == 0 -> baseDelay * 4L
                effectiveState == DreadmireAnimationState.WAITING && currentFrame == 0 -> baseDelay * 2L
                else -> baseDelay
            }
            delay(frameDelay)
            val nextFrame = currentFrame + 1
            if (nextFrame >= effectiveState.frameCount) {
                if (effectiveState.loop) {
                    currentFrame = 0
                } else {
                    currentFrame = effectiveState.frameCount - 1
                    break
                }
            } else {
                currentFrame = nextFrame
            }
        }
    }

    val tapScale by animateFloatAsState(
        targetValue = if (tapReactionState != null) 1.07f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "dreadmireTapScale"
    )

    val clickableModifier = if (interactiveTap || onTap != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button
        ) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (interactiveTap) {
                tapCount++
                tapReactionState = if (tapCount % 2 == 1) {
                    DreadmireAnimationState.WAVING
                } else {
                    DreadmireAnimationState.JUMPING
                }
            }
            onTap?.invoke()
        }
    } else {
        Modifier
    }

    Canvas(
        modifier = modifier
            .scale(tapScale)
            .then(clickableModifier)
            .semantics { contentDescription = contentDescriptionLabel }
    ) {
        val bitmap = spriteSheet ?: return@Canvas

        // Resolve source cell coordinates (either 16-direction gaze or animated action row)
        val cellRect = if (lookAngleDegrees != null && tapReactionState == null) {
            val lookCell = manifest.getLookDirectionCell(lookAngleDegrees)
            manifest.getCellPixelRect(row = lookCell.rowIndex, col = lookCell.columnIndex)
        } else {
            manifest.getAnimationFrameRect(state = effectiveState, frameIndex = currentFrame)
        }

        // For compact avatar badges, optionally focus on Dreadmire's head/upper torso
        val srcX = if (cropFocusUpperBody) {
            cellRect.srcX + (cellRect.width * 0.12f).roundToInt()
        } else {
            cellRect.srcX
        }
        val srcY = if (cropFocusUpperBody) {
            cellRect.srcY + (cellRect.height * 0.04f).roundToInt()
        } else {
            cellRect.srcY
        }
        val srcW = if (cropFocusUpperBody) {
            (cellRect.width * 0.76f).roundToInt()
        } else {
            cellRect.width
        }
        val srcH = if (cropFocusUpperBody) {
            (cellRect.height * 0.76f).roundToInt()
        } else {
            cellRect.height
        }

        // Preserve aspect ratio cleanly inside the destination Canvas bounds
        val srcAspect = srcW.toFloat() / srcH.toFloat()
        val dstAspect = if (size.height > 0f) size.width / size.height else srcAspect

        val dstW: Int
        val dstH: Int
        if (dstAspect > srcAspect) {
            dstH = size.height.roundToInt()
            dstW = (size.height * srcAspect).roundToInt()
        } else {
            dstW = size.width.roundToInt()
            dstH = (size.width / srcAspect).roundToInt()
        }

        val dstX = ((size.width - dstW) / 2f).roundToInt()
        val dstY = ((size.height - dstH) / 2f).roundToInt()

        drawImage(
            image = bitmap,
            srcOffset = IntOffset(srcX, srcY),
            srcSize = IntSize(srcW, srcH),
            dstOffset = IntOffset(dstX, dstY),
            dstSize = IntSize(dstW, dstH),
            filterQuality = FilterQuality.Medium
        )
    }
}

/**
 * State-aware accent color helper so Dreadmire's capsule ring and aura harmonize with the app's
 * SmoothPillyPilly Material3 palette.
 */
@Composable
fun resolveDreadmireStateAccentColor(state: DreadmireAnimationState): Color {
    val colorScheme = MaterialTheme.colorScheme
    val target = when (state) {
        DreadmireAnimationState.IDLE -> colorScheme.primary
        DreadmireAnimationState.WAVING -> colorScheme.primary
        DreadmireAnimationState.JUMPING -> colorScheme.tertiary
        DreadmireAnimationState.THINKING,
        DreadmireAnimationState.RUNNING_RIGHT,
        DreadmireAnimationState.RUNNING_LEFT -> colorScheme.tertiary
        DreadmireAnimationState.REVIEW -> colorScheme.secondary
        DreadmireAnimationState.WAITING -> colorScheme.primary.copy(alpha = 0.85f)
        DreadmireAnimationState.FAILED -> colorScheme.error
    }
    val animatedColor by animateColorAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 320),
        label = "dreadmireAccentColor"
    )
    return animatedColor
}

/**
 * Borderless floating avatar for Dreadmire (`20.dp`–`56.dp`) designed for seamless
 * placement next to assistant messages and headers without any surrounding border or box.
 */
@Composable
fun DreadmireAvatarBadge(
    modifier: Modifier = Modifier,
    state: DreadmireAnimationState = DreadmireAnimationState.IDLE,
    lookAngleDegrees: Float? = null,
    size: Dp = 32.dp,
    showAuraRing: Boolean = false,
    cropFocusUpperBody: Boolean = false,
    interactiveTap: Boolean = true,
    onTap: (() -> Unit)? = null
) {
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        DreadmireSprite(
            modifier = Modifier.fillMaxSize(),
            state = state,
            lookAngleDegrees = lookAngleDegrees,
            interactiveTap = interactiveTap,
            cropFocusUpperBody = cropFocusUpperBody,
            onTap = onTap
        )
    }
}

/**
 * Expressive borderless floating hero showcase for Dreadmire (`72.dp`–`168.dp`).
 * Dreadmire floats directly without any surrounding box or border.
 */
@Composable
fun DreadmireHeroShowcase(
    modifier: Modifier = Modifier,
    state: DreadmireAnimationState = DreadmireAnimationState.IDLE,
    lookAngleDegrees: Float? = null,
    spriteSize: Dp = 112.dp,
    statusBadgeText: String? = null,
    interactiveTap: Boolean = true,
    onTap: (() -> Unit)? = null
) {
    val accentColor = resolveDreadmireStateAccentColor(state)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(spriteSize),
            contentAlignment = Alignment.Center
        ) {
            DreadmireSprite(
                modifier = Modifier
                    .fillMaxSize()
                    .aspectRatio(192f / 208f),
                state = state,
                lookAngleDegrees = lookAngleDegrees,
                interactiveTap = interactiveTap,
                cropFocusUpperBody = false,
                onTap = onTap
            )
        }

        if (!statusBadgeText.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
                AnimatedContent(
                    targetState = statusBadgeText,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                    label = "dreadmireHeroStatusText"
                ) { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Interactive Dreadmire companion studio card for `AboutSection` and `DeveloperScreen`.
 * Lets the user or developer preview all 9 animation states and test the 16-direction gaze system
 * (`0°`–`337.5°`) live.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DreadmireInteractivePlayground(
    modifier: Modifier = Modifier,
    title: String = "Dreadmire Companion Studio",
    subtitle: String = "Interactive 8x11 sprite sheet • 9 states + 16-angle gaze"
) {
    var selectedState by remember { mutableStateOf(DreadmireAnimationState.WAVING) }
    var useLookGaze by remember { mutableStateOf(false) }
    var lookAngle by remember { mutableFloatStateOf(0f) }

    val assets by rememberDreadmireAssets()
    val manifest = assets.second

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                DreadmireHeroShowcase(
                    state = selectedState,
                    lookAngleDegrees = if (useLookGaze) lookAngle else null,
                    spriteSize = 88.dp,
                    statusBadgeText = if (useLookGaze) {
                        val snapped = manifest.getLookDirectionSpec(lookAngle)
                        "Gaze ${snapped.degrees}° (r${snapped.rowIndex}:c${snapped.columnIndex})"
                    } else {
                        "${selectedState.displayLabel} (row ${selectedState.row}, ${selectedState.frameCount}f)"
                    }
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Grid: ${manifest.columns}×${manifest.rows} (${manifest.cellWidth}×${manifest.cellHeight}px) • Tap Dreadmire to wave/jump",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                    )
                }
            }

            // Animation State Selector Chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DreadmireAnimationState.entries.forEach { animState ->
                    val isSelected = !useLookGaze && selectedState == animState
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            useLookGaze = false
                            selectedState = animState
                        },
                        label = {
                            Text(
                                text = animState.displayLabel,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }

                FilterChip(
                    selected = useLookGaze,
                    onClick = { useLookGaze = !useLookGaze },
                    label = {
                        Text(
                            text = "16-Way Gaze",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                )
            }

            if (useLookGaze) {
                val snappedCell = manifest.getLookDirectionSpec(lookAngle)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Look Direction Angle",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${snappedCell.degrees}° → cell (row ${snappedCell.rowIndex}, col ${snappedCell.columnIndex})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    Slider(
                        value = lookAngle,
                        onValueChange = { lookAngle = it },
                        valueRange = 0f..337.5f,
                        steps = 14
                    )
                }
            }
        }
    }
}
