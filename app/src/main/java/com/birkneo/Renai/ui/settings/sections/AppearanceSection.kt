package com.birkneo.Renai.ui.settings.sections

import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.birkneo.Renai.settings.SettingsManager
import com.birkneo.Renai.ui.personalization.components.PersonalizationBackground
import com.birkneo.Renai.ui.personalization.model.*
import com.birkneo.Renai.ui.settings.components.InferenceParameterRow
import com.birkneo.Renai.ui.settings.components.SettingsSection
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.util.WallpaperStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AppearanceSection(
    settingsManager: SettingsManager,
    scope: CoroutineScope,
    expanded: Boolean,
    onExpandToggle: () -> Unit,
    homeWallpaperPath: String?,
    bottomSearchBar: Boolean,
    config: PersonalizationConfig,
    onError: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val view = LocalView.current

    fun save(next: PersonalizationConfig) {
        scope.launch { settingsManager.updatePersonalization(next) }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { picked ->
            scope.launch {
                try {
                    val file = context.filesDir.resolve("home_wallpaper.jpg")
                    withContext(Dispatchers.IO) {
                        WallpaperStorage.replaceAtomically(
                            input = context.contentResolver.openInputStream(picked),
                            destination = file
                        )
                    }
                    settingsManager.setHomeWallpaperPath(file.absolutePath)
                    settingsManager.updatePersonalization(
                        config.copy(
                            engineType = WallpaperEngineType.STATIC_IMAGE,
                            homeWallpaperUri = file.absolutePath
                        )
                    )
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onError(error.message ?: "Could not save the selected wallpaper.")
                }
            }
        }
    }

    SettingsSection(
        icon = AppIcons.Palette,
        title = "Appearance & Personalization",
        expanded = expanded,
        onExpandToggle = onExpandToggle
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Live Interactive Preview Card
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Live Atmosphere Preview",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    ) {
                        Text(
                            text = when (config.engineType) {
                                WallpaperEngineType.DEFAULT -> "Material 3 Surface"
                                WallpaperEngineType.POLKA_DOT -> "Kinetic Polka Dots"
                                WallpaperEngineType.STATIC_IMAGE -> "Custom Wallpaper"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(176.dp),
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    ),
                    shadowElevation = 2.dp
                ) {
                    PersonalizationBackground(
                        config = config,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(24.dp)),
                        enableTouchRipples = true
                    ) {
                        // Mock floating mini UI pills inside preview to demonstrate contrast & legibility
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                                    border = BorderStroke(
                                        width = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .background(MaterialTheme.colorScheme.primary, CircleShape)
                                        )
                                        Text(
                                            text = "Model Ready",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }

                                if (config.engineType == WallpaperEngineType.POLKA_DOT && config.polkaRipplesEnabled) {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.TouchApp,
                                                contentDescription = null,
                                                modifier = Modifier.size(13.dp),
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = "Tap & drag to ripple",
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }

                            // Bottom sample chat pill
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.88f),
                                border = BorderStroke(
                                    width = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Ask anything...",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.outline
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Psychology,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "Thinking",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Wallpaper Engine Selector Cards
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Background Engine",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                WallpaperEngineCard(
                    title = "Material 3 Surface",
                    subtitle = "Clean adaptive system surface with zero GPU background overhead",
                    icon = Icons.Rounded.AutoAwesome,
                    selected = config.engineType == WallpaperEngineType.DEFAULT,
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        save(config.copy(engineType = WallpaperEngineType.DEFAULT))
                    }
                )

                WallpaperEngineCard(
                    title = "Kinetic Polka Dots",
                    subtitle = "1,200 floating particles with sinusoidal drift and touch-reactive wavefronts",
                    icon = Icons.Rounded.BlurOn,
                    selected = config.engineType == WallpaperEngineType.POLKA_DOT,
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        save(config.copy(engineType = WallpaperEngineType.POLKA_DOT))
                    }
                )

                WallpaperEngineCard(
                    title = "Custom Image Wallpaper",
                    subtitle = if (homeWallpaperPath != null) "Custom blurred photo active with legibility shield" else "Use a personal photo from your gallery with soft ambient blur",
                    icon = AppIcons.Image,
                    selected = config.engineType == WallpaperEngineType.STATIC_IMAGE,
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        if (homeWallpaperPath == null && config.homeWallpaperUri == null) {
                            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        } else {
                            save(config.copy(engineType = WallpaperEngineType.STATIC_IMAGE))
                        }
                    }
                )
            }

            // 3. Engine-Specific Configuration Controls
            when (config.engineType) {
                WallpaperEngineType.POLKA_DOT -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Color Identity Palette",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Synchronize particle colors with Material You or pick a curated palette.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ColorPalettePreset.entries.forEach { preset ->
                                    PaletteSwatchChip(
                                        preset = preset,
                                        selected = config.polkaPalette == preset,
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            save(config.copy(polkaPalette = preset))
                                        }
                                    )
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

                            SettingSwitchRow(
                                title = "Interactive Touch Ripples",
                                description = "Propagate a circular wave that parts particles when tapping or dragging.",
                                checked = config.polkaRipplesEnabled,
                                onChange = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    save(config.copy(polkaRipplesEnabled = it))
                                }
                            )
                        }
                    }
                }

                WallpaperEngineType.STATIC_IMAGE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                imagePicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            shape = RoundedCornerShape(28.dp)
                        ) {
                            Icon(AppIcons.Image, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (homeWallpaperPath != null) "Change Image" else "Select Image")
                        }

                        if (homeWallpaperPath != null || config.homeWallpaperUri != null) {
                            OutlinedButton(
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    scope.launch {
                                        settingsManager.setHomeWallpaperPath(null)
                                        save(
                                            config.copy(
                                                engineType = WallpaperEngineType.DEFAULT,
                                                homeWallpaperUri = null
                                            )
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(54.dp),
                                shape = RoundedCornerShape(28.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                )
                            ) {
                                Icon(AppIcons.Delete, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Remove")
                            }
                        }
                    }
                }

                WallpaperEngineType.DEFAULT -> Unit
            }

            // 4. Scrim Darkness Control (Shown when a dynamic/custom wallpaper is active)
            if (config.engineType != WallpaperEngineType.DEFAULT) {
                InferenceParameterRow(
                    title = "Legibility Scrim Dimming",
                    description = "Dark overlay intensity keeping chat typography crisp over backgrounds.",
                    value = config.backgroundScrimAlpha,
                    valueRange = 0.20f..0.80f,
                    isInteger = false,
                    onValueChange = { save(config.copy(backgroundScrimAlpha = it)) }
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 2.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            )

            // 5. Navigation & Layout Preferences
            SettingSwitchRow(
                title = "Bottom Search Bar",
                description = "Relocate the Home screen search & control island to the bottom.",
                checked = bottomSearchBar,
                onChange = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    scope.launch { settingsManager.setBottomSearchBar(it) }
                }
            )
        }
    }
}

