package com.birkneo.Renai.ui.isolates.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.birkneo.Renai.data.entity.ChatSession
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiPillIconBadge
import com.birkneo.Renai.ui.theme.RenaiSharedKeys
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import com.birkneo.Renai.ui.theme.renaiSharedCapsuleBounds
import com.birkneo.Renai.ui.theme.renaiSharedElement
import com.birkneo.Renai.ui.theme.renaiSkipToLookaheadSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IsolateItem(
    session: ChatSession,
    isSelected: Boolean = false,
    searchMatchPreview: String? = null,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onDuplicate: () -> Unit,
    onRename: () -> Unit,
    onCopyAll: () -> Unit,
    onShare: () -> Unit,
    onExportMarkdown: () -> Unit,
    onExportArchive: () -> Unit,
    onEnterSelectionMode: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    // OPTIMIZATION: Move expensive date formatting out of composition.
    val dateString = remember(session.timestamp) {
        val dateFormat = SimpleDateFormat("MMM dd, hh:mm a", Locale.getDefault())
        dateFormat.format(Date(session.timestamp))
    }

    var showMenu by remember { mutableStateOf(false) }
    val view = LocalView.current

    val sessionPhase = remember(session.id) {
        ((session.id.hashCode() and 0x7FFFFFFF) % 360).toFloat()
    }

    val backgroundColorState by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.86f)
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "ItemColor"
    )

    val selectionScale by animateFloatAsState(
        targetValue = if (isSelected) 0.975f else 1f,
        animationSpec = spring(
            dampingRatio = 0.65f,
            stiffness = 420f
        ),
        label = "SelectionScale"
    )

    val itemShape = CircleShape

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .graphicsLayer {
                scaleX = selectionScale
                scaleY = selectionScale
            }
            .renaiSharedCapsuleBounds(
                key = RenaiSharedKeys.sessionContainer(session.id),
                clipCornerRadius = 40.dp,
                zIndexInOverlay = 1f
            )
            .renaiElasticPress(pressedScale = 0.96f)
            .renaiOrbitalBorder(
                isPill = true,
                borderWidth = if (isSelected) 1.35.dp else 1.05.dp,
                baseAlpha = if (isSelected) 0.24f else 0.14f,
                glowAlpha = if (isSelected) 0.62f else 0.34f,
                phaseOffsetDegrees = sessionPhase
            )
            .clip(itemShape)
            .combinedClickable(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onClick()
                },
                onLongClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    if (!isSelected) showMenu = true
                }
            ),
        shape = itemShape,
        color = backgroundColorState,
        shadowElevation = 2.dp,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RenaiPillIconBadge(
                size = 48.dp,
                containerColor = if (isSelected) MaterialTheme.colorScheme.primary
                else if (session.isIncognito) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                borderWidth = 1.35.dp,
                baseAlpha = 0.20f,
                glowAlpha = if (isSelected) 0.65f else 0.50f,
                phaseOffsetDegrees = (sessionPhase + 90f) % 360f
            ) {
                AnimatedContent(
                    targetState = isSelected,
                    transitionSpec = {
                        (scaleIn(spring(dampingRatio = 0.65f, stiffness = 450f)) + fadeIn(tween(150))) togetherWith
                            (scaleOut(tween(120)) + fadeOut(tween(120)))
                    },
                    label = "AvatarCheckMorph"
                ) { selected ->
                    if (selected) {
                        Icon(
                            AppIcons.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    } else if (session.imageUri != null) {
                        AsyncImage(
                            model = session.imageUri,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            if (session.isIncognito) AppIcons.VisibilityOff else AppIcons.ChatOutline,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = if (session.isIncognito) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = session.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .renaiSharedElement(
                                key = RenaiSharedKeys.sessionTitle(session.id),
                                zIndexInOverlay = 2f
                            )
                            .renaiSkipToLookaheadSize()
                    )
                    if (session.isFavorite) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFFFD54F).copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                AppIcons.Star,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = Color(0xFFFFC107)
                            )
                        }
                    }
                    if (session.isIncognito) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                AppIcons.Shield,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
                if (searchMatchPreview != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "Match",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
                            )
                        }
                        Text(
                            text = searchMatchPreview,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (session.isIncognito) MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                )
                        )
                        Text(
                            text = dateString,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            Box {
                if (!isSelected) {
                    Surface(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            showMenu = true
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                        modifier = Modifier
                            .size(36.dp)
                            .renaiElasticPress(0.90f)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                AppIcons.More,
                                contentDescription = "More",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (showMenu) {
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        modifier = Modifier
                            .width(220.dp)
                            .background(Color.Transparent),
                        shape = RoundedCornerShape(40.dp),
                        containerColor = Color.Transparent,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        properties = androidx.compose.ui.window.PopupProperties(
                            focusable = true,
                            clippingEnabled = true
                        )
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(40.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = androidx.compose.foundation.BorderStroke(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                            ),
                            shadowElevation = 0.dp,
                            tonalElevation = 0.dp
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp)
                            ) {
                                val menuItems = listOf(
                                    Triple(
                                        if (session.isFavorite) "Unfavorite" else "Favorite",
                                        if (session.isFavorite) AppIcons.StarOutline else AppIcons.Star,
                                        onFavoriteToggle
                                    ),
                                    Triple("Duplicate", AppIcons.Copy, onDuplicate),
                                    Triple("Rename", AppIcons.Edit, onRename),
                                    Triple("Copy All Text", AppIcons.CopyAll, onCopyAll),
                                    Triple("Share Conversation", AppIcons.Share, onShare),
                                    Triple("Save as Markdown", AppIcons.Download, onExportMarkdown),
                                    Triple("Export with Attachments", AppIcons.Download, onExportArchive),
                                    Triple("Select Multiple", AppIcons.Check, onEnterSelectionMode)
                                )

                                menuItems.forEachIndexed { index, (text, icon, action) ->
                                    Surface(
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            action(); showMenu = false
                                        },
                                        shape = RoundedCornerShape(24.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 3.dp)
                                            .renaiElasticPress(0.96f)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            RenaiPillIconBadge(
                                                icon = icon,
                                                size = 28.dp,
                                                iconSize = 15.dp,
                                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                                iconTint = MaterialTheme.colorScheme.primary,
                                                borderWidth = 0.9.dp,
                                                glowAlpha = 0.36f,
                                                phaseOffsetDegrees = (index * 45f) % 360f
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        onDelete(); showMenu = false
                                    },
                                    shape = RoundedCornerShape(24.dp),
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.24f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                        .renaiElasticPress(0.96f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RenaiPillIconBadge(
                                            icon = AppIcons.Delete,
                                            size = 28.dp,
                                            iconSize = 15.dp,
                                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                                            iconTint = MaterialTheme.colorScheme.error,
                                            primaryColor = MaterialTheme.colorScheme.error,
                                            secondaryColor = MaterialTheme.colorScheme.error.copy(alpha = 0.5f),
                                            tertiaryColor = MaterialTheme.colorScheme.error.copy(alpha = 0.7f),
                                            borderWidth = 0.9.dp,
                                            glowAlpha = 0.36f
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(
                                            "Delete",
                                            color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
