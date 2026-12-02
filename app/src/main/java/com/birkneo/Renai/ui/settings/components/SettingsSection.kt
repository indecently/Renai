package com.birkneo.Renai.ui.settings.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ui.theme.RenaiMotion
import com.birkneo.Renai.ui.theme.RenaiPillIconBadge
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import kotlin.math.abs

@Composable
fun SettingsSection(
    icon: ImageVector,
    title: String,
    expanded: Boolean = true,
    onExpandToggle: (() -> Unit)? = null,
    onIconLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.64f, stiffness = 360f),
        label = "ChevronRotation"
    )

    val phaseOffset = remember(title) { (abs(title.hashCode()) % 360).toFloat() }

    val containerColor by animateColorAsState(
        targetValue = if (expanded) {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.80f)
        },
        animationSpec = tween(240),
        label = "SectionContainerColor"
    )

    val badgeContainerColor by animateColorAsState(
        targetValue = if (expanded) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.82f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.86f)
        },
        animationSpec = tween(240),
        label = "SectionBadgeColor"
    )

    val badgeIconTint by animateColorAsState(
        targetValue = if (expanded) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(240),
        label = "SectionBadgeTint"
    )

    val cornerRadius by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (expanded) 34.dp else 44.dp,
        animationSpec = tween(240),
        label = "SectionCornerRadius"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .renaiOrbitalBorder(
                cornerRadius = cornerRadius,
                isPill = !expanded,
                borderWidth = 1.dp,
                baseAlpha = if (expanded) 0.16f else 0.12f,
                glowAlpha = if (expanded) 0.40f else 0.28f,
                phaseOffsetDegrees = phaseOffset
            )
            .animateContentSize(animationSpec = RenaiMotion.FluidSizeSpring),
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        tonalElevation = if (expanded) 2.dp else 0.dp
    ) {
        Column(
            modifier = Modifier.padding(20.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (onExpandToggle != null) {
                            Modifier
                                .renaiElasticPress(0.97f)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onExpandToggle
                                )
                        } else Modifier
                    )
            ) {
                RenaiPillIconBadge(
                    icon = icon,
                    contentDescription = null,
                    size = 40.dp,
                    iconSize = 20.dp,
                    containerColor = badgeContainerColor,
                    iconTint = badgeIconTint,
                    borderWidth = 1.1.dp,
                    baseAlpha = 0.16f,
                    glowAlpha = if (expanded) 0.48f else 0.30f,
                    phaseOffsetDegrees = phaseOffset + 90f,
                    modifier = Modifier.then(
                        if (onIconLongClick != null) {
                            Modifier.pointerInput(Unit) {
                                detectTapGestures(
                                    onLongPress = { onIconLongClick() }
                                )
                            }
                        } else Modifier
                    )
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )

                if (onExpandToggle != null) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f),
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = if (expanded) "Collapse" else "Expand",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(20.dp)
                                    .rotate(rotation)
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(tween(220, easing = RenaiMotion.ExpressiveSpatialEasing)) +
                    expandVertically(animationSpec = spring(dampingRatio = 0.80f, stiffness = 380f)),
                exit = fadeOut(tween(150)) +
                    shrinkVertically(animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f))
            ) {
                SettingsLayoutGuard(visible = expanded) {
                    Spacer(modifier = Modifier.height(16.dp))
                    content()
                }
            }
        }
    }
}
