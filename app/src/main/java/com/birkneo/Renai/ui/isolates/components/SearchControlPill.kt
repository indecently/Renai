package com.birkneo.Renai.ui.isolates.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.birkneo.Renai.ui.isolates.SessionSortOrder
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiSharedKeys
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import com.birkneo.Renai.ui.theme.renaiSharedCapsuleBounds
import com.birkneo.Renai.ui.theme.renaiSkipToLookaheadSize

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchControlPill(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    sortOrder: SessionSortOrder,
    onSortOrderChange: (SessionSortOrder) -> Unit,
    onSettingsClick: () -> Unit,
    settingsRotation: Float,
    modifier: Modifier = Modifier,
    useNavigationPadding: Boolean = false
) {
    val view = LocalView.current
    var showSortMenu by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .then(if (useNavigationPadding) Modifier.navigationBarsPadding() else Modifier)
            .fillMaxWidth()
            .renaiOrbitalBorder(
                isPill = true,
                borderWidth = 1.dp,
                baseAlpha = 0.18f,
                glowAlpha = 0.36f,
                phaseOffsetDegrees = 18f
            ),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
        tonalElevation = 3.dp,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Home Header
            Text(
                text = "Home",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(start = 10.dp, end = 6.dp)
            )

            Spacer(modifier = Modifier.width(6.dp))

            // Sleek Inner Search Pill (replaces bloated OutlinedTextField)
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 12.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = AppIcons.Search,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    AnimatedVisibility(
                        visible = searchQuery.isNotEmpty(),
                        enter = scaleIn(spring(dampingRatio = 0.65f, stiffness = 450f)) + fadeIn(),
                        exit = scaleOut() + fadeOut()
                    ) {
                        Surface(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                onSearchQueryChange("")
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(26.dp)
                                .renaiElasticPress(0.90f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    AppIcons.Close,
                                    contentDescription = "Clear",
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Box(contentAlignment = Alignment.Center) {
                        Surface(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                showSortMenu = true
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier
                                .size(30.dp)
                                .renaiElasticPress(0.92f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    AppIcons.Tune,
                                    contentDescription = "Filter",
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                            modifier = Modifier
                                .width(204.dp)
                                .background(Color.Transparent),
                            offset = DpOffset(x = (-16).dp, y = 8.dp),
                            properties = PopupProperties(
                                focusable = true,
                                clippingEnabled = true
                            ),
                            containerColor = Color.Transparent,
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp
                        ) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .renaiOrbitalBorder(
                                        cornerRadius = 32.dp,
                                        borderWidth = 1.dp,
                                        baseAlpha = 0.22f,
                                        glowAlpha = 0.38f
                                    ),
                                shape = RoundedCornerShape(32.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shadowElevation = 6.dp,
                                tonalElevation = 3.dp
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp)
                                ) {
                                    SessionSortOrder.entries.forEach { order ->
                                        Surface(
                                            onClick = {
                                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                onSortOrderChange(order)
                                                showSortMenu = false
                                            },
                                            shape = RoundedCornerShape(24.dp),
                                            color = if (sortOrder == order)
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                            else
                                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 3.dp)
                                                .renaiElasticPress(0.96f)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = order.displayName,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (sortOrder == order) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (sortOrder == order)
                                                        MaterialTheme.colorScheme.primary
                                                    else
                                                        MaterialTheme.colorScheme.onSurface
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

            Spacer(modifier = Modifier.width(8.dp))

            // Dedicated Circular Settings Icon Pill
            Surface(
                onClick = onSettingsClick,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f),
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
                ),
                modifier = Modifier
                    .size(42.dp)
                    .renaiSharedCapsuleBounds(
                        key = RenaiSharedKeys.GlobalSettingsPill,
                        clipCornerRadius = 21.dp,
                        zIndexInOverlay = 3f
                    )
                    .renaiSkipToLookaheadSize()
                    .renaiElasticPress(0.90f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        AppIcons.Settings,
                        contentDescription = "Settings",
                        modifier = Modifier
                            .size(21.dp)
                            .rotate(settingsRotation),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}