@Composable
private fun WallpaperEngineCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
        },
        label = "engine_card_bg"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = CircleShape,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun PaletteSwatchChip(
    preset: ColorPalettePreset,
    selected: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val colors = remember(preset, scheme.primary, scheme.secondary, scheme.tertiary) {
        when (preset) {
            ColorPalettePreset.SYSTEM -> listOf(scheme.primary, scheme.secondary, scheme.tertiary)
            ColorPalettePreset.MODERN -> listOf(Color(0xFFD0BCFF), Color(0xFFCCC2DC), Color(0xFFEFB8C8))
            ColorPalettePreset.CYBER -> listOf(Color(0xFF00F5FF), Color(0xFFFF00AA), Color(0xFFB000FF))
            ColorPalettePreset.NATURE -> listOf(Color(0xFFA5D6A7), Color(0xFF80CBC4), Color(0xFFC5E1A5))
            ColorPalettePreset.SUNSET -> listOf(Color(0xFFFFAB91), Color(0xFFFFCC80), Color(0xFFF48FB1))
            ColorPalettePreset.MONOCHROME -> listOf(Color(0xFFEEEEEE), Color(0xFFBDBDBD), Color(0xFF757575))
        }
    }
    val label = when (preset) {
        ColorPalettePreset.SYSTEM -> "Material You"
        ColorPalettePreset.MODERN -> "Modern"
        ColorPalettePreset.CYBER -> "Cyber"
        ColorPalettePreset.NATURE -> "Nature"
        ColorPalettePreset.SUNSET -> "Sunset"
        ColorPalettePreset.MONOCHROME -> "Mono"
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Overlapping 3-dot swatch preview
            Row(horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
                colors.forEach { dotColor ->
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(dotColor, CircleShape)
                    )
                }
            }

            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange
        )
    }
}

